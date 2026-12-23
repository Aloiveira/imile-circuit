package br.app.imilecircuit

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Ordem das paradas. A distância é em linha reta (sem mão de rua), então é uma ordem SUGERIDA; você pode mudar tudo à mão.
 * A ordem fica guardada por parada, e continua valendo se a lista for relida ou corrigida.
 */
object Route {
    private const val PREFS = "rota"

    fun meters(a: Pair<Double, Double>, b: Pair<Double, Double>): Double =
        hypot((a.first - b.first) * 111_195, (a.second - b.second) * 111_195 * cos(Math.toRadians(a.first)))

    class Plan(val order: List<String>, val first: String?, val last: String?)

    fun load(ctx: Context, listId: String): Plan? = read(ctx, listId, "plano")
    private fun read(ctx: Context, listId: String, key: String): Plan? = runCatching {
        val o = JSONObject(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null) ?: return null)
        if (o.optString("lista") != listId) return null
        val a = o.getJSONArray("ordem")
        Plan((0 until a.length()).map { a.getString(it) }, o.optString("primeira").ifEmpty { null }, o.optString("ultima").ifEmpty { null })
    }.getOrNull()

    fun save(ctx: Context, listId: String, p: Plan) {
        val o = JSONObject().put("lista", listId).put("ordem", JSONArray(p.order)).put("primeira", p.first ?: "").put("ultima", p.last ?: "")
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("plano", o.toString()).apply()
    }
    /** A ordem anterior, para o "Desfazer" valer mesmo depois de sair do mapa. */
    fun saveBefore(ctx: Context, listId: String, p: Plan?) {
        val now = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p == null) { now.edit().remove("antes").apply(); return }
        now.edit().putString("antes", JSONObject().put("lista", listId).put("ordem", JSONArray(p.order)).put("primeira", p.first ?: "").put("ultima", p.last ?: "").toString()).apply()
    }
    /** O endereço foi corrigido: a parada continua no lugar que você escolheu. */
    fun rename(ctx: Context, listId: String, from: String, to: String) {
        if (from == to) return
        fun fix(p: Plan) = Plan(p.order.map { if (it == from) to else it }.distinct(), if (p.first == from) to else p.first, if (p.last == from) to else p.last)
        load(ctx, listId)?.let { save(ctx, listId, fix(it)) }; loadBefore(ctx, listId)?.let { saveBefore(ctx, listId, fix(it)) }
    }
    fun loadBefore(ctx: Context, listId: String): Plan? = read(ctx, listId, "antes")
    fun clear(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()

    /** Põe as paradas na ordem guardada. Parada nova entra onde o desvio é menor; nenhuma fica de fora. */
    fun apply(stops: List<Organizer.Stop>, plan: Plan?): List<Organizer.Stop> {
        if (plan == null) return stops
        val byId = stops.groupBy { it.id }
        val out = plan.order.distinct().flatMap { byId[it].orEmpty() }.toMutableList()
        val placed = out.toHashSet()
        for (s in stops) if (s !in placed) {
            val end = if (plan.last != null && out.lastOrNull()?.id == plan.last) out.size - 1 else out.size
            val start = if (plan.first != null && out.firstOrNull()?.id == plan.first) 1 else 0
            val at = if (s.pos == null) end else (start..maxOf(start, end)).minByOrNull { i -> cost(out.getOrNull(i - 1), s) + cost(s, out.getOrNull(i)) - cost(out.getOrNull(i - 1), out.getOrNull(i)) } ?: end
            out.add(at.coerceIn(0, out.size), s)
        }
        return out
    }
    private fun cost(a: Organizer.Stop?, b: Organizer.Stop?): Double { val p = a?.pos; val q = b?.pos; return if (p == null || q == null) 0.0 else meters(p, q) }

    fun length(stops: List<Organizer.Stop>): Double { val p = stops.mapNotNull { it.pos }; return p.zipWithNext { a, b -> meters(a, b) }.sum() }

    /**
     * Ordem automática: do vizinho mais próximo, depois desfaz cruzamentos (2-opt) e muda trechos curtos de lugar (Or-opt).
     * [fixed] = começo já escolhido à mão; [last] = última. Paradas sem posição ficam junto da mesma rua ou, sem isso, no fim.
     */
    fun optimize(stops: List<Organizer.Stop>, fixed: List<Organizer.Stop> = emptyList(), last: Organizer.Stop? = null): List<Organizer.Stop> {
        val head = fixed.distinct().filter { it !== last }
        val free = stops.filter { it !in head && it !== last }
        val withPos = free.filter { it.pos != null }
        val anchorHead = head.lastOrNull { it.pos != null }; val anchorLast = last?.takeIf { it.pos != null }
        val nodes = listOfNotNull(anchorHead) + withPos + listOfNotNull(anchorLast)
        val lo = if (anchorHead != null) 1 else 0
        val n = nodes.size
        val d = Array(n) { i -> DoubleArray(n) { j -> meters(nodes[i].pos!!, nodes[j].pos!!) } }
        val endFixed = anchorLast != null
        val hi = if (endFixed) n - 1 else n           // [lo, hi) pode mudar de lugar
        fun greedy(start: Int): IntArray {
            val left = (lo until hi).toMutableSet(); val r = ArrayList<Int>(n)
            if (lo == 1) r += 0 else { r += start; left -= start }
            while (left.isNotEmpty()) { val c = r.last(); val x = left.minByOrNull { d[c][it] }!!; r += x; left -= x }
            if (endFixed) r += n - 1
            return r.toIntArray()
        }
        fun len(r: IntArray): Double { var t = 0.0; for (i in 1 until r.size) t += d[r[i - 1]][r[i]]; return t }
        fun improve(r: IntArray) {
            var better = true; var rounds = 0
            while (better && rounds++ < 60) {
                better = false
                for (i in lo until hi) for (j in i + 1 until hi) {       // inverte o trecho i..j
                    val a = if (i > 0) d[r[i - 1]][r[j]] - d[r[i - 1]][r[i]] else 0.0
                    val b = if (j < n - 1) d[r[i]][r[j + 1]] - d[r[j]][r[j + 1]] else 0.0
                    if (a + b < -0.5) { r.reverse(i, j + 1); better = true }
                }
                for (size in 1..3) for (i in lo..hi - size) {              // leva 1 a 3 paradas para outro ponto
                    val j = i + size - 1
                    val cut = (if (i > 0) d[r[i - 1]][r[i]] else 0.0) + (if (j < n - 1) d[r[j]][r[j + 1]] else 0.0) - (if (i > 0 && j < n - 1) d[r[i - 1]][r[j + 1]] else 0.0)
                    var bestK = -1; var bestGain = 0.5
                    for (k in lo..hi) {                                    // entra antes da posição k
                        if (k in i..j + 1) continue
                        val add = (if (k > 0) d[r[k - 1]][r[i]] else 0.0) + (if (k < n) d[r[j]][r[k]] else 0.0) - (if (k > 0 && k < n) d[r[k - 1]][r[k]] else 0.0)
                        if (cut - add > bestGain) { bestGain = cut - add; bestK = k }
                    }
                    if (bestK >= 0) {
                        val l = r.toMutableList(); val part = List(size) { l.removeAt(i) }
                        l.addAll(if (bestK > j) bestK - size else bestK, part); l.toIntArray().copyInto(r); better = true
                    }
                }
            }
        }
        val best = if (n == 0) IntArray(0) else {
            val starts = if (lo == 1) listOf(0) else (lo until hi step maxOf(1, (hi - lo) / 8)).toList().ifEmpty { listOf(0) }
            starts.map { greedy(it).also(::improve) }.minByOrNull(::len)!!
        }
        val out = (head.filter { it !== anchorHead } + best.map { nodes[it] }).toMutableList()
        // o que foi escolhido à mão fica exatamente na ordem escolhida
        val rest = out.filter { it !in head && it !== last }
        val r = (head + rest).toMutableList()
        free.filter { it.pos == null }.forEach { s ->
            val i = r.indexOfLast { it.street == s.street }
            r.add(if (i >= head.size - 1 && i >= 0) i + 1 else r.size, s)
        }
        if (last != null) r += last
        return r
    }
}
