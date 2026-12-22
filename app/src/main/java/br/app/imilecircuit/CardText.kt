package br.app.imilecircuit

/** Entende os textos do app de entregas, que mudam de formato de uma versão para outra. */
object CardText {
    private val STOP = Regex("^((Excedendo\\s+)?SLA|LM|D2D|No\\s*Task|Notas|COD)\\b", RegexOption.IGNORE_CASE)
    private val NAME = Regex("^(.+?)\\s*[(（]\\s*\\d{1,4}\\s*[)）]\\s*$")

    /**
     * Endereço que vem no texto do card, ou null se não for um. O prazo pode vir junto, em outra linha:
     * "Rua X 78 casa,Bairro,Cidade,Estado\nSLA: 5D7h". Para na primeira linha que completa o endereço.
     */
    fun address(text: String): String? {
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty() || NAME.containsMatchIn(lines[0]) || STOP.containsMatchIn(lines[0])) return null
        val body = lines.takeWhile { !STOP.containsMatchIn(it) && !NAME.containsMatchIn(it) }
        for (k in 1..body.size) { val t = body.take(k).joinToString(" "); if (Address.split(t, "", 1) != null) return if (k < body.size && Address.isState(body[k])) t.trimEnd(',', ' ') + "," + body[k] else t }
        return body.joinToString(" ").takeIf { t -> t.count { it == ',' } >= 2 && t.count { it.isLetter() } >= 8 }
    }

    /** "Tarefas de Hoje\n114\nTarefas prontas…" ou "Tarefas de Hoje 65" -> o número; null se não estiver no texto. */
    fun dayTotal(text: String): Int? {
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        return Regex("(\\d{1,5})$").find(lines[0])?.groupValues?.get(1)?.toIntOrNull()
            ?: lines.getOrNull(1)?.takeIf { it.matches(Regex("\\d{1,5}")) }?.toIntOrNull()
    }
}
