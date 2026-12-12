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

    fun delivery(a: Delivery, b: Delivery): Boolean {
        val sa = letters(a.street); val sb = letters(b.street)
        val street = ratio(sa, sb)
        val na = digits(a.number); val nb = digits(b.number)

        // nomes diferentes de verdade = entregas diferentes (ex.: duas casas no mesmo número)
        if (a.name.isNotBlank() && b.name.isNotBlank() && ratio(letters(a.name), letters(b.name)) < 0.6) return false

        if (na.isNotEmpty() && nb.isNotEmpty()) {
            if (na != nb) return false
            return street >= 0.75
        }
        // sem número em uma das leituras: compara o endereço inteiro
        return street >= 0.85 && ratio(letters(a.raw), letters(b.raw)) >= 0.7
    }

    /** Junta duas leituras da mesma entrega, ficando com o que estiver mais completo. */
    fun merge(a: Delivery, b: Delivery): Delivery {
        fun pick(x: String, y: String) = if (x.isBlank()) y else x
        return a.copy(
            name = pick(a.name, b.name),
            number = pick(a.number, b.number),
            complement = pick(a.complement, b.complement),
            district = pick(a.district, b.district),
            city = pick(a.city, b.city),
            state = pick(a.state, b.state),
            count = if (b.count > 0) b.count else a.count  // o iMile atualiza o número: vale a leitura mais recente
        )
    }
}
