package br.app.imilecircuit

import android.content.Context
import java.text.Normalizer

/**
 * Organizador inteligente (roda no celular, sem internet). Três "agentes" em sequência:
 *
 *  1. NORMALIZADOR — padroniza o endereço: "R." -> "Rua", "Dr." -> "Doutor", acha o número da casa
 *     mesmo misturado com "Quadra 2", "casa 15", "Bl 15 Ap 95", "Torre A"; separa complemento e condomínio.
 *  2. AGRUPADOR — une num só ponto de entrega: mesma rua + mesmo número. Mesmo condomínio com outro número vira pergunta.
 *     Também respeita junções/separações feitas à mão.
 *  3. REVISOR — marca o que merece conferência (sem número, juntado por condomínio, sem tipo de rua).
 */
object Organizer {

    data class Norm(
        val street: String, val skey: String, val number: String, val comp: String,
        val condo: String, val district: String, val city: String, val state: String,
        val suggest: String = "",     // "rua|número|complemento" sugerido quando o número vem antes da rua (só com sua confirmação)
        val own: String = "",         // sem número: resumo do endereço inteiro, para "Rua X casa 1" não ser o mesmo lugar que "Rua X casa 9"
        val bare: String = ""         // rua como foi lida, quando foi a memória que completou o tipo ("São João" -> "Rua São João")
    ) {
        /** Identifica o lugar: rua, número e tipo (Rua, Avenida…), para juntar ou separar um sem arrastar o outro. */
        val place: String get() = if (number.isEmpty() && own.isNotEmpty()) plainPlace + "|" + (kind ?: "") + "|#" + own else kindPlace
        /** Sem o resumo: jeito como as junções de paradas sem número eram guardadas até a 9.2. */
        val kindPlace: String get() = plainPlace + (kind?.let { "|$it" } ?: "")
        val plainPlace: String get() = skey.replace(" ", "") + "|" + number      // formato das versões antigas
        val kind: String? get() = typeOf(street)
    }

    class Stop(
        val street: String, val number: String, val district: String, val city: String, val state: String,
        val clients: List<Pair<Delivery, Norm>>, val review: String?
    ) {
        val packages: Int get() = clients.sumOf { it.first.qty }
        val places: Set<String> get() = clients.map { it.second.place }.toSet()
        /** CEP quando é certo; [ceps] = os possíveis quando há dúvida (vazio = rua fora da lista). */
        var cep: Int? = null
        var ceps: Set<Int> = emptySet()
        /** Posição aproximada (latitude, longitude) pela lista do IBGE; null = não achada. */
        var pos: Pair<Double, Double>? = null
        val cepText: String get() = cep?.let { "%08d".format(it).let { c -> c.take(5) + "-" + c.drop(5) } } ?: ""
        /** Identifica a parada na ordem da rota, mesmo que a lista seja refeita. */
        val id: String get() = if (number.isNotEmpty()) places.minOrNull()!! else clientKey(clients[0].first)
        val title: String get() = if (number.isNotBlank()) "$street, $number" else street
    }

    // ---------------------------------------------------------------- normalizador

    private fun plain(s: String) = AddressParser.plain(s)

    private val NOT_DISTRICT = setOf("rua", "r", "avenida", "av", "estrada", "travessa", "casa", "apto", "ap", "apartamento", "bloco", "bl",
        "caso", "atenda", "jogar", "portao", "fundos", "frente", "entregar", "deixar", "por", "cima", "lote", "quadra")

