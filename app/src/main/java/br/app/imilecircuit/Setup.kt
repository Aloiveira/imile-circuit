package br.app.imilecircuit

import android.content.Context

/**
 * Primeira configuração: decide qual passo mostrar. Só regras, sem tela (testado em SetupTest).
 * O fluxo segue o que aconteceu (ligou ou não ligou) e a versão do Android; a marca só troca palavras.
 * Tudo aqui é estado DESTE aparelho: não entra na cópia de memória ([local]).
 */
object Setup {
    enum class Passo(val parou: String) {
        ACEITE("explicação do começo"), LIGAR("ligar a chave"), PERGUNTA("voltei e não ligou"), LIBERAR("permitir configurações restritas"),
        CHAVE("ligar a chave depois de liberar"), ACHAR1("não achei a opção (1 de 3)"), ACHAR2("não achei a opção (2 de 3)"),
        ACHAR3("não achei a opção (3 de 3)"), RESPOSTA("não achei a opção"), ESPERA("conferindo a leitura"), PARADA("a leitura parou"), PRONTO("pronto")
    }
    /** Tela do Android que o guia abriu; ao voltar, diz o que vem depois. */
    enum class Tela { LISTA, LIBERAR, AVISO, PAGINA }
    enum class Resposta(val texto: String) {
        RESTRITA("Configuração restrita"), ADMIN("Administrador ou empresa"), PROTECAO("Proteção Avançada"), OUTRA("Outra coisa")
    }
    enum class Leitura { DESLIGADA, CONFERINDO, ATIVA, PARADA }

    /** [ligada] = chave ligada no Android; [ativa] = o serviço está mesmo rodando; [esperou] = já deu tempo de ele subir. */
    data class Estado(
        val sdk: Int, val ligada: Boolean, val ativa: Boolean = ligada, val esperou: Boolean = false, val aceitou: Boolean = false,
        val passo: Passo? = null, val tela: Tela? = null, val falhas: Int = 0, val buscas: Int = 0
    )

    const val PRAZO = 10 * 60_000L
    const val ESPERA_MS = 5_000L
    private const val ANDROID13 = 33

    fun passo(e: Estado): Passo {
        if (e.ligada) return if (e.ativa) Passo.PRONTO else if (e.esperou) Passo.PARADA else Passo.ESPERA
        if (!e.aceitou) return Passo.ACEITE
        if (e.sdk < ANDROID13) return Passo.LIGAR          // Android 11 e 12 não têm "configuração restrita"
        val p = when (e.tela) {
            Tela.LISTA -> Passo.PERGUNTA
            Tela.LIBERAR, Tela.PAGINA -> Passo.CHAVE
            Tela.AVISO -> Passo.ACHAR2
            null -> e.passo ?: Passo.LIGAR
        }
        return if (p in setOf(Passo.ACEITE, Passo.ESPERA, Passo.PARADA, Passo.PRONTO)) Passo.LIGAR else p
    }

    /** "Não achei essa opção": continua de onde a procura parou. */
    fun semOpcao(buscas: Int) = when { buscas <= 0 -> Passo.ACHAR1; buscas == 1 -> Passo.ACHAR2; else -> Passo.ACHAR3 }

    fun anterior(p: Passo): Passo? = when (p) {
        Passo.PERGUNTA -> Passo.LIGAR
        Passo.LIBERAR -> Passo.PERGUNTA
        Passo.CHAVE, Passo.ACHAR1 -> Passo.LIBERAR
        Passo.ACHAR2 -> Passo.ACHAR1
        Passo.ACHAR3 -> Passo.ACHAR2
        Passo.RESPOSTA -> Passo.ACHAR3
        else -> null
    }

    fun leitura(ligada: Boolean, ativa: Boolean, semServicoMs: Long) = when {
        !ligada -> Leitura.DESLIGADA
        ativa -> Leitura.ATIVA
        semServicoMs >= ESPERA_MS -> Leitura.PARADA
        else -> Leitura.CONFERINDO
    }

