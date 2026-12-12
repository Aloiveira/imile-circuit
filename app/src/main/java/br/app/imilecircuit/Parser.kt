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
    // "(1" ou "1)" quando o OCR perde um dos parênteses
    private val nameLoose = Regex("^([^\\d,]+?)\\s*(?:[(\\[{]\\s*(\\d{1,3})|(?<=\\s)(\\d{1,3})\\s*[)\\]}])\\s*\\S{0,2}$")
    private val countMark = Regex("[(\\[{]\\s*\\d{1,3}\\s*[)\\]}]")
    private val countOnly = Regex("^[(\\[{]\\s*[0-9lI|]{1,3}\\s*[)\\]}]\\S{0,2}$")
    private fun toCount(s: String) = s.replace(Regex("[lI|]"), "1").toIntOrNull()?.takeIf { it in 1..999 } ?: 1
    private val stop = Regex("^(LM\\b|D2D|SLA|Notas|No\\s*Task|Todos|Hor[aá]rio|Ordenar|Agrupar|Filtrar|\\S*\\d+[.,]\\d+\\s*km\\b)", RegexOption.IGNORE_CASE)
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

    /**
     * Lê os cards de entrega da tela. Recebe PALAVRAS (com posição) e monta as linhas pela
     * posição na tela, sem confiar na ordem do OCR. Só aceita card COMPLETO:
     *   nome (n)  →  1 a 3 linhas de endereço terminando em "Cidade,Estado"  →  linha de etiquetas (D2D/LM)
     * Card cortado (no topo ou no fim da tela) é ignorado: será lido inteiro na próxima captura.
     */
    fun parse(raw: List<OcrLine>): List<Delivery> {
        val words = raw
            .filter { kotlin.math.abs(it.angle) < 8f }                 // marca-d'água é inclinada
            .filter { it.text.isNotBlank() && !watermark.matches(it.text.trim(',', '.')) }
        if (words.isEmpty()) return emptyList()

        // altura típica de uma palavra, para agrupar em linhas
        val hs = words.map { it.bottom - it.top }.sorted()
        val h = hs[hs.size / 2].coerceAtLeast(8)
        val rows = mutableListOf<MutableList<OcrLine>>()
        for (w in words.sortedBy { (it.top + it.bottom) / 2 }) {
            val c = (w.top + w.bottom) / 2.0
            val r = rows.lastOrNull()
            if (r != null && kotlin.math.abs(c - r.map { (it.top + it.bottom) / 2.0 }.average()) < h * 0.55) r += w
            else rows += mutableListOf(w)
        }
        val lines = rows.map { r ->
            val s = r.sortedBy { it.left }
            OcrLine(clean(s.joinToString(" ") { it.text }), s.minOf { it.left }, s.minOf { it.top }, s.maxOf { it.bottom }, 0f)
        }.filter { it.text.length > 1 }

        val out = mutableListOf<Delivery>()
        var lastEnd = -1
        var i = 0
        while (i < lines.size) {
            val head = nameOf(lines[i].text)
            // card sem nome visível (cortado no topo): só aceita se a linha começa como rua ("Rua", "Av", "Travessa"...)
            val nameless = head == null && streetStart.containsMatchIn(lines[i].text)
            if (head == null && !nameless) { i++; continue }
            var name = head?.first ?: ""
            val count = head?.second ?: 0
            // nome longo quebrado em 2 linhas: "Valeria Fhantyny rodrigues dos" / "santos (1)"
            if (head != null && i - 1 > lastEnd) {
                val prev = lines[i - 1]
                if (lines[i].top - prev.bottom < h * 0.9 && nameOf(prev.text)?.second == 0)
                    name = prev.text + " " + name
            }
            val addr = mutableListOf<String>()
            var j = if (nameless) i else i + 1
            // o card termina na etiqueta (D2D/LM), no próximo nome ou no fim da tela
            while (j < lines.size && addr.size <= 3) {
                val t = lines[j].text
                if (stop.containsMatchIn(t)) break
                val n = nameOf(t)
                if (n != null && (n.second > 0 || addr.isNotEmpty())) break     // começou outro nome
                if (countMark.containsMatchIn(t)) { addr.clear(); break }        // "(1)" no meio = linha de nome, não endereço
                addr += t; j++
            }
            // trava: o endereço precisa estar inteiro (terminar em "Cidade,Estado"), senão foi cortado
            val d = if (addr.size in 1..3) splitAddress(addr.joinToString(" "), name, count, strict = true) else null
            if (d != null) {
                out += d
                lastEnd = j - 1
                i = j
            } else i++
        }
        return out
    }

    private val headerWords = Regex("^(total|m[aã]o sobre|pedido|filtrar|ordenar|agrupar|todos|hor[aá]rio|sla|notas|no task|d2d|lm)\\b", RegexOption.IGNORE_CASE)

    /**
     * Linha de nome: "María de Fátima Barbosa de Souza (1)" -> (nome, 1).
     * O número vermelho pode faltar na leitura -> (nome, 0) se a linha parece um nome (só letras, sem vírgula).
     */
    private fun nameOf(t: String): Pair<String, Int>? {
        if (notName.containsMatchIn(t) || headerWords.containsMatchIn(t)) return null
        nameLine.find(t)?.let { return it.groupValues[1].trim() to toCount(it.groupValues[2]) }
        nameLoose.find(t)?.let { return it.groupValues[1].trim() to toCount(it.groupValues[2].ifEmpty { it.groupValues[3] }) }
        val letters = t.count { it.isLetter() }
        if (letters >= 3 && t.none { it.isDigit() || it == ',' || it == ':' } && t.length <= 60) return t.trim() to 0
        return null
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

    fun splitAddress(full: String, name: String, count: Int, strict: Boolean = false): Delivery? {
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
        // endereço completo termina em "Cidade,Estado": se não, foi cortado — não aceita
        if (strict && (state.isBlank() || city.isBlank())) return null
        return Delivery(name, street, number, comp, district, city, state, count, s)
    }

    private fun toUf(s: String): String? {
        val n = norm(s)
        if (n.length == 2 && states.values.any { it.equals(n, true) }) return n.uppercase()
        return states[n]
    }
}
