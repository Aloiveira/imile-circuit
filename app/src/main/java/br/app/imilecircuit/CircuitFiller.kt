package br.app.imilecircuit

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * "Preencher pacotes" no Circuit: a bolha própria, o painel com Parar e as mãos do [CircuitRun].
 * Separado da leitura do app de entregas: linha, janela e estado próprios. Só trabalha depois do toque da pessoa.
 */
class CircuitFiller(private val svc: ReaderService) : Hands {
    private companion object {
        /** Android 13+: pede a tela inteira de uma vez, em vez de pedaço por pedaço. false = como era antes, para comparar no aparelho. */
        const val PREFETCH = true
    }
    private val main = Handler(Looper.getMainLooper())
    private val wm get() = svc.getSystemService(AccessibilityService.WINDOW_SERVICE) as WindowManager
    private class Live(all: List<Piece>, val nodes: List<AccessibilityNodeInfo>) : Screen(all)

    // ---------------------------------------------------------------- vigia

    @Volatile private var running = false
    @Volatile private var stop: String? = null
    @Volatile private var ended = false
    /** Preenchendo agora: o vigia da outra bolha espera. */
    val busy get() = running
    private var pending: CircuitPlan.Result? = null      // resumo que a pessoa ainda não fechou

    private val tick = object : Runnable {
        override fun run() {
            if (ended) return
            runCatching { check() }.onFailure { Log.w("PackRota", "circuit: ${it.javaClass.simpleName}") }
            main.postDelayed(this, 800)
        }
    }
    fun begin() { main.removeCallbacks(tick); main.postDelayed(tick, 900) }
    fun end() { ended = true; stop = "Parei: a leitura foi desligada"; main.removeCallbacks(tick); hide() }
    /** Botão da guia Paradas: a bolha volta, mesmo dispensada. */
    fun wake() { pending = null; main.post { if (!running) hide(); main.removeCallbacks(tick); tick.run() } }

    private fun check() {
        if (running || svc.reading) return
        val wanted = pending != null || (CircuitPlan.id(svc) != null && !CircuitPlan.dismissed(svc))
        if (!wanted) { hide(); return }
        when (front()) {
            null -> {}
            CircuitPlan.PKG -> if (view?.isAttachedToWindow != true) { hide(); pending?.let { showResult(it) } ?: showBubble() }
            else -> hide()
        }
    }

