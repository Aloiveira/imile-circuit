package br.app.imilecircuit

import java.text.Normalizer

/**
 * Separa "Rua Cabaxi, próximo ao bar, 700 casa 2" em rua (Rua Cabaxi), número da casa (700) e complemento.
 * O que vem logo depois do tipo é sempre nome da rua ("Rua 7", "Rua C", "Rua Casa do Ator", "Rua Perto do Céu").
 */
object AddressParser {
    class Parts(val street: List<String>, val number: String, val comp: List<String>)

    val TYPES = mapOf(
        "r" to "Rua", "rua" to "Rua", "av" to "Avenida", "avenida" to "Avenida", "est" to "Estrada", "estr" to "Estrada",
        "estrada" to "Estrada", "tv" to "Travessa", "trav" to "Travessa", "travessa" to "Travessa", "al" to "Alameda",
        "alameda" to "Alameda", "pc" to "Praça", "pca" to "Praça", "praca" to "Praça", "rod" to "Rodovia", "rodovia" to "Rodovia",
        "vl" to "Viela", "viela" to "Viela", "lg" to "Largo", "largo" to "Largo", "pq" to "Parque", "parque" to "Parque", "beco" to "Beco",
        "passagem" to "Passagem", "ladeira" to "Ladeira", "via" to "Via", "servidao" to "Servidão"
    )
    val COMP = setOf(
        "casa", "cs", "c", "bl", "bloco", "blc", "ap", "apto", "apt", "apartamento", "torre", "t", "quadra", "qd", "q",
        "lote", "lt", "l", "conj", "conjunto", "sala", "sl", "andar", "fundos", "fds", "frente", "sobrado", "kit", "kitnet",
        "box", "loja", "galpao", "unidade", "un", "predio", "edificio", "ed", "residencial", "res", "condominio", "cond",
        "chacara", "sitio", "km"
    )
    val SMALL = setOf("de", "da", "do", "dos", "das", "e")
    private val NUM = Regex("\\d+-?[A-Za-z]?")
    private val MARK = Regex("n[º°]?\\.?:?|num\\.?:?|numero:?|nro\\.?:?|nr\\.?:?|no", RegexOption.IGNORE_CASE)
    private val GLUED = Regex("n[º°.]:?(\\d+-?[A-Za-z]?)", RegexOption.IGNORE_CASE)
    private val NO_NUMBER = setOf("s/n", "s/nº", "s/n°", "sn")
    /** Ruas que se chamam por número: em "Rua Projetada 5, 120" o 5 é nome. */
    private val NUMBERED = setOf("projetada", "particular", "marginal", "acesso")
    private val MONTHS = setOf("janeiro", "fevereiro", "marco", "abril", "maio", "junho", "julho", "agosto", "setembro", "outubro", "novembro", "dezembro")
    private val LINK = setOf("ao", "a", "o", "do", "da", "no", "na", "de")

    fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
    fun isNumber(s: String) = NUM.matches(s)
    fun cleanNumber(s: String) = s.replace("-", "").replace(Regex("^0+(?=\\d)"), "").uppercase()

    /** Um pedaço do endereço; marked = veio com "nº" na frente. */
    private class Tok(val text: String, val marked: Boolean) { val key = plain(text).trim('.', ':'); val num = isNumber(text) }

    fun words(first: String): List<String> = first
        .replace(Regex("^(r|av|est|estr|tv|trav|al|rod)\\.(?=\\p{L})", RegexOption.IGNORE_CASE), "$1. ")      // "R.Francisco"
        .replace(Regex("(?<![\\d.])(\\d{1,3})\\.(\\d{3})(?![\\d.])"), "$1$2")                                // "1.200"
        .replace(Regex("(?<=\\d)/(?=\\d)"), " ")
        .split(Regex("[\\s,;()]+")).map { w -> if (w.length > 1 && w.dropLast(1).let(::isNumber) && w.last() in ".:") w.dropLast(1) else w }.filter { w -> w.any { it.isLetterOrDigit() } }

