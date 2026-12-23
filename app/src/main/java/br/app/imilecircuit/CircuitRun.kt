package br.app.imilecircuit

import br.app.imilecircuit.CircuitPlan.Row
import br.app.imilecircuit.CircuitPlan.Want
import kotlin.math.abs

/** O que dá para fazer na tela do Circuit. Toda ação confere antes se o Circuit continua na frente e lança [Halt] se não. */
interface Hands {
    /** A tela de agora; null = a janela está trocando. */
    fun look(): Screen?
    fun click(s: Screen, i: Int): Boolean
    fun tap(x: Int, y: Int): Boolean
    fun type(s: Screen, i: Int, text: String): Boolean
    fun scroll(s: Screen, i: Int, forward: Boolean): Boolean
    fun drag(x: Int, y1: Int, y2: Int): Boolean
    fun back()
    fun pause(ms: Long)
    fun now(): Long
    /** A lista lida em [s] continua no mesmo lugar? Confere só a lista e as linhas dela, sem ler a tela inteira. */
    fun steady(s: Screen): Boolean
    /** O texto de agora de um pedaço já lido; null = ele sumiu. */
    fun fresh(s: Screen, i: Int): String?
    /** Até que altura da tela o painel com Parar ocupa: o dedo não passa por ali. */
    fun roof(): Int = 0
}
/** Parar agora, com o motivo para a pessoa. */
class Halt(message: String) : RuntimeException(message)

/**
 * Preenche o contador "Pacotes" de cada parada, uma por vez:
 *  1. lê a lista inteira sem tocar em nada e confere se é a rota exportada;
 *  2. abre só as paradas cuja quantidade ainda não está certa, confere o endereço, escreve o valor e lê de novo.
 * Só toca em: rua da linha, contador de pacotes, "Concluído" da folha e da parada, e voltar.
 */
class CircuitRun(private val hands: Hands, private val plan: List<Want>, private val progress: (String) -> Unit = {}) {
    companion object {
        const val WRONG_ROUTE = "Abra no Circuit a rota que você importou"
        const val NO_LIST = "Não vejo a lista de paradas. Abra a rota importada e puxe a lista para cima"
        private val NEVER = setOf("refinar", "confirmar", "otimizar", "otimizar rota", "iniciar rota", "remover", "remover parada", "duplicar", "duplicar parada", "mudar endereço", "marcar rota", "limpar")
    }
    private enum class On { LIST, EDIT, SHEET, OTHER }
    private enum class By { COMMAND, FINGER, FINE }

    private val ok = HashSet<Int>()
    private val why = HashMap<Int, String>()
    private var odd = 0                       // telas inesperadas seguidas
    private var command: Boolean? = null      // o comando de rolar funciona? null = ainda não sei
    private var here: Screen? = null          // a lista parada, lida depois do último toque
    private val tall = HashMap<Int, Int>()    // altura de cada linha já vista

    fun run(): CircuitPlan.Result {
        var stopped: String? = null
        try { work() } catch (h: Halt) { stopped = h.message }
        val left = plan.indices.filter { it !in ok }.map { i -> plan[i].let { "${it.title} (${Day.packs(it.qty)})" } to (why[i] ?: "não chegou a ser conferida") }
        return CircuitPlan.Result(plan.size, ok.size, if (stopped == WRONG_ROUTE || stopped == NO_LIST) emptyList() else left, stopped)
    }

    private fun work() {
        progress("Lendo a rota…")
        listScreen(until(2500) { on(it) == On.LIST } ?: throw Halt(NO_LIST))
        val rows = scan()
        // lista recolhida: só dá para ver a partida e um pedaço de linha
        if (rows.none { it.addr != null }) throw Halt(NO_LIST)
        if (!CircuitPlan.looksRight(plan, rows)) throw Halt(WRONG_ROUTE)
        val m = CircuitPlan.match(plan, rows)
        for (i in plan.indices) {
            val r = m.row[i]
            when {
                i in m.doubt -> why[i] = "endereço repetido, não dá para saber qual é"
                r == null -> why[i] = "não achei na lista do Circuit"
                r.shown == plan[i].qty -> ok += i
            }
        }
        // a leitura terminou no fim da lista: volta de baixo para cima
        for ((i, r) in m.row.entries.filter { it.key !in ok }.map { it.key to it.value }.sortedByDescending { it.second.index }) {
            progress("Preenchendo ${ok.size + why.size + 1} de ${plan.size}")
            val problem = fill(plan[i], r)
            if (problem == null) { ok += i; odd = 0 } else why[i] = problem
            if (odd >= 2) throw Halt("Parei: apareceu duas vezes uma tela que eu não esperava")
        }
    }

