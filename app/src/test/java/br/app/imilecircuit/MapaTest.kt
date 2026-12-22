package br.app.imilecircuit

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Random

/** Mapa novo: grupos, câmera, quadros das ruas e deslizar entre guias. */
class MapaTest {
    private fun stop(i: Int, lat: Double?, lon: Double = -46.77): Organizer.Stop {
        val d = Address.split("Rua Exemplo $i, $i,Jardim Teste,São Paulo,São Paulo", "Cliente $i", 1)!!
        return Organizer.Stop("Rua Exemplo $i", "$i", "Jardim Teste", "São Paulo", "SP", listOf(d to Organizer.Norm("Rua Exemplo $i", "exemplo $i", "$i", "", "", "Jardim Teste", "São Paulo", "SP")), null).apply { pos = lat?.let { it to lon } }
    }

    private fun check(all: List<Organizer.Stop>, r: List<Organizer.Stop>) { assertEquals(all.size, r.size); assertEquals(all.toSet(), r.toSet()) }

    @Test fun lacoConcavoCruzadoEVazio() {
        val u = floatArrayOf(0f, 0f, 10f, 0f, 10f, 10f, 7f, 10f, 7f, 3f, 3f, 3f, 3f, 10f, 0f, 10f)      // formato de U
        assertTrue(Groups.inside(1f, 8f, u)); assertTrue(Groups.inside(9f, 8f, u)); assertFalse(Groups.inside(5f, 8f, u)); assertFalse(Groups.inside(20f, 1f, u))
        assertFalse(Groups.inside(1f, 1f, floatArrayOf(0f, 0f, 5f, 5f)))
    }

    @Test fun gruposSaemInteirosNaSequencia() {
        val rnd = Random(7); val all = List(80) { stop(it + 1, -23.65 + rnd.nextDouble() * 0.02, -46.78 + rnd.nextDouble() * 0.02) }
        val gs = all.take(64).chunked(16).map { Groups.Group(it) }
        for (fit in listOf(true, false)) {
            val r = Groups.order(all, gs, null, null, fit); check(all, r)
            var from = 0
            gs.forEach { g -> val at = g.stops.map { r.indexOf(it) }; assertEquals("grupo partido", 15, at.max() - at.min()); assertTrue(at.min() >= from); from = at.max() + 1 }
            assertTrue("o 1º grupo vem primeiro", r.first() in gs[0].stops)
            if (!fit) assertEquals(all.drop(64).toSet(), r.takeLast(16).toSet())
        }
    }

    @Test fun escolhidasUmaAUmaFicamNoComeco() {
        val all = List(12) { stop(it + 1, -23.65 + it * 0.001) }
        val g1 = listOf(all[3], all[0], all[5]).fold(Groups.Group(all.take(6))) { g, s -> g.pin(s) }; val g2 = Groups.Group(all.drop(6)).pin(all[11])
        val r = Groups.order(all, listOf(g1, g2), null, null, true); check(all, r)
        assertEquals(listOf(all[3], all[0], all[5]), r.take(3)); assertSame(all[11], r[6])
    }

    @Test fun primeiraUltimaESemPosicao() {
        val all = List(10) { stop(it + 1, if (it in listOf(4, 8)) null else -23.65 + it * 0.001) }
        val gs = listOf(Groups.Group(listOf(all[5], all[4])), Groups.Group(listOf(all[2])))
        for (fit in listOf(true, false)) { val r = Groups.order(all, gs, all[9], all[0], fit); check(all, r); assertSame(all[9], r.first()); assertSame(all[0], r.last()) }
        check(all, Groups.order(all, listOf(Groups.Group(listOf(all[4]))), null, null, true))      // grupo só com parada sem posição
        check(all, Groups.order(all, emptyList(), null, null, true))
        // parada fixa que também está num grupo não aparece duas vezes
        check(all, Groups.order(all, gs, all[5], all[2], true))
    }

    @Test fun gruposMuitosSaoRapidos() {
        val rnd = Random(3); val all = List(200) { stop(it + 1, -23.7 + rnd.nextDouble() * 0.05, -46.8 + rnd.nextDouble() * 0.05) }
        val t = System.nanoTime(); check(all, Groups.order(all, all.chunked(25).map { Groups.Group(it) }, null, null, true))
        assertTrue("demorou demais", System.nanoTime() - t < 5_000_000_000)
    }

