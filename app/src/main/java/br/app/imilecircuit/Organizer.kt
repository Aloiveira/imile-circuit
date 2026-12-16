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
        val condo: String, val district: String, val city: String, val state: String,
        val suggest: String = ""      // "rua|número|complemento" sugerido quando o número vem antes da rua (só com sua confirmação)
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

    private val NOT_DISTRICT = setOf("rua", "r", "avenida", "av", "estrada", "travessa", "casa", "apto", "ap", "apartamento", "bloco", "bl",
        "caso", "atenda", "jogar", "portao", "fundos", "frente", "entregar", "deixar", "por", "cima", "lote", "quadra")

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

    // cache: cada endereço é arrumado uma vez só (a lista inteira não é refeita a cada toque)
    private val cache = HashMap<String, Norm>()
    @Synchronized fun invalidate() { cache.clear(); aliases = null }

    // ---------------------------------------------------------------- bairros iguais (você junta, o app aprende)
    @Volatile private var aliases: org.json.JSONObject? = null
    private fun aliasMap(ctx: Context): org.json.JSONObject = aliases ?: runCatching {
        org.json.JSONObject(ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE).getString("bairros_iguais", "{}")!!)
    }.getOrDefault(org.json.JSONObject()).also { aliases = it }

    /** Nome do bairro depois das junções que você fez ("Jardim Leônidas" -> "Jardim Leônidas Moreira"). */
    fun canonicalDistrict(ctx: Context, d: String): String = if (d.isBlank()) d else aliasMap(ctx).optString(norm(d), d)

    /** Lista de junções de bairro: (bairro juntado, bairro que ficou). */
    fun districtMerges(ctx: Context): List<Pair<String, String>> {
        val o = aliasMap(ctx); val shown = o.optJSONObject("_nomes") ?: org.json.JSONObject()
        return o.keys().asSequence().filter { it != "_nomes" }.map { (shown.optString(it, it)) to o.getString(it) }.toList().sortedBy { it.second }
    }

    fun mergeDistrict(ctx: Context, from: String, to: String) {
        val p = ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE)
        val o = runCatching { org.json.JSONObject(p.getString("bairros_iguais", "{}")!!) }.getOrDefault(org.json.JSONObject())
        val names = o.optJSONObject("_nomes") ?: org.json.JSONObject()
        val target = o.optString(norm(to), to)
        // quem já apontava para "from" passa a apontar para o novo nome
        o.keys().asSequence().toList().filter { it != "_nomes" && o.optString(it) == from }.forEach { o.put(it, target) }
        o.put(norm(from), target); names.put(norm(from), from); o.put("_nomes", names)
        p.edit().putString("bairros_iguais", o.toString()).apply()
        invalidate()
    }

    fun unmergeDistrict(ctx: Context, from: String) {
        val p = ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE)
        val o = runCatching { org.json.JSONObject(p.getString("bairros_iguais", "{}")!!) }.getOrDefault(org.json.JSONObject())
        o.remove(norm(from)); o.optJSONObject("_nomes")?.remove(norm(from))
        p.edit().putString("bairros_iguais", o.toString()).apply()
        invalidate()
    }

    fun normalize(ctx: Context, d: Delivery): Norm {
        val original = d.raw.ifBlank { listOf("${d.street} ${d.number} ${d.complement}", d.district, d.city, d.state).joinToString(",") }
        val fixed = Memory.correctionFor(ctx, original)
        val ck = Memory.gen.toString() + "\u0000" + original + "\u0000" + (fixed ?: "") + "\u0000" + d.street + "|" + d.district + "|" + d.city + "|" + d.state
        synchronized(this) { cache[ck] }?.let { return it }
        val n = normalizeNow(ctx, d, original, fixed)
        synchronized(this) { if (cache.size > 5000) cache.clear(); cache[ck] = n }
        return n
    }

    private fun normalizeNow(ctx: Context, d: Delivery, original: String, fixed: String?): Norm {
        val raw = fixed ?: original
        val parts = raw.split(Regex("\\s*,\\s*")).map { it.trim() }.filter { it.isNotEmpty() }
        val useParts = fixed != null
        val state = (if (useParts) "" else d.state).ifBlank { parts.lastOrNull() ?: "" }
        // marca-d'água lida junto (leitura por foto): bairro e cidade não têm números
        val city = Clean.place((if (useParts) "" else d.city).ifBlank { parts.getOrNull(parts.size - 2) ?: "" })
        val district = Clean.place((if (useParts) "" else d.district).ifBlank { if (parts.size >= 4) parts[parts.size - 3] else "" })
        val first0 = if (parts.size >= 4) parts.dropLast(3).joinToString(" ") else parts.take(maxOf(1, parts.size - 2)).joinToString(" ")
        val first = if (useParts) first0 else Clean.first(first0)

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
        fun prettyOf(ws: List<String>) = ws.mapIndexed { k, w ->
            val wl = plain(w).trim('.')
            when {
                k == 0 && wl in TYPES -> TYPES.getValue(wl)
                k > 0 && wl in TITLES -> TITLES.getValue(wl)
                k > 0 && wl in SMALL -> wl
                else -> cap(w.trim('.'))
            }
        }.joinToString(" ")
        val pretty = prettyOf(street)
        val condo = (CONDO.find(toks.drop(i).joinToString(" ")) ?: CONDO.find(first))?.groupValues?.get(2)?.let { plain(it).trim() } ?: ""
        // memória: usa o nome completo já conhecido da rua; aprende nomes completos novos
        val rawKey = streetKey(pretty)
        val known = Memory.knownStreet(ctx, rawKey)
        val typed = plain(pretty.substringBefore(' ')) in TYPE_NAMES
        if (known == null && typed) Memory.learnStreet(ctx, rawKey, pretty)
        val finalStreet = known ?: pretty
        // "1900, Estrada Pirajussara…": não muda nada sozinho, só sugere (você confirma na parada)
        var suggest = ""
        if (toks.size >= 3 && NUM.matches(toks[0]) && plain(toks[1]).trim('.') in TYPES) {
            val ws = toks.drop(1).takeWhile { !NUM.matches(it) && plain(it).trim('.') !in COMP }
            var name = prettyOf(ws); var used = ws.size
            for (k in ws.size downTo 2) {
                val kn = Memory.knownStreet(ctx, streetKey(prettyOf(ws.take(k))))
                if (kn != null) { name = kn; used = k; break }
            }
            val rest = (ws.drop(used) + toks.drop(1 + ws.size)).joinToString(" ")
            suggest = name + "|" + toks[0].trimStart('0').ifEmpty { "0" } + "|" + rest
        }
        return Norm(finalStreet.ifBlank { d.street }, streetKey(finalStreet), number, comp.joinToString(" "), condo, canonicalDistrict(ctx, district), city, state, suggest)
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

    // rua + número é o que importa; cidade só separa quando as duas estão limpas e são bem diferentes
    private fun sameCity(a: Norm, b: Norm): Boolean {
        val x = plain(a.city).filter { it.isLetter() }; val y = plain(b.city).filter { it.isLetter() }
        return x.length < 4 || y.length < 4 || x == y || Same.ratio(x, y) >= 0.75
    }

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

        // só compara quem tem chance: mesmo número, ou os dois com condomínio (resultado igual, muito mais rápido)
        for (bucket in norms.indices.filter { norms[it].number.isNotEmpty() }.groupBy { norms[it].number }.values) {
            for (x in bucket.indices) for (y in 0 until x) {
                val i = bucket[x]; val j = bucket[y]
                if (find(i) == find(j)) continue
                if (sameCity(norms[i], norms[j]) && sameStreet(norms[i], norms[j])) union(i, j)
            }
        }
        val withCondo = norms.indices.filter { norms[it].condo.isNotEmpty() && norms[it].place !in separate }
        for (x in withCondo.indices) for (y in 0 until x) {
            val i = withCondo[x]; val j = withCondo[y]
            val a = norms[i]; val b = norms[j]
            if (find(i) == find(j)) continue
            if (Same.ratio(a.condo.replace(" ", ""), b.condo.replace(" ", "")) < 0.85) continue
            if (sameCity(a, b) && sameStreet(a, b)) union(i, j)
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

        // bairro confiável: sem lixo, sem cara de rua/observação, e que se repete na lista (ou já é conhecido)
        val districtCount = norms.groupingBy { plain(it.district).trim() }.eachCount()
        val known = districtMerges(ctx).flatMap { listOf(plain(it.first), plain(it.second)) }.toSet()
        fun trusted(d: String): String {
            val k = plain(d).trim(); if (k.isEmpty()) return ""
            val w = k.split(' ').filter { it.isNotEmpty() }
            if (w.size > 5 || w.any { it in NOT_DISTRICT } || d.any { it.isDigit() }) return ""
            return if ((districtCount[k] ?: 0) >= 2 || k in known) d else ""
        }
        // cidade e estado: os mais comuns da lista (a maioria vem certa da leitura direta)
        val cityMain = norms.map { it.city }.filter { it.length >= 3 }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: ""
        val stateMain = norms.map { it.state }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: ""

        val groups = norms.indices.groupBy { find(it) }.values
        return groups.map { idx ->
            val clients = idx.map { list[it] to norms[it] }
            // número representativo: o que tem mais pacotes no grupo
            val number = clients.filter { it.second.number.isNotEmpty() }
                .groupBy { it.second.number }.maxByOrNull { (_, v) -> v.sumOf { it.first.count.coerceAtLeast(1) } }?.key ?: ""
            val rep = clients.firstOrNull { it.second.number == number }?.second ?: clients[0].second
            val ok = clients.all { clientKey(it.first) in reviewed }
            val dist = clients.map { trusted(it.second.district) }.firstOrNull { it.isNotEmpty() } ?: ""
            val city = rep.city.takeIf { it.isNotBlank() && Same.ratio(plain(it).filter(Char::isLetter), plain(cityMain).filter(Char::isLetter)) >= 0.75 } ?: cityMain.ifBlank { rep.city }
            val uf = stateMain.ifBlank { rep.state }
            Stop(rep.street, number, dist, city, uf, clients, if (ok) null else review(clients, rep, number))
        }.sortedWith(compareBy({ plain(it.district) }, { plain(it.street) }, { it.number.filter(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE }))
    }

    // ---------------------------------------------------------------- revisor

    private fun review(clients: List<Pair<Delivery, Norm>>, rep: Norm, number: String): String? {
        val numbers = clients.map { it.second.number }.filter { it.isNotEmpty() }.distinct()
        return when {
            clients.any { it.first.partial } -> "Endereço não lido por inteiro — confira"
            clients.any { it.second.suggest.isNotEmpty() } -> "Número antes do nome da rua — confira a sugestão"
            clients.any { (d, n) -> d.ocr && suspiciousNumber(n.number) } -> "Número lido por foto pode estar errado — confira"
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
    /** Número que costuma sair de erro de leitura por foto: 1 dígito, começa com 0, ou comprido demais. */
    private fun suspiciousNumber(n: String): Boolean {
        val d = n.filter(Char::isDigit)
        return n.isNotEmpty() && n != "S/N" && (d.length <= 1 || d.startsWith("0") || d.length >= 5)
    }

    fun suggestions(ctx: Context, stops: List<Stop>): List<Suggestion> {
        val rejected = ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE).getStringSet("nao_juntar", emptySet())!!
        val separated = ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE).getStringSet("separar", emptySet())!!
        val out = mutableListOf<Pair<Suggestion, Double>>()
        val keyed = stops.map { st -> st to st.clients.first().second }
        // só pares com chance: mesmo número (regra 1) ou rua começando igual (regra 2)
        val pairs = HashSet<Long>()
        fun addBuckets(groups: Collection<List<Int>>) { for (g in groups) for (x in g.indices) for (y in 0 until x) {
            val i = maxOf(g[x], g[y]); val j = minOf(g[x], g[y]); pairs += i.toLong() * 100000 + j } }
        addBuckets(keyed.indices.filter { keyed[it].first.number.isNotEmpty() }.groupBy { keyed[it].first.number }.values)
        addBuckets(keyed.indices.groupBy { keyed[it].second.skey.replace(" ", "").take(3) }.filterKeys { it.length == 3 }.values)
        for (pk in pairs.sorted()) {
            val i = (pk / 100000).toInt(); val j = (pk % 100000).toInt()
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
                // mesma rua e mesmo número que não juntaram sozinhos (descrição/bairro diferentes)
                streetR >= 0.88 && sa.number.isNotEmpty() && sa.number.equals(sb.number, true) && (sa.places + sb.places).none { it in separated } ->
                    out += Suggestion(sa, sb, "Mesma rua e mesmo número, descrição diferente") to 1.2
                // "10" e "10D", "60" e "60B": mesmo número com letra
                streetR >= 0.88 && sa.number.isNotEmpty() && sb.number.isNotEmpty() && !sa.number.equals(sb.number, true) &&
                    sa.number.filter(Char::isDigit) == sb.number.filter(Char::isDigit) ->
                    out += Suggestion(sa, sb, "Mesmo número, com letra diferente") to 1.1
                streetR >= 0.88 && sa.number.isNotEmpty() && sb.number.isNotEmpty() && sa.number != sb.number &&
                    sa.number.length == sb.number.length && Same.ratio(sa.number, sb.number) >= 0.66 ->
                    out += Suggestion(sa, sb, "Mesma rua, número quase igual (pode ser erro de leitura)") to streetR - 0.1
                // leitura por foto que perdeu dígitos: "2" e "124", "33" e "333"
                streetR >= 0.88 && sa.number.isNotEmpty() && sb.number.isNotEmpty() && sa.number != sb.number &&
                    (sa.clients + sb.clients).any { it.first.ocr } &&
                    (sa.number.endsWith(sb.number) || sb.number.endsWith(sa.number) || sa.number.startsWith(sb.number) || sb.number.startsWith(sa.number)) ->
                    out += Suggestion(sa, sb, "Número parecido, um deles lido por foto — pode ser o mesmo") to streetR - 0.2
            }
        }
        return out.sortedByDescending { it.second }.map { it.first }.take(20)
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
            val comp = if (n.suggest.isNotEmpty()) n.suggest.split('|').getOrElse(2) { "" } else n.comp
            val first = listOf(street.trim(), number.trim(), comp).filter { it.isNotBlank() }.joinToString(" ")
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
