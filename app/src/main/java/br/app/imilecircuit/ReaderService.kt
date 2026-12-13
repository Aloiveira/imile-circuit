package br.app.imilecircuit

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs

/**
 * PackRota — leitor de entregas.
 *
 * Como lê cada entrega:
 *  1. Pela ACESSIBILIDADE pega, sem erro, o nome do cliente com a quantidade de pacotes ("Maria (1)")
 *     e a posição de cada card na tela (do nome até as etiquetas LM / D2D / No Task).
 *  2. Tira uma foto da tela (sem gravar a tela) e lê com OCR SÓ a área do endereço de cada card.
 *  3. Só aceita card inteiro na tela e endereço completo (até "Cidade,Estado").
 *
 * Varredura: volta ao topo e desce MEIA tela por vez (cada card aparece inteiro ao menos uma vez),
 * esperando a lista parar de mexer antes de ler. Para sozinho no fim da lista.
 */
class ReaderService : AccessibilityService() {

    companion object {
        @Volatile var running = false
        @Volatile var lastDump = ""

        fun isEnabled(ctx: Context): Boolean {
            val on = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val cn = ComponentName(ctx, ReaderService::class.java)
            return on.split(':').any { it.equals(cn.flattenToString(), true) || it.equals(cn.flattenToShortString(), true) }
        }

        private val BIDI = Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]")
        private val NAME = Regex("^(.+?)\\s*[(（]\\s*(\\d{1,4})\\s*[)）]\\s*$")
        private val INLINE = Regex("^(.+?)\\s*[(（]\\s*(\\d{1,4})\\s*[)）]\\s+(.+,.+)$")
        private val NOT_NAME = Regex("^(todos|pendente|entregue|conclu|falh|m[aã]o sobre|pedido|anormal|insucesso)", RegexOption.IGNORE_CASE)
        private val TAG = Regex("^(LM|D2D|No\\s*Task|Notas|SLA|COD|\\d+([.,]\\d+)?\\s*km)\\b", RegexOption.IGNORE_CASE)
        private val WATERMARK = Regex("^(D?\\d{5,}|v?\\d+\\.\\d+(\\.\\d+)?|\\d{2,4}-\\d{1,2}(-\\d{1,2})?)$", RegexOption.IGNORE_CASE)
        private val ICON = Regex("^[(\\[{].{0,2}[)\\]}]?$|^.{0,2}[)\\]}]$|^[^\\p{L}\\d]+$")   // alfinete lido como "(e)", "(2", "©"...
        private val TOTAL = Regex("Total\\s*:?\\s*(\\d{1,5})", RegexOption.IGNORE_CASE)
    }

    private data class TextNode(val text: String, val r: Rect)
    private data class Card(val name: String, val count: Int, val box: Rect)
    private data class Word(val text: String, val r: Rect)

    private val main = Handler(Looper.getMainLooper())
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private var deliveryPkg: String? = null

    // estado da leitura
    private var busy = false
    private var scanning = false
    private var steps = 0
    private var sameCount = 0
    private var lastSig = ""
    private var scanNew = 0
    private var total: Int? = null
    private var lastMoveAt = 0L
    private val passive = Runnable {
        if (!scanning && overlay != null) capture(allowOcr = false) { n -> if (n > 0) { bubble?.flash(); say("+$n " + if (n == 1) "entrega" else "entregas") } }
    }

    // bolha
    private var overlay: View? = null
    private var bubble: BubbleView? = null
    private var feedback: TextView? = null
    private val hideFeedback = Runnable { feedback?.animate()?.alpha(0f)?.setDuration(250)?.withEndAction { feedback?.visibility = View.GONE }?.start() }

    override fun onServiceConnected() {
        running = true
        deliveryPkg = prefsPkg()
        if (rootInActiveWindow?.packageName?.toString() == deliveryPkg && deliveryPkg != null) showOverlay()
    }

    private fun prefsPkg() = getSharedPreferences("config", MODE_PRIVATE).getString("app_entregas", null)

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        val pkg = e.packageName?.toString() ?: return
        deliveryPkg = prefsPkg() ?: deliveryPkg
        val target = deliveryPkg ?: return
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            main.removeCallbacks(visibility); main.postDelayed(visibility, 450)
        }
        if (pkg == target) {
            if (overlay == null) { main.removeCallbacks(visibility); main.postDelayed(visibility, 150) }
            if (e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED || e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
                lastMoveAt = SystemClock.uptimeMillis()
                if (!scanning) { main.removeCallbacks(passive); main.postDelayed(passive, 600) }
            }
        }
    }

    /**
     * Decide pela janela que está realmente aberta (não pelo app que mandou o evento):
     * notificação do WhatsApp, teclado ou barra do sistema não fazem a bolha sumir.
     */
    private val visibility = Runnable {
        val active = rootInActiveWindow?.packageName?.toString() ?: return@Runnable
        val target = deliveryPkg ?: return@Runnable
        when {
            active == target -> showOverlay()
            active == packageName -> { stopScan(null); hideOverlay() }
            active.startsWith("com.android.systemui") || active.contains("inputmethod") || active.contains("keyboard") -> {}
            else -> { stopScan(null); hideOverlay() }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        running = false
        main.removeCallbacksAndMessages(null)
        hideOverlay()
        super.onDestroy()
    }

    // ======================= estrutura da tela (acessibilidade) =======================

    /**
     * Todos os textos visíveis, com posição. Inclui o texto do próprio bloco do card mesmo quando ele tem
     * partes dentro (no app de entregas, nome + endereço vêm no bloco do card, e as etiquetas nas partes de dentro).
     * Mantém as quebras de linha.
     */
    private fun textNodes(root: AccessibilityNodeInfo): List<TextNode> {
        val out = mutableListOf<TextNode>()
        val seen = HashSet<String>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40) return
            if (n.isVisibleToUser) {
                val t = (n.text ?: n.contentDescription)?.toString()?.replace(BIDI, "")?.trim().orEmpty()
                if (t.isNotEmpty()) {
                    val r = Rect(); n.getBoundsInScreen(r)
                    if (r.height() > 0 && seen.add("$t@${r.top}")) out += TextNode(t, r)
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return out
    }

    /**
     * Leitura DIRETA: blocos com "Nome (n)" seguido do endereço, em texto exato do app.
     * Aceita com quebra de linha ("Nome (1)\nRua X 10,Bairro,Cidade,Estado") ou tudo numa linha.
     */
    private fun direct(nodes: List<TextNode>): List<Delivery> {
        val out = mutableListOf<Delivery>()
        for (n in nodes) {
            val lines = n.text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size == 1) {
                val m = INLINE.find(lines[0]) ?: continue
                if (NOT_NAME.containsMatchIn(lines[0])) continue
                Address.split(m.groupValues[3], m.groupValues[1].trim(), m.groupValues[2].toInt())?.let { out += it }
                continue
            }
            var i = 0
            while (i < lines.size) {
                val m = NAME.find(lines[i])
                if (m == null || NOT_NAME.containsMatchIn(lines[i])) { i++; continue }
                val addr = mutableListOf<String>()
                var j = i + 1
                while (j < lines.size && !TAG.containsMatchIn(lines[j]) && NAME.find(lines[j]) == null) { addr += lines[j]; j++ }
                Address.split(addr.joinToString(" "), m.groupValues[1].trim(), m.groupValues[2].toInt())?.let { out += it }
                i = maxOf(j, i + 1)
            }
        }
        return out.distinctBy { norm(it.name) + "|" + norm(it.raw) }
    }

    /** Área da lista (abaixo do cabeçalho fixo). */
    private fun listRect(root: AccessibilityNodeInfo): Rect? =
        biggestScrollable(root)?.let { node -> Rect().also { node.getBoundsInScreen(it) } }

    /** Cards inteiros na tela: nome (n) ... até a primeira etiqueta antes do próximo nome. */
    private fun cards(nodes: List<TextNode>, list: Rect?): List<Card> {
        val w = resources.displayMetrics.widthPixels
        val names = nodes.mapNotNull { n ->
            if (NOT_NAME.containsMatchIn(n.text)) return@mapNotNull null
            val m = NAME.find(n.text) ?: return@mapNotNull null
            Triple(m.groupValues[1].trim(), m.groupValues[2].toInt(), n.r)
        }.filter { list == null || it.third.top >= list.top }      // nome escondido sob o cabeçalho não conta
            .sortedBy { it.third.top }
        val tags = nodes.filter { TAG.containsMatchIn(it.text) }
        val out = mutableListOf<Card>()
        names.forEachIndexed { i, t ->
            val r = t.third
            val nextTop = names.getOrNull(i + 1)?.third?.top
            val tag = tags.filter { it.r.top >= r.bottom - 4 && (nextTop == null || it.r.top < nextTop) }.minByOrNull { it.r.top }
            val bottom = tag?.r?.top ?: nextTop ?: return@forEachIndexed   // card cortado no fim da tela
            if (list != null && bottom > list.bottom) return@forEachIndexed
            if (bottom - r.bottom < 20) return@forEachIndexed
            out += Card(t.first, t.second, Rect(r.left - 10, r.bottom, w, bottom))
        }
        return out
    }

    private fun signature(nodes: List<TextNode>) = nodes.flatMap { it.text.split('\n') }
        .map { it.trim() }
        .filter { (NAME.containsMatchIn(it) || INLINE.containsMatchIn(it)) && !NOT_NAME.containsMatchIn(it) }
        .distinct().joinToString("|")

    // ======================= foto da tela + OCR do endereço =======================

    /** Lê a tela atual. Chama done(entregas novas). Usa o texto direto; foto + OCR só se faltar endereço. */
    private fun capture(allowOcr: Boolean = true, done: (Int) -> Unit) {
        if (busy) { done(0); return }
        val root = rootInActiveWindow
        if (root == null || root.packageName?.toString() != deliveryPkg) { done(0); return }
        val nodes = textNodes(root)
        TOTAL.find(nodes.joinToString(" ") { it.text })?.let { total = it.groupValues[1].toInt() }
        val found = direct(nodes)
        val got = found.map { norm(it.name) }.toSet()
        val pending = cards(nodes, listRect(root)).filter { norm(it.name) !in got }
        val n0 = Store.add(this, found)
        updateCount()
        if (pending.isEmpty() || !allowOcr) {
            lastDump = dump(nodes, emptyList(), found.map { "${it.name} (${it.count}) -> ${it.raw}  [direto]" })
            done(n0); return
        }
        busy = true
        overlay?.alpha = 0f                      // a bolha não pode cobrir o texto
        main.postDelayed({ shoot({ n -> done(n0 + n) }, 0, got) }, 90)
    }

    private fun shoot(done: (Int) -> Unit, tries: Int, skip: Set<String>) {
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(res: ScreenshotResult) {
                overlay?.alpha = 1f
                val root = rootInActiveWindow
                val nodes = if (root != null && root.packageName?.toString() == deliveryPkg) textNodes(root) else emptyList()
                val list = root?.let { listRect(it) }
                val hb = res.hardwareBuffer
                val bmp = Bitmap.wrapHardwareBuffer(hb, res.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                hb.close()
                if (bmp == null) { busy = false; done(0); return }
                process(bmp, nodes, list, skip, done)
            }

            override fun onFailure(code: Int) {
                if (tries < 4) main.postDelayed({ shoot(done, tries + 1, skip) }, 350)
                else { overlay?.alpha = 1f; busy = false; done(0) }
            }
        })
    }

    private fun process(bmp: Bitmap, nodes: List<TextNode>, list: Rect?, skip: Set<String>, done: (Int) -> Unit) {
        val cards = cards(nodes, list).filter { norm(it.name) !in skip }
        if (cards.isEmpty()) {
            lastDump = dump(nodes, cards, emptyList())
            busy = false; done(0); return
        }
        recognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { text ->
                val words = text.textBlocks.flatMap { it.lines }.filter { abs(it.angle) < 8f }.flatMap { l ->
                    l.elements.mapNotNull { e -> e.boundingBox?.let { Word(e.text, it) } }
                }.filterNot { WATERMARK.matches(it.text.trim(',', '.')) }
                val found = mutableListOf<Delivery>()
                val read = mutableListOf<String>()
                for (c in cards) {
                    val addr = addressIn(c.box, words)
                    read += "${c.name} (${c.count}) -> $addr"
                    Address.split(addr, c.name, c.count)?.let { found += it }
                }
                lastDump = dump(nodes, cards, read)
                val n = Store.add(this, found)
                updateCount()
                busy = false
                done(n)
            }
            .addOnFailureListener { busy = false; done(0) }
    }

    /** Junta as palavras dentro da área do endereço, linha por linha, na ordem da tela. */
    private fun addressIn(box: Rect, words: List<Word>): String {
        val inside = words.filter { it.r.centerY() in box.top..box.bottom && it.r.centerX() >= box.left }
        if (inside.isEmpty()) return ""
        val h = inside.map { it.r.height() }.sorted()[inside.size / 2].coerceAtLeast(8)
        val rows = mutableListOf<MutableList<Word>>()
        for (w in inside.sortedBy { it.r.centerY() }) {
            val row = rows.lastOrNull()
            if (row != null && abs(w.r.centerY() - row.map { it.r.centerY() }.average()) < h * 0.6) row += w else rows += mutableListOf(w)
        }
        val lines = mutableListOf<String>()
        for (row in rows) {
            val t = row.sortedBy { it.r.left }.map { it.text }.toMutableList()
            // ícones (alfinete, copiar) lidos como uma letra solta
            while (t.isNotEmpty() && ((t.first().length == 1 && !t.first()[0].isDigit()) || ICON.matches(t.first()))) t.removeAt(0)
            while (t.isNotEmpty() && t.last().length == 1 && !t.last()[0].isDigit()) t.removeAt(t.size - 1)
            val s = t.joinToString(" ")
            if (TAG.containsMatchIn(s)) break      // chegou nas etiquetas
            if (s.isNotBlank()) lines += s
        }
        return lines.joinToString(" ")
    }

    private fun dump(nodes: List<TextNode>, cards: List<Card>, read: List<String>) = buildString {
        append("PackRota diagnóstico v3\n")
        append("cards: ${cards.size}  total: ${total ?: "?"}\n")
        read.forEach { append("LIDO: ").append(it).append('\n') }
        nodes.filterNot { n -> n.text.split(' ', '\n').all { WATERMARK.matches(it) } }
            .forEach { append("[${it.r.left},${it.r.top},${it.r.bottom}] ${it.text.replace('\n', '⏎')}\n") }
    }

    // ======================= varredura automática =======================

    private fun startScan() {
        if (scanning) { stopScan("Leitura parada"); return }
        scanning = true; steps = 0; sameCount = 0; lastSig = ""; scanNew = 0
        bubble?.auto = true
        say("Indo para o topo da lista…")
        goTop()
    }

    private fun stopScan(msg: String?) {
        if (!scanning) return
        scanning = false
        bubble?.auto = false
        msg?.let { say(it) }
    }

    private fun currentSig(): String {
        val root = rootInActiveWindow ?: return ""
        if (root.packageName?.toString() != deliveryPkg) return ""
        return signature(textNodes(root))
    }

    /** Sobe até o topo (rápido), até a lista parar de mudar. */
    private fun goTop() {
        if (!scanning) return
        val root = rootInActiveWindow
        if (root == null || root.packageName?.toString() != deliveryPkg) { stopScan("Leitura parada: saiu do app"); return }
        val sig = currentSig()
        if (sig == lastSig) sameCount++ else sameCount = 0
        lastSig = sig
        steps++
        if (sameCount >= 2 || steps > 120) {
            sameCount = 0; lastSig = ""; steps = 0
            say("Lendo a lista…")
            waitSettle { readPage() }
            return
        }
        val list = biggestScrollable(root)
        if (list == null || !list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) swipe(up = false, fast = true) {}
        main.postDelayed({ goTop() }, 260)
    }

    /** Lê a página, desce meia tela, espera assentar, repete. */
    private fun readPage() {
        if (!scanning) return
        capture { n ->
            if (!scanning) return@capture
            scanNew += n
            val pacotes = Store.all(this).sumOf { it.count.coerceAtLeast(1) }
            say(total?.let { "Lendo… $pacotes de $it pacotes" } ?: "Lendo… $pacotes pacotes")
            val sig = currentSig()
            if (sig.isNotEmpty() && sig == lastSig) sameCount++ else sameCount = 0
            lastSig = sig
            steps++
            if (sameCount >= 2 || steps > 600) {
                stopScan(total?.let { "Pronto! $pacotes de $it pacotes" } ?: "Pronto! $scanNew entregas novas")
                bubble?.flash()
                return@capture
            }
            swipe(up = true, fast = false) { waitSettle { readPage() } }
        }
    }

    /** Espera a lista parar de mexer (sem tempo fixo longo). */
    private fun waitSettle(then: () -> Unit) {
        val start = SystemClock.uptimeMillis()
        lateinit var check: Runnable
        check = Runnable {
            val now = SystemClock.uptimeMillis()
            if ((now - lastMoveAt > 220 && now - start > 150) || now - start > 1400) then()
            else main.postDelayed(check, 60)
        }
        main.postDelayed(check, 100)
    }

    /**
     * Arrasta a lista. Lento = meia tela e "segura" no fim, para a lista não sair deslizando
     * (assim nenhum card é pulado). Rápido = para voltar ao topo.
     */
    private fun swipe(up: Boolean, fast: Boolean, then: () -> Unit) {
        val dm = resources.displayMetrics
        val x = dm.widthPixels * 0.5f
        val a = dm.heightPixels * 0.74f
        val b = dm.heightPixels * 0.30f
        val y1 = if (up) a else b
        val y2 = if (up) b else a
        val path = Path().apply { moveTo(x, y1); lineTo(x, y2) }
        val stroke = GestureDescription.StrokeDescription(path, 0, if (fast) 160L else 420L, !fast)
        val cb = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (fast) { then(); return }
                // segura parado no fim por um instante: mata a inércia
                val hold = Path().apply { moveTo(x, y2); lineTo(x, y2 + 1f) }
                val stay = stroke.continueStroke(hold, 0, 160L, false)
                val ok = dispatchGesture(GestureDescription.Builder().addStroke(stay).build(), object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) { lastMoveAt = SystemClock.uptimeMillis(); then() }
                    override fun onCancelled(gestureDescription: GestureDescription?) { then() }
                }, null)
                if (!ok) then()
            }
            override fun onCancelled(gestureDescription: GestureDescription?) { then() }
        }
        if (!dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), cb, null)) then()
    }

    private fun biggestScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        val r = Rect()
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isScrollable && n.isVisibleToUser) {
                n.getBoundsInScreen(r)
                val area = r.width() * r.height()
                if (area > bestArea) { bestArea = area; best = n }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return best
    }

    // ======================= bolha =======================

    private var countView: TextView? = null

    private fun updateCount() {
        val n = Store.all(this).sumOf { it.count.coerceAtLeast(1) }
        countView?.text = if (total != null) "$n/$total" else n.toString()
    }

    /**
     * Cápsula flutuante: botão laranja (lê a lista inteira), número de pacotes lidos e ✓ (voltar ao PackRota).
     * Arraste pela cápsula para mudar de lugar; ela encosta na borda.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun showOverlay() {
        if (overlay != null) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(10), dp(10), dp(10), dp(12))          // espaço para a sombra
        }
        val capsule = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(Color.WHITE, 34, Color.parseColor("#14000000"), 1)
            elevation = dp(8).toFloat()
            setPadding(dp(5), dp(5), dp(5), dp(6))
        }
        val bub = BubbleView(this)
        capsule.addView(bub)
        val cnt = label("0", 15f, C.ink, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }
        capsule.addView(cnt, LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT))
        capsule.addView(label("pacotes", 10f, C.mute).apply { gravity = Gravity.CENTER; setPadding(0, dp(2), 0, dp(6)) },
            LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT))
        capsule.addView(View(this).apply { setBackgroundColor(C.line) }, LinearLayout.LayoutParams(dp(28), dp(1)))
        capsule.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_check)
            imageTintList = android.content.res.ColorStateList.valueOf(C.ok)
            setPadding(dp(10), dp(10), dp(10), dp(10)); contentDescription = "Concluir e voltar ao PackRota"
            background = touchable(rounded(Color.TRANSPARENT, 99), Color.argb(40, 31, 169, 113))
            isClickable = true
            setOnClickListener {
                stopScan(null)
                startActivity(Intent(this@ReaderService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { topMargin = dp(2) })
        root.addView(capsule)

        val fb = label("", 12f, Color.WHITE, true).apply {
            background = rounded(Color.argb(240, 16, 21, 48), 12)
            setPadding(dp(10), dp(7), dp(10), dp(7)); visibility = View.GONE; gravity = Gravity.CENTER
            maxWidth = dp(150)
        }
        root.addView(fb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val dm = resources.displayMetrics
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val prefs = getSharedPreferences("config", MODE_PRIVATE)
            x = prefs.getInt("bolha_x", dm.widthPixels - dp(84))
            y = prefs.getInt("bolha_y", (dm.heightPixels * 0.45f).toInt())
        }

        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var dragging = false
        val drag = View.OnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = params.x; oy = params.y; dragging = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        params.x = (ox + dx).toInt(); params.y = (oy + dy).toInt().coerceIn(0, dm.heightPixels - root.height)
                        runCatching { wm.updateViewLayout(root, params) }
                    }
                }
                MotionEvent.ACTION_UP -> if (dragging) snapToEdge(wm, root, params) else startScan()
            }
            true
        }
        bub.setOnTouchListener(drag)

        // usa a sobreposição de tela quando permitida; senão, a janela da acessibilidade
        val types = buildList {
            if (Settings.canDrawOverlays(this@ReaderService)) add(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            add(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        }
        var added = false
        for (t in types) {
            params.type = t
            if (runCatching { wm.addView(root, params) }.isSuccess) { added = true; break }
        }
        if (!added) return
        overlay = root; bubble = bub; feedback = fb; countView = cnt
        root.alpha = 0f; root.scaleX = 0.85f; root.scaleY = 0.85f
        root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start()
        root.post { snapToEdge(wm, root, params) }
        updateCount()
    }

    private fun hideOverlay() {
        overlay?.let { runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } }
        overlay = null; bubble = null; feedback = null; countView = null
    }

    private fun snapToEdge(wm: WindowManager, v: View, p: WindowManager.LayoutParams) {
        val w = resources.displayMetrics.widthPixels
        val target = if (p.x + v.width / 2 < w / 2) 0 else w - v.width
        android.animation.ValueAnimator.ofInt(p.x, target).apply {
            duration = 220; interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { p.x = it.animatedValue as Int; if (v.isAttachedToWindow) runCatching { wm.updateViewLayout(v, p) } }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    getSharedPreferences("config", MODE_PRIVATE).edit().putInt("bolha_x", p.x).putInt("bolha_y", p.y).apply()
                }
            })
        }.start()
    }

    private fun say(msg: String) {
        val fb = feedback ?: return
        main.removeCallbacks(hideFeedback)
        fb.text = msg
        if (fb.visibility != View.VISIBLE) { fb.alpha = 0f; fb.visibility = View.VISIBLE; fb.animate().alpha(1f).setDuration(150).start() }
        main.postDelayed(hideFeedback, if (scanning) 5000 else 2200)
    }
}