    // ---------------------------------------------------------------- olhar

    private fun on(s: Screen): On = when {
        s.has("Limpar") && s.has("Pacotes") && sheetDone(s) >= 0 -> On.SHEET
        s.has("Editar parada") -> if (s.byId("packageCountInput") >= 0) On.EDIT else On.OTHER
        s.byId("stepList") >= 0 && CircuitPlan.visible(s).isNotEmpty() -> On.LIST
        else -> On.OTHER
    }
    private fun screen(): Screen {
        val end = hands.now() + 2500
        while (true) { hands.look()?.let { return it }; if (hands.now() > end) throw Halt("Parei: outra janela ficou na frente do Circuit"); hands.pause(30) }
    }
    private fun until(ms: Long, test: (Screen) -> Boolean): Screen? {
        val end = hands.now() + ms
        while (true) { val s = screen(); if (test(s)) return s; if (hands.now() > end) return null; hands.pause(30) }
    }
    private fun shape(s: Screen) = s.all.joinToString("|") { "${it.id},${it.text},${it.l},${it.t},${it.b}" }
    /** Espera a animação acabar: duas olhadas iguais. Só antes de tocar com o dedo. */
    private fun still(ms: Long = 1500): Screen {
        val end = hands.now() + ms; var a = screen()
        while (true) { hands.pause(90); val b = screen(); if (shape(a) == shape(b) || hands.now() > end) return b; a = b }
    }

    // ---------------------------------------------------------------- tocar

    /** Todo toque passa por aqui: a lista lida antes dele não vale mais. */
    private inline fun <T> act(f: () -> T): T { here = null; return f() }

    /** Aciona o pedaço [i] por comando, na área clicável dele que caiba em [limit]. */
    private fun click(s: Screen, i: Int, limit: (Int) -> Boolean): Boolean {
        if (i < 0 || !allowed(s, i)) return false
        var k = i
        while (k >= 0 && limit(k)) { if (s.all[k].click) return allowed(s, k) && act { hands.click(s, k) }; k = s.all[k].parent }
        return false
    }
    /** Toca com o dedo no meio do pedaço [i]; [s] precisa ser uma tela parada. */
    private fun finger(s: Screen, i: Int): Boolean = i >= 0 && allowed(s, i) && act { hands.tap(s.all[i].cx, s.all[i].cy) }
    private fun allowed(s: Screen, i: Int) = s.inside(i).none { CircuitPlan.clean(s.all[it].text).lowercase() in NEVER }

    /** "Concluído" da folha Pacotes (não o da parada). */
    private fun sheetDone(s: Screen): Int {
        val stop = s.byId("editStopDoneButton")
        val found = s.all.indices.filter { CircuitPlan.clean(s.all[it].text).equals("Concluído", true) && (stop < 0 || !s.under(it, stop)) }
        return found.filter { i -> found.none { it != i && s.under(it, i) } }.singleOrNull() ?: -1
    }
    /** Campo do número na folha: um só, abaixo do título e sem letras (nunca a nota). */
    private fun sheetField(s: Screen): Int {
        val top = s.all.firstOrNull { it.text.equals("Limpar", true) }?.t ?: return -1
        val i = s.all.indices.filter { s.all[it].edit && s.all[it].t >= top }.singleOrNull() ?: return -1
        val t = CircuitPlan.clean(s.all[i].text)
        return if (t.all { it.isDigit() } || t.equals("Número de pacotes", true)) i else -1
    }

    // ---------------------------------------------------------------- lista

    /** A lista parada. Lê a tela uma vez e confere se nada andou; vale até o próximo toque. [first] = tela que acabou de ser lida. */
    private fun listScreen(first: Screen? = null): Screen {
        if (first == null) here?.let { return it }
        val end = hands.now() + 1500; var s = first ?: screen(); var before: Screen? = null
        while (true) {
            if (on(s) == On.LIST && (hands.steady(s) || before?.let { shape(it) == shape(s) } == true)) { here = s; return s }
            if (hands.now() > end) throw Halt(if (on(s) == On.LIST) "Parei: a lista não parou de andar" else "Parei: a lista de paradas saiu da tela")
            before = s; hands.pause(30); s = screen()
        }
    }

    /** Onde estão as linhas agora. */
    private fun place(s: Screen) = s.all.filter { it.id.startsWith("stepListRow") }.joinToString("|") { "${it.id},${it.t},${it.b}" }
    private fun height(s: Screen, index: Int) = s.byId("stepListRow$index").let { if (it < 0) 0 else s.all[it].b - s.all[it].t }

