package br.app.imilecircuit

import android.content.Context
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Zona de CEP: a área das ruas de cada CEP que a pessoa faz, para desenhar no mapa.
 * Cada quadradinho do chão pertence ao CEP da rua mais próxima; a zona é o contorno dos quadradinhos do CEP.
 * É aproximada: vem da posição das casas no IBGE, não de um limite oficial dos Correios.
 */
class Zone(val cep: String, val rings: List<DoubleArray>) {        // cada contorno: lat, lon, lat, lon…
    fun contains(lat: Double, lon: Double): Boolean {
        var on = false
        for (r in rings) { var j = r.size - 2; for (i in r.indices step 2) { if ((r[i] > lat) != (r[j] > lat) && lon < (r[j + 1] - r[i + 1]) * (lat - r[i]) / (r[j] - r[i]) + r[i + 1]) on = !on; j = i } }
        return on
    }

    companion object {
        private const val CELL = 35.0          // metros
        private const val REACH = 130.0        // até onde uma rua "alcança"
        private const val LAT_M = 111_195.0

        private var savedKey = ""; private var saved: List<Zone> = emptyList()

        /** Demora um pouco (lê todas as ruas): rode fora da tela. O último resultado fica guardado. */
        @Synchronized fun of(ctx: Context, ceps: List<String>): List<Zone> {
            val key = ceps.joinToString(","); if (key == savedKey) return saved
            saved = build(ctx, ceps); savedKey = key; return saved
        }

        private class Line(val owner: Int, val lat: DoubleArray, val lon: DoubleArray)

        private fun build(ctx: Context, ceps: List<String>): List<Zone> {
            if (ceps.isEmpty()) return emptyList()
            val lines = ArrayList<Line>()
            Streets.lines(ctx) { cep, lat, lon ->
                val t = "%08d".format(cep); lines += Line(ceps.withIndex().filter { t.startsWith(it.value) }.maxByOrNull { it.value.length }?.index ?: -1, lat, lon)
            }
            return ceps.indices.mapNotNull { k -> one(lines, k)?.let { Zone(ceps[k], it) } }
        }

        private fun one(all: List<Line>, me: Int): List<DoubleArray>? {
            val mine = all.filter { it.owner == me }; if (mine.isEmpty()) return null
            // casa com posição errada, longe de todas as outras, não estica o desenho
            val la = mine.flatMap { it.lat.asList() }.sorted(); val lo = mine.flatMap { it.lon.asList() }.sorted()
            val midLat = la[la.size / 2]; val kx = LAT_M * cos(Math.toRadians(midLat))
            fun lim(v: List<Double>, k: Double): Pair<Double, Double> {
                val a = v[v.size / 100]; val b = v[v.size - 1 - v.size / 100]; val more = maxOf(b - a, 600 / k) * 0.5
                return maxOf(v.first(), a - more) - 250 / k to minOf(v.last(), b + more) + 250 / k
            }
            val (lat0, lat1) = lim(la, LAT_M); val (lon0, lon1) = lim(lo, kx)
            val w = ((lon1 - lon0) * kx / CELL).toInt() + 1; val h = ((lat1 - lat0) * LAT_M / CELL).toInt() + 1
            if (w.toLong() * h > 4_000_000L) return null
            val best = FloatArray(w * h) { REACH.toFloat() }; val own = ByteArray(w * h)      // 0 ninguém, 1 minha, 2 de outro CEP
            val n = (REACH / CELL).toInt() + 1
            fun stamp(x: Double, y: Double, who: Byte) {
                val cx = (x / CELL).toInt(); val cy = (y / CELL).toInt()
                for (j in maxOf(0, cy - n)..minOf(h - 1, cy + n)) for (i in maxOf(0, cx - n)..minOf(w - 1, cx + n)) {
                    val d = hypot((i + 0.5) * CELL - x, (j + 0.5) * CELL - y).toFloat(); val p = j * w + i
                    if (d < best[p] || (d == best[p] && who == 1.toByte())) { best[p] = d; own[p] = who }
                }
            }
            for (l in all) {
                val who: Byte = if (l.owner == me) 1 else 2; var px = 0.0; var py = 0.0; var had = false
                for (i in l.lat.indices) {
                    val x = (l.lon[i] - lon0) * kx; val y = (l.lat[i] - lat0) * LAT_M
                    if (x < -REACH || y < -REACH || x > w * CELL + REACH || y > h * CELL + REACH) { had = false; continue }
                    val gap = if (had) hypot(x - px, y - py) else 0.0
                    if (gap in 40.0..300.0) { val m = (gap / 40).toInt(); for (q in 1..m) stamp(px + (x - px) * q / (m + 1), py + (y - py) * q / (m + 1), who) }
                    stamp(x, y, who); px = x; py = y; had = true
                }
            }
            val on = BooleanArray(w * h) { own[it] == 1.toByte() }
            val houses = IntArray(w * h)
            for (l in mine) for (i in l.lat.indices) { val x = ((l.lon[i] - lon0) * kx / CELL).toInt(); val y = ((l.lat[i] - lat0) * LAT_M / CELL).toInt(); if (x in 0 until w && y in 0 until h) houses[y * w + x]++ }
            clean(on, w, h, houses); clean(on, w, h, null)
            return trace(on, w, h).map { r -> DoubleArray(r.size) { i -> if (i % 2 == 0) lat0 + r[i + 1] * CELL / LAT_M else lon0 + r[i - 1] * CELL / kx } }.ifEmpty { null }
        }

        /** Com [houses], tira ilhas de uma ou duas casas soltas; sem, tapa buracos pequenos. Rua de verdade separada do resto continua. */
        private fun clean(on: BooleanArray, w: Int, h: Int, houses: IntArray?) {
            val land = houses != null
            val seen = BooleanArray(on.size); val parts = ArrayList<IntArray>(); val q = IntArray(on.size)
            for (s in on.indices) {
                if (seen[s] || on[s] != land) continue
                var a = 0; var b = 0; q[b++] = s; seen[s] = true
                while (a < b) {
                    val p = q[a++]; val x = p % w; val y = p / w
                    if (x > 0) p.minus(1).let { if (!seen[it] && on[it] == land) { seen[it] = true; q[b++] = it } }
                    if (x < w - 1) p.plus(1).let { if (!seen[it] && on[it] == land) { seen[it] = true; q[b++] = it } }
                    if (y > 0) p.minus(w).let { if (!seen[it] && on[it] == land) { seen[it] = true; q[b++] = it } }
                    if (y < h - 1) p.plus(w).let { if (!seen[it] && on[it] == land) { seen[it] = true; q[b++] = it } }
                }
                parts += q.copyOf(b)
            }
            val big = parts.maxByOrNull { it.size } ?: return
            for (p in parts) if (if (houses != null) p !== big && p.sumOf { houses[it] } < 3 else (p.size < 40 && p.none { it % w == 0 || it % w == w - 1 || it < w || it >= w * (h - 1) })) for (c in p) on[c] = !land
        }

        /** Contornos em unidades de quadradinho (x, y, x, y…), já com os degraus arredondados. */
        private fun trace(on: BooleanArray, w: Int, h: Int): List<DoubleArray> {
            fun at(x: Int, y: Int) = x in 0 until w && y in 0 until h && on[y * w + x]
            val next = HashMap<Int, ArrayDeque<Int>>(); val side = w + 1       // o dentro fica sempre do mesmo lado
            fun edge(ax: Int, ay: Int, bx: Int, by: Int) { next.getOrPut(ay * side + ax) { ArrayDeque() }.addLast(by * side + bx) }
            for (y in 0 until h) for (x in 0 until w) if (at(x, y)) {
                if (!at(x, y - 1)) edge(x, y, x + 1, y); if (!at(x + 1, y)) edge(x + 1, y, x + 1, y + 1)
                if (!at(x, y + 1)) edge(x + 1, y + 1, x, y + 1); if (!at(x - 1, y)) edge(x, y + 1, x, y)
            }
            val out = ArrayList<DoubleArray>()
            for (s in next.keys.toList()) while (next[s]?.isNotEmpty() == true) {
                val r = ArrayList<Int>(); var p = s
                do { r += p; p = next[p]!!.removeFirst() } while (p != s)
                var l = List(r.size) { i -> val a = r[i]; val b = r[(i + 1) % r.size]; doubleArrayOf((a % side + b % side) / 2.0, (a / side + b / side) / 2.0) }
                repeat(3) { l = List(l.size) { i -> val a = l[(i + l.size - 1) % l.size]; val b = l[i]; val c = l[(i + 1) % l.size]; doubleArrayOf((a[0] + 2 * b[0] + c[0]) / 4, (a[1] + 2 * b[1] + c[1]) / 4) } }
                // pontos em linha reta não fazem falta
                val slim = l.filterIndexed { i, b -> val a = l[(i + l.size - 1) % l.size]; val c = l[(i + 1) % l.size]; abs((b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])) > 1e-3 }
                if (slim.size > 2) out += DoubleArray(slim.size * 2) { slim[it / 2][it % 2] }
            }
            return out
        }
    }
}
