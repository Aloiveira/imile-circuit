package br.app.imilecircuit

import java.text.Normalizer

/** Uma entrega lida da tela do iMile. */
data class Delivery(
    val name: String,
    val street: String,
    val number: String,
    val complement: String,
    val district: String,
    val city: String,
    val state: String,
    val count: Int,
    val raw: String
) {
    /** Chave para não repetir a mesma entrega em capturas diferentes. */
    val key: String get() = norm("$street $number $complement $district")

    val line1: String
        get() = buildString {
            append(street)
            if (number.isNotBlank()) append(", ").append(number)
            if (district.isNotBlank()) append(" - ").append(district)
        }
}

/** Uma linha de texto lida pelo OCR, com a posição na tela. */
data class OcrLine(val text: String, val left: Int, val top: Int, val bottom: Int, val angle: Float)

fun norm(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        .lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

object Parser {
    // marca-d'água do iMile: "D21052744401", "v2.3.33", "2026-12-12" (e pedaços disso)
    private val watermark = Regex("^(D?\\d{5,}|v?\\d+\\.\\d+(\\.\\d+)?|\\d{2,4}-\\d{1,2}(-\\d{1,2})?)$", RegexOption.IGNORE_CASE)
    private val notName = Regex("^(todos|pendente|entregue|conclu|falh)", RegexOption.IGNORE_CASE)
    // o número vermelho ao lado do nome = quantidade de pacotes. O OCR às vezes lê "1" como l, I ou |
    private val nameLine = Regex("^(.+?)\\s*[(\\[{]\\s*([0-9lI|]{1,3})\\s*[)\\]}]\\s*\\S{0,2}$")
    private val countOnly = Regex("^[(\\[{]\\s*[0-9lI|]{1,3}\\s*[)\\]}]\\S{0,2}$")
    private fun toCount(s: String) = s.replace(Regex("[lI|]"), "1").toIntOrNull()?.takeIf { it in 1..999 } ?: 1
    private val stop = Regex("^(LM\\b|D2D|SLA|Notas|Todos|Hor[aá]rio|Ordenar|Agrupar|Filtrar|\\S*\\d+[.,]\\d+\\s*km\\b)", RegexOption.IGNORE_CASE)
    private val streetStart = Regex(
        "^(rua|r\\.|av\\.?|avenida|travessa|tv\\.?|alameda|al\\.|estrada|estr\\.|rodovia|rod\\.|pra[cç]a|largo|viela|passagem|beco|vila|via|ladeira|caminho|servid[aã]o|conjunto|quadra)\\b",
        RegexOption.IGNORE_CASE
    )
    private val numberSplit = Regex("^(.*?\\D)[\\s,]+(\\d+[A-Za-z]?|s/?n)\\b[\\s,-]*(.*)$", RegexOption.IGNORE_CASE)

    private val states = mapOf(
        "acre" to "AC", "alagoas" to "AL", "amapa" to "AP", "amazonas" to "AM", "bahia" to "BA", "ceara" to "CE",
        "distrito federal" to "DF", "espirito santo" to "ES", "goias" to "GO", "maranhao" to "MA", "mato grosso" to "MT",
        "mato grosso do sul" to "MS", "minas gerais" to "MG", "para" to "PA", "paraiba" to "PB", "parana" to "PR",
        "pernambuco" to "PE", "piaui" to "PI", "rio de janeiro" to "RJ", "rio grande do norte" to "RN",
        "rio grande do sul" to "RS", "rondonia" to "RO", "roraima" to "RR", "santa catarina" to "SC",
        "sao paulo" to "SP", "sergipe" to "SE", "tocantins" to "TO"
    )

    /** Tira os pedaços de marca-d'água que o OCR misturou na linha. */
    private fun clean(t: String): String {
        val w = t.split(Regex("\\s+")).filter { it.isNotEmpty() && !watermark.matches(it.trim(',', '.')) }.toMutableList()
        // ícones (alfinete, copiar) que o OCR lê como uma letra solta no começo ou no fim
        val icon = { s: String -> s.length == 1 && !s[0].isDigit() }
        while (w.isNotEmpty() && icon(w.first())) w.removeAt(0)
        while (w.isNotEmpty() && icon(w.last())) w.removeAt(w.size - 1)
        return w.joinToString(" ")
    }

    fun parse(raw: List<OcrLine>): List<Delivery> {
        val lines = raw
            .filter { kotlin.math.abs(it.angle) < 8f } // a marca-d'água é inclinada
            .map { it.copy(text = clean(it.text)) }
            .filter { it.text.length > 1 }
            .sortedBy { it.top }
            .let { mergeCountFragments(it) }

        val out = mutableListOf<Delivery>()
        var i = 0
        while (i < lines.size) {
            val l = lines[i]
            val nm = nameLine.find(l.text)?.takeUnless { notName.containsMatchIn(l.text) }
            val isStreet = streetStart.containsMatchIn(l.text)
            if (nm == null && !isStreet) { i++; continue }

            // card: [nome (n)] + linhas de endereço até "LM / D2D / SLA / Notas"
            val name = nm?.groupValues?.get(1)?.trim() ?: ""
            // 0 = quantidade não vista nesta tela (card sem o nome visível)
            val count = nm?.groupValues?.get(2)?.let { toCount(it) } ?: 0
            var j = if (nm != null) i + 1 else i
            val addr = StringBuilder()
            var closed = false
            while (j < lines.size) {
                val t = lines[j].text
                if (stop.containsMatchIn(t)) { closed = true; break }
                if (j > i + 1 && nameLine.containsMatchIn(t)) { closed = true; break }
                if (addr.isNotEmpty()) addr.append(' ')
                addr.append(t)
                j++
                if (addr.length > 300) break
            }
            // endereço cortado no fim da tela: ignora, será lido na próxima captura
            if (closed && addr.isNotBlank()) {
                splitAddress(addr.toString(), name, count)?.let { out += it }
            }
            i = maxOf(j, i + 1)
        }
        return out.distinctBy { it.key }
    }

    /** "(1)" em vermelho pode vir como linha separada, na mesma altura do nome: junta no nome. */
    private fun mergeCountFragments(ls: List<OcrLine>): List<OcrLine> {
        val res = ls.toMutableList()
        val frags = res.filter { countOnly.matches(it.text) }
        for (f in frags) {
            val mid = (f.top + f.bottom) / 2
            val owner = res.filter { it !== f && !countOnly.matches(it.text) && mid in it.top..it.bottom && it.left < f.left }
                .maxByOrNull { it.left } ?: continue
            res[res.indexOf(owner)] = owner.copy(text = owner.text + " " + f.text)
            res.remove(f)
        }
        return res
    }

    fun splitAddress(full: String, name: String, count: Int): Delivery? {
        val s = full.replace(Regex("\\s*,\\s*"), ",").replace(Regex("\\s+"), " ").trim(',', ' ')
        val parts = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null

        var state = ""; var city = ""; var district = ""
        val rest = parts.toMutableList()
        if (rest.size >= 2) {
            val uf = toUf(rest.last())
            if (uf != null) { state = uf; rest.removeAt(rest.size - 1) }
        }
        if (rest.size >= 3) { city = rest.removeAt(rest.size - 1); district = rest.removeAt(rest.size - 1) }
        else if (rest.size == 2) { district = rest.removeAt(1) }
        // bairro e cidade não têm números: o que sobrar é pedaço da marca-d'água
        val noDigits = { t: String -> t.split(' ').filterNot { w -> w.length >= 2 && w.all { it.isDigit() } }.joinToString(" ").trim() }
        district = noDigits(district); city = noDigits(city)

        val first = rest.joinToString(", ")
        val m = numberSplit.find(first)
        val street = (m?.groupValues?.get(1) ?: first).trim(' ', ',')
        val number = m?.groupValues?.get(2)?.uppercase()?.let { if (it.startsWith("S")) "S/N" else it } ?: ""
        val comp = m?.groupValues?.get(3)?.trim(' ', ',', '-') ?: ""
        if (street.length < 3) return null
        return Delivery(name, street, number, comp, district, city, state, count,
            listOf(first, district, city, state).filter { it.isNotBlank() }.joinToString(", "))
    }

    private fun toUf(s: String): String? {
        val n = norm(s)
        if (n.length == 2 && states.values.any { it.equals(n, true) }) return n.uppercase()
        return states[n]
    }
}
