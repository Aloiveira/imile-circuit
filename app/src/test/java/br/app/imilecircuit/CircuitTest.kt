package br.app.imilecircuit

import br.app.imilecircuit.CircuitPlan.Want
import org.junit.Assert.*
import org.junit.Test

/** Preencher pacotes no Circuit: reconhecer a lista dele e a máquina de passos, contra um Circuit de mentira. */
class CircuitTest {
    private val nb = "\u00A0"
    private fun w(title: String, qty: Int, cep: String = "", hood: String = "") = Want(title, hood, cep, qty)

    /** Uma linha como a do Circuit, com posições parecidas com as vistas no celular. */
    private fun line(index: Int, street: String, place: String = "Jardim Exemplo, São Paulo, 01000-210, SP, Brasil", id: String = "3", label: String? = null, note: String? = "3;", pos: String = "03"): CircuitPlan.Row {
        val p = mutableListOf(Piece("stepListRow$index", "", 0, 1600, 1220, 1850, true))
        fun add(t: String, l: Int, top: Int, r: Int = l + 60) { p += Piece("", t, l, top, r, top + 45, parent = 0) }
        add(pos, 40, 1620); add("18:15", 40, 1670, 150); add(street, 200, 1620, 900); add(place, 200, 1670, 1100)
        add("ID", 200, 1740, 240); add(id, 250, 1740)
        if (label != null) add(label, 340, 1740)
        if (note != null) add(note, 440, 1740)
        return CircuitPlan.row(index, Screen(p), p.indices.toList())
    }

    @Test fun etiquetaNotaIdEPosicaoNaoSeConfundem() {
        assertEquals(3, line(3, "Rua Modelo, 30", label = "3").shown)
        assertEquals(1, line(3, "Rua Modelo, 30").shown)                          // sem etiqueta: a nota "3;", o ID e a posição não contam
        assertEquals("7", line(3, "Rua Modelo, 30", id = "7", label = "12", note = "12;").id)
        assertEquals(12, line(3, "Rua Modelo, 30", id = "7", label = "12", note = "12;").shown)
        assertNull(line(3, "Rua Modelo, 30", note = "3").shown)                    // nota sem ";" pode parecer etiqueta: confere abrindo
        assertNull(line(3, "Rua Modelo, 30", label = "2", note = "3").shown)
    }
    @Test fun enderecoReescritoContinuaIgual() {
        val r = line(1, "Rua${nb}Modelo,\u202F30", "Vila Modelo, São Paulo, SP, 01000-220")
        assertTrue(CircuitPlan.same(CircuitPlan.addr("Rua Modelo, 30"), r.addr)); assertEquals("01000220", r.cep); assertEquals("vila modelo", r.district)
        fun eq(a: String, b: String) = CircuitPlan.same(CircuitPlan.addr(a), CircuitPlan.addr(b))
        assertTrue(eq("Rua Doutor José Silva, 5", "R. Dr. Jose Silva, 5")); assertTrue(eq("Estrada Campo-Valo Verde, 1234", "Estr. Campo Valo Verde, 1234"))
        assertFalse(eq("Rua São João, 100", "Avenida São João, 100")); assertFalse(eq("Rua Modelo, 30", "Rua Modelo, 300")); assertFalse(eq("Rua Modelo, 30", "Rua Modelo, 30A"))
    }
    @Test fun linhasQueNaoSaoParadas() {
        for (t in listOf("Sem pausa", "Ponto de partida", "Fim da rota", "Ida e volta")) assertNull(t, line(0, t, place = "", note = null).addr)
        assertNull(line(0, "Ponto de partida", place = "Rua Modelo, 30").addr)
    }
    @Test fun duplicadasDesempatamOuFicamDeFora() {
        val a = line(1, "Rua Um, 10", "Bairro A, São Paulo, 01000-210, SP"); val b = line(2, "Rua Um, 10", "Bairro B, São Paulo, 05800-000, SP")
        val m = CircuitPlan.match(listOf(w("Rua Um, 10", 2, "05800-000"), w("Rua Um, 10", 5, "01000-210")), listOf(a, b))
        assertEquals(2, m.row[0]!!.index); assertEquals(1, m.row[1]!!.index); assertTrue(m.doubt.isEmpty())
        val x = CircuitPlan.match(listOf(w("Rua Um, 10", 2), w("Rua Um, 10", 5)), listOf(a, b)); assertTrue(x.row.isEmpty()); assertEquals(setOf(0, 1), x.doubt)
        val same = CircuitPlan.match(listOf(w("Rua Um, 10", 4), w("Rua Um, 10", 4)), listOf(a, b)); assertEquals(2, same.row.size)
        assertEquals(setOf(0), CircuitPlan.match(listOf(w("Rua Um, 10", 2)), listOf(a, b)).doubt)
    }
    @Test fun resumoSoDizProntoComTudoConferido() {
        assertEquals("Pronto! 40 de 40 paradas com a quantidade certa ✓", CircuitPlan.Result(40, 40, emptyList()).title)
        val r = CircuitPlan.Result(3, 2, listOf("Rua Um, 10 (2 pacotes)" to "não achei na lista do Circuit"))
        assertFalse(r.title.contains("Pronto")); assertTrue(r.body.contains("Rua Um, 10")); assertFalse(CircuitPlan.Result(0, 0, emptyList()).all)
    }
    @Test fun planoGuardaESemCofreNaoDeixaNadaAberto() {
        val l = CircuitPlan.fromJson(CircuitPlan.toJson(listOf(w("Rua Um, 10", 4, "01000-210", "Bairro A")))).single()
        assertEquals(listOf("Rua Um, 10", "01000-210", "Bairro A", 4), listOf(l.title, l.cep, l.district, l.qty))
        val ctx = FakeCtx(); assertFalse(CircuitPlan.save(ctx, emptyList())); assertNull(CircuitPlan.id(ctx)); assertNull(CircuitPlan.load(ctx))
    }

