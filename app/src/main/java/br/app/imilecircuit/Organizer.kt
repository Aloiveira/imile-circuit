package br.app.imilecircuit

import android.content.Context
import java.text.Normalizer

/**
 * Organizador inteligente (roda no celular, sem internet). Três "agentes" em sequência:
 *
 *  1. NORMALIZADOR — padroniza o endereço: "R." -> "Rua", "Dr." -> "Doutor", acha o número da casa
 *     mesmo misturado com "Quadra 2", "casa 15", "Bl 15 Ap 95", "Torre A"; separa complemento e condomínio.
 *  2. AGRUPADOR — une num só ponto de entrega: mesma rua + mesmo número, ou mesma rua + mesmo condomínio.
 *     Também respeita junções/separações feitas à mão.
 *  3. REVISOR — marca o que merece conferência (sem número, juntado por condomínio, sem tipo de rua).
 */
object Organizer {

    data class Norm(
        val street: String, val skey: String, val number: String, val comp: String,
        val condo: String, val district: String, val city: String, val state: String
    ) {
        val place: String get() = skey.replace(" ", "") + "|" + number
    }

    class Stop(
        val street: String, val number: String, val district: String, val city: String, val state: String,
        val clients: List<Pair<Delivery, Norm>>, val review: String?
    ) {
        val packages: Int get() = clients.sumOf { it.first.count.coerceAtLeast(1) }
        val places: Set<String> get() = clients.map { it.second.place }.toSet()
        val title: String get() = if (number.isNotBlank()) "$street, $number" else street
    }

    // ---------------------------------------------------------------- normalizador

    private fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

    private val TYPES = mapOf(
        "r" to "Rua", "rua" to "Rua", "av" to "Avenida", "avenida" to "Avenida", "est" to "Estrada", "estr" to "Estrada",
        "estrada" to "Estrada", "tv" to "Travessa", "trav" to "Travessa", "travessa" to "Travessa", "al" to "Alameda",
        "alameda" to "Alameda", "pc" to "Praça", "pca" to "Praça", "praca" to "Praça", "rod" to "Rodovia", "rodovia" to "Rodovia",
        "vl" to "Viela", "viela" to "Viela", "lg" to "Largo", "largo" to "Largo", "pq" to "Parque", "beco" to "Beco",
        "passagem" to "Passagem", "ladeira" to "Ladeira", "via" to "Via", "servidao" to "Servidão"
    )
    private val TYPE_NAMES = TYPES.values.map { plain(it) }.toSet()
    private val TITLES = mapOf(
        "dr" to "Doutor", "dra" to "Doutora", "prof" to "Professor", "profa" to "Professora", "cel" to "Coronel",
        "gen" to "General", "pe" to "Padre", "eng" to "Engenheiro", "maj" to "Major", "cap" to "Capitão", "sto" to "Santo",
        "sta" to "Santa", "pres" to "Presidente", "gov" to "Governador", "ten" to "Tenente", "sgt" to "Sargento",
        "mal" to "Marechal", "dep" to "Deputado", "ver" to "Vereador"
    )
    private val COMP = setOf(
        "casa", "cs", "c", "bl", "bloco", "blc", "ap", "apto", "apt", "apartamento", "torre", "t", "quadra", "qd", "q",
        "lote", "lt", "l", "conj", "conjunto", "sala", "sl", "andar", "fundos", "fds", "frente", "sobrado", "kit", "kitnet",
        "box", "loja", "galpao", "unidade", "un", "predio", "edificio", "ed", "residencial", "res", "condominio", "cond",
        "chacara", "sitio", "km"
    )
    private val SMALL = setOf("de", "da", "do", "dos", "das", "e")
    private val CONDO = Regex(
        "\\b(residencial|res\\.?|condom[ií]nio|cond\\.?|edif[ií]cio|ed\\.?|conjunto habitacional|conjunto)\\s+" +
            "([A-Za-zÀ-ú][\\wÀ-ú]*(?:\\s+(?!casa|bl|bloco|ap|apto|apartamento|torre|quadra)[A-Za-zÀ-ú][\\wÀ-ú]*)?)",
        RegexOption.IGNORE_CASE
    )
    private val NUM = Regex("\\d+[A-Za-z]?")

