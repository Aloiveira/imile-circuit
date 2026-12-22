package br.app.imilecircuit

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** Rota no mapa: ordem automática, ou à mão tocando nas paradas; escolher a primeira e a última. */
class MapActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var map: RouteMapView
    private lateinit var title: TextView
    private lateinit var sub: TextView
    private lateinit var panel: LinearLayout
    private var day: Day? = null
    private var route: List<Organizer.Stop> = emptyList()
    private var first: String? = null
    private var last: String? = null
    private var selected: Organizer.Stop? = null
    private var hand: MutableList<Organizer.Stop>? = null      // montando à mão: paradas já tocadas, na ordem

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = C.deep
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg); fitsSystemWindows = true }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(C.deep); setPadding(dp(8), dp(8), dp(14), dp(10)) }
        top.addView(icon(R.drawable.ic_close, Color.WHITE, 24).apply { contentDescription = "Voltar"; setPadding(dp(12), dp(12), dp(12), dp(12)); setOnClickListener { leave() } }, LinearLayout.LayoutParams(dp(48), dp(48)))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), 0, 0, 0) }
        title = label("Rota", 18f, Color.WHITE, true); sub = label("Calculando…", 12.5f, Color.parseColor("#C9D2FF")); t.addView(title); t.addView(sub)
        top.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(label("Ver tudo", 13f, Color.WHITE, true).apply { setPadding(dp(12), dp(9), dp(12), dp(9)); background = rounded(Color.argb(50, 255, 255, 255), 99); setOnClickListener { map.fit() } })
        root.addView(top)
        map = RouteMapView(this).apply { onTap = ::tapped }
        root.addView(map, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE); elevation = dp(10).toFloat(); setPadding(dp(16), dp(12), dp(16), dp(14)) }
        root.addView(panel); setContentView(root)
        load()
    }
    /** Sair ou cancelar com a ordem à mão pela metade: pergunta antes de perder o trabalho. */
    private fun dropHand(then: () -> Unit) {
        val n = hand?.size ?: 0
        if (n == 0) { then(); return }
        AlertDialog.Builder(this).setTitle("Descartar a ordem à mão?").setMessage("Você já escolheu ${Day.stops(n)}.")
            .setPositiveButton("Descartar") { _, _ -> then() }.setNegativeButton("Continuar montando", null).show()
    }
    private fun leave() = when { hand != null -> dropHand { hand = null; draw() }; selected != null -> { selected = null; draw() }; else -> finish() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() = leave()

    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }
    private fun ui(f: () -> Unit) = runOnUiThread { if (!isFinishing && !isDestroyed) f() }

    private fun load() = worker.execute {
        val d = Day.load(this); val plan = Route.load(this, Store.listId(this))
        val r = d.route      // abrir o mapa não muda a ordem: os números podem já estar escritos nos pacotes
        ui {
            day = d; route = r; first = plan?.first; last = plan?.last; prevFirst = first; prevLast = last
            val p = r.mapNotNull { it.pos }
            if (p.isNotEmpty()) map.origin(p.map { it.first }.average() to p.map { it.second }.average())
            draw()
            worker.execute { runCatching { map.buildStreets(this, r) }.getOrNull()?.let { path -> ui { map.background(path) } } }
        }
    }

    private fun draw() {
        val d = day ?: return; val h = hand
        val shown = h ?: route
        map.show(route, shown, shown.withIndex().associate { (i, s) -> s to "${i + 1}" }, selected)
        title.text = "${Day.stops(route.size)} · ${Day.packs(d.packages)}"
        val off = route.count { it.pos == null }
        sub.text = when {
            route.isEmpty() -> "Leia a lista primeiro, na guia Painel"
            h != null -> "Toque nas paradas na ordem que quer fazer"
            else -> "Em linha reta: %.1f km".format(Route.length(route) / 1000).replace('.', ',') + if (off > 0) " · ${Day.stops(off)} sem posição" else ""
        }
        panel.removeAllViews()
        if (route.isEmpty()) return
        if (h != null) handPanel(h) else if (selected != null) stopPanel(selected!!) else mainPanel(off)
    }

    private fun button(text: String, main: Boolean, act: () -> Unit) = label(text, 14f, if (main) Color.WHITE else C.primary, true).apply {
        gravity = Gravity.CENTER; setPadding(dp(8), dp(13), dp(8), dp(13)); maxLines = 1
        background = touchable(rounded(if (main) C.primary else C.soft, 14), Color.argb(40, 16, 21, 48)); setOnClickListener { act() }
    }
    private fun row(vararg b: View) = panel.addView(LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        b.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(8) }) }
    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

    private fun mainPanel(off: Int) {
        panel.addView(label("Toque numa parada para escolher a primeira, a última ou mudar de lugar.", 12.5f, C.mute))
        if (off > 0) panel.addView(label("Ver ${Day.stops(off)} sem posição no mapa", 12.5f, C.orangeInk, true).apply { gravity = Gravity.CENTER_VERTICAL; minHeight = dp(44); setOnClickListener { listOff() } })
        before?.let { b -> row(button("Desfazer a última ordem", false) { route = b.first; first = b.second; last = b.third; before = null; keep(); draw() }) }
        row(button("Ordem automática", true) { auto(emptyList()) }, button("Montar à mão", false) { hand = mutableListOf(); selected = null; draw() })
    }

    private fun stopPanel(s: Organizer.Stop) {
        val i = route.indexOf(s)
        panel.addView(label("${i + 1} · ${s.title}", 16f, C.ink, true))
        panel.addView(label(listOf(Day.packs(s.packages), s.district, s.cepText).filter { it.isNotBlank() }.joinToString(" · "), 13f, C.mute).apply { setPadding(0, dp(2), 0, 0) })
        row(button(if (first == s.id) "✓ Primeira" else "Fazer primeiro", false) { ends(if (first == s.id) null else s.id, last.takeIf { it != s.id }) },
            button(if (last == s.id) "✓ Última" else "Fazer por último", false) { ends(first.takeIf { it != s.id }, if (last == s.id) null else s.id) })
        row(button("Mudar posição", false) { askPosition(s) }, button("Navegar", true) { navigate(s) })
        row(button("Fechar", false) { selected = null; draw() })
    }

    private fun handPanel(h: MutableList<Organizer.Stop>) {
        panel.addView(label("${h.size} de ${route.size} escolhidas" + (h.lastOrNull()?.let { " · última: ${it.title}" } ?: ""), 14f, C.ink, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        row(button("Desfazer", false) { if (h.isNotEmpty()) h.removeAt(h.size - 1); draw() }, button("Cancelar", false) { dropHand { hand = null; draw() } })
        row(button(if (h.size >= route.size) "Salvar ordem" else "Completar o resto e salvar", true) {
            if (h.isEmpty()) Toast.makeText(this, "Toque na primeira parada do mapa", Toast.LENGTH_SHORT).show() else auto(h.toList())
        })
    }

    private fun tapped(s: Organizer.Stop) {
        val h = hand
        if (h != null) { if (!h.remove(s)) h += s } else selected = if (selected === s) null else s
        draw()
    }

    private var prevFirst: String? = null; private var prevLast: String? = null
    private fun ends(f: String?, l: String?) { prevFirst = first; prevLast = last; first = f; last = l; selected = null; auto(emptyList()) }

    /** Refaz a ordem respeitando o que foi escolhido: [chosen] no começo, ou a primeira e a última marcadas. */
    private fun auto(chosen: List<Organizer.Stop>) {
        if (ScanStore.totalScanned(this) == 0 || renumberOk) { reorder(chosen); return }
        AlertDialog.Builder(this).setTitle("Mudar os números das paradas?").setMessage("Você já bipou pacotes desta lista. Se escreveu o número da parada neles, a ordem nova muda esses números.")
            .setPositiveButton("Mudar") { _, _ -> renumberOk = true; reorder(chosen) }.setNegativeButton("Cancelar") { _, _ -> draw() }.show()
    }
    private var renumberOk = false
    private var before: Triple<List<Organizer.Stop>, String?, String?>? = null      // para desfazer
    private fun reorder(chosen: List<Organizer.Stop>) {
        val all = route; val oldFirst = prevFirst; val oldLast = prevLast; sub.text = "Calculando…"
        worker.execute {
            val head = chosen.ifEmpty { all.filter { it.id == first }.take(1) }
            val r = Route.optimize(all, head, all.firstOrNull { it.id == last && it !in chosen })
            ui { before = Triple(all, oldFirst, oldLast); route = r; if (chosen.isNotEmpty()) { first = chosen.first().id; if (chosen.any { it.id == last }) last = null }; hand = null; prevFirst = first; prevLast = last; keep(); draw()
                map.reveal(); map.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM) }
        }
    }

    private fun askPosition(s: Organizer.Stop) {
        val e = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText("${route.indexOf(s) + 1}"); selectAll() }
        AlertDialog.Builder(this).setTitle("Posição na rota").setMessage("De 1 a ${route.size}. As outras paradas se ajustam.").setView(LinearLayout(this).apply { setPadding(dp(22), 0, dp(22), 0); addView(e, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) })
            .setPositiveButton("Mudar") { _, _ ->
                val n = e.text.toString().toIntOrNull()?.coerceIn(1, route.size) ?: return@setPositiveButton
                val l = route.toMutableList(); l.remove(s); l.add(n - 1, s); route = l
                if (l.first().id != first) first = null; if (l.last().id != last) last = null
                keep(); draw()
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun listOff() {
        val off = route.filter { it.pos == null }
        AlertDialog.Builder(this).setTitle("Sem posição no mapa").setMessage(off.joinToString("\n") { "${route.indexOf(it) + 1} · ${it.title}" } + "\n\nElas continuam na rota e no Excel. Corrija o endereço na guia Paradas, se precisar.").setPositiveButton("Entendi", null).show()
    }

    private fun navigate(s: Organizer.Stop) {
        val q = Uri.encode(listOf(s.title, s.district, s.city, s.cepText).filter { it.isNotBlank() }.joinToString(", "))
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$q"))) }.onFailure { Toast.makeText(this, "Nenhum app de mapa instalado", Toast.LENGTH_LONG).show() }
    }

    private fun keep() = Route.save(this, Store.listId(this), Route.Plan(route.map { it.id }, first, last))
}
