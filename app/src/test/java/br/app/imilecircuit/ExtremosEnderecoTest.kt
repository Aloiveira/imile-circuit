package br.app.imilecircuit

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Textos estranhos nos cards e endereços: nada pode travar, sumir ou virar outra casa. Dados inventados. */
class ExtremosEnderecoTest {
    private val ctx = FakeCtx()
    private val tail = ",Jardim Um,São Paulo,São Paulo"
    private fun d(name: String, addr: String, count: Int = 1) = Address.split(addr + tail, name, count) ?: Address.loose(addr + tail, name, count)
    private fun title(a: String): String { Memory.reload(); Organizer.invalidate(); return Organizer.stops(ctx, listOf(d("Ana Teste", a))).single().title }
    @Before fun clean() { Streets.source = { _, _ -> null }; Streets.reset(); Memory.reload(); Organizer.invalidate(); Store.clear(ctx); ctx.all.clear(); Store.beginRead() }

    @Test fun formatosEstranhosNaoDerrubam() {
        val casos = listOf("", " ", ",", ",,,", "()", "\n\n", "😀", "😀😀,😀,😀,😀", "()(1)", "Rua", "Rua,", "123", "s/n", "R. , , ,", "\u0000", "\uD83D", "٣٤٥ شارع", "東京都 1-2-3", "|§\t|", "%s %d \$1", "-----", "Rua \\E [a-z]+ (", "\u202Etxet")
        for (c in casos) for (t in listOf(c, c + tail, "Rua X $c 10$tail", "$c\n$c$tail")) {
            CardText.address(t); CardText.dayTotal(t); Address.split(t, c, 0)
            val l = Address.loose(t, c, 9999); val s = Organizer.stops(ctx, listOf(l, l.copy(ocr = true)))
            assertEquals(t, 2, s.sumOf { it.clients.size }); Xlsx.rows(s); Organizer.suggestions(ctx, s)
            Store.add(ctx, listOf(l), true)
        }
        assertNull(Day.load(ctx).problem)
    }
    @Test fun acentosEmojiEEspacos() {
        assertEquals("Rua Açaí, 10", title("Rua Açaí 10")); assertEquals("Rua Açaí, 10", title("  Rua   Açaí ,  10 "))
        assertEquals("Rua Açaí, 10", title("RUA AÇAÍ, 10")); assertEquals("Rua Açaí, 10", title("Rua Açaí 10 😀"))
    }
    /** O Circuit já trata o espaço especial (CircuitPlan.clean); a leitura dos cards, não. */
    @Test fun espacoEspecial() { assertEquals("Rua Açaí, 10", title("Rua\u00A0Açaí\u00A010")) }
    @Test fun semNumero() {
        for (a in listOf("Rua Longa", "Rua Longa s/n", "Rua Longa S/N", "Rua Longa sn", "Rua Longa, s/nº", "Rua Longa sem número")) {
            Memory.reload(); Organizer.invalidate(); val s = Organizer.stops(ctx, listOf(d("Ana Teste", a))).single(); assertEquals(a, "", s.number); assertNotNull(a, s.review)
        }
    }
    @Test fun condominioEComplemento() {
        for ((a, t) in listOf("Rua Longa 100 bloco 2 ap 34" to "Rua Longa, 100", "Rua Longa 100 torre B apto 1201" to "Rua Longa, 100", "Rua Longa, 100, Condomínio Flor, bl 3" to "Rua Longa, 100",
            "Rua Longa Bloco 2 ap 34 nº 100" to "Rua Longa, 100", "Rua Longa 0100" to "Rua Longa, 100", "Rua Longa nº100" to "Rua Longa, 100")) assertEquals(a, t, title(a))
    }
    @Test fun contagemZeroEEnorme() {
        val z = d("Ana Teste", "Rua Longa 1", 0); assertEquals(1, z.qty); val g = d("Bia Teste", "Rua Longa 2", 9999); assertEquals(9999, g.qty)
        Store.add(ctx, listOf(z, g), true); assertEquals(10000, Store.packages(ctx)); assertEquals(10000, Day.load(ctx).packages); assertNull(Day.load(ctx).problem)
        assertEquals(9999, CardText.dayTotal("Tarefas de Hoje\n9999"))
    }
    @Test(timeout = 20_000) fun textoEnorme() {
        val big = "Rua " + "Muito Longa ".repeat(800) + "10"; val t = System.nanoTime()
        CardText.address(big + tail); assertEquals(1, Organizer.stops(ctx, listOf(d("Ana Teste", big))).size)
        CardText.address(" ".repeat(20_000)); Address.split("a ".repeat(10_000) + tail, "x", 1); Address.split("1 ".repeat(5_000) + tail, "x", 1)
        val ms = (System.nanoTime() - t) / 1_000_000; println("texto enorme: $ms ms"); assertTrue("$ms ms", ms < 5000)
    }
    @Test fun duplicadosContamUmaVez() {
        val a = d("Ana Teste", "Rua Longa 1 ap 2", 3)
        repeat(50) { Store.add(ctx, listOf(a, a.copy(), d("ANA TESTE", "rua longa, 1 AP 2", 3)), true) }
        assertEquals(1, Store.size(ctx)); assertEquals(3, Store.packages(ctx))
    }
    @Test fun corrigirComTextoEstranho() {
        for ((r, n) in listOf("Rua |§\t😀 Nova" to "10", "Rua Nova" to "", "Rua Nova" to "10 casa 2", "X" to "S/N", "Rua \"Aspas\" & <tag>" to "1")) {
            val x = d("Zé Teste", "Rua Torta 1"); Organizer.correct(ctx, Organizer.stops(ctx, listOf(x)).single(), r, n)
            val s = Organizer.stops(ctx, listOf(x)).single(); assertTrue(s.title, s.title.isNotBlank()); assertEquals("São Paulo", s.city); Xlsx.rows(listOf(s))
        }
    }
}