    private fun frontWindow(): AccessibilityWindowInfo? = runCatching {
        val apps = svc.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isInPictureInPictureMode }
        apps.firstOrNull { it.isFocused } ?: apps.firstOrNull { it.isActive }
    }.getOrNull()
    private fun front(): String? = runCatching { frontWindow()?.root?.packageName?.toString() }.getOrNull()

    private fun start() {
        if (running || svc.reading) return
        running = true; stop = null; pending = null
        showRunning(); svc.quickEvents(true)
        Thread({
            val t0 = SystemClock.uptimeMillis()
            val plan = CircuitPlan.load(svc)
            val res = try {
                if (plan == null) CircuitPlan.Result(0, 0, emptyList(), "Gere de novo o Excel no PackRota e importe no Circuit")
                else CircuitRun(this, plan) { m -> main.post { if (stop == null) status?.text = m } }.run()
            } catch (e: Throwable) {
                Log.w("PackRota", "circuit: ${e.javaClass.simpleName}")
                CircuitPlan.Result(plan?.size ?: 0, 0, emptyList(), "Parei por um erro. Toque em Tentar de novo: o que já está certo não muda")
            }
            Log.d("PackRota", "circuit fim: ${res.ok} de ${res.total}, ${res.left.size} por conferir, ${SystemClock.uptimeMillis() - t0} ms")
            main.post {
                running = false; svc.quickEvents(false)
                if (!ended) {
                    hide(); pending = res
                    if (front() == CircuitPlan.PKG) showResult(res)
                    else android.widget.Toast.makeText(svc, res.title + if (res.all) "" else ". O resumo aparece quando você voltar ao Circuit.", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }, "packrota-circuit").start()
    }

    // ---------------------------------------------------------------- mãos

    /** Parou? Vale também entre a decisão e a ação: é a última coisa conferida antes de cada toque. */
    private fun alive() { stop?.let { throw Halt(it) } }
    private fun guard(): Boolean {
        alive()
        val f = front() ?: return false
        if (f != CircuitPlan.PKG) throw Halt("Parei: você saiu do Circuit")
        alive()
        return true
    }

    override fun look(): Screen? {
        alive()
        if (Build.VERSION.SDK_INT >= 33) runCatching { svc.clearCache() }
        val ahead = AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_DEPTH_FIRST or AccessibilityNodeInfo.FLAG_PREFETCH_UNINTERRUPTIBLE
        val root = runCatching { frontWindow()?.let { if (PREFETCH && Build.VERSION.SDK_INT >= 33) it.getRoot(ahead) else it.root } }.getOrNull() ?: return null
        val pkg = root.packageName?.toString() ?: return null
        if (pkg != CircuitPlan.PKG) throw Halt("Parei: você saiu do Circuit")
        val out = ArrayList<Piece>(); val nodes = ArrayList<AccessibilityNodeInfo>(); val r = Rect()
        fun walk(n: AccessibilityNodeInfo, parent: Int, depth: Int) {
            if (depth > 60) return
            if (Build.VERSION.SDK_INT < 33) runCatching { n.refresh() }
            var me = parent
            if (n.isVisibleToUser) {
                n.getBoundsInScreen(r)
                if (r.width() > 0 && r.height() > 0) {
                    me = out.size
                    out += Piece(idOf(n), textOf(n), r.left, r.top, r.right, r.bottom, n.isClickable && n.isEnabled, n.isEditable, parent)
                    nodes += n
                }
            }
            for (i in 0 until n.childCount) (if (PREFETCH && Build.VERSION.SDK_INT >= 33) n.getChild(i, ahead) else n.getChild(i))?.let { walk(it, me, depth + 1) }
        }
        walk(root, -1, 0)
        return if (out.isEmpty()) null else Live(out, nodes)
    }
    private fun idOf(n: AccessibilityNodeInfo) = n.viewIdResourceName?.substringAfterLast('/') ?: ""
    /** Dica do campo vazio não é valor digitado. */
    private fun textOf(n: AccessibilityNodeInfo) = if (n.isEditable && n.isShowingHintText) "" else CircuitPlan.clean((n.text ?: n.contentDescription)?.toString() ?: "")

    override fun steady(s: Screen): Boolean {
        alive()
        val r = Rect(); val nodes = (s as Live).nodes
        val list = s.all.indices.filter { s.all[it].id == "stepList" || s.all[it].id.startsWith("stepListRow") }
        return list.isNotEmpty() && list.all { i ->
            val p = s.all[i]; val n = nodes[i]
            n.refresh() && idOf(n) == p.id && run { n.getBoundsInScreen(r); r.left == p.l && r.top == p.t && r.right == p.r && r.bottom == p.b }
        }
    }
    override fun fresh(s: Screen, i: Int): String? { alive(); return (s as Live).nodes[i].let { if (it.refresh()) textOf(it) else null } }
    override fun roof(): Int = panel()?.bottom ?: 0

    override fun click(s: Screen, i: Int) = guard() && (s as Live).nodes[i].performAction(AccessibilityNodeInfo.ACTION_CLICK)
    override fun type(s: Screen, i: Int, text: String) = guard() && (s as Live).nodes[i].performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
        Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) })
    override fun scroll(s: Screen, i: Int, forward: Boolean): Boolean {
        if (!guard()) return false
        val list = (s as Live).nodes[i]
        // a rolagem pode estar na própria lista ou num pedaço logo dentro dela
        val node = if (list.isScrollable) list else s.inside(i).firstOrNull { s.nodes[it].isScrollable }?.let { s.nodes[it] } ?: list
        return node.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }
    override fun tap(x: Int, y: Int): Boolean =
        gesture(Rect(x, y, x + 1, y + 1)) { play(GestureDescription.StrokeDescription(Path().apply { moveTo(x.toFloat(), y.toFloat()) }, 0, 60L)) }

    /** Arrasta e segura no fim, para a lista não sair deslizando. */
    override fun drag(x: Int, y1: Int, y2: Int): Boolean = gesture(Rect(x, minOf(y1, y2), x + 1, maxOf(y1, y2))) {
        val fx = x.toFloat(); val e = y2.toFloat()
        val go = GestureDescription.StrokeDescription(Path().apply { moveTo(fx, y1.toFloat()); lineTo(fx, e) }, 0, 180L, true)
        // a 2ª parte só levanta o dedo que já está na tela: sai mesmo depois do Parar
        play(go) && play(go.continueStroke(Path().apply { moveTo(fx, e); lineTo(fx, e + 1f) }, 0, 60L, false), lift = true)
    }
    private fun play(stroke: GestureDescription.StrokeDescription, lift: Boolean = false): Boolean {
        val latch = CountDownLatch(1); var good = false
        if (!lift) alive()
        val sent = svc.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { good = true; latch.countDown() }
            override fun onCancelled(g: GestureDescription?) { latch.countDown() }
        }, main)
        return sent && latch.await(2, TimeUnit.SECONDS) && good
    }
    /** Onde está o painel com Parar; null = não está na tela. */
    private fun panel(): Rect? = view?.takeIf { it.isAttachedToWindow }?.let { v -> val at = IntArray(2); v.getLocationOnScreen(at); Rect(at[0], at[1], at[0] + v.width, at[1] + v.height) }
    /** O dedo nunca passa por cima do painel: ele precisa receber o Parar a qualquer momento, e não um toque nosso. */
    private fun gesture(path: Rect, act: () -> Boolean): Boolean {
        if (!guard()) return false
        val p = panel()
        if (p != null && (p.isEmpty || Rect.intersects(path, p))) return false
        return act()
    }
    override fun back() { if (guard()) svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
    override fun pause(ms: Long) { alive(); SystemClock.sleep(ms) }
    override fun now() = SystemClock.uptimeMillis()

    // ---------------------------------------------------------------- janelas

    @Volatile private var view: View? = null
    private var status: android.widget.TextView? = null

    private fun hide() { view?.let { v -> runCatching { wm.removeView(v) } }; view = null; status = null }
    private fun show(v: View, width: Int, awake: Boolean, place: WindowManager.LayoutParams.() -> Unit): WindowManager.LayoutParams? {
        hide()
        val p = WindowManager.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or if (awake) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0, PixelFormat.TRANSLUCENT).apply(place)
        return if (runCatching { wm.addView(v, p) }.isSuccess) { view = v; p } else null
    }
    private fun box(vertical: Boolean) = LinearLayout(svc).apply {
        C.dark = Theme.isDark(svc)
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = svc.rounded(C.cardHi, if (vertical) 20 else 99, C.line, 1)
    }
    private fun button(text: String, color: Int, act: () -> Unit) = svc.label(text, 16f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER; background = svc.touchable(svc.rounded(color, 16)); setPadding(svc.dp(18), svc.dp(13), svc.dp(18), svc.dp(13)); setOnClickListener { act() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        val b = box(false).apply { setPadding(svc.dp(14), svc.dp(4), svc.dp(4), svc.dp(4)) }
        val go = LinearLayout(svc).apply {
            gravity = Gravity.CENTER_VERTICAL; contentDescription = "Preencher pacotes no Circuit"; minimumHeight = svc.dp(48)
            addView(svc.icon(R.drawable.ic_box, C.primary, 20)); addView(svc.label("Preencher pacotes", 16f, C.ink, true).apply { setPadding(svc.dp(8), 0, svc.dp(6), 0) })
        }
        b.addView(go)
        b.addView(ImageView(svc).apply {
            setImageResource(R.drawable.ic_close); imageTintList = android.content.res.ColorStateList.valueOf(C.mute); setPadding(svc.dp(14), svc.dp(14), svc.dp(14), svc.dp(14))
            contentDescription = "Dispensar"
            setOnClickListener {
                CircuitPlan.dismiss(svc, true); hide()
                android.widget.Toast.makeText(svc, "Para voltar: PackRota → Paradas → Preencher pacotes no Circuit", android.widget.Toast.LENGTH_LONG).show()
            }
        }, LinearLayout.LayoutParams(svc.dp(48), svc.dp(48)))
        val sh = svc.resources.displayMetrics.heightPixels
        val p = show(b, ViewGroup.LayoutParams.WRAP_CONTENT, false) { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = svc.dp(96) } ?: return
        // toque começa; arrastar tira do caminho
        val slop = android.view.ViewConfiguration.get(svc).scaledTouchSlop; var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var drag = false
        go.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = p.x; oy = p.y; drag = false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - sx) > slop || abs(e.rawY - sy) > slop) drag = true
                    if (drag) { p.x = (ox + e.rawX - sx).toInt(); p.y = (oy + e.rawY - sy).toInt().coerceIn(0, maxOf(0, sh - b.height)); runCatching { wm.updateViewLayout(b, p) } }
                }
                MotionEvent.ACTION_UP -> if (!drag) start()
            }
            true
        }
    }

    /** Barra fixa, de lado a lado e sempre do mesmo tamanho. A barra inteira para, já ao encostar o dedo: o fim do toque pode ser cancelado por um gesto nosso. */
    @SuppressLint("ClickableViewAccessibility")
    private fun showRunning() {
        val b = box(false).apply { setPadding(svc.dp(18), svc.dp(6), svc.dp(6), svc.dp(6)); minimumHeight = svc.dp(68); contentDescription = "Parar de preencher" }
        val t = svc.label("Lendo a rota…", 14f, C.ink, true).apply { setPadding(0, 0, svc.dp(10), 0); isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
        b.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        b.addView(svc.label("Parar", 15f, Color.WHITE, true).apply { gravity = Gravity.CENTER; isSingleLine = true; background = svc.rounded(C.dangerFill, 99) }, LinearLayout.LayoutParams(svc.dp(120), svc.dp(56)))
        val halt = { if (stop == null) stop = "Você parou"; status?.text = "Parando…" }
        b.setOnClickListener { halt() }      // leitor de tela
        b.setOnTouchListener { v, e ->
            val what = when (e.actionMasked) { MotionEvent.ACTION_DOWN -> "down"; MotionEvent.ACTION_UP -> "up"; MotionEvent.ACTION_CANCEL -> "cancel"; else -> null }
            if (what == "down") halt()
            if (what != null) Log.d("PackRota", "circuit parar: $what ${e.rawX.toInt()} ${e.rawY.toInt()}")
            if (what == "up") v.performClick()
            true
        }
        // abaixo do "Concluído" da parada, que fica no alto da tela; sem a barra na tela, não começa
        if (show(b, svc.resources.displayMetrics.widthPixels - svc.dp(24), true) { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = svc.dp(76) } == null) stop = "Não consegui mostrar o botão Parar. Tente de novo"
        status = t
    }

    private fun showResult(res: CircuitPlan.Result) {
        val b = box(true).apply { setPadding(svc.dp(20), svc.dp(18), svc.dp(20), svc.dp(14)) }
        b.addView(svc.label(res.title, 18f, if (res.all) C.ok else C.ink, true).apply { setLineSpacing(0f, 1.15f) })
        if (res.body.isNotEmpty()) {
            val lines = res.body.count { it == '\n' } + 1
            b.addView(ScrollView(svc).apply { addView(svc.label(res.body, 16f, C.mute).apply { setLineSpacing(0f, 1.25f) }) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (lines > 9) svc.dp(260) else ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = svc.dp(10) })
        }
        val pilha = svc.resources.configuration.fontScale > 1.2f     // letra grande: um botão embaixo do outro
        val row = LinearLayout(svc).apply { gravity = Gravity.END; if (pilha) orientation = LinearLayout.VERTICAL }
        if (!res.all) row.addView(button("Tentar de novo", C.fill) { pending = null; hide(); start() })
        row.addView(button("Fechar", C.offFill) { pending = null; hide(); if (res.all) CircuitPlan.dismiss(svc, true) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (pilha) topMargin = svc.dp(8) else marginStart = svc.dp(8) })
        b.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = svc.dp(14) })
        show(b, svc.resources.displayMetrics.widthPixels - svc.dp(32), false) { gravity = Gravity.CENTER }
    }
}