    /** Linhas inteiras; guarda a altura de cada uma. */
    private fun page(s: Screen, end: Boolean = false): List<Row> =
        CircuitPlan.rows(s, end).onEach { tall[it.index] = maxOf(tall[it.index] ?: 0, height(s, it.index)) }

    /** Depois de rolar: a lista nova, já parada; null = não andou. */
    private fun moved(before: String, ms: Long): Screen? {
        val end = hands.now() + ms
        while (true) {
            hands.pause(30); val s = screen()
            if (place(s) != before) return listScreen(s).takeIf { place(it) != before }
            if (hands.now() >= end) { listScreen(s); return null }
        }
    }

    /** Anda na lista e devolve a tela nova, já parada; null = não andou. [finger] = o dedo pode ajudar. */
    private fun move(forward: Boolean, by: By, finger: Boolean = true): Screen? {
        val s = listScreen(); val before = place(s)
        fun byCommand(from: Screen): Screen? {
            if (command == false) return null
            val sent = act { hands.scroll(from, from.byId("stepList"), forward) }
            return moved(before, if (sent) 400 else 0)?.also { command = true }
        }
        if (by == By.COMMAND) byCommand(s)?.let { return it }
        if (!finger) return null
        val now = listScreen(); val px = stroke(now, forward, by == By.FINE) ?: return null
        val a = CircuitPlan.area(now)!!; val low = a[1] - (a[1] - maxOf(a[0], hands.roof())) / 8; val x = (a[2] + a[3]) / 2
        val sent = act { if (forward) hands.drag(x, low, low - px) else hands.drag(x, low - px, low) }
        val after = moved(before, if (sent) 400 else 0)
        if (after != null) { if (by == By.COMMAND && command == null) command = false; return after }
        // o dedo não pôde: resta o comando (se ele pular uma linha, a leitura percebe)
        return if (!sent && by != By.COMMAND) byCommand(listScreen()) else null
    }

    /** Quanto arrastar: o máximo que não pula nenhuma linha e, para baixo, só o que falta para o topo (além disso recolheria o painel). */
    private fun stroke(s: Screen, forward: Boolean, fine: Boolean): Int? {
        val a = CircuitPlan.area(s) ?: return null
        val h = a[1] - maxOf(a[0], hands.roof()); if (h < 60) return null
        val rows = page(s); val seen = CircuitPlan.visible(s)
        var px = if (fine) (h * 0.35).toInt() else a[1] - a[0] - (seen.maxOfOrNull { height(s, it) } ?: 0) - 20
        if (!forward) {
            val first = rows.firstOrNull()?.index ?: seen.firstOrNull() ?: return null
            if (first == 0) return null
            val least = rows.filter { it.addr != null }.minOfOrNull { height(s, it.index) } ?: 0
            // partida e pausa são baixinhas: sem ter visto, não conta com elas
            val hidden = (0 until first).sumOf { tall[it] ?: if (it < 2) 0 else least } - (s.all[s.byId("stepListRow$first")].t - a[0])
            px = minOf(px, hidden)
        }
        return minOf(maxOf(px, 60), h * 13 / 16)
    }

    private fun scan(): List<Row> {
        var n = 0
        while (n++ < 300) {
            val top = page(listScreen()).firstOrNull()?.index ?: 9
            // perto do topo, só o comando: arrastar para baixo ali recolheria o painel da rota
            if (top == 0 || move(false, By.COMMAND, finger = top > 1) == null) break
        }
        val seen = HashMap<Int, Row>(); var pages = 0; var last = -1
        while (pages++ < 500) {
            var page = page(listScreen())
            // pulou alguma linha? volta um pouco, com o dedo, até ela aparecer
            var tries = 0
            while (last >= 0 && page.isNotEmpty() && page.first().index > last + 1 && tries++ < 4) { if (move(false, By.FINE) == null) break; page = page(listScreen()) }
            page.forEach { seen.putIfAbsent(it.index, it) }
            last = maxOf(last, page.lastOrNull()?.index ?: -1)
            if (pages == 3 && seen.values.count { it.addr != null } >= 4 && !CircuitPlan.looksRight(plan, seen.values.toList())) throw Halt(WRONG_ROUTE)
            // para descer, o dedo: o comando anda a altura toda da lista, mais do que dá para ler, e pularia linhas
            if (move(true, By.FINGER) == null) { page(listScreen(), end = true).forEach { seen.putIfAbsent(it.index, it) }; break }
        }
        return seen.values.sortedBy { it.index }
    }