    // ---------------------------------------------------------------- Circuit de mentira

    private class Stop(val street: String, var qty: Int, val note: String, val real: Boolean = true, val place: String = "Jardim Exemplo, São Paulo, 01000-210, SP, Brasil", val h: Int = 250)
    /** Também gasta tempo como o de verdade: olhar 1 ms por pedaço, arrastar 240, comando 12, conferir a lista 15, trocar de tela 300. */
    private class Fake(val rows: List<Stop>) : Hands {
        var commands = true; var typing = true; var clicks = true; var saves = true; var plusBroken = false
        var strange = emptySet<Int>(); var wrongScreen = -1; var leaveAt = Long.MAX_VALUE; var stopAt = Long.MAX_VALUE
        var place = "list"; var at = -1; var draft = 0; var field = ""; var y = 0; var clock = 0L
        val touched = mutableListOf<String>(); var opened = 0
        private val top = 1541; private val end = 2290
        private val tops = rows.runningFold(0) { a, r -> a + r.h }
        private val max get() = maxOf(0, tops.last() - (end - top))
        // defeitos
        var slide = 0L; var lateLabel = 0L; var plusLoses = 0; var plusAdds = 1; var bar = 0; var fling = 0; var longDrags = true; var stopAtCall = Int.MAX_VALUE; var stopWhen: Fake.() -> Boolean = { false }
        // o que aconteceu
        var acts = 0; var actsAtStop = -1; var sheets = 0; var drags = 0; var calls = 0; var looks = 0
        private var from = "list"; private var since = -9999L; private var slideFrom = 0; private var slideAt = -9999L; private var old = 1; private var oldAt = -1

        /** Toda chamada confere, como no aparelho, se a pessoa parou ou saiu. */
        private fun alive() {
            if (clock > leaveAt) throw Halt("Parei: você saiu do Circuit")
            if (actsAtStop < 0 && (++calls >= stopAtCall || clock > stopAt || stopWhen())) actsAtStop = acts
            if (actsAtStop >= 0) throw Halt("Você parou")
        }
        private fun act(cost: Long) { alive(); acts++; clock += cost }
        private fun go(to: String) { from = place; place = to; since = clock }
        private fun roll(to: Int) { slideFrom = shownY(); slideAt = clock; y = to.coerceIn(0, max) }
        private fun shownY() = if (clock - slideAt >= slide) y else (slideFrom + (y - slideFrom) * (clock - slideAt) / slide).toInt()