    /** Tocou em "Abrir app de entregas": sem a leitura de pé a bolha não aparece, então nunca abre calado. */
    enum class Abrir { ABRE, ESPERA, AVISA, GUIA }
    fun aoAbrir(l: Leitura) = when (l) {
        Leitura.ATIVA -> Abrir.ABRE; Leitura.CONFERINDO -> Abrir.ESPERA; Leitura.PARADA -> Abrir.AVISA; Leitura.DESLIGADA -> Abrir.GUIA
    }

    fun pedeAjuda(falhas: Int) = falhas >= 2

    /** Tempo contado desde que o celular ligou: reiniciar ou mudar a hora não reabre o guia por engano. */
    fun noPrazo(quando: Long, boot: Int, agora: Long, bootAgora: Int) = quando > 0 && boot == bootAgora && agora - quando in 0..PRAZO

    /**
     * O Painel abre o guia sozinho? Sim na volta de uma tela que o próprio guia abriu, ou enquanto a primeira
     * configuração deste aparelho não terminou. Quem fechou ou disse "Agora não" não é chamado de novo.
     */
    fun abrirSozinho(ligada: Boolean, pronto: Boolean, fechou: Boolean, voltaPendente: Boolean) =
        !fechou && (voltaPendente || (!ligada && !pronto))

    /** Só muda a palavra do texto; o passo é igual em toda marca. */
    fun secao(marca: String) = if (marca.contains("samsung", true)) "Apps instalados" else "Apps baixados"
    fun xiaomi(marca: String) = listOf("xiaomi", "redmi", "poco").any { marca.contains(it, true) }

    /** Texto do PEDIR AJUDA. Só dados do aparelho e do passo: nunca lista, endereço, nome ou diagnóstico. */
    fun ajuda(versao: String, marca: String, modelo: String, android: String, sdk: Int, sistema: String, leitura: Leitura, parou: Passo, falhas: Int, viu: Boolean?, resposta: Resposta?): String =
        listOfNotNull(
            if (leitura == Leitura.ATIVA) "Preciso de ajuda com o PackRota." else "Preciso de ajuda para ligar o PackRota.",
            "Versão: $versao", "Marca: $marca", "Modelo: $modelo", "Android: $android (API $sdk)", "Sistema: $sistema",
            "Leitura: " + when (leitura) { Leitura.ATIVA -> "ligada"; Leitura.PARADA -> "ligada, mas parada"; Leitura.CONFERINDO -> "ligada, conferindo"; Leitura.DESLIGADA -> "desligada" },
            "Parei em: ${parou.parou}", "Tentativas sem ligar: $falhas",
            "Vi o aviso \"Configuração restrita\": " + when (viu) { true -> "sim"; false -> "não"; null -> "não sei" },
            resposta?.let { "O aviso dizia: ${it.texto}" }
        ).joinToString("\n")

    // ---------------- guardado no aparelho ("config"), fora da cópia de memória ----------------
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("config", Context.MODE_PRIVATE)
    /** Chaves do guia, inclusive a antiga "guia_visto" das cópias já salvas ("guia" sozinha é a aba aberta). */
    fun local(chave: String) = chave.startsWith("guia_")

    fun estado(ctx: Context, sdk: Int, ligada: Boolean, ativa: Boolean, esperou: Boolean = false): Estado = prefs(ctx).let { p ->
        Estado(sdk, ligada, ativa, esperou, p.getBoolean("guia_aceite", false), nome<Passo>(p.getString("guia_passo", null)),
            nome<Tela>(p.getString("guia_tela", null)), p.getInt("guia_falhas", 0), p.getInt("guia_buscas", 0))
    }
    private inline fun <reified T : Enum<T>> nome(s: String?): T? = enumValues<T>().firstOrNull { it.name == s }

    fun aceitou(ctx: Context) = prefs(ctx).edit().putBoolean("guia_aceite", true).putBoolean("guia_fechou", false).apply()
    fun guarda(ctx: Context, p: Passo) = prefs(ctx).edit().putString("guia_passo", p.name).apply()
    /** A pessoa fechou ou disse "Agora não": o guia só volta pelo botão. */
    fun fechou(ctx: Context) = prefs(ctx).edit().putBoolean("guia_fechou", true).putBoolean("guia_volta", false).remove("guia_tela").apply()
    /** A pessoa tocou em CONTINUAR. */
    fun quis(ctx: Context) = prefs(ctx).edit().putBoolean("guia_fechou", false).apply()

