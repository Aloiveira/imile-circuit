package br.app.imilecircuit

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Serviço que grava a tela (MediaProjection) e mostra um botão flutuante.
 * "Capturar" lê a tela atual; "Auto" lê a cada 1,5 s enquanto você rola a lista do iMile.
 */
class CaptureService : Service() {

    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL = "captura"
        var running = false
    }

    private val main = Handler(Looper.getMainLooper())
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var overlay: View? = null
    private var busy = false
    private var auto = false
    private var width = 0
    private var height = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || running) return START_NOT_STICKY
        startForegroundNow()
        val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                            else intent.getParcelableExtra(EXTRA_DATA)
        if (data == null) { stopSelf(); return START_NOT_STICKY }
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data)
        if (projection == null) { stopSelf(); return START_NOT_STICKY }
        projection!!.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { main.post { stopSelf() } }
        }, main)
        startDisplay()
        showOverlay()
        running = true
        return START_NOT_STICKY
    }

    private fun startForegroundNow() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Captura de tela", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_scan)
            .setContentTitle("PackRota capturando")
            .setContentText("Use o botão flutuante sobre o iMile")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)
    }

    @SuppressLint("WrongConstant")
    private fun startDisplay() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            width = b.width(); height = b.height()
            metrics.densityDpi = resources.displayMetrics.densityDpi
        } else {
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(metrics)
            width = metrics.widthPixels; height = metrics.heightPixels
        }
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        display = projection!!.createVirtualDisplay(
            "imile-captura", width, height, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, main
        )
    }

    // ---------- bolha flutuante ----------
    private var bubble: BubbleView? = null
    private var autoIcon: android.widget.ImageView? = null
    private var feedback: TextView? = null
    private var lp: WindowManager.LayoutParams? = null
    private val hideFeedback = Runnable { feedback?.animate()?.alpha(0f)?.setDuration(250)?.withEndAction { feedback?.visibility = View.GONE }?.start() }

    @SuppressLint("ClickableViewAccessibility")
    private fun showOverlay() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(6), dp(6), dp(6), dp(10))
        }
        val bub = BubbleView(this)
        root.addView(bub)

        // menu: Auto e Concluir
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(Color.WHITE, 99); elevation = dp(6).toFloat()
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        fun mini(res: Int, tint: Int, desc: String, onClick: () -> Unit): android.widget.ImageView =
            android.widget.ImageView(this).apply {
                setImageResource(res); imageTintList = android.content.res.ColorStateList.valueOf(tint)
                setPadding(dp(11), dp(11), dp(11), dp(11)); contentDescription = desc
                background = touchable(rounded(Color.TRANSPARENT, 99), Color.argb(40, 47, 75, 255))
                isClickable = true; setOnClickListener { onClick() }
            }
        val autoV = mini(R.drawable.ic_play, C.primary, "Captura automática") { toggleAuto() }
        menu.addView(autoV, LinearLayout.LayoutParams(dp(44), dp(44)))
        menu.addView(View(this).apply { setBackgroundColor(C.line) }, LinearLayout.LayoutParams(dp(24), dp(1)).apply { topMargin = dp(2); bottomMargin = dp(2) })
        menu.addView(mini(R.drawable.ic_check, C.ok, "Concluir") { finishCapture() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        root.addView(menu, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })

        // mensagem rápida (+2 entregas, etc.)
        val fb = label("", 12f, Color.WHITE, true).apply {
            background = rounded(Color.argb(235, 13, 23, 82), 99)
            setPadding(dp(10), dp(6), dp(10), dp(6)); visibility = View.GONE; gravity = Gravity.CENTER
            maxWidth = dp(150)
        }
        root.addView(fb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = this@CaptureService.width - dp(90); y = (this@CaptureService.height * 0.3f).toInt() }

        // arrastar pela bolha; toque simples = capturar
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var dragging = false
        bub.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = params.x; oy = params.y; dragging = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (!dragging && (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop)) dragging = true
                    if (dragging) {
                        params.x = (ox + dx).toInt(); params.y = (oy + dy).toInt().coerceIn(0, height - root.height)
                        runCatching { wm.updateViewLayout(root, params) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) snapToEdge(wm, root, params) else capture(manual = true)
                }
            }
            true
        }
        wm.addView(root, params)
        overlay = root; bubble = bub; autoIcon = autoV; feedback = fb; lp = params
        root.post { snapToEdge(wm, root, params) }
        updateStatus()
    }

    /** Encosta a bolha na borda mais próxima, com animação. */
    private fun snapToEdge(wm: WindowManager, v: View, p: WindowManager.LayoutParams) {
        val target = if (p.x + v.width / 2 < width / 2) 0 else width - v.width
        android.animation.ValueAnimator.ofInt(p.x, target).apply {
            duration = 220; interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { p.x = it.animatedValue as Int; if (v.isAttachedToWindow) runCatching { wm.updateViewLayout(v, p) } }
        }.start()
    }

    private fun say(msg: String) {
        val fb = feedback ?: return
        main.removeCallbacks(hideFeedback)
        fb.text = msg; fb.alpha = 0f; fb.visibility = View.VISIBLE
        fb.animate().alpha(1f).setDuration(150).start()
        main.postDelayed(hideFeedback, 1800)
    }

    private fun updateStatus() {
        bubble?.count = Store.all(this).sumOf { it.count.coerceAtLeast(1) }   // pacotes lidos
    }

    private fun toggleAuto() {
        auto = !auto
        bubble?.auto = auto
        autoIcon?.setImageResource(if (auto) R.drawable.ic_pause else R.drawable.ic_play)
        autoIcon?.imageTintList = android.content.res.ColorStateList.valueOf(if (auto) C.accent else C.primary)
        if (auto) { say("Auto ligado: role devagar"); tick() } else say("Auto desligado")
    }

    private fun tick() {
        if (!auto) return
        capture(manual = false)
        main.postDelayed({ tick() }, 1500)
    }

    private fun finishCapture() {
        auto = false
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        stopSelf()
    }

    // ---------- captura + leitura ----------
    /**
     * Esconde a bolha por um instante antes de tirar a "foto" da tela,
     * para ela não cobrir o número vermelho nem o fim dos endereços.
     */
    private fun capture(manual: Boolean) {
        if (busy) return
        busy = true
        bubble?.busy = true
        overlay?.alpha = 0f
        reader?.acquireLatestImage()?.close()      // descarta o quadro antigo, que ainda tem a bolha
        main.postDelayed({ grab(manual, retry = true) }, 220)
    }

    private fun grab(manual: Boolean, retry: Boolean) {
        val img = reader?.acquireLatestImage()
        if (img == null && retry) { main.postDelayed({ grab(manual, retry = false) }, 200); return }
        overlay?.alpha = 1f
        if (manual) bubble?.flash()
        if (img == null) {
            busy = false; bubble?.busy = false
            if (manual) say("Tela ainda não pronta, toque de novo")
            return
        }
        val full: Bitmap = try {
            val plane = img.planes[0]
            val rowPad = plane.rowStride - plane.pixelStride * img.width
            Bitmap.createBitmap(img.width + rowPad / plane.pixelStride, img.height, Bitmap.Config.ARGB_8888)
                .also { it.copyPixelsFromBuffer(plane.buffer) }
        } catch (e: Exception) {
            busy = false; bubble?.busy = false; img.close(); return
        }
        img.close()
        val bmp = if (full.width != width) Bitmap.createBitmap(full, 0, 0, width.coerceAtMost(full.width), full.height) else full
        recognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { text ->
                // palavra por palavra, com posição: o Parser monta as linhas pela posição na tela
                val lines = text.textBlocks.flatMap { b -> b.lines }.flatMap { l ->
                    l.elements.mapNotNull { e ->
                        val r = e.boundingBox ?: return@mapNotNull null
                        OcrLine(e.text, r.left, r.top, r.bottom, l.angle)
                    }
                }
                val found = Parser.parse(lines)
                val novas = Store.add(this, found)
                if (!manual && novas > 0) bubble?.flash()
                updateStatus()
                if (manual || novas > 0) {
                    val msg = when {
                        novas > 0 -> "+$novas " + (if (novas == 1) "entrega" else "entregas")
                        found.isNotEmpty() -> "Já capturadas"
                        else -> "Nenhuma entrega nesta tela"
                    }
                    say(msg)
                }
            }
            .addOnFailureListener { if (manual) say("Falha ao ler a tela") }
            .addOnCompleteListener { busy = false; bubble?.busy = false }
    }

    override fun onDestroy() {
        auto = false
        running = false
        main.removeCallbacksAndMessages(null)
        overlay?.let { runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } }
        overlay = null
        display?.release()
        reader?.close()
        projection?.stop()
        super.onDestroy()
    }
}
