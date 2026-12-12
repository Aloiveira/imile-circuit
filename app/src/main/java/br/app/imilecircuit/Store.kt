package br.app.imilecircuit

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Lista de entregas capturadas, guardada no celular. */
object Store {
    private const val PREFS = "capturas"
    private val items = mutableListOf<Delivery>()
    private var loaded = false
    var listener: (() -> Unit)? = null

    @Synchronized
    fun all(ctx: Context): List<Delivery> { load(ctx); return items.toList() }

    /** Junta as entregas novas; devolve quantas eram novas. */
    @Synchronized
    fun add(ctx: Context, list: List<Delivery>): Int {
        load(ctx)
        var n = 0
        for (d in list) {
            val i = items.indexOfFirst { it.key == d.key }
            if (i < 0) { items += d; n++ }
            else if (items[i].name.isBlank() && d.name.isNotBlank()) items[i] = items[i].copy(name = d.name, count = d.count)
        }
        if (list.isNotEmpty()) save(ctx)
        listener?.invoke()
        return n
    }

    @Synchronized
    fun remove(ctx: Context, index: Int) { load(ctx); if (index in items.indices) { items.removeAt(index); save(ctx) } }

    @Synchronized
    fun clear(ctx: Context) { items.clear(); save(ctx) }

    private fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lista", null) ?: return
        runCatching {
            val a = JSONArray(s)
            for (k in 0 until a.length()) {
                val o = a.getJSONObject(k)
                items += Delivery(
                    o.optString("name"), o.optString("street"), o.optString("number"), o.optString("comp"),
                    o.optString("district"), o.optString("city"), o.optString("state"), o.optInt("count", 1), o.optString("raw")
                )
            }
        }
    }

    private fun save(ctx: Context) {
        val a = JSONArray()
        items.forEach {
            a.put(JSONObject().put("name", it.name).put("street", it.street).put("number", it.number)
                .put("comp", it.complement).put("district", it.district).put("city", it.city)
                .put("state", it.state).put("count", it.count).put("raw", it.raw))
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lista", a.toString()).apply()
    }
}