    /** Traz a linha para um lugar em que ela aparece inteira: longe, por comando; perto, com o dedo. */
    private fun seek(index: Int): Pair<Screen, Row>? {
        var last = 0; var turns = 0
        repeat(80) {
            val s = listScreen(); val rows = page(s)
            rows.firstOrNull { it.index == index }?.let { return s to it }
            val seen = CircuitPlan.visible(s); val whole = rows.map { it.index }
            val dir = when { whole.isNotEmpty() -> if (index > whole.last()) 1 else -1; seen.isNotEmpty() && index < seen.first() -> -1; else -> 1 }
            if (last != 0 && dir != last) turns++      // passou direto: agora com o dedo, e depois devagar
            last = dir
            val list = s.all[s.byId("stepList")]; val near = whole.ifEmpty { seen }.minOf { abs(index - it) }
            val far = whole.isNotEmpty() && near * (whole.sumOf { height(s, it) } / whole.size) > list.b - list.t
            val by = when { turns > 1 -> By.FINE; far && turns == 0 -> By.COMMAND; else -> By.FINGER }
            if (move(dir > 0, by) == null) { val e = listScreen(); return page(e, end = true).firstOrNull { it.index == index }?.let { e to it } }
        }
        return null
    }

    // ---------------------------------------------------------------- uma parada

    /** A tela é a da parada certa, com o contador legível? É a única condição para escrever e para aceitar o valor lido. */
    private fun ready(s: Screen, w: Want, r: Row) = on(s) == On.EDIT && CircuitPlan.count(s) != null && CircuitPlan.editing(s, w, r)

    /** Devolve null quando o contador foi lido com o valor certo; senão, o motivo. */
    private fun fill(w: Want, planned: Row): String? {
        val (s, r) = seek(planned.index) ?: return "não achei de novo na lista"
        if (!CircuitPlan.same(r.addr, w.addr) || r.id != planned.id) return "a lista mudou no meio"
        if (r.shown == w.qty) return null
        val e = open(s, w, r)
        if (e == null) {
            odd++
            val problem = if (on(screen()) == On.EDIT) "não consegui conferir o endereço e o contador" else "a tela da parada não abriu"
            if (!home()) throw Halt("Parei: não consegui voltar para a lista")
            return problem
        }
        // só vale o número lido de volta, na parada certa, numa tela lida depois de escrever
        val good = { x: Screen -> ready(x, w, r) && CircuitPlan.count(x) == w.qty }
        val done = if (good(e)) e else write(e, w, r)?.takeIf(good) ?: until(1500, good)
        val got = if (done != null) w.qty else screen().let { if (on(it) == On.EDIT) CircuitPlan.count(it) else null }
        if (!home(done)) throw Halt("Parei: não consegui voltar para a lista")
        if (done == null) return if (got != null) "o contador ficou em $got" else "não consegui ler o contador"
        return label(w, r)
    }

    /** Na volta, a lista também mostra a quantidade: se mostrar outra coisa, não conta como certo. */
    private fun label(w: Want, r: Row): String? {
        val end = hands.now() + 1500
        while (true) {
            val x = listScreen()
            val row = (CircuitPlan.rows(x) + CircuitPlan.rows(x, end = true)).firstOrNull { it.index == r.index } ?: seek(r.index)?.second
            val mine = row != null && CircuitPlan.same(row.addr, w.addr)
            if (mine && row!!.shown.let { it == null || it == w.qty }) return null
            if (hands.now() > end) return if (mine) "escrevi, mas a lista ainda mostra ${row!!.shown}" else "escrevi, mas não achei de novo na lista"
            here = null; hands.pause(30)
        }
    }

    /** Abre a parada; devolve a tela dela já conferida (endereço, ID e contador). */
    private fun open(s: Screen, w: Want, r: Row): Screen? {
        val box = s.byId("stepListRow${r.index}")
        if (click(s, r.street) { s.under(it, box) }) {
            until(3500) { ready(it, w, r) }?.let { return it }
            if (on(screen()) != On.LIST) return null
        }
        // o comando não abriu: toca com o dedo, só se a lista continua igual
        val again = still()
        val same = if (on(again) == On.LIST) CircuitPlan.rows(again, end = true).firstOrNull { it.index == r.index && CircuitPlan.same(it.addr, r.addr) } else null
        if (same == null || !finger(again, same.street)) return null
        return until(3500) { ready(it, w, r) }
    }

