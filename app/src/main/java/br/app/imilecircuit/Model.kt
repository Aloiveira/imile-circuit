package br.app.imilecircuit

import java.text.Normalizer

/** Uma entrega (um cliente) lida do app de entregas. */
data class Delivery(
    val name: String,
    val street: String,
    val number: String,
    val complement: String,
    val district: String,
    val city: String,
    val state: String,
    val count: Int,
    val raw: String,
    /** true = o endereço não foi lido inteiro (fica marcado para conferir; nunca é descartado). */
    val partial: Boolean = false,
    /** true = endereço lido por foto (pode ter erro de leitura); números estranhos vão para revisão. */
    val ocr: Boolean = false,
    /** Dia em que a entrega foi lida (aaaa-mm-dd): o ganho fica nesse dia. */
    val day: String = "",
    /** Quantidade que você ajustou à mão (0 = vale a lida). Fica separada para a releitura não apagar o ajuste. */
    val manual: Int = 0
) {
    /** Pacotes que valem para rota, Excel, bipagem e ganhos. */
    val qty: Int get() = if (manual > 0) manual else count.coerceAtLeast(1)

    val line1: String
        get() = buildString {
            append(street)
            if (number.isNotBlank()) append(", ").append(number)
            if (district.isNotBlank()) append(" - ").append(district)
        }
}

