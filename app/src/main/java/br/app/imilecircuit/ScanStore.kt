package br.app.imilecircuit

import android.content.Context
import org.json.JSONObject

/**
 * Bipagem: quantos pacotes de cada cliente já foram bipados e quais códigos de barras pertencem a quem.
 * Os códigos aprendidos valem para as próximas bipagens (o mesmo código cai direto no cliente) e são apagados depois de um mês.
 * Fica criptografado no aparelho.
 */
object ScanStore {
    private const val PREFS = "bipagem"
    private var loaded = false
    private val codeToClient = HashMap<String, String>()   // código -> chave do cliente
    private val codeDay = HashMap<String, Long>()          // código -> dia em que foi visto pela última vez
    private val scannedCodes = LinkedHashMap<String, String>()   // código já bipado nesta lista -> chave do cliente
    private val count = HashMap<String, Int>()             // chave do cliente -> pacotes bipados

    private val PACKAGE = Regex("\\d{10,16}")
    /**
     * A etiqueta tem o número do pacote (QR e código de barras, iguais) e outro código bem mais comprido.
     * Vale sempre o número do pacote, para o mesmo pacote não contar duas vezes; null = só apareceu outro código.
     */
    fun packageCode(codes: List<String>): String? = codes.map { it.trim() }.firstOrNull { PACKAGE.matches(it) }

    fun clientKey(d: Delivery) = norm(d.name) + "|" + norm(d.raw)

    @Synchronized private fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("dados", null) ?: return
        runCatching {
            val o = JSONObject(Vault.decrypt(raw) ?: return)
            o.optJSONObject("codigos")?.let { c -> c.keys().forEach { codeToClient[it] = c.getString(it) } }
            o.optJSONObject("codigos_dia")?.let { c -> c.keys().forEach { codeDay[it] = c.optLong(it) } }
            o.optJSONObject("bipados")?.let { c -> c.keys().forEach { scannedCodes[it] = c.getString(it) } }
            o.optJSONObject("contagem")?.let { c -> c.keys().forEach { count[it] = c.getInt(it) } }
        }
        expire()
    }

    private const val KEEP = 30      // dias; cada pacote tem um código só, então um código velho não volta
    private fun today() = System.currentTimeMillis() / 86_400_000L
    /** Esquece os códigos antigos, menos os da lista atual. */
    private fun expire() {
        val now = today(); codeToClient.keys.forEach { codeDay.putIfAbsent(it, now) }
        codeToClient.keys.removeAll { it !in scannedCodes && now - codeDay.getValue(it) > KEEP }
        codeDay.keys.retainAll(codeToClient.keys)
    }

    @Synchronized private fun save(ctx: Context) {
        val o = JSONObject()
            .put("codigos", JSONObject(codeToClient as Map<*, *>))
            .put("codigos_dia", JSONObject(codeDay as Map<*, *>))
            .put("bipados", JSONObject(scannedCodes as Map<*, *>))
            .put("contagem", JSONObject(count as Map<*, *>))
            .toString()
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("dados", runCatching { Vault.encrypt(o) }.getOrElse { o }).apply()
    }

    @Synchronized fun clientForCode(ctx: Context, code: String): String? { load(ctx); return codeToClient[code] }
    @Synchronized fun alreadyScanned(ctx: Context, code: String): Boolean { load(ctx); return code in scannedCodes }
    @Synchronized fun scannedFor(ctx: Context, key: String): Int { load(ctx); return count[key] ?: 0 }
    @Synchronized fun totalScanned(ctx: Context): Int { load(ctx); return count.values.sum() }

    /** Registra um pacote bipado. code pode ser vazio (etiqueta sem código legível). */
    @Synchronized fun register(ctx: Context, key: String, code: String) {
        load(ctx)
        last = Triple(key, code, codeToClient[code])
        if (code.isNotEmpty()) { codeToClient[code] = key; codeDay[code] = today(); scannedCodes[code] = key }
        count[key] = (count[key] ?: 0) + 1
        save(ctx)
    }

    private var last: Triple<String, String, String?>? = null      // último bipe: cliente, código e de quem o código era antes
    /** Desfaz só o último bipe; se o código foi aprendido nele, é esquecido. Falso = não há o que desfazer. */
    @Synchronized fun undo(ctx: Context): Boolean {
        load(ctx); val (key, code, before) = last ?: return false; last = null
        if (code.isNotEmpty()) { scannedCodes.remove(code); if (before != null) codeToClient[code] = before else { codeToClient.remove(code); codeDay.remove(code) } }
        put(key, (count[key] ?: 0) - 1); save(ctx); return true
    }
    private fun put(key: String, n: Int) { if (n > 0) count[key] = n else count.remove(key) }

    /** Quantidade marcada à mão. Ao diminuir, os últimos códigos deste cliente podem ser bipados de novo. */
    @Synchronized fun setCount(ctx: Context, key: String, n: Int) {
        load(ctx); last = null; put(key, n)
        val codes = scannedCodes.filterValues { it == key }.keys.toList(); codes.drop(n.coerceAtLeast(0)).forEach { scannedCodes.remove(it) }
        save(ctx)
    }

    /** Andamento da rota: cada cliente conta no máximo o esperado, para um pacote a mais não esconder outro que falta. */
    class Progress(val done: Int, val total: Int, val extra: Int) { val missing: Int get() = total - done }
    fun progress(ctx: Context, stops: List<Organizer.Stop>): Progress {
        val total = stops.sumOf { it.packages }
        return Progress(total - stops.sumOf { missing(ctx, it) }, total, stops.sumOf { extra(ctx, it) })
    }
    private fun left(ctx: Context, st: Organizer.Stop) = st.clients.groupBy { clientKey(it.first) }.map { (k, l) -> l.sumOf { it.first.qty } - scannedFor(ctx, k) }
    fun missing(ctx: Context, st: Organizer.Stop): Int = left(ctx, st).sumOf { it.coerceAtLeast(0) }
    fun extra(ctx: Context, st: Organizer.Stop): Int = left(ctx, st).sumOf { (-it).coerceAtLeast(0) }

    /** O endereço foi lido melhor: a contagem e os códigos passam para a chave nova. */
    @Synchronized fun rename(ctx: Context, old: String, new: String) {
        load(ctx); last = null
        if (old !in count && old !in codeToClient.values) return
        count.remove(old)?.let { count[new] = (count[new] ?: 0) + it }
        listOf(codeToClient, scannedCodes).forEach { m -> m.keys.toList().forEach { k -> if (m[k] == old) m[k] = new } }
        save(ctx)
    }

    /** Parada removida da lista: a contagem dela sai junto. */
    @Synchronized fun forget(ctx: Context, keys: List<String>) {
        load(ctx); last = null; keys.forEach { count.remove(it) }; scannedCodes.values.removeAll(keys.toSet()); save(ctx)
    }

    /** Zera a bipagem da lista atual (os códigos aprendidos continuam). */
    @Synchronized fun resetRound(ctx: Context) { load(ctx); last = null; scannedCodes.clear(); count.clear(); expire(); save(ctx) }
}
