package br.app.imilecircuit

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** Excel, bipagem, lista guardada, ganhos e cópia de memória com dados ruins. Dados inventados. */
class ExtremosDadosTest {
    private val ctx = FakeCtx()
    private val tail = ",Jardim Um,São Paulo,São Paulo"
    private fun d(name: String, addr: String, count: Int = 1) = Address.split(addr + tail, name, count)!!
    @Before fun clean() { Streets.source = { _, _ -> null }; Streets.reset(); Memory.reload(); Organizer.invalidate(); Store.clear(ctx); ctx.all.clear(); reabre(ScanStore); ScanStore.resetRound(ctx); ctx.all.clear(); Store.beginRead(); Store.endRead(ctx) }

    /** Simula o app fechado e aberto de novo: esquece o que está na memória e lê do guardado. */
    private fun reabre(o: Any) {
        for (f in o.javaClass.declaredFields) { f.isAccessible = true; when (val v = f.get(o)) { is MutableMap<*, *> -> v.clear(); is MutableList<*> -> v.clear(); is MutableSet<*> -> v.clear() }; if (f.name == "loaded") f.setBoolean(null, false) }
    }
    private fun cap() = ctx.getSharedPreferences("capturas", 0)

    // ---- Excel
    private fun planilha(rows: List<List<String>>): List<List<String>> {
        val out = ByteArrayOutputStream(); Xlsx.write(out, rows); val f = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { z -> while (true) { val e = z.nextEntry ?: break; f[e.name] = z.readBytes() } }
        assertEquals(setOf("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels", "xl/worksheets/sheet1.xml"), f.keys)
        val docs = f.mapValues { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(it.value)) }
        val r = docs.getValue("xl/worksheets/sheet1.xml").getElementsByTagName("row")
        return (0 until r.length).map { i -> val c = r.item(i).childNodes; (0 until c.length).map { k -> assertEquals("inlineStr", c.item(k).attributes.getNamedItem("t").nodeValue); c.item(k).textContent } }
    }
    @Test fun excelVazioECaracteres() {
        assertEquals(listOf(Xlsx.HEADER), planilha(emptyList()))
        val r = listOf("=1+1", "+55", "-1", "@x", "a&b<c>\"d\"'", "😀 ção", "  espaços  ", "linha\nnova", "]]>")
        assertEquals(r, planilha(listOf(r))[1]); assertEquals("ab", planilha(listOf(listOf("a\u0000\u0008b")))[1][0])
    }
    @Test fun excelComCaractereProibidoNoXml() { assertEquals("ab", planilha(listOf(listOf("a\uFFFFb")))[1][0]) }
    @Test fun excelMilPacotes() {
        val l = (1..1000).map { d("Cliente $it", "Rua Inventada ${it % 40} casa, ${it}") }; val s = Organizer.stops(ctx, l); val p = planilha(Xlsx.rows(s))
        assertEquals(s.size + 1, p.size); assertEquals(1000, p.drop(1).sumOf { it[7].toInt() }); assertTrue(p.all { it.size == 9 })
        val predio = Organizer.stops(ctx, (1..300).map { d("Morador $it", "Rua Alta 10 ap $it") }).single(); val nomes = Xlsx.rows(listOf(predio))[0][6]
        assertTrue(nomes.length < 420); assertTrue(nomes, Regex(" / \\+\\d+$").containsMatchIn(nomes))
    }

    @Test fun valorComVirgulaOuPonto() {
        for ((t, v) in listOf("2,70" to 2.7, "2.70" to 2.7, "R$ 2,70" to 2.7, "R$\u00A02,70" to 2.7, " 3 " to 3.0, "1.234,50" to 1234.5, "" to 0.0, "," to 0.0, "2,7,0" to 0.0, "abc" to 0.0)) assertEquals(t, v, Day.money(t), 0.0001)
        assertEquals(0.0, Day.money(null), 0.0)
    }
    @Test fun corrigirEnderecoMantemOLugarNaRota() {
        val l = (1..4).map { d("C$it", "Rua Longa $it") }; val s = Organizer.stops(ctx, l); Route.save(ctx, "L", Route.Plan(listOf(s[2].id, s[0].id, s[3].id, s[1].id), s[2].id, null))
        Organizer.correct(ctx, s[2], "Rua Curta", "77"); val n = Organizer.stops(ctx, s[2].clients.map { it.first }).single(); assertNotEquals(s[2].id, n.id); Route.rename(ctx, "L", s[2].id, n.id)
        val r = Route.apply(Organizer.stops(ctx, l), Route.load(ctx, "L")); assertEquals("Rua Curta, 77", r[0].title); assertEquals(4, r.size); assertEquals(n.id, Route.load(ctx, "L")!!.first)
    }

    // ---- bipagem
    @Test fun bipagem() {
        assertNull(ScanStore.packageCode(emptyList())); assertNull(ScanStore.packageCode(listOf("", "abc", "123"))); assertEquals("1234567890", ScanStore.packageCode(listOf(" 1234567890 ")))
        val a = ScanStore.clientKey(d("Ana", "Rua Longa 1")); assertNull(ScanStore.clientForCode(ctx, "naoexiste"))
        ScanStore.register(ctx, a, "1111111111"); assertTrue(ScanStore.alreadyScanned(ctx, "1111111111")); ScanStore.register(ctx, a, ""); assertEquals(2, ScanStore.scannedFor(ctx, a))
        reabre(ScanStore); assertEquals(2, ScanStore.totalScanned(ctx)); assertEquals(a, ScanStore.clientForCode(ctx, "1111111111"))
        ScanStore.forget(ctx, listOf(a)); assertEquals(0, ScanStore.totalScanned(ctx)); assertFalse(ScanStore.alreadyScanned(ctx, "1111111111"))
        ScanStore.register(ctx, a, "1111111111"); ScanStore.resetRound(ctx); assertFalse(ScanStore.alreadyScanned(ctx, "1111111111")); assertEquals("código aprendido continua", a, ScanStore.clientForCode(ctx, "1111111111"))
        for (x in listOf("", "{", "[]", "v1:lixo", "{\"contagem\":{\"a\":\"x\"}}")) { ctx.getSharedPreferences("bipagem", 0).edit().putString("dados", x).commit(); reabre(ScanStore); assertEquals(x, 0, ScanStore.totalScanned(ctx)) }
    }

    // ---- lista guardada
    @Test fun listaVoltaIgualDepoisDeFechar() {
        val a = d("Ana 😀", "Rua Longa 1 ap \"2\"", 3); val b = d("Bia", "Rua Longa 2"); Store.add(ctx, listOf(a, b)); Store.setManual(ctx, a, 7); Store.removeAll(ctx, listOf(b))
        val antes = Store.all(ctx); val id = Store.listId(ctx); reabre(Store); assertEquals(antes, Store.all(ctx)); assertEquals(id, Store.listId(ctx)); assertEquals(7, Store.all(ctx)[0].qty)
    }
    @Test fun listaCorrompidaNaoTravaEContinuaFuncionando() {
        for (x in listOf("", "{", "nada", "{}", "[1,2]", "[{\"name\":1}]", "[null]", "v1:", "v1:a:b", "[{\"count\":\"x\"}]")) {
            cap().edit().putString("lista", x).putString("removidas", x).commit(); reabre(Store); Store.all(ctx); Day.load(ctx)
            Store.add(ctx, listOf(d("Ana", "Rua Longa 1"))); assertTrue(x, Store.all(ctx).any { it.name == "Ana" }); Store.clear(ctx)
        }
    }
    @Test fun listaMeioEstragadaMantemAsBoas() {
        Store.add(ctx, (1..5).map { d("C$it", "Rua Longa $it") }); val a = JSONArray(cap().getString("lista", null)); a.put(2, "estragada")
        cap().edit().putString("lista", a.toString()).commit(); reabre(Store); assertEquals("só a estragada se perde", 4, Store.size(ctx))
    }
    @Test fun versaoAntigaSemDiaNemId() {
        val o = JSONObject().put("name", "Ana").put("street", "Rua Longa").put("number", "1").put("city", "São Paulo").put("state", "SP").put("count", 2).put("raw", "Rua Longa 1$tail")
        cap().edit().clear().putString("lista", JSONArray().put(o).toString()).commit(); reabre(Store)
        val x = Store.all(ctx).single(); assertTrue(x.day.isNotEmpty()); assertEquals(2, x.qty); assertTrue(cap().contains("lista_id"))
    }

    // ---- ganhos e virada do dia
    private fun rec(id: String, vararg l: Delivery) = Gains.record(ctx, Organizer.stops(ctx, l.toList()), id)
    @Test fun ganhosCorrompidosEMeiaNoite() {
        val c = ctx.getSharedPreferences("config", 0)
        for (x in listOf("", "{", "[]", "{\"2026-01-01\":5}")) { c.edit().putString("rotas", x).putString("historico", x).commit(); rec("a", d("Ana", "Rua Longa 1", 3).copy(day = "2026-02-02")); assertEquals(x, 3, Gains.packages(ctx, "2026-02-02")); Gains.forget(ctx, emptyList()) }
        ctx.all.clear(); val v = d("Ana", "Rua Longa 1", 3).copy(day = "2026-12-31"); val n = d("Bia", "Rua Longa 2", 2).copy(day = "2027-01-01")
        rec("a", v, n); rec("a", v, n); assertEquals(3, Gains.packages(ctx, "2026-12-31")); assertEquals(2, Gains.packages(ctx, "2027-01-01"))
        Gains.clearBefore(ctx, "2027-01-01", "2026-12-31"); rec("a", v, n); assertEquals(0, Gains.packages(ctx, "2026-12-31")); assertEquals(2, Gains.packages(ctx, "2027-01-01"))
        rec("a"); assertEquals(0, Gains.packages(ctx, "2027-01-01"))
    }
    @Test fun ganhosGuardamTotaisAntigos() {
        for (i in 10..30) rec("l$i", d("Ana", "Rua Longa $i", i).copy(day = "2026-03-$i")); for (i in 10..30) assertEquals(i, Gains.packages(ctx, "2026-03-$i"))
    }

    // ---- cópia de memória
    @Test fun restaurarParcialEVersaoAntiga() {
        Persist.restore(ctx, "memoria", JSONObject(), true); Memory.reload(); assertEquals(0, Memory.stats(ctx).streets); assertFalse(Persist.hasMemory(ctx)); assertFalse(Persist.save(ctx))
        val x = JSONObject().put("juntar", JSONObject().put("t", "set").put("v", JSONArray().put("a|1§b|2"))).put("novo", JSONObject().put("t", "tipo_que_nao_existe").put("v", 1))
        Persist.restore(ctx, "organizador", x, true); assertEquals(1, Memory.stats(ctx).merges); assertTrue(Persist.hasMemory(ctx))
    }
    @Test fun memoriaCorrompida() {
        for (x in listOf("", "{", "[]", "v1:zz")) { ctx.getSharedPreferences("memoria", 0).edit().putString("ruas", x).putString("correcoes", x).commit(); Memory.reload(); assertEquals(1, Organizer.stops(ctx, listOf(d("Ana", "Rua Longa 1"))).size) }
    }

    // ---- Circuit
    @Test fun planoDoCircuit() {
        val s = Organizer.stops(ctx, listOf(d("Ana", "Rua Longa 1", 3), d("Bia", "Rua Longa s/n"))); val p = CircuitPlan.of(s); val v = CircuitPlan.fromJson(CircuitPlan.toJson(p))
        assertEquals(p.map { it.title to it.qty }, v.map { it.title to it.qty }); assertTrue(CircuitPlan.match(p, emptyList()).row.isEmpty()); assertTrue(CircuitPlan.match(emptyList(), emptyList()).row.isEmpty())
        assertFalse(CircuitPlan.looksRight(p, emptyList())); assertNull(CircuitPlan.addr("")); assertNull(CircuitPlan.area(Screen(emptyList()))); assertTrue(CircuitPlan.rows(Screen(emptyList())).isEmpty())
        val c = ctx.getSharedPreferences("circuit", 0); c.edit().putString("plano_id", "2020-01-01|1").putString("plano", "x").commit(); assertNull("plano de outro dia", CircuitPlan.load(ctx)); assertTrue(c.all.isEmpty())
    }
}
