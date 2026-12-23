package br.app.imilecircuit

import android.content.Context
import org.json.JSONObject

/**
 * Memória da região: o PackRota aprende com o seu uso e acerta mais a cada dia.
 *  - Ruas: guarda o nome completo de cada rua já vista ("Rua Francisco Caminhoa") e corrige
 *    leituras incompletas ou com erro de digitação ("vitoriano de oliveira" -> "Rua Vitoriano de Oliveira").
 *  - Correções: quando você corrige um endereço à mão, a correção vale para sempre.
 *  - Condomínios: as junções feitas à mão já ficam salvas pelo Organizador (e entram na contagem aqui).
 */
object Memory {
    private const val PREFS = "memoria"
    private var loaded = false
    private val streets = HashMap<String, String>()        // chave da rua (sem espaços) -> nome bonito
    private val corrections = HashMap<String, String>()    // endereço original normalizado -> endereço corrigido
    private var dirty = false
    /** Muda sempre que a memória muda: o cache do Organizador só vale para a mesma geração. */
    @Volatile var gen = 0; private set

    @Synchronized
    private fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        runCatching { JSONObject(p.getString("ruas", "{}")!!).let { o -> o.keys().forEach { streets[it] = o.getString(it) } } }
        runCatching {
            val raw = p.getString("correcoes", null)
            if (raw != null) JSONObject(Vault.decrypt(raw) ?: "{}").let { o -> o.keys().forEach { corrections[it] = o.getString(it) } }
        }
    }

    @Synchronized
    fun save(ctx: Context) {
        if (!dirty) return
        dirty = false
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val c = JSONObject().apply { corrections.forEach { (k, v) -> put(k, v) } }.toString()
        p.edit()
            .putString("ruas", JSONObject().apply { streets.forEach { (k, v) -> put(k, v) } }.toString())
            .putString("correcoes", runCatching { Vault.encrypt(c) }.getOrElse { c })
            .apply()
    }

    // ---------------- ruas

    /** Devolve o nome conhecido da rua (corrige digitação e tipo faltando) ou null se não conhece. */
    @Synchronized
    fun knownStreet(ctx: Context, skey: String): String? {
        load(ctx)
        val k = skey.replace(" ", "")
        if (k.length < 4) return null
        streets[k]?.let { return it }
        // parecida (erro de digitação): só compara com ruas de tamanho e início parecidos
        var best: String? = null; var bestR = 0.0
        for ((key, name) in streets) {
            if (kotlin.math.abs(key.length - k.length) > 3 || key[0] != k[0]) continue
            val r = Same.ratio(key, k)
            if (r > bestR) { bestR = r; best = name }
        }
        return if (bestR >= 0.86) best else null
    }

    /** Aprende o nome de uma rua (só nomes completos, com tipo: Rua, Avenida, Estrada...). */
    @Synchronized
    fun learnStreet(ctx: Context, skey: String, pretty: String) {
        load(ctx)
        val k = skey.replace(" ", "")
        if (k.length < 4) return
        if (streets[k] != pretty) { streets[k] = pretty; dirty = true; gen++ }
    }

    // ---------------- correções

    @Synchronized
    fun correctionFor(ctx: Context, raw: String): String? { load(ctx); return corrections[norm(raw)] }

    @Synchronized
    fun correct(ctx: Context, raw: String, fixed: String) {
        load(ctx); corrections[norm(raw)] = fixed; dirty = true; gen++; save(ctx); Organizer.invalidate()
    }

    // ---------------- painel

    data class Stats(val streets: Int, val corrections: Int, val merges: Int)

    /** Para o usuário conferir: nomes de ruas aprendidas. */
    @Synchronized
    fun streetList(ctx: Context): List<String> { load(ctx); return streets.values.distinct().sortedBy { norm(it) } }

    /** Para o usuário conferir: (endereço lido -> endereço corrigido). */
    @Synchronized
    fun correctionList(ctx: Context): List<Pair<String, String>> { load(ctx); return corrections.map { it.key to it.value.split('\t').filter { p -> p.isNotBlank() }.joinToString(", ") }.sortedBy { it.second } }

    @Synchronized
    fun stats(ctx: Context): Stats {
        load(ctx)
        val merges = ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE).getStringSet("juntar", emptySet())!!.size
        return Stats(streets.size, corrections.size, merges)
    }

    @Synchronized
    fun reload() { loaded = false; streets.clear(); corrections.clear(); dirty = false; gen++ }

    @Synchronized
    fun clear(ctx: Context) {
        load(ctx)
        streets.clear(); corrections.clear(); dirty = false; gen++
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE).edit().clear().apply()
        Organizer.invalidate()      // por último: antes disso a tela podia montar a lista com as junções antigas
    }
}