    private fun cap(w: String): String =
        if (w.contains('-')) w.split('-').joinToString("-") { cap(it) }
        else if (w.length <= 3 && w.all { it.isUpperCase() }) w
        else w.take(1).uppercase() + w.drop(1).lowercase()

    fun normalize(ctx: Context, d: Delivery): Norm {
        val original = d.raw.ifBlank { listOf("${d.street} ${d.number} ${d.complement}", d.district, d.city, d.state).joinToString(",") }
        // correção feita à mão vale para sempre (memória)
        val fixed = Memory.correctionFor(ctx, original)
        val raw = fixed ?: original
        val parts = raw.split(Regex("\\s*,\\s*")).map { it.trim() }.filter { it.isNotEmpty() }
        val useParts = fixed != null
        val state = (if (useParts) "" else d.state).ifBlank { parts.lastOrNull() ?: "" }
        val city = (if (useParts) "" else d.city).ifBlank { parts.getOrNull(parts.size - 2) ?: "" }
        val district = (if (useParts) "" else d.district).ifBlank { if (parts.size >= 4) parts[parts.size - 3] else "" }
        val first = if (parts.size >= 4) parts.dropLast(3).joinToString(" ") else parts.take(maxOf(1, parts.size - 2)).joinToString(" ")

        val toks = first.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        val street = mutableListOf<String>()
        var i = 0
        while (i < toks.size) {
            val t = toks[i]; val tl = plain(t).trim('.')
            // "Rua 25 de Março": número seguido de "de" no começo faz parte do nome
            val streetNumber = NUM.matches(t) && street.size <= 1 && plain(toks.getOrNull(i + 1) ?: "") in setOf("de", "do", "da")
            if (NUM.matches(t) && !streetNumber) break
            if (tl in COMP && street.isNotEmpty()) break
            street += t; i++
        }
        var number = ""
        val comp = mutableListOf<String>()
        var afterKeyword = false
        for (t in toks.drop(i)) {
            val tl = plain(t).trim('.', ':')
            when {
                tl in COMP -> { comp += t; afterKeyword = true }
                NUM.matches(t) -> {
                    // número logo depois de "casa/bl/ap/quadra..." é complemento; o primeiro número "solto" é a casa
                    if (!afterKeyword && number.isEmpty()) number = t.trimStart('0').ifEmpty { "0" } else comp += t
                    afterKeyword = false
                }
                else -> { comp += t; afterKeyword = t.length <= 2 }
            }
        }
        val pretty = street.mapIndexed { k, w ->
            val wl = plain(w).trim('.')
            when {
                k == 0 && wl in TYPES -> TYPES.getValue(wl)
                k > 0 && wl in TITLES -> TITLES.getValue(wl)
                k > 0 && wl in SMALL -> wl
                else -> cap(w.trim('.'))
            }
        }.joinToString(" ")
        val condo = (CONDO.find(toks.drop(i).joinToString(" ")) ?: CONDO.find(first))?.groupValues?.get(2)?.let { plain(it).trim() } ?: ""
        // memória: usa o nome completo já conhecido da rua; aprende nomes completos novos
        val rawKey = streetKey(pretty)
        val known = Memory.knownStreet(ctx, rawKey)
        val typed = plain(pretty.substringBefore(' ')) in TYPE_NAMES
        if (known == null && typed) Memory.learnStreet(ctx, rawKey, pretty)
        val finalStreet = known ?: pretty
        return Norm(finalStreet.ifBlank { d.street }, streetKey(finalStreet), number, comp.joinToString(" "), condo, district, city, state)
    }

    private fun streetKey(street: String) = plain(street).replace('-', ' ').split(' ')
        .filter { it.isNotBlank() && it !in SMALL && it !in TYPE_NAMES }.joinToString(" ")

    // ---------------------------------------------------------------- agrupador

    private fun sameStreet(a: Norm, b: Norm): Boolean {
        val x = a.skey.replace(" ", ""); val y = b.skey.replace(" ", "")
        if (x == y) return x.isNotEmpty()
        if (kotlin.math.abs(x.length - y.length) > 4) return false
        return Same.ratio(x, y) >= 0.88
    }

