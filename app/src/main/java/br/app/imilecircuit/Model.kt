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
    val partial: Boolean = false
) {
    val line1: String
        get() = buildString {
            append(street)
            if (number.isNotBlank()) append(", ").append(number)
            if (district.isNotBlank()) append(" - ").append(district)
        }
}

fun norm(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        .lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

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
        val s = full.replace(Regex("\\s+"), " ").trim(',', ' ', '.')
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
        val s = full.replace(Regex("\\s*,\\s*"), ",").replace(Regex("\\s+"), " ").trim(',', ' ', '.')
        val parts = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 3) return null
        val rest = parts.toMutableList()
        val state = toUf(rest.last()) ?: return null
        rest.removeAt(rest.size - 1)
        if (rest.size < 2) return null
        // bairro e cidade não têm números: número solto ali é pedaço da marca-d'água
        val clean = { t: String -> t.split(' ').filterNot { w -> w.length >= 2 && w.all { it.isDigit() } }.joinToString(" ").trim() }
        val city = clean(rest.removeAt(rest.size - 1))
        val district = if (rest.size >= 2) clean(rest.removeAt(rest.size - 1)) else ""
        val first = rest.joinToString(", ")
        val m = numberSplit.find(first)
        val street = (m?.groupValues?.get(1) ?: first).trim(' ', ',')
        val number = m?.groupValues?.get(2)?.uppercase()?.let { if (it.startsWith("S")) "S/N" else it } ?: ""
        val comp = m?.groupValues?.get(3)?.trim(' ', ',', '-') ?: ""
        if (street.length < 3 || city.length < 3) return null
        return Delivery(name, street, number, comp, district, city, state, count, s)
    }
}