        override fun look(): Screen { alive(); looks++; val s = render(); clock += s.all.size; return s }
        override fun steady(s: Screen): Boolean {
            alive(); clock += 15; val n = render().all.associateBy { it.id }
            return s.all.filter { it.id == "stepList" || it.id.startsWith("stepListRow") }.let { l -> l.isNotEmpty() && l.all { a -> n[a.id].let { b -> b != null && a.t == b.t && a.b == b.b } } }
        }
        override fun fresh(s: Screen, i: Int): String? { alive(); clock += 3; return render().all.getOrNull(i)?.takeIf { it.l == s.all[i].l && it.t == s.all[i].t }?.text }
        override fun roof() = bar
        private fun render(): Screen {
            val gone = clock - since; val place = if (gone < 150) from else if (gone < 300) "blank" else place
            val y = shownY(); val moving = clock - slideAt < slide
            val p = ArrayList<Piece>()
            fun add(id: String, t: String, l: Int, a: Int, r: Int, b: Int, click: Boolean = false, edit: Boolean = false, parent: Int = -1): Int { p += Piece(id, t, l, a, r, b, click, edit, parent); return p.size - 1 }
            when (place) {
                "list" -> {
                    val list = add("stepList", "", 0, 1356, 1220, 2452)
                    val head = add("stepListHeader", "", 0, 1356, 1220, top, parent = list); add("", "40 min • ${rows.size} paradas", 40, 1400, 800, 1450, parent = head)
                    rows.forEachIndexed { i, s ->
                        val t = top + tops[i] - y; val b = t + s.h
                        if (b <= top || t >= 2452) return@forEachIndexed
                        // o sistema corta o que está sob o cabeçalho e some com o que ficou todo coberto
                        val row = add("stepListRow$i", "", 0, maxOf(t, top), 1220, minOf(b, 2452), click = clicks, parent = list)
                        fun tx(v: String, l: Int, dy: Int, r: Int) { val a = maxOf(t + dy, top); val z = minOf(t + dy + 45, 2452); if (z > a) add("", v, l, a, r, z, parent = row) }
                        if (!s.real) { tx(s.street, 200, 30, 700); return@forEachIndexed }
                        tx("%02d".format(i), 40, 20, 90); tx("18:15", 40, 70, 150); tx(s.street, 200, 20, 900); tx(s.place, 200, 70, 1100)
                        tx("ID", 200, 150, 240); tx("$i", 250, 150, 300); 
                        // andando, a linha pode mostrar um número que não é dela; e a etiqueta nova pode demorar
                        val q = if (moving) s.note.trimEnd(';').toInt() else if (i == oldAt && clock - since < lateLabel) old else s.qty
                        if (q > 1) tx("$q", 340, 150, 380); tx(s.note, 440, 150, 500)
                    }
                    for ((k, n) in listOf("Refinar", "Confirmar").withIndex()) { val b = add("", "", 40 + 600 * k, end, 560 + 600 * k, 2430, click = true); add("", n, 200 + 600 * k, 2335, 400 + 600 * k, 2385, parent = b) }
                }
                "edit", "sheet" -> {
                    val s = rows[if (at == wrongScreen) (at + 1) % rows.size else at]
                    add("", "Editar parada", 300, 150, 800, 210); add("", "ID-${if (at == wrongScreen) at + 1 else at}", 40, 300, 200, 350); add("", s.street, 40, 400, 900, 450); add("", s.place, 40, 460, 1100, 500)
                    if (place == "edit") {
                        add("", s.note, 40, 700, 1100, 800, click = true, edit = true)
                        val c = add("packageCountInput", "", 778, 1398, 1168, 1515)
                        add("", "", 757, 1398, 895, 1515, click = true, parent = c); val v = add("", "", 895, 1398, 1033, 1515, click = true, parent = c); add("", "$draft", 940, 1430, 990, 1480, parent = v)
                        add("", "", 1033, 1398, 1189, 1515, click = true, parent = c)
                        for ((k, n) in listOf("Mudar endereço", "Duplicar parada", "Remover parada").withIndex()) add("", n, 40, 1700 + 120 * k, 900, 1780 + 120 * k, click = true)
                    } else {
                        add("", "Limpar", 40, 1100, 200, 1150, click = true); add("", "Pacotes", 500, 1100, 700, 1150); val b = add("", "", 950, 1080, 1200, 1170, click = true); add("", "Concluído", 980, 1100, 1180, 1150, parent = b)
                        add("", "Número de pacotes", 40, 1220, 500, 1260); add("", field, 40, 1280, 1180, 1400, click = true, edit = true)
                    }
                    val d = add("editStopDoneButton", "", 40, 2450, 1180, 2580, click = true); add("", "Concluído", 500, 2490, 720, 2540, parent = d)
                }
                "blank" -> add("", "", 0, 0, 1220, 2712)
                else -> add("", "Entregue", 40, 2000, 600, 2100, click = true)
            }
            return Screen(p)
        }
        private fun hit(s: Screen, i: Int): Boolean {
            val e = s.all[i]; val row = Regex("stepListRow(\\d+)").find((generateSequence(i) { s.all[it].parent.takeIf { p -> p >= 0 } }).map { s.all[it].id }.firstOrNull { it.startsWith("stepListRow") } ?: "")
            val words = s.inside(i).map { s.all[it].text }
            touched += words.joinToString(" ").trim()
            when {
                place == "list" && row != null -> { at = row.groupValues[1].toInt(); opened++; draft = rows[at].qty; go(if (at in strange) "strange" else "edit") }
                place == "edit" && (e.id == "editStopDoneButton") -> { old = rows[at].qty; oldAt = at; if (saves) rows[at].qty = draft; go("list") }
                place == "edit" && e.l == 895 -> { field = ""; sheets++; go("sheet") }
                place == "edit" && e.l == 757 -> draft = maxOf(1, draft - 1)
                place == "edit" && e.l == 1033 -> if (plusLoses > 0) plusLoses-- else if (!plusBroken) draft += plusAdds
                place == "sheet" && "Concluído" in words && e.t < 1200 -> { field.toIntOrNull()?.let { draft = it }; go("edit") }
                else -> fail("tocou onde não devia: $words em $place")
            }
            return true
        }
        override fun click(s: Screen, i: Int): Boolean { act(12); return hit(s, i) }
        override fun tap(x: Int, y: Int): Boolean { act(60); assertTrue("dedo no painel", y > bar); val s = render(); return hit(s, s.all.indices.last { s.all[it].let { p -> x in p.l until p.r && y in p.t until p.b } }) }
        override fun type(s: Screen, i: Int, text: String): Boolean { act(12); assertEquals("sheet", place); assertTrue(s.all[i].edit); if (typing) field = text; return typing }
        override fun scroll(s: Screen, i: Int, forward: Boolean): Boolean { act(12); assertEquals("list", place); if (!commands) return false; val was = y; roll(y + if (forward) 1096 else -1096); return y != was }
        override fun drag(x: Int, y1: Int, y2: Int): Boolean {
            act(240); drags++; assertEquals("list", place); assertTrue("dedo no painel", minOf(y1, y2) > bar); assertTrue("arrastou fora da lista", minOf(y1, y2) > top && maxOf(y1, y2) < end)
            assertFalse("recolheria o painel", y2 > y1 && (y == 0 || y2 - y1 > y + 60)); if (!longDrags && y1 - y2 > 300) return false; roll(y + y1 - y2 + if (y1 - y2 > 300) fling else 0); return true
        }
        override fun back() { act(12); assertNotEquals("list", place); go(if (place == "sheet") "edit" else "list") }
        override fun pause(ms: Long) { alive(); clock += ms }
        override fun now() = clock
    }
    private fun route(n: Int, qty: (Int) -> Int = { 1 + it % 4 }): Pair<Fake, List<Want>> {
        val plan = (1..n).map { w("Rua Teste ${'A' + it / 26}${'A' + it % 26}xyz, ${it * 10}", qty(it)) }
        return Fake(listOf(Stop("Ponto de partida", 1, "", false), Stop("Sem pausa", 1, "", false)) + plan.map { Stop(it.title, 1, "${it.qty};") } + Stop("Fim da rota", 1, "", false)) to plan
    }
    private fun Fake.right(plan: List<Want>) = rows.filter { it.real }.map { it.qty } == plan.map { it.qty }

