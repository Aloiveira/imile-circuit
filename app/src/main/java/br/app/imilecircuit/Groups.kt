package br.app.imilecircuit

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Rota montada em grupos: circule as paradas do 1º grupo, do 2º… Cada grupo sai inteiro, na sequência. */
object Groups {
    /** [stops] na ordem; as [pins] primeiras foram escolhidas uma a uma (1ª, 2ª, 3ª…) e não mudam de lugar. */
    class Group(val stops: List<Organizer.Stop>, val pins: Int = 0) {
        fun without(s: Collection<Organizer.Stop>): Group {
            val gone = s.toHashSet(); return Group(stops.filter { it !in gone }, stops.take(pins).count { it !in gone })
        }
        fun plus(s: Collection<Organizer.Stop>) = Group((stops + s).distinct(), pins)
        /** Dá o próximo número à parada (entra no grupo, se ainda não estava). */
        fun pin(s: Organizer.Stop): Group { val g = without(listOf(s)); return Group(g.stops.take(g.pins) + s + g.stops.drop(g.pins), g.pins + 1) }
        fun isPinned(s: Organizer.Stop) = stops.indexOf(s).let { it in 0 until pins }
    }

    /** O ponto está dentro do desenho? [xy] = x0,y0,x1,y1…; fecha sozinho. */
    fun inside(x: Float, y: Float, xy: FloatArray): Boolean {
        val n = xy.size / 2; if (n < 3) return false
        var hit = false; var j = n - 1
        for (i in 0 until n) {
            val xi = xy[2 * i]; val yi = xy[2 * i + 1]; val xj = xy[2 * j]; val yj = xy[2 * j + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) hit = !hit
            j = i
        }
        return hit
    }

    /**
     * Ordem final: a primeira fixa, os grupos em sequência, as que sobraram e a última fixa. Nenhuma parada fica de fora.
     * Cada grupo começa perto de onde o anterior terminou. [fit] = encaixa as que sobraram ENTRE os grupos; senão, vão para o fim.
     */
    fun order(all: List<Organizer.Stop>, groups: List<Group>, first: Organizer.Stop?, last: Organizer.Stop?, fit: Boolean): List<Organizer.Stop> {
        val known = all.toHashSet()
        val gs = groups.map { g -> g.without(g.stops.filter { it !in known }) }.filter { it.stops.isNotEmpty() }
        val inGroup = gs.flatMap { it.stops }.toHashSet()
        val head = first?.takeIf { it in known && it !in inGroup }
        val tail = last?.takeIf { it in known && it !in inGroup && it !== head }
        val left = all.filter { it !in inGroup && it !== head && it !== tail }

        val blocks = ArrayList<List<Organizer.Stop>>()
        var from = head?.takeIf { it.pos != null }
        for (g in gs) {
            val a = from
            val r = Route.optimize(g.stops, listOfNotNull(a) + g.stops.take(g.pins)).filter { it !== a }
            blocks += r; from = r.lastOrNull { it.pos != null } ?: from
        }
        val placed = left.filter { it.pos != null }; val lost = left.filter { it.pos == null }
        val gaps = Array(blocks.size + 1) { ArrayList<Organizer.Stop>() }       // gaps[k] = depois do grupo k
        fun end(k: Int) = blocks.take(k + 1).flatten().lastOrNull { it.pos != null } ?: head?.takeIf { it.pos != null }
        fun start(k: Int) = blocks.drop(k + 1).flatten().firstOrNull { it.pos != null } ?: tail?.takeIf { it.pos != null }
        val ends = blocks.indices.map { end(it) to start(it) }
        placed.forEach { s ->
            val k = if (!fit || blocks.isEmpty()) blocks.size - 1 else blocks.indices.minByOrNull { k ->
                val (e, b) = ends[k]; val p = s.pos!!
                (e?.let { Route.meters(it.pos!!, p) } ?: 0.0) + (b?.let { Route.meters(p, it.pos!!) - (e?.let { x -> Route.meters(x.pos!!, it.pos!!) } ?: 0.0) } ?: 0.0)
            }!!
            gaps[maxOf(k, 0)] += s
        }
        val out = ArrayList<Organizer.Stop>(); if (head != null) out += head
        fun fill(k: Int) {
            if (gaps[k].isEmpty()) return
            val e = out.lastOrNull { it.pos != null }; val b = ends.getOrNull(k)?.second ?: tail?.takeIf { it.pos != null }
            out += Route.optimize(gaps[k], listOfNotNull(e), b).filter { it !== e && it !== b }
        }
        blocks.forEachIndexed { k, b -> out += b; fill(k) }
        if (blocks.isEmpty()) fill(0)
        out += lost; if (tail != null) out += tail
        return out
    }

    // rascunho: sobrevive a trocar de tema, sair da tela ou fechar o app
    private const val PREFS = "grupos"
    fun save(ctx: Context, listId: String, groups: List<Group>) {
        val a = JSONArray(); groups.forEach { g -> a.put(JSONObject().put("ids", JSONArray(g.stops.map { it.id })).put("fixas", g.pins)) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("rascunho", JSONObject().put("lista", listId).put("grupos", a).toString()).apply()
    }
    fun load(ctx: Context, listId: String, stops: List<Organizer.Stop>): List<Group> = runCatching {
        val o = JSONObject(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("rascunho", null) ?: return emptyList())
        if (o.optString("lista") != listId) return emptyList()
        val by = stops.associateBy { it.id }; val a = o.getJSONArray("grupos"); val used = HashSet<Organizer.Stop>()
        (0 until a.length()).map { i ->
            val g = a.getJSONObject(i); val ids = g.getJSONArray("ids"); val fixed = g.optInt("fixas")
            val l = (0 until ids.length()).map { by[ids.getString(it)] }
            Group(l.filterNotNull().filter { used.add(it) }, l.take(fixed).count { it != null })
        }.filter { it.stops.isNotEmpty() }
    }.getOrDefault(emptyList())
}
