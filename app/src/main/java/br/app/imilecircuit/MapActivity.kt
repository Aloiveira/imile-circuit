package br.app.imilecircuit

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** Rota no mapa: ordem automática, ou em grupos circulados com o dedo; escolher a primeira e a última. */
class MapActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var map: RouteMapView
    private lateinit var title: TextView
    private lateinit var sub: TextView
    private lateinit var body: FrameLayout
    private lateinit var frame: FrameLayout
    private lateinit var tools: LinearLayout
    private lateinit var panel: LinearLayout
    private var day: Day? = null
    private var route: List<Organizer.Stop> = emptyList()
    private var first: String? = null
    private var last: String? = null
    private var selected: Organizer.Stop? = null

    // modo de grupos
    private var groups: List<Groups.Group>? = null
    private var active = -1                                    // grupo escolhido na barra; -1 = o próximo desenho cria um grupo
    private val undo = ArrayDeque<Pair<List<Groups.Group>, Int>>(); private val redo = ArrayDeque<Pair<List<Groups.Group>, Int>>()      // grupos + qual estava escolhido
    private var drawMode = true
    private var kind = ""                                      // tipo do painel que está na tela
    private var chipsX = 0

    private val palette = intArrayOf(0x1557C0, 0xB84A00, 0x00806A, 0x8A1560, 0x3D1A78, 0x6B4423, 0xC2185B, 0x0A78A6).map { Color.rgb(it shr 16, (it shr 8) and 255, it and 255) }
    private fun tone(i: Int) = palette[i % palette.size]

    override fun onCreate(b: Bundle?) {
        Theme.apply(this)
        super.onCreate(b)
        Theme.bars(this, C.head, C.cardHi)
        Fit.turn(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg); fitsSystemWindows = true }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(C.head); setPadding(dp(8), dp(8), dp(14), dp(10)) }
        top.addView(icon(R.drawable.ic_close, Color.WHITE, 24).apply { contentDescription = "Voltar"; setPadding(dp(12), dp(12), dp(12), dp(12)); setOnClickListener { leave() } }, LinearLayout.LayoutParams(dp(48), dp(48)))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), 0, 0, 0) }
        title = label("Rota", 18f, Color.WHITE, true); sub = label("Calculando…", 14f, C.topSub).apply { setPadding(0, dp(3), 0, 0) }; t.addView(title); t.addView(sub)
        top.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(icon(if (C.dark) R.drawable.ic_sun else R.drawable.ic_moon, Color.WHITE, 24).apply {
            contentDescription = if (C.dark) "Usar modo claro" else "Usar modo escuro"; setPadding(dp(12), dp(12), dp(12), dp(12))
            background = touchable(rounded(Color.argb(40, 255, 255, 255), 99)); setOnClickListener { Theme.set(this@MapActivity, if (C.dark) Theme.LIGHT else Theme.DARK); recreate() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(top)

        body = FrameLayout(this)
        map = RouteMapView(this).apply { onTap = ::tapped; onLasso = ::circled; onCrowd = ::crowd }
        // moldura: cantos redondos e borda por cima do mapa
        frame = FrameLayout(this).apply { background = rounded(C.card, 20); clipToOutline = true; elevation = dp(4).toFloat(); foreground = rounded(Color.TRANSPARENT, 20, if (C.dark) Color.rgb(74, 97, 102) else Color.rgb(183, 198, 201), 2) }
        frame.addView(map, FrameLayout.LayoutParams(-1, -1))
        frame.addView(label("© OpenStreetMap", 12f, C.mute).apply { setPadding(dp(7), dp(3), dp(7), dp(3)); background = rounded(C.card, 8); alpha = 0.88f; setOnClickListener { credits() } },
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(10), dp(10), 0, 0) })
        body.addView(frame, FrameLayout.LayoutParams(-1, -1))
        tools = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; elevation = dp(6).toFloat() }
        fun tool(res: Int, what: String, act: () -> Unit) = tools.addView(FrameLayout(this).apply {
            background = touchable(rounded(C.cardHi, 16, C.line), ripple(C.primary)); elevation = dp(4).toFloat(); contentDescription = what
            addView(icon(res, C.ink, 24), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)); setOnClickListener { act() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { topMargin = dp(8) })
        tool(R.drawable.ic_fit, "Ver a rota toda") { map.fit() }; tool(R.drawable.ic_add, "Aproximar") { map.zoom(1.8f) }; tool(R.drawable.ic_remove, "Afastar") { map.zoom(1 / 1.8f) }
        body.addView(tools, FrameLayout.LayoutParams(-2, -2))
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; elevation = dp(12).toFloat(); setPadding(dp(16), dp(14), dp(16), dp(14)); isClickable = true
        }
        // o mapa não muda de tamanho quando o painel cresce: o painel só passa por cima
        panel.addOnLayoutChangeListener { _, _, pt, _, pb, _, _, _, _ ->
            if (wide) { map.bottomInset = 0f; return@addOnLayoutChangeListener }      // ao lado do mapa: não cobre nada
            val lp = frame.layoutParams as FrameLayout.LayoutParams; val h = pb - pt + (panel.layoutParams as FrameLayout.LayoutParams).bottomMargin
            if (kind == "principal" && lp.bottomMargin != h + dp(12)) { lp.bottomMargin = h + dp(12); frame.post { frame.requestLayout() } }
            map.bottomInset = maxOf(0, h + dp(8) - lp.bottomMargin).toFloat()
        }
        body.addView(panel); arrange()
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f)); setContentView(root)
        val sel = b?.getString("escolhida"); val g = b?.getBoolean("grupos") ?: false; val v = b?.getFloatArray("vista")
        drawMode = b?.getBoolean("desenhar", true) ?: true; active = b?.getInt("ativo", -1) ?: -1
        load(sel, g, v)
    }
    /** A bolha pode ter lido mais pacotes com o mapa aberto: a rota velha não pode ser gravada por cima. */
    override fun onResume() {
        super.onResume()
        val d = day ?: return; if (d.items == Store.all(this)) return
        // até a rota nova chegar não dá para mexer na velha: janelas fecham, o painel some e os toques não valem
        Ask.closeOpen(this); cancelJob(); day = null; before = null; undo.clear(); redo.clear(); panel.visibility = View.INVISIBLE; sub.text = "Atualizando…"
        val g = groups != null; groups = null; load(selected?.id, g, null); selected = null
    }
    private var wide = false
    /** Painel embaixo do mapa (celular e tablet em pé) ou ao lado (tablet deitado). */
    private fun arrange() {
        wide = Fit.wide(this) && resources.configuration.let { it.screenWidthDp > it.screenHeightDp }; val r = dp(24).toFloat(); val low = if (wide || Fit.tablet(this)) r else 0f
        val room = if (wide) dp(400) + dp(12) else 0
        frame.layoutParams = FrameLayout.LayoutParams(-1, -1).apply { setMargins(dp(12), dp(12), dp(12) + room, if (wide) dp(12) else dp(150)) }
        tools.layoutParams = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(14), dp(24) + room, 0) }
        panel.background = android.graphics.drawable.GradientDrawable().apply { setColor(C.cardHi); cornerRadii = floatArrayOf(r, r, r, r, low, low, low, low); if (C.dark) setStroke(dp(1), C.line) }
        panel.layoutParams = when {
            wide -> FrameLayout.LayoutParams(dp(400), -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(12), dp(12), dp(12)) }
            Fit.tablet(this) -> FrameLayout.LayoutParams(minOf(dp(600), dp(resources.configuration.screenWidthDp - 24)), -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(12) }
            else -> FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
        }
    }
    override fun onConfigurationChanged(c: android.content.res.Configuration) {
        super.onConfigurationChanged(c); Fit.turn(this); arrange()
        if (day != null) { draw(); map.post { map.fit(false) } }
    }
    override fun onSaveInstanceState(o: Bundle) {
        super.onSaveInstanceState(o)
        o.putString("escolhida", selected?.id); o.putBoolean("grupos", groups != null); o.putBoolean("desenhar", drawMode); o.putInt("ativo", active)
        if (day != null && map.width > 0) o.putFloatArray("vista", map.state())
    }
    private fun credits() = Ask(this, Ask.Kind.INFO, "De onde vem o mapa", "Ruas, rios e parques: © colaboradores do OpenStreetMap (openstreetmap.org/copyright), licença ODbL.\n\nPosição dos endereços: IBGE, CNEFE 2022.\n\nLetra do app: Figtree, © The Figtree Project Authors, licença SIL OFL 1.1.\n\nTudo fica guardado no app. Nada é enviado pela internet.").main("Entendi").show()

    // um cálculo só vale se nada mudou desde que ele começou
    private var job = 0; private var busy = false
    private fun cancelJob() { if (busy) { busy = false; job++; first = prevFirst; last = prevLast } }
    private fun leave() { cancelJob(); goBack() }
    private fun goBack() = when { groups != null -> closeGroups(); selected != null -> { selected = null; draw() }; else -> finish() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() = leave()
    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }
    private fun ui(f: () -> Unit) = runOnUiThread { if (!isFinishing && !isDestroyed) f() }
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun load(sel: String?, inGroups: Boolean, view: FloatArray?) = worker.execute {
        val d = Day.load(this); val plan = Route.load(this, Store.listId(this))
        val r = d.route      // abrir o mapa não muda a ordem: os números podem já estar escritos nos pacotes
        val old = Route.loadBefore(this, Store.listId(this))
        val draft = Groups.load(this, Store.listId(this), r)
        ui {
            day = d; route = r; first = plan?.first; last = plan?.last; prevFirst = first; prevLast = last
            val p = r.mapNotNull { it.pos }
            if (p.isNotEmpty()) map.origin((p.minOf { it.first } + p.maxOf { it.first }) / 2 to (p.minOf { it.second } + p.maxOf { it.second }) / 2)
            selected = r.firstOrNull { it.id == sel }
            if (inGroups) { groups = draft; active = active.coerceIn(-1, draft.size - 1) }
            if (view != null) map.restore(view)
            old?.let { p -> val by = r.associateBy { it.id }; val was = p.order.mapNotNull { by[it] }; val f = p.first; val l = p.last; if (was.size == r.size && was.toSet().size == r.size) before = Triple(was, f, l) }
            draw()
            // numa linha própria: a rota já pode ser usada enquanto a zona é calculada
            val mine = Region.ceps(this)
            if (p.isNotEmpty() && mine.isNotEmpty()) Thread { val z = runCatching { Zone.of(applicationContext, mine) }.getOrDefault(emptyList()); ui { hasZone = z.isNotEmpty(); map.zones(z); if (kind == "principal") draw() } }.start()
        }
    }
    private var hasZone = false
    private fun openCeps() { startActivity(android.content.Intent(this, MainActivity::class.java).putExtra("ceps", true).addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)) }

    // ------------------------------------------------------------ desenho da tela
    private fun draw() {
        val d = day ?: return; val g = groups
        if (g == null) map.show(route, route, route.withIndex().associate { (i, s) -> s to "${i + 1}" }, selected)
        else {
            val names = HashMap<Organizer.Stop, String>(); val colors = HashMap<Organizer.Stop, Int>()
            route.forEach { colors[it] = C.offFill }
            g.forEachIndexed { i, x -> x.stops.forEachIndexed { k, s -> colors[s] = tone(i); if (k < x.pins) names[s] = "${k + 1}" } }
            map.show(route, emptyList(), names, null, colors, g.mapIndexed { i, x -> Triple(tone(i), "Grupo ${i + 1}", x.stops) })
        }
        map.drawing = g != null && drawMode
        map.lassoColor = tone(if (active >= 0) active else g?.size ?: 0)
        title.text = if (g != null) "Montar em grupos" else "${Day.stops(route.size)} · ${Day.packs(d.packages)}"
        val off = route.count { it.pos == null }
        sub.text = when {
            route.isEmpty() -> "Leia a lista primeiro, na guia Painel"
            g != null -> "${g.sumOf { it.stops.size }} de ${route.size} paradas em grupos"
            else -> "Em linha reta: %.1f km".format(Route.length(route) / 1000).replace('.', ',') + if (off > 0) " · ${Day.stops(off)} sem posição" else ""
        }
        val now = when { route.isEmpty() -> "vazio"; g != null -> "grupos"; selected != null -> "parada"; else -> "principal" }
        // transição só quando muda o TIPO de painel; trocar de uma parada para outra não pisca
        TransitionManager.endTransitions(body)
        if (kind.isNotEmpty() && kind != now && body.isLaidOut) TransitionManager.beginDelayedTransition(body, TransitionSet().setOrdering(TransitionSet.ORDERING_TOGETHER).addTransition(ChangeBounds()).addTransition(Fade(Fade.IN)).setDuration(200)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).excludeTarget(frame, true).excludeChildren(frame, true).excludeTarget(tools, true).excludeChildren(tools, true))
        val same = kind == now; kind = now
        panel.removeAllViews(); panel.visibility = if (now == "vazio") View.GONE else View.VISIBLE
        when (now) { "grupos" -> groupPanel(g!!, same); "parada" -> { stopPanel(selected!!); map.post { selected?.let { map.reveal(it) } } }; "principal" -> mainPanel(off) }
    }

    private fun button(text: String, main: Boolean, on: Boolean = true, act: () -> Unit) = label(text, 16f, if (main) Color.WHITE else C.primary, true, fit = true).apply {
        gravity = Gravity.CENTER; setPadding(dp(4), dp(14), dp(4), dp(14)); minHeight = dp(52); alpha = if (on) 1f else 0.45f; isEnabled = on
        background = touchable(rounded(if (main) C.fill else C.soft, 16), ripple(if (main) Color.WHITE else C.primary)); setOnClickListener { act() }
    }
    private fun row(vararg b: View) = panel.addView(LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        b.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = dp(8) }) }
    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

    private fun link(res: Int, text: String, color: Int, act: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(48)
        background = touchable(rounded(Color.TRANSPARENT, 12), ripple(color)); setOnClickListener { act() }
        addView(icon(res, color, 20)); addView(label(text, 14f, color, true).apply { setPadding(dp(10), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun mainPanel(off: Int) {
        panel.addView(label("Toque numa parada para escolher a primeira, a última ou mudar de lugar.", 14f, C.mute).apply { setLineSpacing(0f, 1.15f) })
        if (off > 0) panel.addView(link(R.drawable.ic_warn, "Ver ${Day.stops(off)} sem posição no mapa", C.orangeInk) { listOff() })
        val mine = Region.ceps(this)
        if (mine.isEmpty() || hasZone) panel.addView(link(R.drawable.ic_pin, if (mine.isEmpty()) "Marque os CEPs que você faz para ver a sua zona" else "Ver a minha zona de CEP inteira", C.primary) { if (mine.isEmpty()) openCeps() else map.fitZone() })
        before?.let { b -> row(button("Desfazer a última ordem", false) { cancelJob(); route = b.first; first = b.second; last = b.third; prevFirst = first; prevLast = last; before = null; keep(); draw() }) }
        row(button("Ordem automática", true) { confirmNumbers { reorder { Route.optimize(route, route.filter { it.id == first }.take(1), route.firstOrNull { it.id == last }) } } },
            button("Montar em grupos", false) { openGroups() })
    }

    private fun stopPanel(s: Organizer.Stop) {
        val i = route.indexOf(s)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(label("${i + 1}", 18f, Color.WHITE, strong = true, fit = true).apply { gravity = Gravity.CENTER; background = rounded(C.orangeFill, 12) }, LinearLayout.LayoutParams(dp(40), dp(40)))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
        t.addView(label(s.title, 18f, C.ink, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        t.addView(label(listOf(Day.packs(s.packages), s.district, s.cepText).filter { it.isNotBlank() }.joinToString(" · "), 14f, C.mute).apply { setPadding(0, dp(3), 0, 0) })
        head.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(icon(R.drawable.ic_close, C.mute, 24).apply { contentDescription = "Fechar"; setPadding(dp(12), dp(12), dp(12), dp(12)); setOnClickListener { selected = null; draw() } }, LinearLayout.LayoutParams(dp(48), dp(48)))
        panel.addView(head)
        row(button(if (first == s.id) "✓ Primeira" else "Fazer primeiro", false) { ends(if (first == s.id) null else s.id, last.takeIf { it != s.id }) },
            button(if (last == s.id) "✓ Última" else "Fazer por último", false) { ends(first.takeIf { it != s.id }, if (last == s.id) null else s.id) })
        row(button("Mudar posição", false) { askPosition(s) }, button("Navegar", true) { navigate(s) })
    }

    // ------------------------------------------------------------ grupos
    private fun openGroups() {
        selected = null; undo.clear(); redo.clear(); active = -1; drawMode = true
        groups = Groups.load(this, Store.listId(this), route); draw()
    }
    private fun closeGroups() { groups = null; draw(); if (Groups.load(this, Store.listId(this), route).isNotEmpty()) Toast.makeText(this, "Os grupos ficaram guardados. A ordem não mudou.", Toast.LENGTH_LONG).show() }
    private fun set(n: List<Groups.Group>, act: Int = active) {
        cancelJob(); undo.addLast((groups ?: return) to active); if (undo.size > 50) undo.removeFirst(); redo.clear(); put(n, act)
    }
    private fun put(n: List<Groups.Group>, act: Int) {
        val l = n.filter { it.stops.isNotEmpty() }
        active = if (n.getOrNull(act)?.stops.isNullOrEmpty()) -1 else n.take(act).count { it.stops.isNotEmpty() }      // o grupo escolhido continua o mesmo se outro sumir
        groups = l; Groups.save(this, Store.listId(this), l); draw()
    }

    private fun groupPanel(g: List<Groups.Group>, same: Boolean) {
        panel.addView(label(when {
            !drawMode -> "Mova o mapa com um dedo. Para circular, toque em Circular."
            active >= 0 -> "Grupo ${active + 1}: circule para pôr mais paradas, ou toque nelas na ordem 1, 2, 3."
            g.isEmpty() -> "Circule com o dedo as paradas do 1º grupo. Dois dedos movem o mapa."
            else -> "Circule as paradas do ${g.size + 1}º grupo, ou calcule a rota."
        }, 14f, C.mute).apply { setLineSpacing(0f, 1.15f); minLines = 2 })
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        fun chip(n: String, text: String, color: Int, on: Boolean, act: () -> Unit) = chips.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(7), 0, dp(14), 0)
            background = touchable(if (on) rounded(C.soft, 99, C.primary, 2) else rounded(C.card, 99, C.outline), ripple(C.primary))
            if (n.isNotEmpty()) addView(label(n, 16f, Color.WHITE, true).apply { gravity = Gravity.CENTER; background = rounded(color, 99) }, LinearLayout.LayoutParams(dp(32), dp(32)))
            addView(label(text, 16f, C.ink, true).apply { setPadding(dp(8), 0, 0, 0) }); setOnClickListener { act() }
        }, LinearLayout.LayoutParams(-2, dp(48)).apply { marginEnd = dp(8) })
        g.forEachIndexed { i, x -> chip("${i + 1}", Day.stops(x.stops.size) + if (active == i) "  ⋮" else "", tone(i), active == i) { if (active == i) groupMenu(i) else { active = i; draw() } } }
        chip("+", "Novo grupo", tone(g.size), active < 0) { active = -1; drawMode = true; draw() }
        val left = route.size - g.sumOf { it.stops.size }
        if (left > 0 && g.isNotEmpty()) chip("", "Sem grupo: $left", 0, false) { listLeft() }
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; addView(chips) }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        val x = chipsX; scroll.post { if (same) scroll.scrollTo(x, 0); val c = chips.getChildAt(if (active >= 0) active else g.size); if (c != null && (c.right > scroll.scrollX + scroll.width || c.left < scroll.scrollX)) scroll.smoothScrollTo(maxOf(0, c.right - scroll.width + dp(40)), 0) }
        scroll.setOnScrollChangeListener { _, sx, _, _, _ -> chipsX = sx }
        row(button(if (drawMode) "Mover mapa" else "Circular", false) { drawMode = !drawMode; draw() },
            button("Desfazer", false, undo.isNotEmpty()) { cancelJob(); groups?.let { redo.addLast(it to active) }; undo.removeLast().let { put(it.first, it.second) } },
            button("Refazer", false, redo.isNotEmpty()) { cancelJob(); groups?.let { undo.addLast(it to active) }; redo.removeLast().let { put(it.first, it.second) } })
        row(button("Calcular rota", true, g.isNotEmpty()) { finishGroups() })
    }

    private fun circled(s: List<Organizer.Stop>) {
        if (day == null) return
        val g = groups ?: return
        if (s.isEmpty()) { Toast.makeText(this, "Nenhuma parada dentro do círculo", Toast.LENGTH_SHORT).show(); return }
        map.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
        val target = active
        val free = s.filter { x -> g.none { x in it.stops } }; val others = s.filter { x -> g.withIndex().any { (i, q) -> i != target && x in q.stops } }
        fun join(l: List<Organizer.Stop>) {
            if (l.isEmpty()) return
            if (target >= 0) set(g.mapIndexed { i, q -> if (i == target) q.plus(l) else q.without(l) }, target)
            else set(g.map { it.without(l) } + Groups.Group(l), -1)
        }
        if (others.isEmpty()) { join(free); return }
        val name = if (target >= 0) "grupo ${target + 1}" else "grupo novo"
        Ask(this, Ask.Kind.WARN, if (others.size == 1) "1 parada já está em outro grupo" else "${others.size} paradas já estão em outro grupo")
            .main("Mover para o $name") { join(free + others) }
            .other(if (free.isEmpty()) "Cancelar" else "Só as outras ${free.size}") { join(free) }.show()
    }

    /** Tocar nas paradas uma a uma: 1ª, 2ª, 3ª… do grupo. Tocar numa já numerada tira ela do grupo. */
    private fun pinned(s: Organizer.Stop) {
        val g = groups ?: return; val at = g.indexOfFirst { s in it.stops }
        if (active < 0) {
            if (at >= 0) { active = at; draw() } else set(g + Groups.Group(listOf(s), 1), g.size)
            return
        }
        val a = active
        if (at == a && g[a].isPinned(s)) { set(g.mapIndexed { i, q -> if (i == a) q.without(listOf(s)) else q }, a); return }
        if (at >= 0 && at != a) Toast.makeText(this, "Mudou do grupo ${at + 1} para o grupo ${a + 1}", Toast.LENGTH_SHORT).show()
        set(g.mapIndexed { i, q -> if (i == a) q.pin(s) else q.without(listOf(s)) }, a)
    }

    private fun groupMenu(i: Int) {
        val g = groups ?: return
        val o = ArrayList<Ask.Option>()
        fun swap(j: Int) { val l = g.toMutableList(); val x = l[i]; l[i] = l[j]; l[j] = x; set(l, j) }
        if (i > 0) o += Ask.Option("Fazer antes (vira o grupo $i)") { swap(i - 1) }
        if (i < g.size - 1) o += Ask.Option("Fazer depois (vira o grupo ${i + 2})") { swap(i + 1) }
        if (g[i].pins > 0) o += Ask.Option("Apagar os números 1, 2, 3 deste grupo") { set(g.mapIndexed { k, q -> if (k == i) Groups.Group(q.stops) else q }, i) }
        o += Ask.Option("Apagar este grupo", danger = true) { set(g.filterIndexed { k, _ -> k != i }, -1) }
        o += Ask.Option("Apagar todos os grupos", danger = true) { set(emptyList(), -1) }
        Ask(this, Ask.Kind.INFO, "Grupo ${i + 1} · ${Day.stops(g[i].stops.size)}", iconRes = R.drawable.ic_list).options(o).other("Fechar").show()
    }

    /** Paradas sem grupo, inclusive as que não aparecem no mapa: tocar põe no grupo escolhido. */
    private fun listLeft() {
        val g = groups ?: return; val l = route.filter { s -> g.none { s in it.stops } }
        val to = if (active >= 0) active else -1
        Ask(this, Ask.Kind.INFO, if (to >= 0) "Tocar põe no grupo ${to + 1}" else "Sem grupo (escolha um grupo na barra para pôr)", iconRes = R.drawable.ic_pin)
            .options(l.map { s -> Ask.Option(s.title + if (s.pos == null) " · sem posição no mapa" else "") { if (to >= 0) set(g.mapIndexed { i, q -> if (i == to) q.plus(listOf(s)) else q }, to) } })
            .other("Fechar").show()
    }

    private fun finishGroups() {
        val g = groups ?: return; val left = route.size - g.sumOf { it.stops.size }
        fun calc(fit: Boolean) = confirmNumbers {
            val used = g.flatMap { it.stops }.map { it.id }.toSet()
            if (first in used) first = null
            if (last in used) last = null
            val all = route; val a = all.firstOrNull { it.id == first }; val z = all.firstOrNull { it.id == last }
            reorder { Groups.order(all, g, a, z, fit) }
        }
        if (left == 0) { calc(true); return }
        Ask(this, Ask.Kind.WARN, if (left == 1) "1 parada ficou sem grupo" else "$left paradas ficaram sem grupo",
            "Encaixar: elas entram entre os grupos, onde o desvio é menor.\nNo fim: você faz todas depois dos grupos.")
            .main("Encaixar") { calc(true) }.other("No fim") { calc(false) }.other("Voltar").show()
    }

    // ------------------------------------------------------------ ações
    private fun tapped(s: Organizer.Stop) {
        if (day == null) return
        if (groups != null) { pinned(s); return }
        selected = if (selected === s) null else s; draw()
    }
    private fun crowd(l: List<Organizer.Stop>) {
        if (day == null) return
        Ask(this, Ask.Kind.INFO, "${l.size} paradas neste ponto", iconRes = R.drawable.ic_pin).options(l.map { s -> Ask.Option("${route.indexOf(s) + 1} · ${s.title}") { tapped(s) } }).other("Fechar").show()
    }

    private var prevFirst: String? = null; private var prevLast: String? = null
    private fun ends(f: String?, l: String?) = confirmNumbers {
        first = f; last = l; selected = null
        reorder { Route.optimize(route, route.filter { it.id == f }.take(1), route.firstOrNull { it.id == l }) }
    }

    private fun confirmNumbers(then: () -> Unit) {
        if (ScanStore.totalScanned(this) == 0 || renumberOk) { then(); return }
        Ask(this, Ask.Kind.WARN, "Mudar os números das paradas?", "Você já bipou pacotes desta lista. Se escreveu o número da parada neles, a ordem nova muda esses números.")
            .main("Mudar") { renumberOk = true; then() }.other("Cancelar").show()
    }
    private var renumberOk = false
    private var before: Triple<List<Organizer.Stop>, String?, String?>? = null      // para desfazer
    private fun reorder(make: () -> List<Organizer.Stop>) {
        val all = route; val oldFirst = prevFirst; val oldLast = prevLast; sub.text = "Calculando…"; val my = ++job; busy = true
        worker.execute {
            val r = runCatching(make).getOrNull()
            ui {
                if (my != job) return@ui
                busy = false
                if (r == null || r.size != all.size || r.toSet() != all.toSet()) { first = oldFirst; last = oldLast; draw(); toast("Não consegui calcular. A ordem continua a mesma."); return@ui }
                before = Triple(all, oldFirst, oldLast); route = r; groups = null; prevFirst = first; prevLast = last; keep(); draw()
                map.fit(); map.reveal(); map.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
            }
        }
    }

    private fun askPosition(s: Organizer.Stop) {
        val e = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; hint = "Posição"; setText("${route.indexOf(s) + 1}"); selectAll() }
        val ask = Ask(this, Ask.Kind.INFO, "Posição na rota", "De 1 a ${route.size}. As outras paradas se ajustam.", R.drawable.ic_list).field(e)
        ask.main("Mudar", { e.text.toString().toIntOrNull() != null || ask.fail("Digite um número de 1 a ${route.size}") }) {
                val n = e.text.toString().toIntOrNull()?.coerceIn(1, route.size) ?: return@main
                confirmNumbers {
                    cancelJob(); before = Triple(route, first, last)
                    val l = route.toMutableList(); l.remove(s); l.add(n - 1, s); route = l
                    if (l.first().id != first) first = null; if (l.last().id != last) last = null
                    prevFirst = first; prevLast = last; keep(); draw()
                }
            }.other("Cancelar").show()
    }

    private fun listOff() {
        val off = route.filter { it.pos == null }
        Ask(this, Ask.Kind.WARN, "Sem posição no mapa", off.joinToString("\n") { "${route.indexOf(it) + 1} · ${it.title}" } + "\n\nElas continuam na rota e no Excel. Corrija o endereço na guia Paradas, se precisar.").main("Entendi").show()
    }

    private fun navigate(s: Organizer.Stop) {
        val q = Uri.encode(listOf(s.title, s.district, s.city, s.cepText).filter { it.isNotBlank() }.joinToString(", "))
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$q"))) }.onFailure { toast("Nenhum app de mapa instalado") }
    }

    private fun keep() {
        Route.save(this, Store.listId(this), Route.Plan(route.map { it.id }, first, last))
        Route.saveBefore(this, Store.listId(this), before?.let { b -> Route.Plan(b.first.map { it.id }, b.second, b.third) })
    }
}