    @Test fun preencheTudoEPodeRodarDeNovo() {
        val (c, plan) = route(40); val seen = mutableListOf<String>(); val r = CircuitRun(c, plan) { seen += it }.run()
        assertTrue(r.title + r.body, r.all); assertTrue(c.right(plan)); assertEquals(plan.count { it.qty > 1 }, c.opened); assertTrue(seen.last().endsWith("de 40"))
        println("circuit: ${c.opened} paradas abertas em ${c.clock} ms simulados")
        val n = c.opened; assertTrue(CircuitRun(c, plan).run().all); assertEquals("a 2ª vez não abre nada", n, c.opened)
        c.rows[7].qty = 9; assertTrue(CircuitRun(c, plan).run().all); assertTrue(c.right(plan)); assertEquals(n + 1, c.opened)      // valor absoluto, nunca soma
    }
    @Test fun semComandoDeRolarSemDigitarESemClique() {
        for (k in 0..2) { val (c, plan) = route(17); when (k) { 0 -> c.commands = false; 1 -> c.typing = false; else -> c.clicks = false }; val r = CircuitRun(c, plan).run(); assertTrue("$k ${r.title}\n${r.body}", r.all && c.right(plan)) }
    }
    @Test fun listaCurta() { for (n in 1..4) { val (c, plan) = route(n); assertTrue(CircuitRun(c, plan).run().all); assertTrue(c.right(plan)) } }
    @Test fun rotaDiferenteNaoTocaEmNada() {
        val (c, _) = route(12); val r = CircuitRun(c, (1..12).map { w("Avenida Outra $it, 5", 3) }).run()
        assertEquals(CircuitRun.WRONG_ROUTE, r.title); assertEquals(0, c.opened); assertTrue(c.touched.isEmpty())
    }
    @Test fun faltandoERepetidaFicamNoResumo() {
        val (c, plan) = route(8); val r = CircuitRun(c, plan + w("Rua Ausente, 7", 2)).run()
        assertEquals(8, r.ok); assertFalse(r.all); assertTrue(r.body.contains("Rua Ausente, 7"))
        val d = Fake(listOf(Stop("Rua Um, 10", 1, "2;"), Stop("Rua Um, 10", 1, "5;"), Stop("Rua Dois, 20", 1, "3;")))
        val q = CircuitRun(d, listOf(w("Rua Um, 10", 2), w("Rua Um, 10", 5), w("Rua Dois, 20", 3))).run()
        assertEquals(q.title + q.body, 1, q.ok); assertEquals(listOf(1, 1, 3), d.rows.map { it.qty })
    }
    @Test fun telaEstranhaUmaVezSegueDuasPara() {
        val (c, plan) = route(12) { 3 }; c.strange = setOf(8); val r = CircuitRun(c, plan).run(); assertEquals(11, r.ok); assertEquals(1, r.left.size); assertNull(r.stopped)
        val (e, p) = route(12) { 3 }; e.strange = setOf(8, 9); val x = CircuitRun(e, p).run(); assertNotNull(x.stopped); assertFalse(x.all); assertFalse("Entregue" in e.touched)
    }
    @Test fun paradaErradaNaoRecebeNada() {
        val (c, plan) = route(6) { 3 }; c.wrongScreen = 4; val r = CircuitRun(c, plan).run()
        assertEquals(5, r.ok); assertEquals(1, c.rows[4].qty); assertTrue(r.body.contains("não consegui conferir o endereço"))
    }
    @Test fun naoSalvouOuNaoSomouNaoContaComoCerto() {
        val (c, plan) = route(3) { 3 }; c.saves = false; val r = CircuitRun(c, plan).run(); assertEquals(0, r.ok); assertTrue(r.body.contains("a lista ainda mostra 1"))
        val (d, p) = route(3) { 3 }; d.typing = false; d.plusBroken = true; val q = CircuitRun(d, p).run(); assertEquals(0, q.ok); assertTrue(q.body, q.body.contains("ficou em 1"))
    }
    @Test fun sairDoAppOuPararInterrompeNaHora() {
        for (leave in listOf(true, false)) {
            val (c, plan) = route(30) { 2 }; if (leave) c.leaveAt = 20000 else c.stopAt = 20000
            val r = CircuitRun(c, plan).run(); assertNotNull(r.stopped); assertFalse(r.all); assertTrue(r.ok in 1..29); assertEquals(30, r.ok + r.left.size); assertTrue(c.clock <= 20300)
        }
    }