    private val TYPES = AddressParser.TYPES
    private val TYPE_NAMES = TYPES.values.map { plain(it) }.toSet()
    internal val TITLES = mapOf(
        "dr" to "Doutor", "dra" to "Doutora", "prof" to "Professor", "profa" to "Professora", "cel" to "Coronel",
        "gen" to "General", "pe" to "Padre", "eng" to "Engenheiro", "maj" to "Major", "cap" to "Capitão", "sto" to "Santo",
        "sta" to "Santa", "pres" to "Presidente", "gov" to "Governador", "ten" to "Tenente", "sgt" to "Sargento",
        "mal" to "Marechal", "dep" to "Deputado", "ver" to "Vereador"
    )
    private val COMP = AddressParser.COMP
    private val SMALL = AddressParser.SMALL
    private val CONDO = Regex(
        "\\b(residencial|res\\.?|condom[ií]nio|cond\\.?|edif[ií]cio|ed\\.?|conjunto habitacional|conjunto)\\s+" +
            "([A-Za-zÀ-ú][\\wÀ-ú]*(?:\\s+(?!casa|bl|bloco|ap|apto|apartamento|torre|quadra)[A-Za-zÀ-ú][\\wÀ-ú]*)?)",
        RegexOption.IGNORE_CASE
    )
    private val CONDO_NOT_NAME = setOf("casa", "bl", "bloco", "ap", "apto", "apartamento", "torre", "quadra")

