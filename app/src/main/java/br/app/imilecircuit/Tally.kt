package br.app.imilecircuit

/**
 * Conferência da leitura: compara o que foi visto NESTA leitura com os totais que o app de entregas mostra.
 * [packages]/[cards] = lidos agora; [packagesTotal]/[cardsTotal] = totais da tela (null = a tela não informa).
 */
class Tally(val packages: Int, val cards: Int, val packagesTotal: Int?, val cardsTotal: Int?) {
    private val missingPackages = ((packagesTotal ?: packages) - packages).coerceAtLeast(0)
    private val missingCards = ((cardsTotal ?: cards) - cards).coerceAtLeast(0)

    /**
     * Falta ler? O total de entregas está na própria lista, então decide sozinho quando existe. O de pacotes pode estar
     * velho ("Tarefas de Hoje" só atualiza ao passar pela tela inicial): se todas as entregas foram lidas, não relê à toa.
     */
    val missing: Boolean get() = if (cardsTotal != null) missingCards > 0 else missingPackages > 0
    private val extra: Boolean get() = packages > (packagesTotal ?: packages) || cards > (cardsTotal ?: cards)

    private fun packs(n: Int) = "$n " + if (n == 1) "pacote" else "pacotes"
    private fun places(n: Int) = "$n " + if (n == 1) "parada" else "paradas"
    private val read: String get() = if (packagesTotal != null) "$packages de ${packs(packagesTotal)}" else packs(packages)
    /** Para a pessoa só existem pacotes e paradas: cartão que falta é, no mínimo, um pacote que falta. */
    private val lack: String get() = packs(maxOf(missingPackages, missingCards))

    fun progress(attempt: Int) = "Lendo… $read" + if (attempt > 1) " (${attempt}ª tentativa)" else ""

    fun retry(attempt: Int) = "Falta ler $lack — relendo (${attempt}ª tentativa)"

    /** Só leva ✓ quando todos os totais que a tela informa batem. [stops] = paradas (endereços) montadas com o que foi lido. */
    fun result(attempt: Int, stops: Int): String = when {
        packages == 0 -> "Não achei pacotes nesta tela. Abra Tarefas de Hoje, na aba Entrega, e tente de novo"
        packagesTotal == null && cardsTotal == null -> "Li ${packs(packages)} · ${places(stops)}. A tela não mostrou o total, confira"
        missing -> "Faltou ler $lack depois de $attempt ${if (attempt == 1) "tentativa" else "tentativas"} — confira ($read)"
        extra -> "Leu $read — confira em Paradas"
        missingPackages > 0 -> "Leu $read — o total não bateu, confira"
        else -> "Pronto! $read ✓ · ${places(stops)}"
    }
}
