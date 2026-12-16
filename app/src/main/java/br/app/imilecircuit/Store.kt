package br.app.imilecircuit

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lista de entregas capturadas, guardada no celular.
 * Rápida mesmo com centenas de entregas: repetição exata é achada por busca direta (HashMap);
 * a comparação tolerante (Same) só roda entre leituras do MESMO nome.
 */
object Store {
    private const val PREFS = "capturas"
    private val items = mutableListOf<Delivery>()
    private val byKey = HashMap<String, Int>()                 // nome+endereço exatos -> posição
    private val byName = HashMap<String, MutableList<Int>>()   // nome -> posições
    private var loaded = false
    private var packages = 0
    var listener: (() -> Unit)? = null

    private fun key(d: Delivery) = norm(d.name) + "|" + norm(d.raw)

    private fun reindex() {
        byKey.clear(); byName.clear(); packages = 0
        items.forEachIndexed { i, d -> index(i, d) }
        packages = items.sumOf { it.count.coerceAtLeast(1) }
    }

    private fun index(i: Int, d: Delivery) {
        byKey[key(d)] = i
        byName.getOrPut(norm(d.name)) { mutableListOf() }.let { if (i !in it) it += i }
    }

    /** Mesmo número de casa (ou a leitura parcial não tem número nenhum para comparar). */
    private fun sameHouse(a: Delivery, b: Delivery): Boolean {
        val na = Regex("\\d+").find(a.raw)?.value?.trimStart('0')
        val nb = Regex("\\d+").find(b.raw)?.value?.trimStart('0')
        return na == null || nb == null || na == nb
    }

    @Synchronized
    fun all(ctx: Context): List<Delivery> { load(ctx); return items.toList() }

    @Synchronized
    fun size(ctx: Context): Int { load(ctx); return items.size }

    /** Total de pacotes lidos (rápido). */
    @Synchronized
    fun packages(ctx: Context): Int { load(ctx); return packages }

    /** Junta as entregas novas; devolve quantas eram novas. Nunca repete a mesma entrega. */
    @Synchronized
    fun add(ctx: Context, list: List<Delivery>): Int {
        load(ctx)
        var n = 0
        var changed = false
        for (d in list) {
            val k = key(d)
            val exact = byKey[k]
            if (exact != null) {
                // mesma leitura de novo: só atualiza a quantidade, se mudou no app
                if (d.count > 0 && items[exact].count != d.count) { items[exact] = items[exact].copy(count = d.count); changed = true }
                continue
            }
            val nm = norm(d.name)
            val candidates = if (nm.isNotEmpty()) (byName[nm].orEmpty() + byName[""].orEmpty()) else items.indices.toList()
            // leitura parcial x completa do MESMO cliente (mesmo nome e quantidade): junta, ficando com a completa
            val i = candidates.firstOrNull { Same.delivery(items[it], d) }
                ?: candidates.firstOrNull { (items[it].partial || d.partial) && norm(items[it].name) == nm && items[it].count == d.count && sameHouse(items[it], d) }
            if (i == null) {
                items += d; index(items.size - 1, d); n++
            } else {
                items[i] = Same.merge(items[i], d); index(i, items[i]); byKey[k] = i
            }
            changed = true
        }
        if (changed) {
            packages = items.sumOf { it.count.coerceAtLeast(1) }
            save(ctx)
            listener?.invoke()
        }
        return n
    }

    @Synchronized
    fun remove(ctx: Context, index: Int) {
        load(ctx)
        if (index in items.indices) { items.removeAt(index); reindex(); save(ctx) }
    }

    @Synchronized
    fun removeAll(ctx: Context, list: List<Delivery>) {
        load(ctx)
        val keys = list.map { key(it) }.toSet()
        if (items.removeAll { key(it) in keys }) { reindex(); save(ctx) }
    }

    @Synchronized
    fun clear(ctx: Context) { load(ctx); items.clear(); reindex(); save(ctx) }

    private fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val stored = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lista", null)
        val s = stored?.let { Vault.decrypt(it) }
        if (s != null) runCatching {
            val a = JSONArray(s)
            for (k in 0 until a.length()) {
                val o = a.getJSONObject(k)
                items += Delivery(
                    o.optString("name"), o.optString("street"), o.optString("number"), o.optString("comp"),
                    o.optString("district"), o.optString("city"), o.optString("state"), o.optInt("count", 1), o.optString("raw"),
                    o.optBoolean("partial", false), o.optBoolean("ocr", false)
                )
            }
        }
        reindex()
        if (stored != null && !stored.startsWith("v1:")) save(ctx)    // lista antiga sem criptografia: protege agora
    }

    private fun save(ctx: Context) {
        val a = JSONArray()
        items.forEach {
            a.put(JSONObject().put("name", it.name).put("street", it.street).put("number", it.number)
                .put("comp", it.complement).put("district", it.district).put("city", it.city)
                .put("state", it.state).put("count", it.count).put("raw", it.raw).put("partial", it.partial).put("ocr", it.ocr))
        }
        val data = runCatching { Vault.encrypt(a.toString()) }.getOrElse { a.toString() }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lista", data).apply()
    }
}