    @Test fun tirarENumerarParadas() {
        val a = List(4) { stop(it + 1, -23.65) }; var g = Groups.Group(a).pin(a[2]).pin(a[0])
        assertEquals(listOf(a[2], a[0]), g.stops.take(2)); assertEquals(2, g.pins); assertTrue(g.isPinned(a[0])); assertFalse(g.isPinned(a[1]))
        g = g.without(listOf(a[2])); assertEquals(1, g.pins); assertSame(a[0], g.stops[0]); assertEquals(3, g.stops.size)
    }

    @Test fun cameraNuncaPerdeARota() {
        val c = MapCamera(2.75f); c.resize(1000, 1500); c.box(-1500f, -1000f, 1500f, 1000f); c.set(0.3f, 0f, 0f); val rnd = Random(1)
        repeat(2000) {
            if (rnd.nextInt(3) == 0) c.zoomBy(0.5f + rnd.nextFloat() * 1.5f, rnd.nextFloat() * 1000, rnd.nextFloat() * 1500) else c.pan((rnd.nextFloat() - 0.5f) * 3000, (rnd.nextFloat() - 0.5f) * 3000)
            assertTrue(c.scale in c.minScale * 0.999f..c.maxScale * 1.001f)
            assertTrue(c.worldX(c.cx) in -1500f - 360f / c.scale..1500f + 360f / c.scale); assertTrue(c.worldY(c.cy) in -1000f - 540f / c.scale..1000f + 540f / c.scale)
        }
    }
    @Test fun aproximarSeguraOPontoDoDedo() {
        val c = MapCamera(2.75f); c.resize(1000, 1500); c.box(-1500f, -1000f, 1500f, 1000f); c.set(0.5f, 0f, 0f)
        val x = c.worldX(300f); val y = c.worldY(600f); c.zoomBy(1.7f, 300f, 600f)
        assertEquals(x, c.worldX(300f), 0.5f); assertEquals(y, c.worldY(600f), 0.5f)
    }

    @Test fun quadroDasRuasIdaEVolta() {
        val b = ByteArrayOutputStream(); DataOutputStream(b).run {
            writeInt(0x50524D31); writeDouble(-23.66); writeDouble(-46.78); writeDouble(0.02); writeShort(1); writeUTF("Rua São João"); writeInt(2)
            writeByte(3); writeShort(0); writeShort(2); intArrayOf(0, 0, 65535, 32768).forEach { writeShort(it) }
            writeByte(10); writeShort(65535); writeShort(3); repeat(6) { writeShort(it) }
        }
        val t = MapTiles.parse(ByteArrayInputStream(b.toByteArray()))
        assertEquals("Rua São João", t.shapes[0].name); assertNull(t.shapes[1].name); assertEquals(1f, t.shapes[0].xy[2], 0f); assertEquals(0.5f, t.shapes[0].xy[3], 0.001f)
        assertTrue(runCatching { MapTiles.parse(ByteArrayInputStream(b.toByteArray().copyOf(40))) }.isFailure)
        assertEquals(MapTiles.row(-23.66), MapTiles.row(-23.6401)); assertEquals(MapTiles.row(-23.66) + 1, MapTiles.row(-23.64))
    }

    @Test fun mapaDoAppEstaInteiro() {
        val dir = java.io.File("src/main/assets/mapa"); val f = dir.listFiles().orEmpty(); assertTrue("faltam os quadros", f.size > 300)
        var streets = 0; f.forEach { x -> val t = MapTiles.parse(x.inputStream()); streets += t.shapes.count { it.kind == MapTiles.STREET }; assertTrue(t.shapes.all { it.xy.all { v -> v in 0f..1f } }) }
        assertTrue("poucas ruas: $streets", streets > 30_000)
    }

    @Test fun deslizarEntreGuias() {
        val w = 1080; val d = 2.75f
        assertEquals(1, Swipe.step(-400f, 0f, w, d)); assertEquals(-1, Swipe.step(400f, 0f, w, d)); assertEquals(0, Swipe.step(-150f, 0f, w, d))
        assertEquals(1, Swipe.step(-150f, -1500f, w, d)); assertEquals("puxou e devolveu", 0, Swipe.step(-400f, 1500f, w, d)); assertEquals(0, Swipe.step(-20f, -3000f, w, d))
    }
}
