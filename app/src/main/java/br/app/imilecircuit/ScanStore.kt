package br.app.imilecircuit

import android.content.Context
import org.json.JSONObject

/**
 * Bipagem: quantos pacotes de cada cliente já foram bipados e quais códigos de barras pertencem a quem.
 * Os códigos aprendidos valem para as próximas bipagens (o mesmo código cai direto no cliente).
 * Fica criptografado no celular.
 */
object ScanStore {
    private const val PREFS = "bipagem"
    private var loaded = false
    private val codeToClient = HashMap<String, String>()   // código -> chave do cliente
    private val scannedCodes = HashMap<String, String>()   // código já bipado nesta lista -> chave do cliente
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
            o.optJSONObject("bipados")?.let { c -> c.keys().forEach { scannedCodes[it] = c.getString(it) } }
            o.optJSONObject("contagem")?.let { c -> c.keys().forEach { count[it] = c.getInt(it) } }
        }
    }

    @Synchronized private fun save(ctx: Context) {
        val o = JSONObject()
            .put("codigos", JSONObject(codeToClient as Map<*, *>))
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
        if (code.isNotEmpty()) { codeToClient[code] = key; scannedCodes[code] = key }
        count[key] = (count[key] ?: 0) + 1
        save(ctx)
    }

    /** O endereço foi lido melhor: a contagem e os códigos passam para a chave nova. */
    @Synchronized fun rename(ctx: Context, old: String, new: String) {
        load(ctx)
        if (old !in count && old !in codeToClient.values) return
        count.remove(old)?.let { count[new] = (count[new] ?: 0) + it }
        listOf(codeToClient, scannedCodes).forEach { m -> m.keys.toList().forEach { k -> if (m[k] == old) m[k] = new } }
        save(ctx)
    }

    /** Parada removida da lista: a contagem dela sai junto. */
    @Synchronized fun forget(ctx: Context, keys: List<String>) {
        load(ctx); keys.forEach { count.remove(it) }; scannedCodes.values.removeAll(keys.toSet()); save(ctx)
    }

    /** Zera a bipagem da lista atual (os códigos aprendidos continuam). */
    @Synchronized fun resetRound(ctx: Context) { load(ctx); scannedCodes.clear(); count.clear(); save(ctx) }
}
