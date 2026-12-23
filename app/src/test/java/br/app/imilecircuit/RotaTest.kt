package br.app.imilecircuit

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Lista oficial de ruas, CEP, quantidade ajustada, separação por CEP e ordem da rota. */
class RotaTest {
    private val ctx = FakeCtx()
    private val tail = ",Jardim Mitsutani,São Paulo,São Paulo"
    private fun d(name: String, addr: String, count: Int = 1) = Address.split(addr, name, count) ?: error("não leu: $addr")
    private fun stops(vararg l: Delivery) = Organizer.stops(ctx, l.toList())

    @Before fun clean() {
        Streets.source = { _, n -> File("src/main/assets/ruas/$n.bin").takeIf { it.exists() }?.inputStream() }; Streets.reset()
        Memory.reload(); Organizer.invalidate(); Store.clear(ctx); ctx.all.clear(); Store.beginRead()
    }
    @Test fun zonaDoCepCercaAsRuasDele() {
        for (cep in listOf("05791", "05792", "06785", "05791070")) {
            val t = System.nanoTime(); val z = Zone.of(ctx, listOf(cep)).single(); val ms = (System.nanoTime() - t) / 1_000_000
            val home = ArrayList<DoubleArray>(); Streets.lines(ctx) { c, la, lo -> if ("%08d".format(c).startsWith(cep)) for (i in la.indices) home += doubleArrayOf(la[i], lo[i]) }
            // muita rua tem um CEP de cada lado: só é erro a casa de outro CEP longe das ruas deste
            fun far(a: Double, o: Double) = home.none { Math.hypot((it[0] - a) * 111_195, (it[1] - o) * 101_900) < 100 }
            var mine = 0; var inside = 0; var other = 0; var wrong = 0
            Streets.lines(ctx) { c, la, lo -> for (i in la.indices) { val on = z.contains(la[i], lo[i]); if ("%08d".format(c).startsWith(cep)) { mine++; if (on) inside++ } else if (on && far(la[i], lo[i])) wrong++ else other++ } }
            println("zona $cep: $inside de $mine casas dentro, $wrong de outro CEP, ${z.rings.size} contornos, ${z.rings.sumOf { it.size / 2 }} pontos, $ms ms")
            System.getenv("ZONA_DIR")?.let { d -> File(d, "zona_$cep.txt").writeText(z.rings.joinToString("\n") { it.joinToString(",") }) }
            assertTrue("$cep: $inside de $mine", inside >= mine * 0.9)
            if (cep.length == 5) assertTrue("$cep: $wrong de outro CEP", wrong <= mine * 0.03)
        }
        val two = Zone.of(ctx, listOf("05791", "05792")); assertEquals(listOf("05791", "05792"), two.map { it.cep })
        assertTrue(Zone.of(ctx, emptyList()).isEmpty()); assertTrue(Zone.of(ctx, listOf("99999")).isEmpty())
    }
    @After fun off() { Streets.source = { _, _ -> null }; Streets.reset() }

