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

    /** Todos os números do endereço, na ordem: "Rua Exemplo 100 bloco 2 ap 30" -> [100, 2, 30]. */
    private fun nums(s: String) = Regex("\\d+").findAll(s).map { it.value.trimStart('0').ifEmpty { "0" } }.toList()

    /** Nomes compatíveis, tolerando erro de leitura e nome cortado ("via" x "Flávia"). */
    fun sameName(x: String, y: String, loose: Boolean): Boolean {
        val a = letters(x); val b = letters(y)
        if (a.isEmpty() || b.isEmpty()) return true            // nome não lido não serve para separar
        val r = ratio(a, b)
        if (r >= (if (loose) 0.6 else 0.85)) return true
        val (short, long) = if (a.length <= b.length) a to b else b to a
        return short.length >= (if (loose) 3 else 5) && long.contains(short)
    }

    /** Mesmo lugar (para juntar numa parada só no Excel): mesma rua e mesmo número da casa. */
    fun samePlace(a: Delivery, b: Delivery): Boolean {
        val pa = place(a); val pb = place(b)
        if (pa.second != pb.second) return false
        if (ratio(pa.first, pb.first) < 0.7) return false
        val ca = letters(a.city); val cb = letters(b.city)
        return ca.isEmpty() || cb.isEmpty() || ratio(ca, cb) >= 0.7
    }

    /** Rua (só letras) e número da casa, tirados do texto original: não depende da separação em campos. */
    private fun place(d: Delivery): Pair<String, String> {
        val (street, number) = AddressParser.house(d.raw.ifBlank { d.street + " " + d.number })
        return letters(street) to digits(number)
    }

    /**
     * Mesma ENTREGA. É a trava contra paradas repetidas:
     *  - os números do endereço (casa, bloco, apartamento) batem, o texto do endereço é quase igual
     *    e o nome é compatível  -> mesma entrega;
     *  - ou: nome praticamente igual + endereço muito parecido (tolera 1 número lido errado).
     * Pessoas diferentes no mesmo prédio têm bloco/apartamento diferentes E nomes diferentes: ficam separadas.
     */
    fun delivery(a: Delivery, b: Delivery): Boolean {
        val fa = letters(a.raw.ifBlank { a.line1 }); val fb = letters(b.raw.ifBlank { b.line1 })
        if (!a.ocr && !b.ocr) {
            // texto exato da tela: só é a mesma entrega se o nome for igual e um endereço contiver o outro inteiro
            // (ap 12 x ap 34, bloco A x bloco B e nº 100 x 250 são entregas diferentes)
            if (norm(a.name) != norm(b.name)) return false
            val x = " ${norm(a.raw.ifBlank { a.line1 })} "; val y = " ${norm(b.raw.ifBlank { b.line1 })} "
            return x.contains(y) || y.contains(x)
        }
        val text = ratio(fa, fb)
        val na = nums(a.raw.ifBlank { a.line1 }); val nb = nums(b.raw.ifBlank { b.line1 })
        if (na == nb && text >= 0.75 && sameName(a.name, b.name, loose = true)) return true
        // foto: "ap 12" e "ap 34" são entregas diferentes; "12" e "17" podem ser um erro de leitura
        if (na.size == nb.size && na.size > 1 && na.zip(nb).any { (x, y) -> ratio(x, y) < 0.5 }) return false
        // mesmo nome + mesma rua e número da casa = mesma pessoa, mesmo que o resto tenha sido lido cortado
        if (a.name.isNotBlank() && b.name.isNotBlank() && sameName(a.name, b.name, loose = false) && samePlace(a, b)) return true
        val digitsClose = ratio(na.joinToString(" "), nb.joinToString(" ")) >= 0.7
        return digitsClose && text >= 0.85 && a.name.isNotBlank() && b.name.isNotBlank() && sameName(a.name, b.name, loose = false)
    }

    /** Junta duas leituras da mesma entrega: fica com a leitura mais completa e preenche o que faltar. */
    fun merge(a: Delivery, b: Delivery): Delivery {
        // leitura completa sempre vence a parcial
        if (a.partial != b.partial) {
            val full = if (a.partial) b else a
            val part = if (a.partial) a else b
            return full.copy(count = if (b.count > 0) b.count else a.count, name = if (part.name.length > full.name.length) part.name else full.name)
        }
        // leitura direta (texto da tela) vence a leitura por foto, que pode trazer marca-d'água
        if (a.ocr != b.ocr) {
            val direct = if (a.ocr) b else a
            val photo = if (a.ocr) a else b
            return direct.copy(count = if (b.count > 0) b.count else a.count).also { photo.name }
        }
        val (best, other) = if (b.raw.length > a.raw.length) b to a else a to b
        fun pick(x: String, y: String) = if (x.isBlank()) y else x
        return best.copy(
            name = if (other.name.length > best.name.length) other.name else best.name,
            number = pick(best.number, other.number),
            complement = pick(best.complement, other.complement),
            district = pick(best.district, other.district),
            city = pick(best.city, other.city),
            state = pick(best.state, other.state),
            count = if (b.count > 0) b.count else a.count    // o app de entregas atualiza o número: vale a leitura mais recente
        )
    }
}