fun norm(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        .lowercase().replace(Regex("[^\\p{L}\\p{N}]+|[ºª]"), " ").replace(Regex(" +"), " ").trim()

/**
 * Limpeza da leitura por foto: tira pedaços da marca-d'água do app de entregas
 * ("D21052744401", "v2.3.33", "2026-12-14" e variações lidas errado como "01Q5", "D105274SUtani").
 */
object Clean {
    private val VERSION = Regex("^(v\\d+[.,]\\d+([.,]\\d+)?|\\d+[.,]\\d+[.,]\\d+)$", RegexOption.IGNORE_CASE)
    private val DATE = Regex("^\\d{2,4}-\\d{1,2}(-\\d{1,2})?$")
    private val CEP = Regex("^\\d{5}-?\\d{3}$")

    private val INTERLEAVED = Regex("^\\p{L}+\\d{5,}\\p{L}+.*$")   // letra-número comprido-letra: "D10527SUtani" (não pega "Nº1415apto")

    /**
     * Palavra que é lixo (marca-d'água). Só o que tem cara de marca-d'água com certeza:
     * versão, data, número comprido (6+ dígitos, fora CEP) ou letras-números-letras grudados.
     * Número grudado em palavra ("342casa", "1666BL", "AP91") NÃO é lixo: vira "342 casa".
     */
    fun junk(w: String): Boolean {
        val t = w.trim(',', '.', ';', ':', '(', ')')
        if (t.isEmpty()) return false
        if (VERSION.matches(t) || DATE.matches(t)) return true
        val d = t.count { it.isDigit() }
        if (d >= 6 && !CEP.matches(t)) return true
        return INTERLEAVED.matches(t)
    }

    /** Separa número grudado em palavra: "342casa" -> "342 casa", "casa15" -> "casa 15" (não mexe em "60b", "F23"). */
    fun unglue(s: String): String = s
        .replace(Regex("(\\d)(\\p{L}{2,})"), "$1 $2")
        .replace(Regex("(\\p{L}{2,})(\\d)"), "$1 $2")

    /** Rua/número/complemento: tira só a marca-d'água e separa o que veio grudado. */
    private val EXTRA = listOf(
        Regex("(\\b(tel|cel|whats|whatsapp|fone)\\.?:?\\s*)?(\\(?\\b\\d{2}\\)?\\s*)?(?<!\\d{3})9\\d{4}-?\\d{4}\\b", RegexOption.IGNORE_CASE) to " ",                    // celular: "11 98765-4321"
        Regex("(\\(?\\b\\d{2}\\)?\\s*)?\\b[2-5]\\d{3}-\\d{4}\\b") to " ",               // telefone fixo
        Regex("(\\bcep:?\\s*)?\\b\\d{5}-?\\d{3}\\b", RegexOption.IGNORE_CASE) to " ",     // CEP
        Regex("(?<=\\d)-(?=\\p{L}{2})|(?<=\\d)/(?=\\d)") to " ",                          // "340-ap 12", "100/102"
        // "33 A": casa 33A. Não vale para "104,A casa", em que o A é só uma palavra
        Regex("(\\d)[ ]+([A-Z])(?=\\s*$|\\s+(ap|apto|bl|bloco)\\b)") to "$1$2"
    )

    fun first(s: String): String = unglue(EXTRA.fold(s) { t, (r, to) -> r.replace(t, to) }.split(' ').filterNot { junk(it) }.joinToString(" "))
        .replace(Regex("\\s+"), " ").trim()

    /** Bairro e cidade não têm números: tira tudo que tiver dígito e separa palavras grudadas ("PauloSão"). */
    fun place(s: String): String = s.replace(Regex("(?<=\\p{Ll})(?=\\p{Lu})"), " ")
        .split(' ').filterNot { w -> w.any { it.isDigit() } || junk(w) }
        .joinToString(" ").replace(Regex("\\s+"), " ").trim(' ', '.', '-')
}

/** Separa "Rua X 342 casa 15,Bairro,Cidade,Estado" em campos. */
object Address {
    private val numberSplit = Regex("^(.*?\\D)[\\s,]+(\\d+[A-Za-z]?|s/?n)\\b[\\s,-]*(.*)$", RegexOption.IGNORE_CASE)
    private val states = mapOf(
        "acre" to "AC", "alagoas" to "AL", "amapa" to "AP", "amazonas" to "AM", "bahia" to "BA", "ceara" to "CE",
        "distrito federal" to "DF", "espirito santo" to "ES", "goias" to "GO", "maranhao" to "MA", "mato grosso" to "MT",
        "mato grosso do sul" to "MS", "minas gerais" to "MG", "para" to "PA", "paraiba" to "PB", "parana" to "PR",
        "pernambuco" to "PE", "piaui" to "PI", "rio de janeiro" to "RJ", "rio grande do norte" to "RN",
        "rio grande do sul" to "RS", "rondonia" to "RO", "roraima" to "RR", "santa catarina" to "SC",
        "sao paulo" to "SP", "sergipe" to "SE", "tocantins" to "TO"
    )

    /** Inclui os espaços especiais que alguns celulares põem no texto. */
    private val SPACES = Regex("[\\s\\u00A0\\u2000-\\u200A\\u202F\\u3000]+")

    fun isState(s: String) = toUf(s.trim(' ', ',')) != null

    private fun toUf(s: String): String? {
        val n = norm(s)
        if (n.length == 2 && states.values.any { it.equals(n, true) }) return n.uppercase()
        states[n]?.let { return it }
        // tolera pequeno erro de leitura no nome do estado ("Sao Pauio", "Sāo Paulo")
        if (n.length < 4) return null
        val best = states.keys.maxByOrNull { Same.ratio(it.replace(" ", ""), n.replace(" ", "")) } ?: return null
        return if (Same.ratio(best.replace(" ", ""), n.replace(" ", "")) >= 0.8) states[best] else null
    }

    /**
     * Quando a leitura completa falha num card que estava INTEIRO na tela: guarda a entrega mesmo assim,
     * com o que deu para ler, marcada para conferir. Assim nenhuma entrega fica de fora.
     */
    fun loose(full: String, name: String, count: Int): Delivery {
        val s = full.replace(SPACES, " ").trim(',', ' ', '.')
        val parts = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val first = parts.firstOrNull() ?: s
        val m = numberSplit.find(first)
        val street = (m?.groupValues?.get(1) ?: first).trim(' ', ',').ifBlank { "Endereço não lido" }
        val number = m?.groupValues?.get(2) ?: ""
        val comp = m?.groupValues?.get(3)?.trim(' ', ',', '-') ?: ""
        val district = parts.getOrNull(1) ?: ""
        return Delivery(name, street, number, comp, district, parts.getOrNull(2) ?: "", "", count, s.ifBlank { name }, partial = true)
    }

    /** Devolve null se o endereço não terminar em "Cidade,Estado" (lido cortado). */
    fun split(full: String, name: String, count: Int): Delivery? {
        val s = full.replace(SPACES, " ").replace(Regex(" ?, ?"), ",").trim(',', ' ', '.')
        val parts = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 3) return null
        val rest = parts.toMutableList()
        val state = toUf(rest.last()) ?: return null
        rest.removeAt(rest.size - 1)
        if (rest.size < 2) return null
        // bairro e cidade não têm números: número solto ali é pedaço da marca-d'água
        val clean = { t: String -> Clean.place(t) }
        val city = clean(rest.removeAt(rest.size - 1))
        val district = if (rest.size >= 2) clean(rest.removeAt(rest.size - 1)) else ""
        val first = Clean.first(rest.joinToString(", "))
        val m = numberSplit.find(first)
        val street = (m?.groupValues?.get(1) ?: first).trim(' ', ',')
        val number = m?.groupValues?.get(2)?.uppercase()?.let { if (it.startsWith("S")) "S/N" else it } ?: ""
        val comp = m?.groupValues?.get(3)?.trim(' ', ',', '-') ?: ""
        if (street.length < 3 || city.length < 3) return null
        return Delivery(name, street, number, comp, district, city, state, count, s)
    }
}
