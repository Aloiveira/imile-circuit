package br.app.imilecircuit

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Juntar, separar, bairros, CEP, ordem e grupos em situações de borda. Dados inventados. */
class ExtremosParadasTest {
    private val ctx = FakeCtx()
    private val tail = ",Jardim Um,São Paulo,São Paulo"
    private fun d(name: String, addr: String, count: Int = 1, t: String = tail) = Address.split(addr + t, name, count)!!
    private fun stops(vararg l: Delivery) = Organizer.stops(ctx, l.toList())
    private fun of(s: List<Organizer.Stop>, n: String) = s.single { st -> st.clients.any { it.first.name == n } }
    @Before fun clean() { Streets.source = { _, _ -> null }; Streets.reset(); Memory.reload(); Organizer.invalidate(); Store.clear(ctx); ctx.all.clear(); Store.beginRead() }

    /** Defeito: a junção guarda "rua|" sem número, que serve para TODAS as entregas sem número daquela rua. */
    @Test fun juntarUmaSemNumeroNaoLevaAsOutrasSemNumero() {
        val a = d("Ana", "Rua Longa casa 1"); val b = d("Bia", "Rua Longa 100"); val c = d("Caio", "Rua Longa casa 9 fundos")
        val s = stops(a, b, c); assertEquals(3, s.size); Organizer.merge(ctx, of(s, "Ana"), of(s, "Bia"))
        val r = stops(a, b, c); assertEquals("só Ana e Bia foram juntadas", setOf("Ana", "Bia"), of(r, "Ana").clients.map { it.first.name }.toSet())
    }
    @Test fun juncaoSemNumeroNaoPegaClienteDeOutroDia() {
        val s = stops(d("Ana", "Rua Longa casa 1"), d("Bia", "Rua Longa 100")); Organizer.merge(ctx, of(s, "Ana"), of(s, "Bia"))
        assertEquals("pessoa nova, casa diferente", 2, stops(d("Duda", "Rua Longa casa 77"), d("Edu", "Rua Longa 100")).size)
    }
    /** Junções guardadas até a 9.2 ("rua||Rua") continuam valendo quando só há uma parada sem número na rua. */
    @Test fun juncaoAntigaSemNumeroSoSemDuvida() {
        ctx.getSharedPreferences("organizador", 0).edit().putStringSet("juntar", setOf("longa||rua§longa|100|rua")).commit(); Organizer.invalidate()
        val a = d("Ana", "Rua Longa casa 1"); val b = d("Bia", "Rua Longa 100")
        assertEquals(1, stops(a, b).size); assertEquals(3, stops(a, b, d("Caio", "Rua Longa casa 9")).size)
        Organizer.separate(ctx, stops(a, b).single()); assertEquals(2, stops(a, b).size)
    }
    @Test fun juntarNaoPassaParaOutraCidade() {
        val ts = ",Centro,Taboão da Serra,São Paulo"
        val s = stops(d("Ana", "Rua Longa 100"), d("Bia", "Rua Curta 5")); Organizer.merge(ctx, s[0], s[1])
        assertEquals("ruas de mesmo nome em outra cidade", 3, stops(d("Ana", "Rua Longa 100"), d("Bia", "Rua Curta 5"), d("Caio", "Rua Longa 100", 1, ts), d("Duda", "Rua Outra 9", 1, ts)).size)
    }
    @Test fun juntarESepararVoltaAoComeco() {
        val l = arrayOf(d("Ana", "Rua Longa 100"), d("Bia", "Rua Longa 102"), d("Caio", "Rua Curta 7"))
        repeat(3) {
            var s = stops(*l); assertEquals(3, s.size); Organizer.merge(ctx, of(s, "Ana"), of(s, "Bia")); s = stops(*l); assertEquals(2, s.size)
            Organizer.merge(ctx, of(s, "Ana"), of(s, "Caio")); s = stops(*l); assertEquals(1, s.size); assertNull(Region.check(l.toList(), s, emptyList()))
            Organizer.separate(ctx, s[0])
        }
        assertEquals(3, stops(*l).size)
    }
    @Test fun ruaXAvenida() {
        val r = d("Ana", "Rua Santa Rita 50"); val a = d("Bia", "Av. Santa Rita 50"); val n = d("Caio", "Santa Rita 50")
        assertEquals(1, stops(r, n).size); Memory.reload(); ctx.all.clear(); Organizer.invalidate(); assertEquals(1, stops(a, n).size); Memory.reload(); ctx.all.clear(); Organizer.invalidate()
        val s = stops(r, a); Organizer.merge(ctx, s[0], s[1]); assertEquals(1, stops(r, a, n).size)
        assertEquals("vale para os outros números", 1, stops(d("Edu", "Rua Santa Rita 80"), d("Fê", "Avenida Santa Rita 80")).size)
        Organizer.separate(ctx, stops(r, a, n).single()); assertTrue(stops(r, a, n).size >= 2)
    }
    @Test fun bairros() {
        val x = arrayOf(d("Ana", "Rua A Um 1"), d("Bia", "Rua A Um 2"), d("Caio", "Rua A Um 3", 1, ",Vila Dois,São Paulo,São Paulo"), d("Duda", "Rua A Um 4", 1, ",Vila Dois,São Paulo,São Paulo"))
        assertEquals(2, stops(*x).map { it.district }.distinct().size)
        Organizer.mergeDistrict(ctx, "Vila Dois", "Jardim Um"); assertEquals(listOf("Jardim Um"), stops(*x).map { it.district }.distinct())
        assertEquals(listOf("Vila Dois" to "Jardim Um"), Organizer.districtMerges(ctx))
        Organizer.unmergeDistrict(ctx, "Vila Dois"); assertEquals(2, stops(*x).map { it.district }.distinct().size); assertTrue(Organizer.districtMerges(ctx).isEmpty())
        // corrompido
        ctx.getSharedPreferences("organizador", 0).edit().putString("bairros_iguais", "{x").commit(); Organizer.invalidate()
        assertEquals(4, stops(*x).size); Organizer.mergeDistrict(ctx, "Vila Dois", "Jardim Um"); assertEquals(1, Organizer.districtMerges(ctx).size)
    }
    @Test fun ceps() {
        for (r in listOf("", "0579", "057910701", "05791a", "abc", "-", "05.791-0700", "😀05791")) assertNull(r, Region.clean(r))
        assertEquals("05791070", Region.clean("05791 070")); assertEquals("05791070", Region.clean(" 05.791-070 "))
        repeat(3) { Region.add(ctx, "05791") }; Region.add(ctx, "05792"); assertEquals(listOf("05791", "05792"), Region.ceps(ctx))
        Region.remove(ctx, "99999"); Region.remove(ctx, "05791"); Region.remove(ctx, "05792"); assertTrue(Region.ceps(ctx).isEmpty())
        val s = stops(d("Ana", "Rua Longa 1")).single(); Region.add(ctx, "05791"); assertFalse("sem CEP conhecido fica na rota", Region.outside(s, Region.ceps(ctx)))
        s.ceps = setOf(1000000); assertTrue(Region.outside(s, Region.ceps(ctx))); s.ceps = setOf(1000000, 5791070); assertFalse(Region.outside(s, Region.ceps(ctx)))
    }
    @Test fun gruposEOrdemCorrompidos() {
        val s = stops(*(1..6).map { d("C$it", "Rua Longa $it") }.toTypedArray())
        Groups.save(ctx, "L", listOf(Groups.Group(s.take(3), 1), Groups.Group(s.drop(3)))); assertEquals(listOf(3, 3), Groups.load(ctx, "L", s).map { it.stops.size }); assertEquals(1, Groups.load(ctx, "L", s)[0].pins)
        assertTrue(Groups.load(ctx, "outra", s).isEmpty()); assertEquals(listOf(2), Groups.load(ctx, "L", s.take(2)).map { it.stops.size })
        val p = ctx.getSharedPreferences("grupos", 0); for (x in listOf("", "{", "[]", "{\"lista\":\"L\"}", "{\"lista\":\"L\",\"grupos\":[1]}")) { p.edit().putString("rascunho", x).commit(); assertTrue(x, Groups.load(ctx, "L", s).isEmpty()) }
        val q = ctx.getSharedPreferences("rota", 0); for (x in listOf("", "{", "[]", "{\"lista\":\"L\"}", "{\"lista\":\"L\",\"ordem\":3}")) { q.edit().putString("plano", x).commit(); assertNull(x, Route.load(ctx, "L")) }
        // plano com parada repetida e que não existe mais
        val r = Route.apply(s, Route.Plan(listOf(s[2].id, s[2].id, "sumiu", s[0].id), "sumiu", s[2].id)); assertEquals(6, r.size); assertEquals(s.toSet(), r.toSet())
    }

