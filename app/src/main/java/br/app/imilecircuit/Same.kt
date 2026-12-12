package br.app.imilecircuit

/**
 * Decide se duas leituras são a MESMA entrega, tolerando erros pequenos do OCR
 * (letra trocada, pedaço da marca-d'água, complemento lido diferente entre uma tela e outra).
 */
object Same {

    private fun letters(s: String) = norm(s).replace(" ", "")
    private fun digits(s: String) = s.filter { it.isDigit() }

    /** 0..1 — quanto as duas palavras se parecem (1 = iguais). */
    fun ratio(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            System.arraycopy(cur, 0, prev, 0, cur.size)
        }
        return 1.0 - prev[b.length].toDouble() / maxOf(a.length, b.length)
    }

    /** Nomes iguais apesar de erro de leitura ou de nome cortado ("santos" x "Valeria ... dos santos"). */
    fun sameName(x: String, y: String): Boolean {
        val a = letters(x); val b = letters(y)
        if (a.isEmpty() || b.isEmpty()) return false
        if (ratio(a, b) >= 0.72) return true
        val (short, long) = if (a.length <= b.length) a to b else b to a
        return short.length >= 4 && (long.startsWith(short) || long.endsWith(short))
    }

    /** Mesmo lugar: mesma rua (tolerando erro de leitura) e mesmo número. */
    fun samePlace(a: Delivery, b: Delivery): Boolean {
        val na = digits(a.number); val nb = digits(b.number)
        if (na != nb) return false
        if (ratio(letters(a.street), letters(b.street)) < 0.7) return false
        val ca = letters(a.city); val cb = letters(b.city)
        return ca.isEmpty() || cb.isEmpty() || ratio(ca, cb) >= 0.7
    }

    /** Mesma ENTREGA (mesmo cliente no mesmo lugar). É a trava contra paradas repetidas. */
    fun delivery(a: Delivery, b: Delivery): Boolean {
        if (!samePlace(a, b)) return false
        if (a.name.isNotBlank() && b.name.isNotBlank()) return sameName(a.name, b.name)
        // leituras antigas sem nome: decide pelo complemento
        val xa = letters(a.complement); val xb = letters(b.complement)
        return xa.isEmpty() || xb.isEmpty() || ratio(xa, xb) >= 0.6
    }

    /** Junta duas leituras da mesma entrega, ficando com o que estiver mais completo. */
    fun merge(a: Delivery, b: Delivery): Delivery {
        fun pick(x: String, y: String) = if (x.isBlank()) y else x
        return a.copy(
            name = if (b.name.length > a.name.length) b.name else a.name,   // fica com o nome mais completo
            number = pick(a.number, b.number),
            complement = pick(a.complement, b.complement),
            district = pick(a.district, b.district),
            city = pick(a.city, b.city),
            state = pick(a.state, b.state),
            count = if (b.count > 0) b.count else a.count  // o iMile atualiza o número: vale a leitura mais recente
        )
    }
}