    private fun sameCity(a: Norm, b: Norm) = a.city.isBlank() || b.city.isBlank() || plain(a.city) == plain(b.city)

    fun stops(ctx: Context, list: List<Delivery>): List<Stop> {
        val prefs = ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE)
        val merges = prefs.getStringSet("juntar", emptySet())!!.mapNotNull { it.split("§").takeIf { p -> p.size == 2 } }
        val reviewed = prefs.getStringSet("revisado", emptySet())!!
        val separate = prefs.getStringSet("separar", emptySet())!!

        val norms = list.map { normalize(ctx, it) }
        Memory.save(ctx)
        val parent = IntArray(norms.size) { it }
        fun find(x: Int): Int { var r = x; while (parent[r] != r) { parent[r] = parent[parent[r]]; r = parent[r] }; return r }
        fun union(a: Int, b: Int) { val ra = find(a); val rb = find(b); if (ra != rb) parent[ra] = rb }

        for (i in norms.indices) for (j in 0 until i) {
            val a = norms[i]; val b = norms[j]
            val sameNumber = a.number.isNotEmpty() && a.number == b.number
            val sameCondo = a.condo.isNotEmpty() && b.condo.isNotEmpty() && a.place !in separate && b.place !in separate &&
                Same.ratio(a.condo.replace(" ", ""), b.condo.replace(" ", "")) >= 0.85
            if (!sameNumber && !sameCondo) continue
            if (!sameCity(a, b) || !sameStreet(a, b)) continue
            union(i, j)
        }
        // junções feitas à mão
        if (merges.isNotEmpty()) {
            val byPlace = norms.indices.groupBy { norms[it].place }
            for ((pa, pb) in merges) {
                if (pa in separate || pb in separate) continue
                val ia = byPlace[pa]?.firstOrNull() ?: continue
                val ib = byPlace[pb]?.firstOrNull() ?: continue
                byPlace[pa]!!.forEach { union(it, ia) }
                byPlace[pb]!!.forEach { union(it, ia) }
                union(ia, ib)
            }
        }

        val groups = norms.indices.groupBy { find(it) }.values
        return groups.map { idx ->
            val clients = idx.map { list[it] to norms[it] }
            // número representativo: o que tem mais pacotes no grupo
            val number = clients.filter { it.second.number.isNotEmpty() }
                .groupBy { it.second.number }.maxByOrNull { (_, v) -> v.sumOf { it.first.count.coerceAtLeast(1) } }?.key ?: ""
            val rep = clients.firstOrNull { it.second.number == number }?.second ?: clients[0].second
            val ok = clients.all { clientKey(it.first) in reviewed }
            Stop(rep.street, number, rep.district, rep.city, rep.state, clients, if (ok) null else review(clients, rep, number))
        }.sortedWith(compareBy({ plain(it.district) }, { plain(it.street) }, { it.number.filter(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE }))
    }

    // ---------------------------------------------------------------- revisor

    private fun review(clients: List<Pair<Delivery, Norm>>, rep: Norm, number: String): String? {
        val numbers = clients.map { it.second.number }.filter { it.isNotEmpty() }.distinct()
        return when {
            clients.any { it.first.partial } -> "Endereço não lido por inteiro — confira"
            number.isEmpty() -> "Sem número da casa — confira"
            numbers.size > 1 -> "Juntado por condomínio (nº ${numbers.joinToString(" e ")})"
            plain(rep.street.substringBefore(' ')) !in TYPE_NAMES -> "Confira o tipo da rua (Rua, Avenida…)"
            else -> null
        }
    }

    // ---------------------------------------------------------------- ajustes à mão

