package br.app.imilecircuit

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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

/**
 * Leitura direta: lê o TEXTO do app de entregas pela acessibilidade do Android (sem OCR, sem gravar a tela).
 * - Enquanto você rola a lista, lê sozinho o que aparece.
 * - Tocando na bolha, volta ao topo e desce a lista inteira, coletando todas as entregas.
 */
class ReaderService : AccessibilityService() {

    companion object {
        @Volatile var running = false
        /** Último texto lido da tela, para diagnóstico. */
        @Volatile var lastDump = ""

        fun isEnabled(ctx: Context): Boolean {
            val on = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val cn = ComponentName(ctx, ReaderService::class.java)
            return on.split(':').any {
                it.equals(cn.flattenToString(), true) || it.equals(cn.flattenToShortString(), true)
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var deliveryPkg: String? = null

    // bolha
    private var overlay: View? = null
    private var bubble: BubbleView? = null
    private var feedback: TextView? = null
    private var lp: WindowManager.LayoutParams? = null
    private val hideFeedback = Runnable { feedback?.animate()?.alpha(0f)?.setDuration(250)?.withEndAction { feedback?.visibility = View.GONE }?.start() }

    // varredura
    private var scanning = false
    private var phase = 0            // 0 = subindo ao topo, 1 = descendo e lendo
    private var steps = 0
    private var sameCount = 0
    private var lastSig = ""
    private var scanNew = 0
    private val passiveRead = Runnable { if (!scanning) readNow(showNew = true) }

    override fun onServiceConnected() {
        running = true
        deliveryPkg = getSharedPreferences("config", MODE_PRIVATE).getString("app_entregas", null)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) {
            // o próprio PackRota abriu: esconde a bolha
            if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) { stopScan(null); hideOverlay() }
            return
        }
        deliveryPkg = getSharedPreferences("config", MODE_PRIVATE).getString("app_entregas", deliveryPkg)
        val target = deliveryPkg ?: return

        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (pkg == target) showOverlay()
            else if (!pkg.startsWith("com.android.systemui") && !pkg.contains("inputmethod") && !pkg.contains("keyboard")) {
                stopScan(null); hideOverlay()
            }
        }
        if (pkg == target && overlay == null) showOverlay()
        // leitura passiva enquanto a pessoa rola a lista
        if (pkg == target && !scanning &&
            (e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED || e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)) {
            main.removeCallbacks(passiveRead)
            main.postDelayed(passiveRead, 450)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        running = false
        main.removeCallbacksAndMessages(null)
        hideOverlay()
        super.onDestroy()
    }

    // ---------------- leitura ----------------

    /** Lê o que está na tela agora; devolve quantas entregas novas entraram. */
    private fun readNow(showNew: Boolean): Int {
        val root = rootInActiveWindow ?: return 0
        if (root.packageName?.toString() != deliveryPkg) return 0
        val pieces = mutableListOf<OcrLine>()
        collect(root, pieces)
        lastDump = pieces.joinToString("\n") { "[${it.left},${it.top},${it.bottom}] ${it.text}" }
        val found = Parser.parse(pieces)
        val novas = Store.add(this, found)
        updateCount()
        if (showNew && novas > 0) { bubble?.flash(); say("+$novas " + if (novas == 1) "entrega" else "entregas") }
        return novas
    }

    /**
     * Junta os textos visíveis com a posição na tela. Usa o texto dos "filhos" quando existir
     * (para não repetir), e quebra textos de várias linhas em linhas separadas.
     */
    private fun collect(n: AccessibilityNodeInfo?, out: MutableList<OcrLine>): Boolean {
        if (n == null) return false
        var childHad = false
        for (i in 0 until n.childCount) {
            if (collect(n.getChild(i), out)) childHad = true
        }
        if (childHad || !n.isVisibleToUser) return childHad
        val raw = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) return false
        val r = Rect(); n.getBoundsInScreen(r)
        if (r.height() <= 0) return false
        val parts = mutableListOf<String>()
        for (line in raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }) {
            // "(1)" sozinho numa linha pertence ao nome de cima
            if (parts.isNotEmpty() && Regex("^[(\\[]\\s*\\d{1,3}\\s*[)\\]]$").matches(line)) parts[parts.size - 1] += " $line"
            else parts += line
        }
        if (parts.size == 1) {
            out += OcrLine(parts[0], r.left, r.top, r.bottom, 0f)
        } else {
            // várias linhas num único bloco (comum em apps Flutter): distribui as linhas na altura do bloco
            val step = r.height().toFloat() / parts.size
            parts.forEachIndexed { k, t ->
                val top = (r.top + k * step).toInt()
                out += OcrLine(t, r.left, top, (top + step).toInt(), 0f)
            }
        }
        return true
    }

    private fun signature(): String {
        val root = rootInActiveWindow ?: return ""
        val pieces = mutableListOf<OcrLine>()
        collect(root, pieces)
        return pieces.joinToString("|") { it.text }
    }

    // ---------------- varredura automática ----------------

    private fun startScan() {
        if (scanning) { stopScan("Leitura parada"); return }
        scanning = true; phase = 0; steps = 0; sameCount = 0; lastSig = ""; scanNew = 0
        bubble?.auto = true
        say("Voltando ao topo da lista…")
        main.postDelayed({ step() }, 200)
    }

    private fun stopScan(msg: String?) {
        if (!scanning) return
        scanning = false
        bubble?.auto = false
        msg?.let { say(it) }
    }

    private fun step() {
        if (!scanning) return
        val root = rootInActiveWindow
        if (root == null || root.packageName?.toString() != deliveryPkg) { stopScan("Leitura parada: saiu do app"); return }
        steps++
        if (steps > 400) { stopScan("Leitura encerrada (lista muito longa)"); return }

        if (phase == 0) {
            // sobe até o topo (até a tela parar de mudar)
            val sig = signature()
            if (sig == lastSig) sameCount++ else sameCount = 0
            lastSig = sig
            if (sameCount >= 2 || steps > 80) {
                phase = 1; sameCount = 0; lastSig = ""
                say("Lendo a lista…")
                main.postDelayed({ step() }, 500); return
            }
            scroll(forward = false)
            main.postDelayed({ step() }, 380); return
        }

        // desce lendo
        scanNew += readNow(showNew = false)
        say("$scanNew novas · ${Store.all(this).size} no total")
        val sig = signature()
        if (sig == lastSig) sameCount++ else sameCount = 0
        lastSig = sig
        if (sameCount >= 2) {
            stopScan("Pronto! $scanNew entregas novas")
            bubble?.flash()
            return
        }
        scroll(forward = true)
        main.postDelayed({ step() }, 750)
    }

    /** Rola a lista: primeiro pela ação de acessibilidade; se o app não aceitar, com um gesto de arrastar. */
    private fun scroll(forward: Boolean) {
        val list = rootInActiveWindow?.let { biggestScrollable(it) }
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (list != null && list.performAction(action)) return
        val dm = resources.displayMetrics
        val x = dm.widthPixels * 0.5f
        val (y1, y2) = if (forward) dm.heightPixels * 0.72f to dm.heightPixels * 0.32f else dm.heightPixels * 0.32f to dm.heightPixels * 0.72f
        val path = Path().apply { moveTo(x, y1); lineTo(x, y2) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 320)).build(), null, null)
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

    // ---------------- bolha ----------------

    private fun updateCount() {
        bubble?.count = Store.all(this).sumOf { it.count.coerceAtLeast(1) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showOverlay() {
        if (overlay != null) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(6), dp(6), dp(6), dp(10))
        }
        val bub = BubbleView(this)
        root.addView(bub)

        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(Color.WHITE, 99); elevation = dp(6).toFloat()
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        menu.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_check)
            imageTintList = android.content.res.ColorStateList.valueOf(C.ok)
            setPadding(dp(11), dp(11), dp(11), dp(11)); contentDescription = "Concluir"
            background = touchable(rounded(Color.TRANSPARENT, 99), Color.argb(40, 47, 75, 255))
            isClickable = true
            setOnClickListener {
                stopScan(null)
                startActivity(Intent(this@ReaderService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        root.addView(menu, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })

        val fb = label("", 12f, Color.WHITE, true).apply {
            background = rounded(Color.argb(235, 13, 23, 82), 99)
            setPadding(dp(10), dp(6), dp(10), dp(6)); visibility = View.GONE; gravity = Gravity.CENTER
            maxWidth = dp(170)
        }
        root.addView(fb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val dm = resources.displayMetrics
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dm.widthPixels - dp(90); y = (dm.heightPixels * 0.55f).toInt() }

        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var dragging = false
        bub.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = params.x; oy = params.y; dragging = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (!dragging && (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop)) dragging = true
                    if (dragging) {
                        params.x = (ox + dx).toInt(); params.y = (oy + dy).toInt().coerceIn(0, dm.heightPixels - root.height)
                        runCatching { wm.updateViewLayout(root, params) }
                    }
                }
                MotionEvent.ACTION_UP -> if (dragging) snapToEdge(wm, root, params) else startScan()
            }
            true
        }
        runCatching { wm.addView(root, params) }.onFailure { return }
        overlay = root; bubble = bub; feedback = fb; lp = params
        root.post { snapToEdge(wm, root, params) }
        updateCount()
        say("Toque na bolha para ler a lista inteira")
    }

    private fun hideOverlay() {
        overlay?.let { runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } }
        overlay = null; bubble = null; feedback = null
    }

    private fun snapToEdge(wm: WindowManager, v: View, p: WindowManager.LayoutParams) {
        val w = resources.displayMetrics.widthPixels
        val target = if (p.x + v.width / 2 < w / 2) 0 else w - v.width
        android.animation.ValueAnimator.ofInt(p.x, target).apply {
            duration = 220; interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { p.x = it.animatedValue as Int; if (v.isAttachedToWindow) runCatching { wm.updateViewLayout(v, p) } }
        }.start()
    }

    private fun say(msg: String) {
        val fb = feedback ?: return
        main.removeCallbacks(hideFeedback)
        fb.text = msg
        if (fb.visibility != View.VISIBLE) { fb.alpha = 0f; fb.visibility = View.VISIBLE; fb.animate().alpha(1f).setDuration(150).start() }
        main.postDelayed(hideFeedback, if (scanning) 4000 else 2200)
    }
}
