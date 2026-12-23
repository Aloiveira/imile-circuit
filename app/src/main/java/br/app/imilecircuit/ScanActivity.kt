package br.app.imilecircuit

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

/**
 * Bipagem: aponte a câmera para o pacote.
 *  - Código já conhecido -> mostra na hora a parada, o endereço e o cliente.
 *  - Código novo -> lê a etiqueta (nome e endereço), descobre o cliente e aprende o código.
 * Tudo no celular, sem internet.
 */
class ScanActivity : ComponentActivity() {

    private data class Target(val key: String, val d: Delivery, val n: Organizer.Norm, val stopNo: Int, val stopTitle: String)

    private lateinit var preview: PreviewView
    private lateinit var resultCard: LinearLayout
    private lateinit var resNumber: TextView
    private lateinit var resTitle: TextView
    private lateinit var resSub: TextView
    private lateinit var resInfo: TextView
    private lateinit var progress: TextView
    private lateinit var hint: TextView
    private var camera: Camera? = null
    private var torch = false
    private var opening = false      // câmera aberta ou abrindo
    private var stops: List<Organizer.Stop> = emptyList()
    private var read: List<Delivery> = emptyList()      // lista usada nos alvos
    private lateinit var undoBtn: TextView

    private val executor = Executors.newSingleThreadExecutor()
    private val barcodes by lazy {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder().setBarcodeFormats(
                Barcode.FORMAT_CODE_128, Barcode.FORMAT_CODE_39, Barcode.FORMAT_CODE_93, Barcode.FORMAT_EAN_13,
                Barcode.FORMAT_QR_CODE, Barcode.FORMAT_DATA_MATRIX, Barcode.FORMAT_PDF417, Barcode.FORMAT_ITF
            ).build()
        )
    }
    private val textReader by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val tone by lazy { runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull() }

    private var targets: List<Target> = emptyList()
    @Volatile private var pauseUntil = 0L
    @Volatile private var lastCode = ""
    @Volatile private var lastAt = 0L
    private var lastUnknown = ""
    @Volatile private var otherSince = 0L
    private var unknownHits = 0

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) { hint.text = "Sem permissão da câmera. Libere em Configurações para bipar."; }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        C.dark = Theme.isDark(this)
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)      // a tela não apaga no meio da bipagem
        Fit.turn(this)
        buildUi()
        loadTargets()
        if (!allowed()) askCamera.launch(Manifest.permission.CAMERA)
    }
    private fun allowed() = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    /** Abre a câmera aqui: vale também para quem liberou a permissão em Configurações e voltou. */
    override fun onResume() {
        super.onResume()
        if (read != Store.all(this)) loadTargets()      // a bolha pode ter lido mais pacotes com a câmera aberta
        if (!opening && allowed()) { opening = true; hint.text = AIM; startCamera() }
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
        tone?.release()
    }

    private fun loadTargets() {
        val day = Day.load(this)
        targets = day.route.flatMapIndexed { i, st -> st.clients.map { (d, n) -> Target(ScanStore.clientKey(d), d, n, i + 1, st.title) } } +
            day.out.flatMap { st -> st.clients.map { (d, n) -> Target(ScanStore.clientKey(d), d, n, 0, st.title) } }      // 0 = fora do meu CEP
        stops = day.route; read = day.items
        updateProgress()
    }

    private fun updateProgress() {
        val p = ScanStore.progress(this, stops)
        progress.text = "${p.done} de ${Day.packs(p.total)}" + if (p.extra > 0) " · ${p.extra} a mais" else ""
    }

    /** Desfaz o último bipe. O mesmo pacote só volta a contar alguns segundos depois, para dar tempo de tirá-lo da frente. */
    private fun undoLast() {
        if (!ScanStore.undo(this)) return
        lastAt = SystemClock.uptimeMillis(); pauseUntil = lastAt + 1500
        undoBtn.visibility = View.GONE; resultCard.visibility = View.INVISIBLE; hint.text = "Desfeito. Pode bipar de novo"; updateProgress()
    }

    // ------------------------------------------------------------ tela

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        root.addView(preview, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // mira
        root.addView(View(this).apply { background = rounded(Color.TRANSPARENT, 18, Color.argb(220, 255, 255, 255), 3) },
            FrameLayout.LayoutParams(dp(280), dp(170), Gravity.CENTER).apply { bottomMargin = dp(90) })

        // barra de cima
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(36), dp(12), dp(12))
            background = gradient(Color.argb(200, 0, 0, 0), Color.TRANSPARENT, orientation = android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM)
        }
        top.addView(roundIcon(R.drawable.ic_close, "Fechar") { finish() })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        titles.addView(label("Bipagem", 22f, Color.WHITE, strong = true))
        progress = label("", 16f, C.topSub).apply { setPadding(0, dp(4), 0, 0) }
        titles.addView(progress)
        top.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(roundIcon(R.drawable.ic_torch, "Lanterna") {
            torch = !torch; camera?.cameraControl?.enableTorch(torch)
        })
        root.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        // dica + resultado embaixo
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; Fit.side(this@ScanActivity, Fit.SHEET, 14).let { setPadding(it, dp(10), it, dp(22)) }
        }
        hint = label(AIM, 16f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; background = rounded(Color.argb(170, 0, 0, 0), 99); setPadding(dp(14), dp(9), dp(14), dp(9))
        }
        bottom.addView(hint, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(10)
        })
        resultCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(C.card, 20); setPadding(dp(14), dp(14), dp(16), dp(14)); elevation = dp(8).toFloat()
            visibility = View.INVISIBLE
        }
        resNumber = label("", 28f, Color.WHITE, strong = true).apply { gravity = Gravity.CENTER; background = rounded(C.okFill, 18) }
        resultCard.addView(resNumber, LinearLayout.LayoutParams(dp(72), dp(72)))
        val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        resTitle = label("", 18f, C.ink, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        resSub = label("", 16f, C.mute).apply { setPadding(0, dp(4), 0, 0); maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        resInfo = label("", 14f, C.ok, true).apply { setPadding(0, dp(6), 0, 0) }
        txt.addView(resTitle); txt.addView(resSub); txt.addView(resInfo)
        resultCard.addView(txt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        undoBtn = label("Desfazer", 16f, C.primary, true).apply {
            gravity = Gravity.CENTER; minHeight = dp(48); minWidth = dp(48); setPadding(dp(12), dp(8), dp(4), dp(8)); isClickable = true; visibility = View.GONE; contentDescription = "Desfazer o último bipe"; setOnClickListener { undoLast() }
        }
        resultCard.addView(undoBtn)
        bottom.addView(resultCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)
    }

    private fun roundIcon(res: Int, desc: String, onClick: () -> Unit) = FrameLayout(this).apply {
        background = touchable(rounded(Color.argb(120, 0, 0, 0), 99)); isClickable = true; contentDescription = desc
        addView(ImageView(context).apply { setImageResource(res); imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE) },
            FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
    }

    private companion object { const val AIM = "Aponte para o código de barras do pacote" }
    private enum class Kind { OK, REPEAT, UNKNOWN, EXTRA }

    private fun show(kind: Kind, number: String, title: String, sub: String, info: String, undo: Boolean = false) {
        val color = when (kind) { Kind.OK -> C.ok; Kind.REPEAT, Kind.EXTRA -> C.warn; Kind.UNKNOWN -> C.danger }
        val solid = when (kind) { Kind.OK -> C.okFill; Kind.REPEAT, Kind.EXTRA -> C.warnFill; Kind.UNKNOWN -> C.dangerFill }
        resNumber.text = number
        resNumber.background = rounded(solid, 18)
        resNumber.textSize = if (number.length > 3) 18f else 28f
        resTitle.text = title; resSub.text = sub
        resInfo.text = info; resInfo.setTextColor(color)
        undoBtn.visibility = if (undo) View.VISIBLE else View.GONE
        resultCard.visibility = View.VISIBLE
        resultCard.scaleX = 0.94f; resultCard.scaleY = 0.94f
        resultCard.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        runCatching { tone?.startTone(if (kind == Kind.OK) ToneGenerator.TONE_PROP_BEEP else ToneGenerator.TONE_PROP_NACK, if (kind == Kind.OK) 120 else 260) }
        runCatching {
            @Suppress("DEPRECATION")
            (getSystemService(VIBRATOR_SERVICE) as Vibrator).vibrate(VibrationEffect.createOneShot(if (kind == Kind.OK) 60 else 220, VibrationEffect.DEFAULT_AMPLITUDE))
        }
        updateProgress()
    }

    // ------------------------------------------------------------ câmera

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (isFinishing || isDestroyed) return@addListener
            runCatching {
            val provider = future.get()
            val pv = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(executor) { analyze(it) }
            provider.unbindAll()
            camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, analysis)
            }.onFailure { opening = false; hint.text = "Não deu para abrir a câmera. Feche outros apps que usam a câmera e tente de novo." }
        }, ContextCompat.getMainExecutor(this))
    }

    @SuppressLint("UnsafeOptInUsageError")
    private fun analyze(proxy: ImageProxy) {
        val media = proxy.image
        if (media == null || SystemClock.uptimeMillis() < pauseUntil) { proxy.close(); return }
        val image = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
        barcodes.process(image)
            .addOnSuccessListener { list ->
                val codes = list.mapNotNull { it.rawValue?.trim() }.filter { it.length >= 6 && !it.startsWith("http", true) }
                var code = ScanStore.packageCode(codes)
                if (code != null) otherSince = 0L
                else if (codes.isNotEmpty()) {
                    // só o código comprido no quadro: espera o número do pacote aparecer antes de aceitar o outro
                    val now = SystemClock.uptimeMillis()
                    if (otherSince == 0L || now - otherSince > 5000) otherSince = now
                    if (now - otherSince > 1800) code = codes.maxByOrNull { it.length }
                }
                if (code == null) { proxy.close(); return@addOnSuccessListener }
                // o mesmo código parado na frente da câmera não conta de novo
                if (code == lastCode && SystemClock.uptimeMillis() - lastAt < 3000) { proxy.close(); return@addOnSuccessListener }
                handleCode(code, image, proxy)
            }
            .addOnFailureListener { proxy.close() }
    }

    private fun handleCode(code: String, image: InputImage, proxy: ImageProxy) {
        val now = SystemClock.uptimeMillis()
        val known = ScanStore.clientForCode(this, code)?.let { k -> targets.firstOrNull { it.key == k } }
        if (known != null) {
            proxy.close()
            lastCode = code; lastAt = now
            runOnUiThread { report(known, code) }
            return
        }
        // código novo: lê a etiqueta para descobrir de quem é
        textReader.process(image)
            .addOnSuccessListener { text ->
                val lines = text.textBlocks.flatMap { it.lines }.map { it.text }
                val t = match(lines)
                lastCode = code; lastAt = SystemClock.uptimeMillis()
                runOnUiThread {
                    if (t != null) report(t, code)
                    else {
                        if (code == lastUnknown) unknownHits++ else { lastUnknown = code; unknownHits = 1 }
                        if (unknownHits >= 2) {
                            show(Kind.UNKNOWN, "?", "Não está na lista", "Código $code", "Confira se este pacote é da sua rota")
                            pauseUntil = SystemClock.uptimeMillis() + 1500
                        } else {
                            hint.text = "Mostre a etiqueta inteira (nome e endereço)"
                            lastAt = 0L
                        }
                    }
                }
            }
            .addOnCompleteListener { proxy.close() }
    }

    private fun report(t: Target, code: String) {
        if (t.stopNo == 0) {
            show(Kind.EXTRA, "!", t.stopTitle, clientLine(t), "Fora do meu CEP — não é da sua rota")
            hint.text = "Separe este pacote"; pauseUntil = SystemClock.uptimeMillis() + 1500; return
        }
        val needed = t.d.qty
        if (ScanStore.alreadyScanned(this, code)) {
            show(Kind.REPEAT, "${t.stopNo}", t.stopTitle, clientLine(t), "Já bipado")
        } else {
            ScanStore.register(this, t.key, code)
            val n = ScanStore.scannedFor(this, t.key)
            if (n > needed) show(Kind.EXTRA, "${t.stopNo}", t.stopTitle, clientLine(t), "A mais: $n bipados, esperado $needed", undo = true)
            else show(Kind.OK, "${t.stopNo}", t.stopTitle, clientLine(t), "Pacote $n de $needed  ✓", undo = true)
        }
        hint.text = "Parada ${t.stopNo} — escreva o número no pacote"
        pauseUntil = SystemClock.uptimeMillis() + 900
    }

    private fun clientLine(t: Target) = listOf(t.d.name, t.n.comp).filter { it.isNotBlank() }.joinToString(" · ")

    /**
     * Descobre o cliente pela etiqueta: compara o nome (peso maior) e a rua/número com os textos lidos.
     * Só aceita quando a resposta é clara (sem empate entre dois clientes).
     */
    private fun match(lines: List<String>): Target? {
        if (lines.isEmpty()) return null
        val words = norm(lines.joinToString(" ")).split(' ').filter { it.isNotEmpty() }.toSet()
        if (words.size < 3) return null
        fun has(w: String) = w in words || (w.length >= 5 && words.any { it.length >= 5 && Same.ratio(it, w) >= 0.8 })
        val scored = targets.map { t ->
            val nameWords = norm(t.d.name).split(' ').filter { it.length >= 3 }
            val nameScore = if (nameWords.isEmpty()) 0.0 else nameWords.count { has(it) }.toDouble() / nameWords.size
            val streetWords = t.n.skey.split(' ').filter { it.length >= 3 }
            val streetScore = if (streetWords.isEmpty()) 0.0 else streetWords.count { has(it) }.toDouble() / streetWords.size
            val numberOk = t.n.number.isNotEmpty() && t.n.number in words
            val ok = (nameScore >= 0.67 && (streetScore >= 0.5 || numberOk)) || (nameScore == 1.0 && nameWords.size >= 2) ||
                (streetScore == 1.0 && numberOk && nameScore >= 0.5)
            t to (if (ok) nameScore * 0.6 + streetScore * 0.3 + (if (numberOk) 0.1 else 0.0) else 0.0)
        }.filter { it.second > 0 }.sortedByDescending { it.second }
        if (scored.isEmpty()) return null
        if (scored.size > 1 && scored[0].second - scored[1].second < 0.08 && scored[0].first.key != scored[1].first.key) return null
        return scored[0].first
    }
}