    fun abriu(ctx: Context, tela: Tela, agora: Long, boot: Int) {
        val p = prefs(ctx); val b = p.getInt("guia_buscas", 0)
        p.edit().putString("guia_tela", tela.name).putLong("guia_quando", agora).putInt("guia_boot", boot).putBoolean("guia_volta", true).putBoolean("guia_fechou", false)
            .putInt("guia_buscas", when (tela) { Tela.AVISO -> maxOf(b, 1); Tela.PAGINA -> maxOf(b, 2); else -> b }).apply()
    }

    /** O guia apareceu de novo: calcula o passo, conta a tentativa que falhou e gasta o pedido de volta. */
    fun voltou(ctx: Context, e: Estado): Passo {
        val s = passo(e); val ed = prefs(ctx).edit().putBoolean("guia_volta", false)
        if (e.ligada) {
            ed.putBoolean("guia_pronto", true)
            listOf("guia_tela", "guia_passo", "guia_falhas", "guia_buscas", "guia_viu", "guia_resposta").forEach { ed.remove(it) }
        } else if (e.aceitou) {
            if (e.tela == Tela.LISTA || e.tela == Tela.AVISO) ed.putInt("guia_falhas", e.falhas + 1)
            ed.remove("guia_tela").putString("guia_passo", s.name)
        }
        ed.apply(); return s
    }

    /** O serviço ligou: foi por um pedido recente do guia? Responde sim uma vez só. */
    fun gastaVolta(ctx: Context, agora: Long, boot: Int): Boolean {
        val p = prefs(ctx); if (!p.getBoolean("guia_volta", false)) return false
        p.edit().putBoolean("guia_volta", false).apply()
        return noPrazo(p.getLong("guia_quando", 0), p.getInt("guia_boot", 0), agora, boot)
    }

    fun deveAbrir(ctx: Context, ligada: Boolean, agora: Long, boot: Int): Boolean {
        val p = prefs(ctx)
        val volta = p.getString("guia_tela", null) != null && noPrazo(p.getLong("guia_quando", 0), p.getInt("guia_boot", 0), agora, boot)
        val abre = abrirSozinho(ligada, p.getBoolean("guia_pronto", false), p.getBoolean("guia_fechou", false), volta)
        if (ligada) p.edit().putBoolean("guia_pronto", true).apply()
        return abre
    }

    fun viu(ctx: Context, sim: Boolean) = prefs(ctx).edit().putString("guia_viu", if (sim) "sim" else "nao").apply()
    fun viu(ctx: Context): Boolean? = when (prefs(ctx).getString("guia_viu", null)) { "sim" -> true; "nao" -> false; else -> null }
    /** Resposta do 3 de 3; a próxima procura recomeça do 1. */
    fun responde(ctx: Context, r: Resposta) {
        prefs(ctx).edit().putString("guia_resposta", r.name).putInt("guia_buscas", 0).apply()
        viu(ctx, r == Resposta.RESTRITA)
    }
    fun resposta(ctx: Context): Resposta? = nome<Resposta>(prefs(ctx).getString("guia_resposta", null))

    fun semBateria(ctx: Context) = prefs(ctx).edit().putBoolean("guia_bateria_nao", true).apply()
    /** Xiaomi: sem o "Início automático" a limpeza de apps derruba a leitura e ela não volta. Não dá para o app conferir: a pessoa diz que ligou. */
    fun inicioFeito(ctx: Context) = prefs(ctx).edit().putBoolean("guia_inicio_ok", true).apply()
    fun faltaInicio(ctx: Context, marca: String) = xiaomi(marca) && !prefs(ctx).getBoolean("guia_inicio_ok", false)
    fun recusouBateria(ctx: Context) = prefs(ctx).getBoolean("guia_bateria_nao", false)
}
