package br.app.imilecircuit

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Contagem da bipagem: pacote a mais, desfazer, marcar à mão e códigos antigos. Dados inventados. */
class BipagemTest {
    private val ctx = FakeCtx()
    private fun d(name: String, addr: String, count: Int = 1) = Address.split("$addr,Jardim Um,São Paulo,São Paulo", name, count)!!
    private fun reabre() {
        for (f in ScanStore.javaClass.declaredFields) { f.isAccessible = true; when (val v = f.get(ScanStore)) { is MutableMap<*, *> -> v.clear() }; if (f.name == "loaded") f.setBoolean(null, false) }
    }
    @Before fun clean() { Streets.source = { _, _ -> null }; Streets.reset(); Memory.reload(); Organizer.invalidate(); Store.clear(ctx); ctx.all.clear(); reabre(); ScanStore.resetRound(ctx) }

    @Test fun pacoteAMaisNaoEscondeOutroQueFalta() {
        val a = d("Ana Teste", "Rua Inventada 10"); val b = d("Bia Teste", "Rua Outra 20"); val s = Organizer.stops(ctx, listOf(a, b))
        ScanStore.register(ctx, ScanStore.clientKey(a), "1000000001"); ScanStore.register(ctx, ScanStore.clientKey(a), "1000000002")
        val p = ScanStore.progress(ctx, s); assertEquals(1, p.done); assertEquals(2, p.total); assertEquals(1, p.missing); assertEquals(1, p.extra)
    }
    @Test fun pacoteAMaisNaMesmaParadaTambem() {
        val a = d("Ana Teste", "Rua Inventada 10 ap 1"); val b = d("Bia Teste", "Rua Inventada 10 ap 2"); val s = Organizer.stops(ctx, listOf(a, b)); assertEquals(1, s.size)
        repeat(2) { ScanStore.register(ctx, ScanStore.clientKey(a), "") }
        assertEquals(1, ScanStore.missing(ctx, s[0])); assertEquals(1, ScanStore.extra(ctx, s[0]))
    }
    @Test fun desfazSoOUltimoEEsqueceOCodigo() {
        ScanStore.register(ctx, "a", "1000000001"); ScanStore.register(ctx, "b", "1000000002")
        assertTrue(ScanStore.undo(ctx)); assertEquals(0, ScanStore.scannedFor(ctx, "b")); assertEquals(1, ScanStore.scannedFor(ctx, "a"))
        assertNull(ScanStore.clientForCode(ctx, "1000000002")); assertFalse(ScanStore.alreadyScanned(ctx, "1000000002")); assertTrue(ScanStore.alreadyScanned(ctx, "1000000001"))
        assertFalse("só o último", ScanStore.undo(ctx)); reabre(); assertEquals(0, ScanStore.scannedFor(ctx, "b")); assertEquals(1, ScanStore.scannedFor(ctx, "a"))
    }
    @Test fun desfazerMantemCodigoQueJaEraConhecido() {
        ScanStore.register(ctx, "a", "1000000001"); ScanStore.resetRound(ctx); ScanStore.register(ctx, "a", "1000000001"); assertTrue(ScanStore.undo(ctx)); assertEquals("a", ScanStore.clientForCode(ctx, "1000000001"))
        ScanStore.register(ctx, "a", "1000000003"); ScanStore.resetRound(ctx); assertFalse("depois de zerar não há o que desfazer", ScanStore.undo(ctx)); assertEquals(0, ScanStore.totalScanned(ctx))
    }
    @Test fun marcarAMaoSobeEDesce() {
        listOf("1000000001", "1000000002", "1000000003").forEach { ScanStore.register(ctx, "a", it) }
        ScanStore.setCount(ctx, "a", 1); assertEquals(1, ScanStore.scannedFor(ctx, "a")); assertTrue(ScanStore.alreadyScanned(ctx, "1000000001")); assertFalse("o pacote tirado pode ser bipado de novo", ScanStore.alreadyScanned(ctx, "1000000003"))
        ScanStore.setCount(ctx, "b", 2); reabre(); assertEquals(2, ScanStore.scannedFor(ctx, "b")); ScanStore.setCount(ctx, "a", 0); assertEquals(2, ScanStore.totalScanned(ctx)); assertFalse(ScanStore.alreadyScanned(ctx, "1000000001"))
    }
    @Test fun codigoAntigoEApagadoDepoisDeUmMes() {
        val hoje = System.currentTimeMillis() / 86_400_000L
        ctx.getSharedPreferences("bipagem", 0).edit().putString("dados", JSONObject().put("codigos", JSONObject().put("1000000001", "a").put("1000000002", "b").put("1000000003", "c").put("1000000004", "d")).put("bipados", JSONObject().put("1000000004", "d"))
            .put("contagem", JSONObject().put("d", 1)).put("codigos_dia", JSONObject().put("1000000001", hoje - 40).put("1000000002", hoje - 5).put("1000000004", hoje - 40)).toString()).apply(); reabre()
        assertNull(ScanStore.clientForCode(ctx, "1000000001")); assertEquals("b", ScanStore.clientForCode(ctx, "1000000002"))
        assertEquals("sem data = aprendido hoje", "c", ScanStore.clientForCode(ctx, "1000000003")); assertEquals("ainda na lista atual", "d", ScanStore.clientForCode(ctx, "1000000004"))
        ScanStore.resetRound(ctx); reabre(); val o = JSONObject(Vault.decrypt(ctx.getSharedPreferences("bipagem", 0).getString("dados", null)!!)!!)
        assertEquals(setOf("1000000002", "1000000003"), o.getJSONObject("codigos").keys().asSequence().toSet()); assertEquals(setOf("1000000002", "1000000003"), o.getJSONObject("codigos_dia").keys().asSequence().toSet())
    }
}