    // ---------------------------------------------------------------- rápido sem perder a certeza

    @Test fun diferencaPequenaUsaOsBotoesEGrandeAFolha() {
        for (q in 2..9) {
            val (c, plan) = route(5) { q }; val r = CircuitRun(c, plan).run()
            assertTrue("$q ${r.body}", r.all && c.right(plan)); assertEquals("$q", if (q <= 4) 0 else 5, c.sheets)
        }
        val (c, plan) = route(3) { 2 }; c.rows.filter { it.real }.forEach { it.qty = 5 }; assertTrue(CircuitRun(c, plan).run().all); assertTrue(c.right(plan)); assertEquals("para menos também", 0, c.sheets)
    }
    @Test fun botaoQueFalhaNuncaDaCertoErrado() {
        val (a, p) = route(4) { 3 }; a.plusBroken = true; assertTrue(CircuitRun(a, p).run().all); assertTrue(a.right(p)); assertEquals(4, a.sheets)
        for (typing in listOf(true, false)) for (k in 0..2) {
            val (c, plan) = route(4) { 2 + it % 3 }; c.typing = typing; when (k) { 0 -> c.plusLoses = 1; 1 -> c.plusLoses = 5; else -> c.plusAdds = 2 }
            val r = CircuitRun(c, plan).run(); val good = c.rows.filter { it.real }.map { it.qty }.zip(plan.map { it.qty }).count { (x, y) -> x == y }
            assertEquals("$typing $k ${r.body}", good, r.ok); assertEquals(4, r.ok + r.left.size); if (typing) assertTrue(r.all)
        }
    }
    @Test fun listaAindaAndandoNaoVale() {
        // enquanto anda, a etiqueta mostra justamente o número certo: quem acreditar não abre a parada
        for (ms in listOf(100L, 350L)) { val (c, plan) = route(20) { 3 }; c.slide = ms; val r = CircuitRun(c, plan).run(); assertTrue(r.body, r.all); assertTrue(c.right(plan)); assertEquals(20, c.opened) }
    }
    @Test fun etiquetaAtrasadaEsperaESeNaoMudarNaoConta() {
        val (c, plan) = route(5) { 3 }; c.lateLabel = 1200; assertTrue(CircuitRun(c, plan).run().all)
        val (d, p) = route(5) { 3 }; d.lateLabel = 60000; val r = CircuitRun(d, p).run(); assertFalse(r.all); assertTrue(r.body, r.body.contains("a lista ainda mostra 1"))
    }
    @Test fun nenhumaLinhaPulada() {
        // o comando anda 1096 e só dá para ler 749; com linhas de alturas diferentes e com o painel mais baixo
        val (c, plan) = route(77) { 1 }; val r = CircuitRun(c, plan).run(); assertTrue(r.body, r.all); assertEquals(0, c.opened)
        val (_, w) = route(77)
        for (commands in listOf(true, false)) for (bar in listOf(0, 1700)) {
            val d = Fake(listOf(Stop("Ponto de partida", 1, "", false, h = 120), Stop("Sem pausa", 1, "", false, h = 90)) + w.mapIndexed { i, x -> Stop(x.title, 1, "${x.qty};", h = if (i % 7 == 3) 420 else 250) })
            d.commands = commands; d.bar = bar; val q = CircuitRun(d, w).run(); assertTrue("$commands $bar ${q.title} ${q.body}", q.all); assertTrue(d.right(w))
        }
    }
    @Test fun linhaPuladaERecuperada() {
        // a lista desliza além do dedo, ou o arrasto comprido é recusado e só resta o comando, que anda demais
        for (k in 0..1) { val (c, plan) = route(30); if (k == 0) c.fling = 400 else c.longDrags = false; val r = CircuitRun(c, plan).run(); assertTrue("$k ${r.title} ${r.body}", r.all && c.right(plan)) }
    }
    @Test fun pararNaoDeixaSairMaisNenhumToque() {
        val phases = listOf<Fake.() -> Boolean>({ drags == 2 }, { sheets == 1 }, { place == "edit" && draft == 2 }, { place == "sheet" && field != "" })
        for ((k, f) in phases.withIndex()) {
            val (c, plan) = route(12) { if (it % 2 == 0) 3 else 7 }; c.stopWhen = f; val r = CircuitRun(c, plan).run()
            assertTrue("fase $k não aconteceu", c.actsAtStop >= 0); assertEquals("Você parou", r.stopped); assertEquals("fase $k", c.actsAtStop, c.acts); assertFalse(r.all)
        }
        // em qualquer instante, inclusive entre decidir e tocar
        val (all, w) = route(5) { if (it % 2 == 0) 3 else 7 }; assertTrue(CircuitRun(all, w).run().all)
        for (n in 1..all.calls) {
            val (c, plan) = route(5) { if (it % 2 == 0) 3 else 7 }; c.stopAtCall = n; val r = CircuitRun(c, plan).run()
            assertEquals("Você parou", r.stopped); assertEquals("chamada $n", c.actsAtStop, c.acts); assertFalse(r.all)
        }
    }
    @Test fun tempoSimulado() {
        for ((n, limit) in listOf(6 to 11_000, 77 to 130_000)) {
            val (c, plan) = route(n) { 2 + it % 5 }; assertTrue(CircuitRun(c, plan).run().all)
            println("circuit tempo: $n paradas, ${c.opened} abertas, ${c.clock} ms, ${c.looks} olhadas, ${c.drags} arrastos"); assertTrue("$n: ${c.clock} ms", c.clock <= limit)
        }
    }
}
