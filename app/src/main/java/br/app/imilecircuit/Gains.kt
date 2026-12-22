package br.app.imilecircuit

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Ganhos por dia. Cada entrega conta no dia em que foi LIDA; abrir a lista de ontem não conta de novo hoje.
 * Rotas diferentes do mesmo dia somam, e a mesma entrega lida de novo (lista recomeçada) conta uma vez só.
 */
object Gains {
    private const val KEEP = 10      // dias com o detalhe das rotas; os totais ficam no histórico
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("config", Context.MODE_PRIVATE)
    private fun read(ctx: Context, k: String) = runCatching { JSONObject(prefs(ctx).getString(k, "{}")!!) }.getOrDefault(JSONObject())
    private fun id(s: String) = Integer.toHexString(s.hashCode())

    @Synchronized
    fun record(ctx: Context, stops: List<Organizer.Stop>, listId: String) {
        val routes = read(ctx, "rotas"); val hist = read(ctx, "historico")
        val clearedUntil = prefs(ctx).getString("ganhos_limpos_ate", "") ?: ""
        val before = routes.toString() + hist.toString()
        val byDay = HashMap<String, JSONObject>()      // dia -> (entrega -> [pacotes, parada, nome, foi por foto])
        for (st in stops) {
            val place = id(st.title + "|" + st.city)
            for ((d, n) in st.clients) {
                if (d.day.isEmpty() || d.day <= clearedUntil) continue
                val o = byDay.getOrPut(d.day) { JSONObject() }
                val k = id(Organizer.clientKey(d))
                o.put(k, JSONArray().put(maxOf(o.optJSONArray(k)?.optInt(0) ?: 0, d.count.coerceAtLeast(1))).put(place).put(id(norm(d.name) + "|" + n.number)).put(d.ocr || d.partial))
            }
        }
        val days = byDay.keys + routes.keys().asSequence().filter { routes.optJSONObject(it)?.has(listId) == true }
        for (day in days) {
            val r = routes.optJSONObject(day) ?: JSONObject()
            val now = byDay[day]
            if (now == null) r.remove(listId) else r.put(listId, now)
            val (packs, places) = union(r, listId)
            if (packs == 0) { routes.remove(day); hist.remove(day) }
            else {
                routes.put(day, r)
                val old = hist.optJSONObject(day)
                hist.put(day, JSONObject().put("pac", packs).put("paradas", places).apply { old?.optDouble("valor", 0.0)?.takeIf { it > 0 }?.let { put("valor", it) } })
            }
        }
        routes.keys().asSequence().sortedDescending().toList().drop(KEEP).forEach { routes.remove(it) }
        hist.keys().asSequence().sortedDescending().toList().drop(400).forEach { hist.remove(it) }
        if (routes.toString() + hist.toString() != before)
            prefs(ctx).edit().putString("rotas", routes.toString()).putString("historico", hist.toString()).apply()
    }

    /** "Limpar histórico": apaga os dias anteriores e mantém hoje inteiro (todas as rotas). */
    @Synchronized
    fun clearBefore(ctx: Context, today: String, yesterday: String) {
        val routes = read(ctx, "rotas"); val hist = read(ctx, "historico")
        listOf(routes, hist).forEach { o -> o.keys().asSequence().toList().filter { it != today }.forEach { k -> o.remove(k) } }
        prefs(ctx).edit().putString("rotas", routes.toString()).putString("historico", hist.toString()).putString("ganhos_limpos_ate", yesterday).apply()
    }

    /** Parada removida à mão: sai de todas as listas do dia em que foi lida. */
    @Synchronized
    fun forget(ctx: Context, list: List<Delivery>) {
        val routes = read(ctx, "rotas")
        for (d in list) routes.optJSONObject(d.day)?.let { r -> r.keys().forEach { l -> r.optJSONObject(l)?.remove(id(Organizer.clientKey(d))) } }
        prefs(ctx).edit().putString("rotas", routes.toString()).apply()
    }

    /**
     * Soma as listas do dia sem repetir entrega. O endereço lido por foto pode sair escrito diferente a cada leitura,
     * então, entre listas, uma leitura por foto é a mesma entrega se o nome (que é exato) e o número da casa já apareceram em outra lista. Vale também para endereço incompleto.
     */
    private fun union(r: JSONObject, current: String): Pair<Int, Int> {
        class E(val list: String, val key: String, val count: Int, val place: String, val name: String, val photo: Boolean)
        val all = r.keys().asSequence().toList().sortedWith(compareBy({ it == current }, { it })).flatMap { l ->
            val o = r.getJSONObject(l)
            o.keys().asSequence().toList().mapNotNull { k -> o.optJSONArray(k)?.let { E(l, k, it.optInt(0), it.optString(1), it.optString(2), it.optBoolean(3)) } }
        }
        val packs = HashMap<String, Int>(); val places = HashMap<String, String>(); val names = HashMap<String, MutableSet<String>>()
        for (e in all.sortedBy { it.photo }) {      // as leituras diretas primeiro
            if (e.photo && e.key !in packs && names[e.name].orEmpty().any { it != e.list }) continue
            packs[e.key] = maxOf(packs[e.key] ?: 0, e.count); places[e.key] = e.place; names.getOrPut(e.name) { HashSet() } += e.list
        }
        return packs.values.sum() to places.values.toSet().size
    }

    fun packages(ctx: Context, day: String): Int = read(ctx, "historico").optJSONObject(day)?.optInt("pac") ?: 0
}