    private fun tokens(first: String): List<Tok> {
        val w = words(first); val out = mutableListOf<Tok>(); var i = 0
        while (i < w.size) {
            val glued = GLUED.matchEntire(w[i])
            // "N" sozinho só é "número" depois do nome da rua ("Rua N, 100" é a rua N)
            val isMark = MARK.matches(plain(w[i])) && w.getOrNull(i + 1)?.let(::isNumber) == true && (out.size >= 2 || (out.size == 1 && out[0].key !in TYPES))
            when {
                glued != null && out.isNotEmpty() -> out += Tok(glued.groupValues[1], true)
                isMark -> { out += Tok(w[i + 1], true); i++ }
                else -> out += Tok(w[i], false)
            }
            i++
        }
        return out
    }

    /** Começa aqui um ponto de referência? ("próximo ao bar", "ao lado de", "em frente", "esquina com"…) */
    private fun reference(t: List<Tok>, i: Int): Boolean {
        val a = t[i].key; val b = t.getOrNull(i + 1)?.key ?: ""
        return a in setOf("proximo", "proxima", "perto", "esquina", "atras", "referencia", "ref", "entre") ||
            (a in setOf("ao", "do") && b == "lado") || (a in setOf("em", "na") && b in setOf("frente", "esquina")) ||
            (a in setOf("depois", "antes") && b in LINK) || (a == "ponto" && b == "de") || (a == "la" && b == "no")
    }

    /** Rua e número da casa do texto completo "Rua X 10 ap 2,Bairro,Cidade,Estado". */
    fun house(raw: String): Pair<String, String> {
        val p = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val r = parse(if (p.size >= 4) p.dropLast(3).joinToString(" ") else p.firstOrNull() ?: "")
        return r.street.joinToString(" ") to r.number
    }

    fun parse(first: String): Parts {
        val t = tokens(first)
        val street = mutableListOf<Tok>()
        var i = 0; var byReference = false
        while (i < t.size) {
            val x = t[i]
            val typed = street.isNotEmpty() && street[0].key in TYPES
            val after = t.getOrNull(i + 1)
            val isName = !x.marked && typed && (street.size == 1 || (street.size == 2 && street[1].key in SMALL &&
                (!x.num || (after != null && !after.num && after.key !in COMP && !reference(t, i + 1)))))      // "Rua E, 50" x "Rua dos 3 Irmãos"
            if (!isName) {
                val next = t.getOrNull(i + 1)
                val namedByNumber = x.num && !x.marked && next?.num == true && street.lastOrNull()?.key in NUMBERED
                val dateName = x.num && !x.marked && street.isEmpty() && next?.key in SMALL        // "25 de Março 10", sem "Rua"
                // "Rua General 2 de Julho 18": data faz parte do nome
                val dateInside = x.num && !x.marked && next?.key == "de" && t.getOrNull(i + 2)?.key in MONTHS && t.drop(i + 3).any { it.num }
                if ((x.num || x.marked) && !namedByNumber && !dateName && !dateInside) break
                if (x.key in NO_NUMBER) break
                if (street.size >= (if (typed) 2 else 1) && reference(t, i)) { byReference = true; break }
                // "José L. Ferreira": letra solta só é complemento se depois vier número ou outra letra ("L 5", "Q B")
                val initial = x.key.length == 1 && next != null && !next.num && next.key.length > 1
                if (x.key in COMP && street.isNotEmpty() && !initial) break
            }
            street += x; i++
        }
        val rest = t.drop(i)
        fun before(k: Int) = rest.getOrNull(k - 1)?.key ?: ""
        val marked = rest.indices.filter { rest[it].num && rest[it].marked && before(it) !in COMP && before(it) !in LINK }
        // número logo depois de "casa/bl/ap…" é complemento; de "ao/do/km" é referência
        val loose = rest.indices.filter { rest[it].num && !rest[it].marked && before(it) !in COMP && (!byReference || (before(it) !in LINK && rest.getOrNull(it + 1)?.key != "de")) &&
            !(it > 0 && before(it).length <= 2 && !rest[it - 1].num && !byReference) }
        val pick = if (byReference) marked.lastOrNull() ?: loose.firstOrNull() else if (rest.firstOrNull()?.num == true) 0 else marked.firstOrNull() ?: loose.firstOrNull()
        return Parts(street.map { it.text }, pick?.let { cleanNumber(rest[it].text) } ?: "", rest.filterIndexed { k, _ -> k != pick }.map { it.text })
    }
}
