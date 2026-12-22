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
    /** Posições das entregas vistas na leitura atual: a conferência do total usa só estas, não as que já estavam guardadas. */
    private val seen = HashSet<Int>()
    /** Identifica a lista atual: "Começar lista nova" troca, e a próxima rota do dia soma nos ganhos. */
    private var listId = ""
    @Synchronized fun listId(ctx: Context): String { load(ctx); return listId }
    private fun today() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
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
        val na = AddressParser.house(a.raw).second; val nb = AddressParser.house(b.raw).second
        return na.isEmpty() || nb.isEmpty() || na == nb
    }

    @Synchronized
    fun all(ctx: Context): List<Delivery> { load(ctx); return items.toList() }

    @Synchronized
    fun size(ctx: Context): Int { load(ctx); return items.size }

    /** Total de pacotes lidos (rápido). */
    @Synchronized
    fun packages(ctx: Context): Int { load(ctx); return packages }

    /** Começa uma leitura nova: zera a contagem, sem apagar nada da lista. */
    @Synchronized
    fun beginRead() { seen.clear(); reading = true }

    /** Fim da leitura: grava o que faltar. */
    @Synchronized
    fun endRead(ctx: Context) { reading = false; if (unsaved) save(ctx) }

    // criptografar a lista a cada página deixava a leitura lenta: durante a leitura, grava no máximo a cada 3 s
    private var reading = false
    private var unsaved = false
    private var savedAt = 0L

    /** Entregas (cards) vistas na leitura atual. */
    @Synchronized
    fun seenSize(): Int = seen.size

    @Synchronized
    fun seenItems(): List<Delivery> = seen.sorted().map { items[it] }

    /** Pacotes das entregas vistas na leitura atual. */
    @Synchronized
    fun seenPackages(): Int = seen.sumOf { items[it].count.coerceAtLeast(1) }

    /** Junta as entregas novas; devolve quantas eram novas. Nunca repete a mesma entrega. [mark]: conta na leitura atual. */
    @Synchronized
    fun add(ctx: Context, list: List<Delivery>, mark: Boolean = false, passive: Boolean = false): Int {
        load(ctx)
        var n = 0
        var changed = false
        for (d in list) {
            val k = key(d)
            if (passive && k in removed) continue      // você removeu: só volta se pedir uma leitura nova
            val exact = byKey[k]
            if (exact != null) {
                if (mark) seen += exact
                // mesma leitura de novo: só atualiza a quantidade, se mudou no app
                if (d.count > 0 && items[exact].count != d.count) { items[exact] = items[exact].copy(count = d.count); changed = true }
                continue
            }
            val nm = norm(d.name)
            val candidates = if (nm.isNotEmpty()) (byName[nm].orEmpty() + byName[""].orEmpty()) else items.indices.toList()
            // leitura parcial x completa do MESMO cliente (mesmo nome e quantidade): junta, ficando com a completa
            val i = candidates.filter { Same.delivery(items[it], d) }.maxByOrNull { Same.ratio(norm(items[it].raw), norm(d.raw)) }      // a mais parecida, não a primeira
                ?: candidates.firstOrNull { (items[it].ocr || d.ocr) && (items[it].partial || d.partial) && norm(items[it].name) == nm && items[it].count == d.count && sameHouse(items[it], d) }
            if (i == null) {
                items += d.copy(day = today()); index(items.size - 1, d); n++
                if (mark) seen += items.size - 1
            } else {
                if (mark) seen += i
                val was = key(items[i])
                items[i] = Same.merge(items[i], d).copy(day = items[i].day, manual = items[i].manual)
                if (key(items[i]) != was) ScanStore.rename(ctx, was, key(items[i]))      // o que já foi bipado continua dele
                index(i, items[i]); byKey[k] = i
            }
            changed = true
        }
        if (changed) {
            packages = items.sumOf { it.count.coerceAtLeast(1) }
            if (reading && System.currentTimeMillis() - savedAt < 3000) unsaved = true else save(ctx)
            listener?.invoke()
        }
        return n
    }

    /** Ajusta à mão a quantidade de pacotes de um cliente; 0 volta para a quantidade lida. */
    @Synchronized
    fun setManual(ctx: Context, d: Delivery, n: Int) {
        load(ctx)
        val i = byKey[key(d)] ?: return
        items[i] = items[i].copy(manual = if (n == items[i].count.coerceAtLeast(1)) 0 else n.coerceIn(0, 999)); save(ctx)
    }

    // guardado (criptografado) no celular: se o sistema fechar o app, o que você removeu não volta sozinho
    private val removed = HashSet<String>()
    private fun saveRemoved(ctx: Context) { runCatching { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("removidas", if (removed.isEmpty()) null else Vault.encrypt(JSONArray(removed.toList()).toString())).apply() } }
    private fun seenKeys() = seen.map { key(items[it]) }
    private fun restoreSeen(keys: List<String>) { seen.clear(); keys.forEach { k -> byKey[k]?.let { seen += it } } }

    @Synchronized
    fun remove(ctx: Context, index: Int) {
        load(ctx)
        if (index in items.indices) { val k = seenKeys(); items.removeAt(index); reindex(); restoreSeen(k); save(ctx) }
    }

    @Synchronized
    fun removeAll(ctx: Context, list: List<Delivery>) {
        load(ctx)
        val keys = list.map { key(it) }.toSet()
        removed += keys; saveRemoved(ctx)
        val k = seenKeys()
        if (items.removeAll { key(it) in keys }) { reindex(); restoreSeen(k); save(ctx) }
    }

    @Synchronized
    fun clear(ctx: Context) { load(ctx); seen.clear(); removed.clear(); saveRemoved(ctx); items.clear(); listId = newId(); reindex(); save(ctx) }
    private fun newId() = System.currentTimeMillis().toString(36)

    private fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        listId = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lista_id", null) ?: newId()
        val stored = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lista", null)
        val s = stored?.let { Vault.decrypt(it) }
        if (s != null) runCatching {
            val a = JSONArray(s)
            for (k in 0 until a.length()) {
                val o = a.getJSONObject(k)
                items += Delivery(
                    o.optString("name"), o.optString("street"), o.optString("number"), o.optString("comp"),
                    o.optString("district"), o.optString("city"), o.optString("state"), o.optInt("count", 1), o.optString("raw"),
                    o.optBoolean("partial", false), o.optBoolean("ocr", false),
                    o.optString("day").ifBlank { today() }, o.optInt("manual", 0)
                )
            }
        }
        reindex()
        runCatching { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("removidas", null)?.let { Vault.decrypt(it) }?.let { r -> val a = JSONArray(r); for (k in 0 until a.length()) removed += a.getString(k) } }
        // lista de versão antiga (sem criptografia, sem dia ou sem identificador): grava já no formato novo
        if (s != null && (!stored.startsWith("v1:") || !ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("lista_id"))) save(ctx)
    }

    private fun save(ctx: Context) {
        unsaved = false; savedAt = System.currentTimeMillis()
        val a = JSONArray()
        items.forEach {
            a.put(JSONObject().put("name", it.name).put("street", it.street).put("number", it.number)
                .put("comp", it.complement).put("district", it.district).put("city", it.city)
                .put("state", it.state).put("count", it.count).put("raw", it.raw).put("partial", it.partial).put("ocr", it.ocr).put("day", it.day).put("manual", it.manual))
        }
        val data = runCatching { Vault.encrypt(a.toString()) }.getOrElse { a.toString() }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lista", data).putString("lista_id", listId).apply()
    }
}
