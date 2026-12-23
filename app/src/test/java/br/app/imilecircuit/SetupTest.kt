package br.app.imilecircuit

import br.app.imilecircuit.Setup.Estado
import br.app.imilecircuit.Setup.Passo
import br.app.imilecircuit.Setup.Tela
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Primeira configuração: qual passo aparece em cada situação. */
class SetupTest {
    private val ctx = FakeCtx()
    private var sdk = 34; private var on = false; private var up = false
    private var agora = 100_000L; private var boot = 7
    private fun estado(esperou: Boolean = false) = Setup.estado(ctx, sdk, on, up, esperou)
    private fun volta() = Setup.voltou(ctx, estado())
    private fun abre(t: Tela) = Setup.abriu(ctx, t, agora, boot)
    private fun painelAbre() = Setup.deveAbrir(ctx, on, agora, boot)
    private fun liga() { on = true; up = true }
    private fun cfg() = ctx.getSharedPreferences("config", 0)

    @Test fun semAceitarNenhumPassoAbreTela() {
        assertEquals(Passo.ACEITE, volta())
        for (t in Tela.values()) assertEquals(Passo.ACEITE, Setup.passo(Estado(34, false, tela = t, passo = Passo.LIBERAR)))
        Setup.aceitou(ctx); assertEquals(Passo.LIGAR, volta())
    }
    @Test fun android11e12NuncaVeemLiberar() {
        Setup.aceitou(ctx)
        for (v in 30..32) {
            sdk = v
            for (t in Tela.values()) for (p in Passo.values()) assertEquals(Passo.LIGAR, Setup.passo(Estado(v, false, aceitou = true, passo = p, tela = t, falhas = 3)))
            abre(Tela.LISTA); assertEquals(Passo.LIGAR, volta())
        }
        assertEquals(3, estado().falhas); liga(); assertEquals(Passo.PRONTO, volta())
    }
    @Test fun android13TentaPrimeiroELiberaSoDepoisDaFalha() {
        for (v in listOf(33, 34, 35, 36)) {
            ctx.all.clear(); sdk = v; on = false; up = false
            Setup.aceitou(ctx); assertEquals(Passo.LIGAR, volta())
            abre(Tela.LISTA); assertEquals(Passo.PERGUNTA, volta()); assertEquals(1, estado().falhas)
            Setup.guarda(ctx, Passo.LIBERAR); assertEquals(Passo.LIBERAR, volta())
            abre(Tela.LIBERAR); assertEquals(Passo.CHAVE, volta()); assertEquals(1, estado().falhas)
            abre(Tela.LISTA); liga(); assertEquals(Passo.PRONTO, volta())
        }
    }
    @Test fun instaladoPorLojaLigaNaPrimeira() {
        Setup.aceitou(ctx); volta(); abre(Tela.LISTA); liga()
        assertEquals(Passo.PRONTO, volta()); assertEquals(0, estado().falhas)
    }
    @Test fun avisoNaoApareceuVoltaParaLigarEPedeAjudaNaSegundaFalha() {
        Setup.aceitou(ctx)
        abre(Tela.LISTA); assertEquals(Passo.PERGUNTA, volta()); assertFalse(Setup.pedeAjuda(estado().falhas))
        Setup.viu(ctx, false); Setup.guarda(ctx, Passo.LIGAR); assertEquals(Passo.LIGAR, volta())
        abre(Tela.LISTA); assertEquals(Passo.PERGUNTA, volta()); assertTrue(Setup.pedeAjuda(estado().falhas))
        assertEquals(false, Setup.viu(ctx))
    }
    @Test fun naoAchouAOpcaoAndaUmPassoPorVez() {
        Setup.aceitou(ctx); Setup.guarda(ctx, Setup.semOpcao(estado().buscas)); assertEquals(Passo.ACHAR1, volta())
        abre(Tela.AVISO); assertEquals(Passo.ACHAR2, volta())
        abre(Tela.PAGINA); assertEquals(Passo.CHAVE, volta())
        assertEquals(Passo.ACHAR3, Setup.semOpcao(estado().buscas))
        for (r in listOf(Setup.Resposta.ADMIN, Setup.Resposta.PROTECAO)) {
            Setup.responde(ctx, r); Setup.guarda(ctx, Passo.RESPOSTA)
            assertEquals(Passo.RESPOSTA, volta()); assertEquals(r, Setup.resposta(ctx)); assertEquals(false, Setup.viu(ctx))
        }
        assertEquals("a próxima procura recomeça", Passo.ACHAR1, Setup.semOpcao(estado().buscas))
    }
    @Test fun recusouNaoEChamadoDeNovoMasPodeContinuar() {
        assertTrue(painelAbre()); Setup.fechou(ctx); assertFalse(painelAbre()); assertFalse(painelAbre())
        Setup.quis(ctx); assertEquals(Passo.ACEITE, volta())
        Setup.aceitou(ctx); abre(Tela.LISTA); volta(); Setup.fechou(ctx); assertFalse(painelAbre()); assertEquals(Passo.PERGUNTA, volta())
    }
    @Test fun retomaNoMesmoPasso() {
        Setup.aceitou(ctx)
        for (p in listOf(Passo.LIGAR, Passo.PERGUNTA, Passo.LIBERAR, Passo.CHAVE, Passo.ACHAR1, Passo.ACHAR2, Passo.ACHAR3, Passo.RESPOSTA)) {
            Setup.guarda(ctx, p); assertTrue(painelAbre()); assertEquals(p, volta()); assertEquals(p, volta())
        }
    }
    @Test fun jaConfiguradoNaoVeOGuia() {
        liga(); assertFalse(painelAbre()); assertEquals(Passo.PRONTO, Setup.passo(estado()))
        up = false; assertFalse(painelAbre())
    }
    @Test fun atualizouEALeituraDesligou() {
        liga(); assertFalse(painelAbre())
        on = false; up = false; assertFalse("só o cartão do Painel, sem abrir sozinho", painelAbre())
        Setup.quis(ctx); assertFalse(painelAbre()); assertEquals(Passo.ACEITE, volta())
        Setup.aceitou(ctx); assertEquals(Passo.LIGAR, volta())
        abre(Tela.LISTA); assertTrue("voltou pelo ícone", painelAbre()); assertEquals(Passo.PERGUNTA, volta()); assertFalse(painelAbre())
    }
    @Test fun memoriaAntigaEmCelularNovoNaoEscondeOGuia() {
        val b = { v: Boolean -> JSONObject().put("t", "b").put("v", v) }
        val antiga = JSONObject().put("guia_visto", b(true)).put("guia_pronto", b(true)).put("guia_aceite", b(true)).put("guia_fechou", b(true))
            .put("enviar_circuit", b(false)).put("app_entregas", JSONObject().put("t", "s").put("v", "app.exemplo"))
        Persist.restore(ctx, "config", antiga, false)
        assertEquals(setOf("enviar_circuit", "app_entregas"), cfg().all.keys)
        assertTrue(painelAbre()); assertEquals(Passo.ACEITE, volta())
        assertFalse("a aba aberta não é do guia", Setup.local("guia"))
    }
    @Test fun restaurarNaoApagaOPassoDesteCelular() {
        Setup.aceitou(ctx); Setup.guarda(ctx, Passo.LIBERAR)
        Persist.restore(ctx, "config", JSONObject().put("guia_aceite", JSONObject().put("t", "b").put("v", false)), false)
        assertEquals(Passo.LIBERAR, volta())
    }
    @Test fun voltaSozinhoUmaVezENoPrazo() {
        assertFalse("ligou sem o guia", Setup.gastaVolta(ctx, agora, boot))
        Setup.aceitou(ctx); abre(Tela.LISTA)
        assertTrue(Setup.gastaVolta(ctx, agora + 60_000, boot)); assertFalse(Setup.gastaVolta(ctx, agora + 60_001, boot))
        abre(Tela.LISTA); assertFalse("passou de 10 min", Setup.gastaVolta(ctx, agora + Setup.PRAZO + 1, boot))
        abre(Tela.LISTA); assertFalse("reiniciou o celular", Setup.gastaVolta(ctx, agora + 1, boot + 1))
        abre(Tela.LISTA); assertFalse(Setup.gastaVolta(ctx, 5, boot))
        abre(Tela.LISTA); volta(); assertFalse("já tinha voltado", Setup.gastaVolta(ctx, agora + 1, boot))
        abre(Tela.LISTA); Setup.fechou(ctx); assertFalse(Setup.gastaVolta(ctx, agora + 1, boot))
    }
    @Test fun ligouEVoltouPeloIconeMostraOFimUmaVez() {
        Setup.aceitou(ctx); abre(Tela.LISTA); liga()
        assertTrue(painelAbre()); assertEquals(Passo.PRONTO, volta()); assertFalse(painelAbre())
    }
    @Test fun ligadaMasParadaEsperaCincoSegundos() {
        on = true
        assertEquals(Passo.ESPERA, Setup.passo(estado())); assertEquals(Passo.PARADA, Setup.passo(estado(esperou = true)))
        assertEquals(Setup.Leitura.CONFERINDO, Setup.leitura(true, false, 4_999)); assertEquals(Setup.Leitura.PARADA, Setup.leitura(true, false, 5_000))
        assertEquals(Setup.Leitura.ATIVA, Setup.leitura(true, true, 0)); assertEquals(Setup.Leitura.DESLIGADA, Setup.leitura(false, true, 9_000))
    }
    @Test fun nuncaAbreAsEntregasSemABolha() {
        assertEquals(Setup.Abrir.ABRE, Setup.aoAbrir(Setup.leitura(true, true, 0)))
        assertEquals(Setup.Abrir.ESPERA, Setup.aoAbrir(Setup.leitura(true, false, 0)))
        assertEquals(Setup.Abrir.AVISA, Setup.aoAbrir(Setup.leitura(true, false, Setup.ESPERA_MS)))
        assertEquals(Setup.Abrir.GUIA, Setup.aoAbrir(Setup.leitura(false, false, 0)))
    }
    @Test fun abrirDesfazOXMesmoSemOServico() {
        val p = ctx.getSharedPreferences("config", android.content.Context.MODE_PRIVATE)
        p.edit().putBoolean("bolha_fechada", true).commit()
        ReaderService.wakeUp(ctx)
        assertFalse(p.getBoolean("bolha_fechada", true))
    }
    @Test fun inicioAutomaticoSoNaXiaomiEUmaVez() {
        assertTrue(Setup.faltaInicio(ctx, "Xiaomi")); assertFalse(Setup.faltaInicio(ctx, "Blackview"))
        Setup.inicioFeito(ctx); assertFalse(Setup.faltaInicio(ctx, "Xiaomi"))
    }
    @Test fun marcaSoTrocaAPalavra() {
        assertEquals("Apps instalados", Setup.secao("Samsung samsung")); assertEquals("Apps baixados", Setup.secao("MarcaNova")); assertEquals("Apps baixados", Setup.secao("Xiaomi POCO"))
        assertTrue(Setup.xiaomi("Xiaomi Redmi")); assertFalse(Setup.xiaomi("Motorola"))
    }
    @Test fun textoDeAjudaSoTemDadosDoAparelho() {
        val antes = ReaderService.lastDump
        try {
            ReaderService.lastDump = "Cliente Exemplo, Rua Exemplo 100"
            val t = Setup.ajuda("1.0", "MarcaX", "ModeloY", "13", 33, "SistemaZ", Setup.Leitura.DESLIGADA, Passo.RESPOSTA, 2, null, Setup.Resposta.OUTRA)
            assertEquals(listOf("Preciso de ajuda para ligar o PackRota.", "Versão: 1.0", "Marca: MarcaX", "Modelo: ModeloY", "Android: 13 (API 33)", "Sistema: SistemaZ", "Leitura: desligada",
                "Parei em: não achei a opção", "Tentativas sem ligar: 2", "Vi o aviso \"Configuração restrita\": não sei", "O aviso dizia: Outra coisa"), t.split("\n"))
        } finally { ReaderService.lastDump = antes }
    }
}