    fun merge(ctx: Context, a: Stop, b: Stop) {
        val p = ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE)
        val set = p.getStringSet("juntar", emptySet())!!.toMutableSet()
        val sep = p.getStringSet("separar", emptySet())!!.toMutableSet()
        val pa = a.places.first(); val pb = b.places.first()
        set += "$pa§$pb"
        sep -= a.places; sep -= b.places
        p.edit().putStringSet("juntar", set).putStringSet("separar", sep).apply()
    }

    // ---------------------------------------------------------------- sugestões para você confirmar

    data class Suggestion(val a: Stop, val b: Stop, val why: String)

    /**
     * Pares que PARECEM ser o mesmo lugar, mas não são certos o bastante para juntar sozinho:
     *  - mesmo número e rua parecida (escrita diferente: "Est. Pirajussara" x "Estrada Pirajussara-Valo Velho");
     *  - mesma rua e número quase igual (provável erro de leitura: 162 x 152).
     * Você confirma "Juntar" ou "Não"; a resposta fica guardada.
     */
    fun suggestions(ctx: Context, stops: List<Stop>): List<Suggestion> {
        val rejected = ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE).getStringSet("nao_juntar", emptySet())!!
        val out = mutableListOf<Pair<Suggestion, Double>>()
        val keyed = stops.map { st -> st to st.clients.first().second }
        for (i in keyed.indices) for (j in 0 until i) {
            val (sa, na) = keyed[i]; val (sb, nb) = keyed[j]
            if (pairKey(sa, sb) in rejected) continue
            if (!sameCity(na, nb)) continue
            val x = na.skey.replace(" ", ""); val y = nb.skey.replace(" ", "")
            if (x.isEmpty() || y.isEmpty()) continue
            val streetR = if (x == y) 1.0 else Same.ratio(x, y)
            val containsStreet = x.length >= 6 && y.length >= 6 && (x.contains(y) || y.contains(x))
            when {
                sa.number.isNotEmpty() && sa.number == sb.number && (streetR in 0.6..0.879 || containsStreet) && streetR < 0.88 ->
                    out += Suggestion(sa, sb, "Mesmo número, rua escrita diferente") to streetR
                streetR >= 0.88 && sa.number.isNotEmpty() && sb.number.isNotEmpty() && sa.number != sb.number &&
                    sa.number.length == sb.number.length && Same.ratio(sa.number, sb.number) >= 0.66 ->
                    out += Suggestion(sa, sb, "Mesma rua, número quase igual (pode ser erro de leitura)") to streetR - 0.1
            }
        }
        return out.sortedByDescending { it.second }.map { it.first }.take(8)
    }

    private fun pairKey(a: Stop, b: Stop) = listOf(a.places.minOrNull() ?: "", b.places.minOrNull() ?: "").sorted().joinToString("§")

    /** "Não é a mesma parada": não sugere mais este par. */
    fun reject(ctx: Context, a: Stop, b: Stop) {
        val p = ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE)
        val set = p.getStringSet("nao_juntar", emptySet())!!.toMutableSet().apply { add(pairKey(a, b)) }
        p.edit().putStringSet("nao_juntar", set).apply()
    }

    fun clientKey(d: Delivery) = norm(d.name) + "|" + norm(d.raw)

    /** "Está certo": a parada sai da lista de revisão na hora (e continua assim nas próximas leituras). */
    fun markReviewed(ctx: Context, st: Stop) {
        val p = ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE)
        val set = p.getStringSet("revisado", emptySet())!!.toMutableSet().apply { addAll(st.clients.map { clientKey(it.first) }) }
        p.edit().putStringSet("revisado", set).apply()
    }

    /** Corrige o endereço de uma parada (rua e número). Vale para todos os clientes dela e fica na memória. */
    fun correct(ctx: Context, st: Stop, street: String, number: String) {
        markReviewed(ctx, st)
        st.clients.forEach { (d, n) ->
            val original = d.raw.ifBlank { listOf("${d.street} ${d.number} ${d.complement}", d.district, d.city, d.state).joinToString(",") }
            val first = listOf(street.trim(), number.trim(), n.comp).filter { it.isNotBlank() }.joinToString(" ")
            Memory.correct(ctx, original, listOf(first, n.district, n.city, n.state).joinToString(","))
        }
    }

    /** Separa a parada: cada número volta a ser uma parada própria (desfaz condomínio e junções à mão). */
    fun separate(ctx: Context, s: Stop) {
        val p = ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE)
        val set = p.getStringSet("juntar", emptySet())!!.filterNot { m -> s.places.any { m.contains(it) } }.toSet()
        val sep = p.getStringSet("separar", emptySet())!!.toMutableSet().apply { addAll(s.places) }
        p.edit().putStringSet("juntar", set).putStringSet("separar", sep).apply()
    }
}