    @Test fun mesmaRuaEscritaDeTresJeitos() {
        val s = stops(d("Ana", "Pirajussara Valo Velho 1900$tail"), d("Bia", "Rua Pirajussara Valo Velho 1900 ap 3$tail"), d("Caio", "Estrada Pirajussara-Valo Velho 1900$tail")).single()
        assertTrue(s.title, s.title.startsWith("Estrada ")); assertEquals(3, s.packages); assertEquals("05791-220", s.cepText)
    }
    @Test fun ruaEAvenidaQueExistemContinuamSeparadas() = assertEquals(2, stops(d("Ana", "Rua São João 100$tail"), d("Bia", "Avenida São João 1500$tail")).size)
    @Test fun corrigidoAMaoNaoMuda() {
        val x = d("Ana", "Rua Pirajussara Valo Velho 1900$tail"); Organizer.correct(ctx, stops(x).single(), "Rua Pirajussara Valo Velho", "1900")
        assertEquals("Rua Pirajussara Valo Velho, 1900", stops(x).single().title)
    }
    @Test fun cepEPosicao() {
        val s = stops(d("Ana", "Rua Francisco Caminhoa 65 bloco 2$tail")).single()
        assertEquals("05791-070", s.cepText); assertNotNull(s.pos); assertEquals("05791-070", Xlsx.rows(listOf(s)).single()[4])
        assertEquals("", stops(d("Ana", "Rua Que Nao Existe Mesmo 65$tail")).single().cepText)
    }
    @Test fun doisTrechosDaMesmaRuaUsaACasaMaisPerto() {
        // rua inventada: os dois CEPs aceitam o 300, mas só o segundo tem casa conhecida ao lado dele
        val line = "zimbauinventada\tSP\tRua\tvila teste\t5000001p2-900;5000002p200-400\t5000001:2,35000,20000 900,35900,20000;5000002:200,39000,20000 298,39100,20000 400,39200,20000\tZimbau Inventada\n"
        val b = java.io.ByteArrayOutputStream(); java.util.zip.GZIPOutputStream(b).use { it.write(line.toByteArray()) }
        Streets.source = { _, n -> if (n == "zi") b.toByteArray().inputStream() else null }; Streets.reset()
        val s = stops(d("Ana", "Rua Zimbau Inventada 300,Vila Teste,São Paulo,São Paulo")).single()
        assertEquals("", s.cepText); assertEquals(setOf(5000001, 5000002), s.ceps); assertEquals(-23.609, s.pos!!.first, 0.0005)
    }
    @Test fun posicoesDaListaOficial() {
        // o 01001-000 (Praça da Sé) aparece no censo como "não sei" em ruas da cidade inteira: vira CEP 0, desconhecido
        var bad = 0; var points = 0
        Streets.all(ctx) { s -> points += s.points.values.sumOf { it.size }; if (1001000 in s.points.keys) bad++ }
        assertTrue("$points pontos", points > 400_000); assertEquals(0, bad)
    }
    @Test fun ruaDeCepDesconhecidoFicaNaRota() {
        val line = "zimbauinventada\tSP\tRua\tvila teste\t0p2-900\t0:2,35000,20000 900,35900,20000\tZimbau Inventada\n"
        val b = java.io.ByteArrayOutputStream(); java.util.zip.GZIPOutputStream(b).use { it.write(line.toByteArray()) }
        Streets.source = { _, n -> if (n == "zi") b.toByteArray().inputStream() else null }; Streets.reset()
        Store.add(ctx, listOf(d("Ana", "Rua Zimbau Inventada 300,Vila Teste,São Paulo,São Paulo"))); Region.add(ctx, "05791")
        val day = Day.load(ctx); val s = day.route.single(); assertEquals(0, day.out.size); assertEquals("", s.cepText); assertTrue(s.ceps.isEmpty()); assertNotNull(s.pos)
    }
    @Test fun nomeErradoViraSugestao() {
        val s = stops(d("Ana", "Rua Francisco Caminhão 65$tail")).single()
        assertEquals("Rua Francisco Caminhão, 65", s.title); assertTrue(s.clients[0].second.suggest, s.clients[0].second.suggest.startsWith("Rua Francisco Caminhoa|65")); assertNotNull(s.review)
    }