    /** Escreve a quantidade; devolve a tela da parada lida depois disso, quando já houver uma. Quem confere é o [fill]. */
    private fun write(e: Screen, w: Want, r: Row): Screen? {
        var s = e
        if (abs(w.qty - CircuitPlan.count(e)!!) <= 3) {
            if (steps(e, w.qty)) return null
            // o botão falhou: lê tudo de novo e escreve o número inteiro
            s = until(1200) { ready(it, w, r) } ?: return null
            if (CircuitPlan.count(s) == w.qty) return s
        }
        sheet(s, w, r)?.let { return it }
        var n = 0
        while (n++ < 3 && on(screen()) == On.SHEET) { act { hands.back() }; until(900) { on(it) != On.SHEET } }
        // a folha não aceitou: um toque por vez, conferindo cada um
        val x = until(1200) { ready(it, w, r) } ?: return null
        if (abs(w.qty - CircuitPlan.count(x)!!) <= 40) steps(x, w.qty)
        return null
    }

    /** Um toque por vez em + ou −; o próximo só sai depois de o contador mudar exatamente 1. */
    private fun steps(s: Screen, qty: Int): Boolean {
        val v = CircuitPlan.counter(s); var now = CircuitPlan.count(s) ?: return false
        while (now != qty) {
            val b = side(s, qty > now); if (b < 0 || !allowed(s, b) || !act { hands.click(s, b) }) return false
            val end = hands.now() + 600; var read: Int?
            do { hands.pause(30); read = hands.fresh(s, v)?.let { CircuitPlan.clean(it).toIntOrNull() } } while ((read == null || read == now) && hands.now() < end)
            val want = if (qty > now) now + 1 else now - 1
            if (read != want) return false
            now = want
        }
        return true
    }

    /** Digita na folha "Pacotes"; devolve a tela da parada com o valor novo, ou null se a folha não aceitou. */
    private fun sheet(s: Screen, w: Want, r: Row): Screen? {
        val box = s.byId("packageCountInput"); val text = w.qty.toString()
        if (!click(s, CircuitPlan.counter(s)) { it != box && s.under(it, box) }) {
            val q = still(); if (!ready(q, w, r) || !finger(q, CircuitPlan.counter(q))) return null
        }
        var typed: Screen? = null; var tries = 0
        while (typed == null && tries++ < 2) {
            val f = until(if (tries == 1) 2500 else 500) { on(it) == On.SHEET && sheetField(it) >= 0 } ?: return null
            val sent = act { hands.type(f, sheetField(f), text) }
            typed = until(if (sent) 1000 else 100) { x -> on(x) == On.SHEET && sheetField(x).let { it >= 0 && CircuitPlan.clean(x.all[it].text) == text } }
        }
        var d = typed ?: return null
        for (byFinger in listOf(false, true)) {
            if (byFinger) { d = still(); if (on(d) != On.SHEET) break }
            val b = sheetDone(d)
            // só sobe para uma área que tenha apenas o "Concluído"
            val sent = if (byFinger) finger(d, b) else click(d, b) { k -> d.inside(k).none { it != b && d.all[it].text.isNotBlank() && d.all[it].text != d.all[b].text } }
            if (sent && until(2000) { on(it) == On.EDIT } != null) break
        }
        return until(1200) { ready(it, w, r) && CircuitPlan.count(it) == w.qty }
    }
    /** Botão + (à direita do valor) ou − (à esquerda), só dentro do contador de pacotes. */
    private fun side(s: Screen, plus: Boolean): Int {
        val box = s.byId("packageCountInput"); val v = CircuitPlan.counter(s); if (box < 0 || v < 0) return -1
        val x = s.all[v].cx
        return s.inside(box).filter { it != box && s.all[it].click && !s.under(v, it) && (if (plus) s.all[it].l >= x else s.all[it].r <= x) }.singleOrNull() ?: -1
    }

    /** Volta para a lista: "Concluído" da parada ou voltar. Nunca aperta voltar estando na lista. [from] = tela da parada que acabou de ser conferida. */
    private fun home(from: Screen? = null): Boolean {
        var s = from ?: still()
        repeat(4) {
            when (on(s)) {
                On.LIST -> { listScreen(s); return true }
                On.EDIT -> {
                    val d = s.byId("editStopDoneButton")
                    if (d < 0) act { hands.back() }
                    else if (!s.all[d].click || !act { hands.click(s, d) }) {
                        val q = still(); val k = q.byId("editStopDoneButton")
                        if (on(q) == On.EDIT && k >= 0) act { hands.tap(q.all[k].cx, q.all[k].cy) }
                    }
                }
                else -> act { hands.back() }
            }
            until(3000) { on(it) == On.LIST }?.let { listScreen(it); return true }
            s = still()
        }
        return false
    }
}