    private fun cap(w: String): String =
        if (w.contains('-')) w.split('-').joinToString("-") { cap(it) }
        else if (w.all { it.isUpperCase() } && (w.length <= 3 || w.all { it in "IVXLC" })) w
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
        val ck = Memory.gen.toString() + "\u0000" + original + "\u0000" + (fixed ?: "") + "\u0000" + d.street + "|" + d.district + "|" + d.city + "|" + d.state + "|" + d.ocr
        synchronized(this) { cache[ck] }?.let { return it }
        val n = normalizeNow(ctx, d, original, fixed)
        synchronized(this) { if (cache.size > 5000) cache.clear(); cache[ck] = n }
        return n
    }

    private fun normalizeNow(ctx: Context, d: Delivery, original: String, fixed: String?): Norm {
        val raw = fixed ?: original
        // corrigido por você: rua, número, complemento, bairro, cidade e estado em campos separados
        val typedByUser = fixed?.split('\t')?.takeIf { it.size == 6 }
        val parts = typedByUser?.let { listOf(it.take(3).joinToString(" "), it[3], it[4], it[5]) }
            ?: raw.split(Regex("\\s*,\\s*")).map { it.trim() }.filter { it.isNotEmpty() }
        val useParts = fixed != null
        val state = (if (useParts) "" else d.state).ifBlank { parts.lastOrNull() ?: "" }
        // marca-d'água lida junto (leitura por foto): bairro e cidade não têm números
        val city = Clean.place((if (useParts) "" else d.city).ifBlank { parts.getOrNull(parts.size - 2) ?: "" })
        val district = Clean.place((if (useParts) "" else d.district).ifBlank { if (parts.size >= 4) parts[parts.size - 3] else "" })
        val first0 = if (parts.size >= 4) parts.dropLast(3).joinToString(" ") else parts.take(maxOf(1, parts.size - 2)).joinToString(" ")
        val first = if (useParts) first0 else Clean.first(first0)
        val toks = AddressParser.words(first)
        val parsed = AddressParser.parse(first)
        val street = typedByUser?.get(0)?.split(' ')?.filter { it.isNotEmpty() } ?: parsed.street
        val number = typedByUser?.get(1)?.let { AddressParser.cleanNumber(it.trim()) } ?: parsed.number
        val comp = typedByUser?.get(2)?.split(' ')?.filter { it.isNotEmpty() } ?: parsed.comp
        fun prettyOf(ws: List<String>) = ws.mapIndexed { k, w ->
            val wl = plain(w).trim('.')
            when {
                k == 0 && wl in TYPES -> TYPES.getValue(wl)
                wl in TITLES -> TITLES.getValue(wl)
                k > 0 && wl in SMALL && k < ws.size - 1 -> wl
                else -> cap(w.trim('.'))
            }
        }.joinToString(" ")
        val pretty = prettyOf(street)
        val condo = (CONDO.find(comp.joinToString(" ")) ?: CONDO.find(first))?.groupValues?.get(2)?.let { plain(it).trim() }
            // "Condomínio Bloco 2": "bloco" não é nome de condomínio
            ?.takeUnless { c -> c.split(' ').all { it in CONDO_NOT_NAME || it.length == 1 } } ?: ""
        // memória: usa o nome completo já conhecido da rua; aprende nomes completos novos
        val rawKey = streetKey(pretty)
        val known = Memory.knownStreet(ctx, rawKey)
        val typed = plain(pretty.substringBefore(' ')) in TYPE_NAMES
        // só aprende do texto exato ou do que você corrigiu, nunca de foto; entre duas escritas iguais, fica a com acentos
        fun accents(x: String) = java.text.Normalizer.normalize(x, java.text.Normalizer.Form.NFD).length - x.length
        if (typed && (!d.ocr || fixed != null) && (known == null || streetKey(known) != rawKey || (sameType(known, pretty) && accents(pretty) > accents(known))))
            Memory.learnStreet(ctx, rawKey, pretty)
        // a memória completa e arruma a escrita, mas nunca troca o tipo (Avenida -> Rua), nem uma rua lida
        // direto por outra parecida, nem o que você corrigiu à mão
        val useKnown = known != null && fixed == null && (d.ocr || streetKey(known) == rawKey) && (!typed || sameType(known, pretty))
        val finalStreet = if (useKnown) known!! else pretty
        // "1900, Estrada Pirajussara…": não muda nada sozinho, só sugere (você confirma na parada)
        var suggest = ""
        if (toks.size >= 3 && AddressParser.isNumber(toks[0]) && plain(toks[1]).trim('.') in TYPES) {
            val ws = toks.drop(1).takeWhile { !AddressParser.isNumber(it) && plain(it).trim('.') !in COMP }
            var name = prettyOf(ws); var used = ws.size
            for (k in ws.size downTo 2) {
                val kn = Memory.knownStreet(ctx, streetKey(prettyOf(ws.take(k))))
                if (kn != null) { name = kn; used = k; break }
            }
            val rest = (ws.drop(used) + toks.drop(1 + ws.size)).joinToString(" ")
            suggest = name + "|" + toks[0].trimStart('0').ifEmpty { "0" } + "|" + rest
        }
        val own = if (number.isEmpty()) norm(raw).ifBlank { norm(d.name) }.let { "%08x".format(it.hashCode()) } else ""
        val bare = if (useKnown && !typed && typeOf(finalStreet) != null) pretty else ""
        return Norm(finalStreet.ifBlank { d.street }, streetKey(finalStreet), if (finalStreet.isBlank() && suggest.isNotEmpty()) "" else number,      // "326, Rua X": sem repetir o 326
             comp.joinToString(" "), condo, canonicalDistrict(ctx, district), city, state, suggest, own, bare)
    }

    private fun streetKey(street: String): String {
        val all = plain(street).replace('-', ' ').split(' ').filter { it.isNotBlank() }
        // só a primeira palavra é tipo: "Rua Parque do Sol" não é "Rua do Sol"
        val w = if (all.size > 1 && all[0] in TYPE_NAMES) all.drop(1) else all
        return w.filter { it !in SMALL }.ifEmpty { w }.joinToString(" ")
    }

    private fun kindPair(key: String, a: String?, b: String?) = key + "|" + listOf(a ?: "", b ?: "").sorted().joinToString("|")
    private fun typeOf(street: String) = plain(street.substringBefore(' ')).takeIf { it in TYPE_NAMES }
    /** Falso só quando os dois têm tipo escrito e são diferentes (Rua x Avenida). */
    private fun sameType(a: String, b: String): Boolean { val x = typeOf(a); val y = typeOf(b); return x == null || y == null || x == y }

    // ---------------------------------------------------------------- agrupador

    /** Só o mesmo nome junta sozinho; nome parecido vira pergunta. [sameKinds]: ruas em que você já disse que Rua/Estrada/Avenida é a mesma. */
    private fun sameStreet(a: Norm, b: Norm, sameKinds: Set<String>): Boolean {
        val x = a.skey.replace(" ", ""); val y = b.skey.replace(" ", "")
        return x.isNotEmpty() && x == y && (sameType(a.street, b.street) || kindPair(x, a.kind, b.kind) in sameKinds)
    }

    // rua + número é o que importa; cidade só separa quando as duas estão limpas e são bem diferentes
    private fun sameCity(a: Norm, b: Norm): Boolean {
        val x = plain(a.city).filter { it.isLetter() }; val y = plain(b.city).filter { it.isLetter() }
        return x.length < 4 || y.length < 4 || x == y || Same.ratio(x, y) >= 0.75
    }

    /**
     * Confere a rua na lista oficial: se com esse nome só existe a Estrada, "Rua X" e "X" viram "Estrada X".
     * Se existem as duas (Rua e Avenida São João), não mexe: o app pergunta. O que você corrigiu à mão nunca muda.
     */
    private fun official(ctx: Context, n: Norm, d: Delivery): Norm {
        val num = n.number.filter(Char::isDigit).toIntOrNull()
        if (n.skey.isBlank() || Memory.correctionFor(ctx, original(d)) != null) return n
        val all = Streets.find(ctx, n.skey, n.city)
        if (all.isEmpty()) {
            if (n.suggest.isNotEmpty()) return n
            val s = Streets.similar(ctx, n.skey, n.city, num) ?: return n
            val name = Memory.knownStreet(ctx, streetKey(s.type + " " + s.name))?.takeIf { streetKey(it).replace(" ", "") == s.key } ?: (s.type + " " + s.name)
            return n.copy(suggest = "$name|${n.number}|${n.comp}")
        }
        val fits = all.filter { num == null || it.plausible(num) }
        if (fits.isEmpty() || fits.any { plain(it.type) == n.kind }) return n
        val district = Streets.keyOf(plain(n.district))
        val one = fits.takeIf { all.map { s -> s.type }.distinct().size == 1 }?.first()
            ?: fits.takeIf { n.kind == null }?.filter { s -> district.length > 3 && s.hoods.any { Streets.keyOf(it) == district } }?.singleOrNull() ?: return n
        return n.copy(street = one.type + " " + if (n.kind != null) n.street.substringAfter(' ') else n.street)
    }

    /** CEP e posição de cada parada. Rua repetida na cidade: vale a que fica perto do resto da rota, se for bem mais perto. */
    private fun locate(ctx: Context, stops: List<Stop>) {
        class Opt(val cep: Int, val pos: Pair<Double, Double>?, val street: Streets.Street, val gap: Int)
        val opts = stops.map { st ->
            val num = st.number.filter(Char::isDigit).toIntOrNull(); val kind = typeOf(st.street)
            val all = Streets.find(ctx, streetKey(st.street), st.city).filter { kind == null || plain(it.type) == kind }
            val hood = Streets.keyOf(plain(st.district))
            val near = all.filter { s -> hood.length > 3 && s.hoods.any { Streets.keyOf(it) == hood } }.ifEmpty { all }
            near.flatMap { s -> s.ceps(num).map { Opt(it, s.place(it, num), s, s.gap(it, num)) } }
        }
        val sure = opts.filter { it.size == 1 }.mapNotNull { it[0].pos }
        fun mid(v: List<Double>) = v.sorted()[v.size / 2]
        val center = if (sure.size < 3) null else mid(sure.map { it.first }) to mid(sure.map { it.second })
        stops.forEachIndexed { i, st ->
            val o = opts[i]; st.ceps = o.map { it.cep }.toSet()
            val byDist = o.filter { it.pos != null }.sortedBy { x -> center?.let { Route.meters(it, x.pos!!) } ?: 0.0 }
            val pick = when {
                o.size == 1 -> o[0]
                center == null || byDist.isEmpty() -> null
                byDist.size == 1 || Route.meters(center, byDist[1].pos!!) > 2 * Route.meters(center, byDist[0].pos!!) + 1500 -> byDist[0]
                else -> null
            }
            st.cep = pick?.cep?.takeIf { it > 0 }; if (pick != null) st.ceps = setOf(pick.cep)
            if (0 in st.ceps) st.ceps = emptySet()      // 0 = CEP desconhecido: pode ser qualquer um, então não tira a parada da rota
            // dúvida só entre dois trechos da mesma rua: vale o que tem uma casa conhecida mais perto desse número
            st.pos = (pick ?: byDist.firstOrNull()?.let { a -> byDist.filter { it.street === a.street }.minByOrNull { it.gap } })?.pos
        }
    }

    /** A memória só completa "São João" para "Rua São João" se a lista não tiver Rua E Avenida São João com esse número. */
    private fun untype(norms: List<Norm>, sameKinds: Set<String>): List<Norm> {
        if (norms.none { it.bare.isNotEmpty() }) return norms
        fun key(n: Norm) = n.skey.replace(" ", "") + "|" + n.number
        val read = norms.filter { it.bare.isEmpty() && it.kind != null }.groupBy { key(it) }.mapValues { (_, v) -> v.map { it.kind }.distinct() }
        return norms.map { n ->
            val k = if (n.bare.isEmpty()) emptyList() else read[key(n)].orEmpty(); val s = n.skey.replace(" ", "")
            if (k.any { a -> k.any { b -> a != b && kindPair(s, a, b) !in sameKinds } }) n.copy(street = n.bare, skey = streetKey(n.bare), bare = "") else n
        }
    }

    private fun original(d: Delivery) = d.raw.ifBlank { listOf("${d.street} ${d.number} ${d.complement}", d.district, d.city, d.state).joinToString(",") }

    fun stops(ctx: Context, list: List<Delivery>): List<Stop> {
        val prefs = ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE)
        val merges = prefs.getStringSet("juntar", emptySet())!!.mapNotNull { it.split("§").takeIf { p -> p.size == 2 } }
        val reviewed = prefs.getStringSet("revisado", emptySet())!!
        val separate = prefs.getStringSet("separar", emptySet())!!
        val sameKinds = prefs.getStringSet("tipo_igual", emptySet())!!

        // se aprendeu rua nova, repete: o resultado não depende da ordem da lista
        val gen = Memory.gen
        val norms = list.map { normalize(ctx, it) }.let { n -> if (Memory.gen == gen) n else list.map { normalize(ctx, it) } }
            .let { untype(it, sameKinds) }.mapIndexed { i, n -> official(ctx, n, list[i]) }
        fun split(n: Norm) = n.place in separate || n.plainPlace in separate
        Memory.save(ctx)
        val parent = IntArray(norms.size) { it }
        fun find(x: Int): Int { var r = x; while (parent[r] != r) { parent[r] = parent[parent[r]]; r = parent[r] }; return r }
        fun union(a: Int, b: Int) { val ra = find(a); val rb = find(b); if (ra != rb) parent[ra] = rb }

        // só compara quem tem chance: mesmo número, ou os dois com condomínio (resultado igual, muito mais rápido)
        for (bucket in norms.indices.filter { norms[it].number.isNotEmpty() }.groupBy { norms[it].number }.values) {
            // "São João, 100" sem tipo, com Rua E Avenida São João 100 na lista: não dá para saber qual é, então pergunta
            val kinds = bucket.groupBy { norms[it].skey.replace(" ", "") }.mapValues { (_, v) -> v.mapNotNull { norms[it].kind }.toSet() }
            fun unclear(i: Int, j: Int): Boolean {
                val k = kinds[norms[i].skey.replace(" ", "")].orEmpty().toList()
                return (norms[i].kind == null) != (norms[j].kind == null) && k.size > 1 && k.any { p -> k.any { q -> p != q && kindPair(norms[i].skey.replace(" ", ""), p, q) !in sameKinds } }
            }
            for (x in bucket.indices) for (y in 0 until x) {
                val i = bucket[x]; val j = bucket[y]
                if (find(i) == find(j) || unclear(i, j)) continue
                // separado por você: grafias diferentes não voltam a se juntar sozinhas
                if (norms[i].place != norms[j].place && (split(norms[i]) || split(norms[j]))) continue
                if (sameCity(norms[i], norms[j]) && sameStreet(norms[i], norms[j], sameKinds)) union(i, j)
            }
        }
        // sem número: só junta se o endereço inteiro for idêntico
        norms.indices.filter { norms[it].number.isEmpty() && !list[it].partial && list[it].raw.isNotBlank() }.groupBy { norm(list[it].raw) }.values.forEach { g -> g.drop(1).forEach { union(it, g[0]) } }
        // junções feitas à mão
        if (merges.isNotEmpty()) {
            val byPlace = norms.indices.groupBy { norms[it].place }
            // formatos antigos; sem número, só quando não há dúvida de qual parada é
            val old = norms.indices.filter { norms[it].number.isNotEmpty() }.groupBy { norms[it].plainPlace } +
                norms.indices.filter { norms[it].number.isEmpty() }.groupBy { norms[it].kindPlace }.filterValues { v -> v.map { norms[it].place }.distinct().size == 1 }
            for ((pa, pb) in merges) {
                if (pa in separate || pb in separate) continue
                val ga = byPlace[pa] ?: old[pa] ?: continue; val gb = byPlace[pb] ?: old[pb] ?: continue
                // rua de mesmo nome em outra cidade não entra na junção
                val pairs = ga.flatMap { x -> gb.filter { y -> sameCity(norms[x], norms[y]) }.map { y -> x to y } }
                if (pairs.isEmpty()) (ga + gb).forEach { union(it, ga[0]) } else pairs.forEach { (x, y) -> union(x, y) }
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
                .groupBy { it.second.number }.maxByOrNull { (_, v) -> v.sumOf { it.first.qty } }?.key ?: ""
            // de preferência, o endereço lido direto da tela (sem foto e completo)
            fun exact(d: Delivery) = !d.ocr && !d.partial
            // nome escrito de jeitos diferentes ("Estrada X", "Rua X", "X"): vale o mais usado, de preferência com o tipo
            val main = clients.filter { it.second.number == number }.groupingBy { it.second.street }.eachCount()
                .maxWithOrNull(compareBy({ typeOf(it.key) != null }, { it.value }, { it.key }))?.key
            val repClient = clients.firstOrNull { it.second.number == number && it.second.street == main && exact(it.first) }
                ?: clients.firstOrNull { it.second.number == number && exact(it.first) }
                ?: clients.firstOrNull { it.second.number == number } ?: clients[0]
            val rep = repClient.second
            val ownPlace = exact(repClient.first)      // cidade lida direto vale, mesmo diferente da maioria
            val ok = clients.all { clientKey(it.first) in reviewed }
            val dist = clients.map { trusted(it.second.district) }.firstOrNull { it.isNotEmpty() } ?: ""
            val city = rep.city.takeIf { ownPlace && it.length >= 3 } ?: rep.city.takeIf { it.isNotBlank() && Same.ratio(plain(it).filter(Char::isLetter), plain(cityMain).filter(Char::isLetter)) >= 0.75 } ?: cityMain.ifBlank { rep.city }
            val uf = rep.state.takeIf { ownPlace && it.isNotBlank() } ?: stateMain.ifBlank { rep.state }
            Stop(rep.street, number, dist, city, uf, clients, if (ok) null else review(clients, rep, number))
        }.sortedWith(compareBy({ plain(it.district) }, { plain(it.street) }, { it.number.filter(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE })).also { locate(ctx, it) }
    }

    // ---------------------------------------------------------------- revisor

    private fun review(clients: List<Pair<Delivery, Norm>>, rep: Norm, number: String): String? {
        val numbers = clients.map { it.second.number }.filter { it.isNotEmpty() }.distinct()
        return when {
            clients.any { it.first.partial } -> "Endereço não lido por inteiro — confira"
            clients.any { it.second.suggest.isNotEmpty() && it.second.number.isEmpty() } -> "Número antes do nome da rua — confira a sugestão"
            clients.any { it.second.suggest.isNotEmpty() } -> "Rua não encontrada no mapa — confira a sugestão"
            clients.any { (d, n) -> d.ocr && suspiciousNumber(n.number) } -> "Número lido por foto pode estar errado — confira"
            number.isEmpty() -> "Sem número da casa — confira"
            numbers.size > 1 -> "Números juntados: ${numbers.joinToString(" e ")}"
            plain(rep.street.substringBefore(' ')) !in TYPE_NAMES -> "Confira o tipo da rua (Rua, Avenida…)"
            else -> null
        }
    }

    // ---------------------------------------------------------------- ajustes à mão

    fun merge(ctx: Context, a: Stop, b: Stop) {
        val p = ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE)
        val set = p.getStringSet("juntar", emptySet())!!.toMutableSet()
        val sep = p.getStringSet("separar", emptySet())!!.toMutableSet()
        // de preferência um cliente com número: a junção vale também nos outros dias
        fun key(s: Stop) = (s.clients.firstOrNull { it.second.number.isNotEmpty() } ?: s.clients.first()).second.place
        val pa = key(a); val pb = key(b)
        set += "$pa§$pb"
        sep -= a.places; sep -= b.places
        // "Rua X" e "Estrada X", mesmo número: você confirmou que é a mesma rua, então vale para todos os números dela
        val keys = a.clients.map { it.second.skey.replace(" ", "") }.toSet() intersect b.clients.map { it.second.skey.replace(" ", "") }.toSet()
        if (a.number == b.number && !sameType(a.street, b.street))
            p.edit().putStringSet("tipo_igual", p.getStringSet("tipo_igual", emptySet())!!.toMutableSet().apply { addAll(keys.filter { it.isNotEmpty() }.map { kindPair(it, typeOf(a.street), typeOf(b.street)) }) }).apply()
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
                    out += Suggestion(sa, sb, if (sameType(sa.street, sb.street)) "Mesmo número, nome da rua quase igual" else "Mesmo nome e número: é a mesma rua? O app lembra para os outros números") to 1.2
                x == y && sa.number.isNotEmpty() && sb.number.isNotEmpty() && sa.number != sb.number && na.condo.isNotEmpty() && nb.condo.isNotEmpty() &&
                    Same.ratio(na.condo.replace(" ", ""), nb.condo.replace(" ", "")) >= 0.85 ->
                    out += Suggestion(sa, sb, "Mesmo condomínio, números diferentes") to 1.15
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
            Memory.correct(ctx, original, listOf(street, number, comp, n.district, n.city, n.state).joinToString("\t") { it.replace('\t', ' ').trim() })
        }
    }

    /** Separa a parada: cada número volta a ser uma parada própria (desfaz condomínio e junções à mão). */
    fun separate(ctx: Context, s: Stop) {
        val p = ctx.getSharedPreferences("organizador", Context.MODE_PRIVATE)
        val set = p.getStringSet("juntar", emptySet())!!.filterNot { m -> m.split("§").any { it in s.places || s.clients.any { c -> c.second.kindPlace == it } } }.toSet()
        val sep = p.getStringSet("separar", emptySet())!!.toMutableSet().apply { addAll(s.places) }
        // desfaz também o "é a mesma rua" (Rua/Estrada), se era isso que juntava
        val kinds = s.clients.mapNotNull { typeOf(it.second.street) }.toSet()
        val same = p.getStringSet("tipo_igual", emptySet())!!.toMutableSet()
        if (kinds.size > 1) { val ks = s.clients.map { it.second.skey.replace(" ", "") + "|" }.toSet(); same.removeAll { p -> ks.any { p.startsWith(it) } } }
        p.edit().putStringSet("juntar", set).putStringSet("separar", sep).putStringSet("tipo_igual", same).apply()
    }
}