    // ---- CEP
    @Test fun separaForaDoCepSemPerder() {
        val l = listOf(d("Ana", "Rua Francisco Caminhoa 65$tail", 2), d("Bia", "Rua Atucupe 239,Jardim Leônidas Moreira,São Paulo,São Paulo", 3), d("Caio", "Rua Que Nao Existe Mesmo 5$tail"))
        Store.add(ctx, l); assertEquals(0, Day.load(ctx).out.size)
        Region.add(ctx, Region.clean("05791")!!); var day = Day.load(ctx)
        assertNull(day.problem); assertEquals(1, day.out.size); assertEquals(3, day.outPackages); assertEquals(3, day.packages)      // rua desconhecida fica na rota
        Region.keep(ctx, day.out[0], true); day = Day.load(ctx); assertEquals(0, day.out.size); assertEquals(6, day.packages)
        Region.keep(ctx, day.route.single { it.street == "Rua Atucupe" }, false); Region.add(ctx, "05792"); Region.add(ctx, "05795"); assertEquals(0, Day.load(ctx).out.size)
    }
    @Test fun cepDigitado() {
        assertEquals("05791", Region.clean("05791")); assertEquals("05791070", Region.clean("05791-070")); assertEquals("05791", Region.clean("05791-000"))
        assertNull(Region.clean("579")); assertNull(Region.clean("rua 05791"))
    }

    // ---- quantidade
    @Test fun ajusteDePacotesSobreviveAReleitura() {
        val a = d("Ana", "Rua Francisco Caminhoa 65$tail", 2); Store.add(ctx, listOf(a), true); Store.setManual(ctx, a, 5)
        Store.beginRead(); Store.add(ctx, listOf(a), true)
        assertEquals(5, Day.load(ctx).packages); assertEquals("a conferência da leitura usa o que está na tela", 2, Store.seenPackages()); assertEquals("5", Xlsx.rows(Day.load(ctx).route).single()[7]); assertNull(Day.load(ctx).problem)
        Store.setManual(ctx, a, 0); assertEquals(2, Day.load(ctx).packages)
    }

    // ---- ordem
    private fun points(n: Int, seed: Int): List<Organizer.Stop> {
        val r = Random(seed); val s = stops(*(1..n).map { d("C$it", "Rua Inventada $it$tail") }.toTypedArray())
        s.forEach { it.pos = (-23.65 + r.nextDouble() * .03) to (-46.77 + r.nextDouble() * .03) }; return s
    }
    @Test fun ordemAutomatica() {
        for (seed in 1..6) {
            val s = points(200, seed); val first = s[17]; val last = s[101]; val t = System.nanoTime(); val r = Route.optimize(s, listOf(first), last); val ms = (System.nanoTime() - t) / 1e6
            assertSame(first, r.first()); assertSame(last, r.last()); assertEquals(s.toSet(), r.toSet()); assertEquals(200, r.size)
            println("200 paradas: ${ms.toInt()} ms, ${(Route.length(s) / 1000).toInt()} -> ${"%.1f".format(Route.length(r) / 1000)} km"); assertTrue("$ms ms", ms < 1500)
            assertTrue(Route.length(r) < 0.80 * Math.sqrt(200.0 * 3336 * 3056) * 1.25)      // perto do ideal conhecido para pontos espalhados
        }
    }
    @Test fun escolhidasAMaoFicamNaOrdem() {
        val s = points(40, 3); val head = listOf(s[9], s[2], s[30]); val r = Route.optimize(s, head, s[5]); assertEquals(head, r.take(3)); assertSame(s[5], r.last()); assertEquals(40, r.toSet().size)
        assertEquals(s, Route.optimize(s, s)); assertEquals(1, Route.optimize(s.take(1)).size); assertTrue(Route.optimize(emptyList()).isEmpty())
        s[7].pos = null; s[8].pos = null; assertEquals(s.toSet(), Route.optimize(s, listOf(s[7]), s[8]).toSet())
    }
    @Test fun ordemGuardadaVoltaEAceitaParadaNova() {
        val s = points(30, 4); val r = Route.optimize(s.take(28)); val plan = Route.Plan(r.map { it.id }, r.first().id, r.last().id)
        val a = Route.apply(s, plan); assertEquals(s.toSet(), a.toSet()); assertEquals(30, a.size); assertSame(r.first(), a.first()); assertSame(r.last(), a.last()); assertEquals(r, a.filter { it in r })
        Route.save(ctx, "x", plan); assertEquals(plan.order, Route.load(ctx, "x")!!.order); assertNull(Route.load(ctx, "outra"))
    }
}