    /** Defeito: o código promete perguntar ("não dá para saber qual é"), mas a memória completa o tipo antes. */
    @Test fun semTipoComRuaEAvenidaNaListaPergunta() {
        val r = d("Ana", "Rua Santa Rita 50"); val a = d("Bia", "Avenida Santa Rita 50"); val n = d("Caio", "Santa Rita 50")
        val x = stops(r, a, n).single { s -> s.clients.any { it.first.name == "Caio" } }; Memory.reload(); ctx.all.clear(); Organizer.invalidate()
        val y = stops(a, r, n).single { s -> s.clients.any { it.first.name == "Caio" } }
        assertEquals("o destino muda com a ordem da lista: ${x.title} (${x.review}) / ${y.title} (${y.review})", 1, x.clients.size)
    }
    @Test fun juntarComSemNumeroNaoFicaSemAviso() {
        val l = arrayOf(d("Ana", "Rua Longa casa 1"), d("Bia", "Rua Longa 100"), d("Caio", "Rua Longa casa 9")); val s = stops(*l); Organizer.merge(ctx, of(s, "Ana"), of(s, "Bia"))
        val c = of(stops(*l), "Caio"); assertTrue("Caio foi para ${c.title} sem aviso", c.clients.size == 1 || c.review != null)
    }
}
