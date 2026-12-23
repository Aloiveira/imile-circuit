package br.app.imilecircuit

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import br.app.imilecircuit.Setup.Passo
import br.app.imilecircuit.Setup.Tela

private const val FULL = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/**
 * Primeira configuração: um passo por tela. Quem decide o passo é [Setup]; aqui ficam os textos e os botões.
 * O guia abre a tela certa do Android e percebe a volta. Ligar, liberar ou recusar é sempre a pessoa que faz.
 */
class GuideActivity : Activity() {
    companion object {
        /** O guia está na frente agora? (o serviço não precisa abrir de novo) */
        @Volatile var naTela = false; private set
        const val AJUDA = "ajuda"
    }

    private lateinit var root: LinearLayout
    private lateinit var progresso: android.widget.TextView
    private lateinit var sairBtn: android.widget.TextView
    private lateinit var scroll: ScrollView
    private lateinit var col: LinearLayout
    private lateinit var pe: LinearLayout
    private var exemplo: ExemploView? = null
    private var passo = Passo.ACEITE
    private var mostrado: String? = null
    private var ajuda = false
    private val main = Handler(Looper.getMainLooper())
    private var desde = 0L                          // quando a chave foi vista ligada sem o serviço rodando
    private var visto: Pair<Boolean, Boolean>? = null

    private val marca = "${Build.MANUFACTURER} ${Build.BRAND}"
    private val letra get() = resources.configuration.fontScale
    /** Letra grande ou tela baixa: só o botão principal fica preso embaixo; o resto rola. */
    private val apertado get() = letra > 1.3f || resources.configuration.screenHeightDp < 600

    /** A pessoa acabou de tocar em "Pedir ajuda": uma volta antiga pendente não pode trocar a tela. */
    private var pediuAjuda = false

    private fun ligada() = ReaderService.isEnabled(this)
    private fun ativa() = ReaderService.instance != null
    private fun estado() = Setup.estado(this, Build.VERSION.SDK_INT, ligada(), ativa(), desde > 0 && SystemClock.elapsedRealtime() - desde >= Setup.ESPERA_MS)

    override fun onCreate(savedInstanceState: Bundle?) {
        Theme.apply(this)
        super.onCreate(savedInstanceState)
        Theme.bars(this, C.top, C.bg)
        Fit.turn(this); val lado = Fit.side(this, 600, 20)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg) }
        val topo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(C.top)
            setPadding(lado, dp(4), lado - dp(12), dp(4))
        }
        progresso = label("", 18f, Color.WHITE, true, fit = true)
        topo.addView(progresso, LinearLayout.LayoutParams(0, WRAP, 1f))
        sairBtn = label("", 18f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; minHeight = dp(54); minWidth = dp(54); setPadding(dp(12), dp(8), dp(12), dp(8))
            background = touchable(rounded(Color.TRANSPARENT, 16)); setOnClickListener { sair() }
        }
        topo.addView(sairBtn); root.addView(topo)
        scroll = ScrollView(this)
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(lado, dp(20), lado, dp(20)) }
        scroll.addView(col); root.addView(scroll, LinearLayout.LayoutParams(FULL, 0, 1f))
        pe = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(lado, dp(4), lado, dp(14)) }
        root.addView(pe, LinearLayout.LayoutParams(FULL, WRAP))
        setContentView(root)
        ajuda = savedInstanceState?.getBoolean(AJUDA) ?: intent.getBooleanExtra(AJUDA, false)
        pediuAjuda = savedInstanceState == null && ajuda
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putBoolean(AJUDA, ajuda) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); ajuda = i.getBooleanExtra(AJUDA, false); pediuAjuda = ajuda }

    override fun onResume() {
        super.onResume()
        naTela = true; GuideReturn.esconde(); desde = 0L
        atualiza()
    }
    override fun onPause() { naTela = false; main.removeCallbacks(vigia); exemplo?.anda(false); super.onPause() }

    /** Lê o estado real do aparelho e mostra o passo que falta. */
    private fun atualiza() {
        val on = ligada(); val up = ativa()
        if (!on || up) desde = 0L else if (desde == 0L) desde = SystemClock.elapsedRealtime()
        visto = on to up
        val e = estado()
        if (e.tela != null && !pediuAjuda) ajuda = false           // voltou de uma tela do Android: o que vale é o próximo passo
        pediuAjuda = false
        passo = Setup.voltou(this, e)
        mostra()
        main.removeCallbacks(vigia); if (passo != Passo.PRONTO) main.postDelayed(vigia, 500)
    }
    /** A chave pode ser registrada um instante depois da volta, e o serviço leva um momento para subir. */
    private val vigia = object : Runnable {
        override fun run() {
            val e = estado()
            if (visto != (ligada() to ativa()) || (e.ligada && Setup.passo(e) != passo)) atualiza() else main.postDelayed(this, 500)
        }
    }

    private fun ir(p: Passo) { ajuda = false; Setup.guarda(this, p); passo = p; mostra() }
    private fun abre(t: Tela) {
        val e = estado()
        if (!e.ligada && !e.aceitou) return
        if (!GuideScreens.abre(this, t, destaca = t == Tela.LISTA && e.falhas == 0))
            Ask(this, Ask.Kind.WARN, "Esta tela não abriu", "Abra as Configurações do aparelho e procure Acessibilidade.").main("Entendi").show()
    }

    private fun sair() {
        if (ajuda && passo != Passo.PRONTO && mostrado != null && !intent.getBooleanExtra(AJUDA, false)) { ajuda = false; mostra(); return }
        if (passo != Passo.PRONTO) Setup.fechou(this)
        if (isTaskRoot) startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val antes = Setup.anterior(passo)
        if (ajuda || antes == null) sair() else ir(antes)
    }

    // ------------------------------------------------------------------ os passos

    private fun mostra() {
        exemplo?.anda(false); exemplo = null
        col.removeAllViews(); pe.removeAllViews()
        val fim = passo == Passo.PRONTO
        progresso.text = when { ajuda -> "PackRota"; fim -> "Pronto"; passo == Passo.ACEITE -> "Passo 1 de 2"; else -> "Passo 2 de 2" }
        val nome = if (ajuda) "Voltar" else if (fim) "Fechar" else "Agora não"
        sairBtn.text = if (letra > 1.5f) "✕" else nome; sairBtn.contentDescription = nome
        if (ajuda) telaAjuda() else when (passo) {
            Passo.ACEITE -> aceite()
            Passo.LIGAR -> ligar()
            Passo.PERGUNTA -> pergunta()
            Passo.LIBERAR -> liberar()
            Passo.CHAVE -> {
                titulo("Agora ligue a chave"); passosDaChave()
                desenho(Cena.CHAVE) { abre(Tela.LISTA) }
                botao("ABRIR A TELA") { abre(Tela.LISTA) }
                link("Não achei essa opção") { ir(Setup.semOpcao(estado().buscas)) }; voltar()
            }
            Passo.ACHAR1 -> {
                titulo("1 de 3"); texto("Ache *PackRota* na lista (desça a tela, se precisar) e toque nele. Espere o aviso. Toque em *OK* e volte.")
                desenho(Cena.AVISO) { abre(Tela.AVISO) }
                botao("ABRIR A LISTA") { abre(Tela.AVISO) }; voltar()
            }
            Passo.ACHAR2 -> {
                titulo("2 de 3"); texto("No alto tem que estar escrito *PackRota*. Toque em *⋮*. Depois desça até o fim.")
                texto("Procure *Permitir configurações restritas*.")
                desenho(Cena.LIBERAR) { abre(Tela.PAGINA) }
                botao("ABRIR A PÁGINA DO APP") { abre(Tela.PAGINA) }; voltar()
            }
            Passo.ACHAR3 -> {
                titulo(if (estado().buscas >= 2) "3 de 3. O que dizia o aviso?" else "O que dizia o aviso?")
                Setup.Resposta.values().forEach { r -> opcao(r.texto) { Setup.responde(this, r); ir(Passo.RESPOSTA) } }
                voltar()
            }
            Passo.RESPOSTA -> resposta()
            Passo.ESPERA -> { titulo("Só um instante"); texto("Conferindo se a leitura ligou…") }
            Passo.PARADA -> {
                titulo("A leitura parou."); texto("O aparelho fechou o PackRota. *Desligue a chave do PackRota e ligue de novo.* Não voltou? Reinicie o aparelho.")
                botao("ABRIR A TELA") { abre(Tela.LISTA) }; pedirAjuda()
            }
            Passo.PRONTO -> pronto()
        }
        val chave = "$passo $ajuda"
        if (chave != mostrado) {
            mostrado = chave; scroll.scrollTo(0, 0)
            (col.findViewWithTag<View>("titulo"))?.let { t -> t.post { t.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) } }
        }
        pe.visibility = if (pe.childCount == 0) View.GONE else View.VISIBLE
        if (naTela) exemplo?.anda(true)
    }

    private fun aceite() {
        titulo("O PackRota lê a lista por você")
        texto("Para isso, usa a Acessibilidade. Ela permite *ver a tela e tocar nela*.")
        ponto("No app de entregas: lê nomes, endereços e pacotes, e rola a lista. Se faltar um endereço, tira uma foto da tela para ler. A foto não é guardada.")
        ponto("No Circuit: lê a rota e põe os pacotes, só quando você pede.")
        ponto("Vê qual app está aberto, para mostrar a bolha.")
        texto("O PackRota não usa internet. Só sai do aparelho o que você enviar, como a planilha.")
        botao("CONCORDO, CONTINUAR") { Setup.aceitou(this); atualiza() }
        link("Agora não") { sair() }
    }

    private fun passosDaChave() {
        numero(1, "Toque em *ABRIR A TELA*.")
        numero(2, "Ache *PackRota – leitura de entregas*. Não achou? *Desça a tela* e toque em *${Setup.secao(marca)}*. O nome pode ser outro.")
        numero(3, "Ligue a chave e toque em *Permitir*.")
    }

    private fun ligar() {
        titulo("Ligue o PackRota")
        if (estado().falhas > 0) texto("*Ainda não ligou.* Vamos tentar de novo.")
        passosDaChave()
        if (Build.VERSION.SDK_INT >= 33) nota("Apareceu \"Configuração restrita\"? Toque em *OK* e volte aqui. É normal.")
        desenho(Cena.CHAVE) { abre(Tela.LISTA) }
        botao("ABRIR A TELA") { abre(Tela.LISTA) }
        if (Setup.pedeAjuda(estado().falhas)) pedirAjuda()
    }

    private fun pergunta() {
        titulo("Ainda não ligou."); texto("O que apareceu?")
        val sim = "\"CONFIGURAÇÃO RESTRITA\"" to { Setup.viu(this, true); ir(Passo.LIBERAR) }
        val nao = "NÃO APARECEU ISSO" to { Setup.viu(this, false); ir(Passo.LIGAR) }
        // a origem só muda a ordem dos botões; os dois caminhos continuam na tela
        val ordem = if (daLoja()) listOf(nao, sim) else listOf(sim, nao)
        ordem.forEachIndexed { i, (t, act) -> botao(t, i == 0, act) }
        if (Setup.pedeAjuda(estado().falhas)) { link("Apareceu outro aviso") { ir(Passo.ACHAR3) }; pedirAjuda() }
    }
    private fun daLoja() = runCatching {
        val i = packageManager.getInstallSourceInfo(packageName)
        i.installingPackageName == "com.android.vending" || (Build.VERSION.SDK_INT >= 33 && i.packageSource == android.content.pm.PackageInstaller.PACKAGE_SOURCE_STORE)
    }.getOrDefault(false)

    private fun liberar() {
        titulo("Falta liberar")
        texto("O Android pede isso porque o app não veio da Play Store. Só libere se confia em quem te passou o PackRota.")
        numero(1, "Toque em *⋮* no alto. Não tem? Desça até o fim da página.")
        numero(2, "Toque em *Permitir configurações restritas*.")
        numero(3, "Volte aqui.")
        desenho(Cena.LIBERAR) { abre(Tela.LIBERAR) }
        botao("ABRIR A TELA") { abre(Tela.LIBERAR) }
        link("Não achei essa opção") { ir(Setup.semOpcao(estado().buscas)) }
        if (Setup.pedeAjuda(estado().falhas)) pedirAjuda() else voltar()
    }

    private fun resposta() {
        when (Setup.resposta(this)) {
            Setup.Resposta.ADMIN -> { titulo("Fale com o responsável"); texto("Este aparelho é controlado por uma empresa ou responsável. Fale com quem cuida dele.") }
            Setup.Resposta.PROTECAO -> { titulo("Proteção Avançada"); texto("Essa proteção não aceita o PackRota. Não desligue só por causa dele.") }
            else -> { titulo("Vamos pedir ajuda"); texto("Este aparelho pode não ter essa opção. Não é erro seu.") }
        }
        botao("PEDIR AJUDA") { ajuda = true; mostra() }
        link("Tentar de novo") { ir(Passo.LIGAR) }; voltar()
    }

    private fun pronto() {
        titulo("Tudo pronto!"); texto("Abra a lista de entregas e toque na bolha.")
        if (Setup.faltaInicio(this, marca)) {
            val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = softCard(18, 6); setPadding(dp(22), dp(20), dp(22), dp(16)) }
            c.addView(label("Falta 1 passo para a bolha não sumir", 18f, C.ink, true))
            c.addView(label("Na tela que abrir, procure PackRota e ligue a chave. Depois volte aqui.", 18f, C.mute).apply { setPadding(0, dp(6), 0, dp(12)); setLineSpacing(0f, 1.2f) })
            c.addView(tecla("ABRIR INÍCIO AUTOMÁTICO", rounded(C.soft, 16), C.primary) { GuideScreens.abreInicio(this) }, LinearLayout.LayoutParams(FULL, WRAP))
            c.addView(tecla("Já liguei", rounded(Color.TRANSPARENT, 16), C.mute) { Setup.inicioFeito(this); mostra() }, LinearLayout.LayoutParams(FULL, WRAP).apply { topMargin = dp(4) })
            col.addView(c, LinearLayout.LayoutParams(FULL, WRAP).apply { topMargin = dp(20) })
        } else if (Setup.xiaomi(marca) && !Setup.recusouBateria(this) && !GuideScreens.bateriaLivre(this)) {
            val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = softCard(18, 6); setPadding(dp(22), dp(20), dp(22), dp(16)) }
            c.addView(label("Para a bolha não sumir", 18f, C.ink, true))
            c.addView(label("O aparelho pode fechar o PackRota para economizar bateria.", 18f, C.mute).apply { setPadding(0, dp(6), 0, dp(12)); setLineSpacing(0f, 1.2f) })
            c.addView(tecla("PERMITIR", rounded(C.soft, 16), C.primary) { GuideScreens.pedeBateria(this) }, LinearLayout.LayoutParams(FULL, WRAP))
            c.addView(tecla("Agora não", rounded(Color.TRANSPARENT, 16), C.mute) { Setup.semBateria(this); mostra() }, LinearLayout.LayoutParams(FULL, WRAP).apply { topMargin = dp(4) })
            col.addView(c, LinearLayout.LayoutParams(FULL, WRAP).apply { topMargin = dp(20) })
        }
        botao("ABRIR APP DE ENTREGAS") {
            startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.ABRIR_ENTREGAS, true)); finish()
        }
    }

    private fun telaAjuda() {
        val v = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "não sei"
        val on = ligada(); val up = ativa()
        val msg = Setup.ajuda(v, Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT, Build.DISPLAY,
            Setup.leitura(on, up, if (passo == Passo.PARADA) Setup.ESPERA_MS else 0), passo, estado().falhas, Setup.viu(this), Setup.resposta(this))
        titulo("Pedir ajuda"); texto("Veja o texto que vai na mensagem. Você escolhe para quem mandar.")
        col.addView(label(msg, 18f, C.ink).apply { background = rounded(C.card, 16, C.outline); setPadding(dp(16), dp(14), dp(16), dp(14)); setLineSpacing(0f, 1.25f) },
            LinearLayout.LayoutParams(FULL, WRAP).apply { topMargin = dp(16) })
        texto("Se puder, mande também uma foto da tela.")
        botao("ESCOLHER PARA QUEM MANDAR") {
            runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, msg), "Pedir ajuda")) }
        }
    }

    // ------------------------------------------------------------------ peças da tela

    /** Texto com *negrito*. */
    private fun rico(s: String): CharSequence = SpannableStringBuilder().apply {
        s.split('*').forEachIndexed { i, t ->
            val a = length; append(t)
            if (i % 2 == 1) setSpan(TypefaceSpan(F.of(this@GuideActivity, 700)), a, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    private fun poe(v: View, topo: Int) = col.addView(v, LinearLayout.LayoutParams(FULL, WRAP).apply { topMargin = dp(topo) })
    private fun titulo(t: String) {
        title = t
        poe(label(t, 26f, C.ink, strong = true).apply { tag = "titulo"; setLineSpacing(0f, 1.1f); isAccessibilityHeading = true }, 0)
    }
    private fun texto(t: String) = poe(label("", 18f, C.ink).apply { text = rico(t); setLineSpacing(0f, 1.25f) }, 12)
    private fun nota(t: String) = poe(label("", 18f, C.ink).apply {
        text = rico(t); setLineSpacing(0f, 1.25f); background = rounded(C.soft, 16); setPadding(dp(16), dp(12), dp(16), dp(12))
    }, 14)
    private fun linha(marca: View, t: String) = poe(LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false; addView(marca)
        addView(label("", 18f, C.ink).apply { text = rico(t); setLineSpacing(0f, 1.25f); setPadding(dp(12), dp(3), 0, 0) }, LinearLayout.LayoutParams(0, WRAP, 1f))
    }, 12)
    private fun numero(n: Int, t: String) = linha(label("$n", 18f, Color.WHITE, strong = true).apply {
        gravity = Gravity.CENTER; minWidth = dp(32); minHeight = dp(32); setPadding(dp(6), dp(2), dp(6), dp(2)); background = rounded(C.fill, 99)
    }, t)
    private fun ponto(t: String) = linha(label("•", 18f, C.primary, strong = true).apply {
        setPadding(dp(4), dp(3), 0, 0); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }, t)

    private fun tecla(t: String, fundo: Drawable, cor: Int, act: () -> Unit) = Button(this, null, 0).apply {
        text = t; isAllCaps = false; textSize = 18f; setTextColor(cor); typeface = F.of(context, 600); includeFontPadding = false; gravity = Gravity.CENTER
        minimumHeight = dp(54); setPadding(dp(14), dp(10), dp(14), dp(10)); background = touchable(fundo, ripple(cor)); isFocusable = true; setOnClickListener { act() }
    }
    /** Botão principal: sempre preso embaixo, fora da rolagem. */
    private fun botao(t: String, forte: Boolean = true, act: () -> Unit) =
        pe.addView(tecla(t, rounded(if (forte) C.fill else C.soft, 16), if (forte) Color.WHITE else C.primary, act).apply { minimumHeight = dp(60) },
            LinearLayout.LayoutParams(FULL, WRAP).apply { topMargin = dp(8) })
    private fun opcao(t: String, act: () -> Unit) = poe(tecla(t, rounded(C.card, 16, C.outline), C.ink, act).apply { minimumHeight = dp(60) }, 12)
    private fun link(t: String, act: () -> Unit) {
        val b = tecla(t, rounded(Color.TRANSPARENT, 16), C.primary, act)
        if (apertado) poe(b, 8) else pe.addView(b, LinearLayout.LayoutParams(FULL, WRAP).apply { topMargin = dp(2) })
    }
    private fun voltar() { Setup.anterior(passo)?.let { p -> link("Voltar") { ir(p) } } }
    private fun pedirAjuda() = link("PEDIR AJUDA") { ajuda = true; mostra() }

    /** Exemplo desenhado; tocar nele faz o mesmo que o botão. Some com letra muito grande, para sobrar espaço. */
    private fun desenho(c: Cena, act: () -> Unit) {
        if (letra > 1.5f || resources.configuration.screenHeightDp < 480) return
        poe(label("EXEMPLO", 18f, C.mute, true), 20)
        val v = ExemploView(this, c, Setup.secao(marca)).apply {
            isClickable = true; isFocusable = true; contentDescription = "Exemplo desenhado. Toque para abrir a tela."; setOnClickListener { act() }
        }
        col.addView(v, LinearLayout.LayoutParams(FULL, dp(212)).apply { topMargin = dp(8) }); exemplo = v
    }

    // ------------------------------------------------------------------ desenho

    private enum class Cena(val parado: Float) { CHAVE(0.18f), AVISO(0.62f), LIBERAR(0.42f) }

    /** Pedaço de tela do Android, genérico. Com as animações do celular desligadas, fica parado no momento que explica. */
    private class ExemploView(ctx: Context, private val cena: Cena, private val secao: String) : View(ctx) {
        private var t = cena.parado
        private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 7000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
        }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val d = ctx.resources.displayMetrics.density
        private val app = runCatching { ctx.getDrawable(R.mipmap.ic_launcher) }.getOrNull()
        private fun dp(v: Float) = v * d

        fun anda(sim: Boolean) {
            if (sim && ValueAnimator.areAnimatorsEnabled()) { if (!anim.isStarted) anim.start() }
            else { anim.cancel(); t = cena.parado; invalidate() }
        }
        override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

        private fun escreve(c: Canvas, s: String, x: Float, y: Float, sp: Float, cor: Int, forte: Boolean = false, max: Float = 0f, meio: Boolean = false) {
            p.style = Paint.Style.FILL; p.color = cor; p.typeface = F.of(context, if (forte) 700 else 400); p.textSize = dp(sp)
            p.textAlign = if (meio) Paint.Align.CENTER else Paint.Align.LEFT
            if (max > 0f) { val w = p.measureText(s); if (w > max) p.textSize = p.textSize * max / w }
            c.drawText(s, x, y, p)
        }
        private fun caixa(c: Canvas, r: RectF, raio: Float, cor: Int) { p.style = Paint.Style.FILL; p.color = cor; c.drawRoundRect(r, dp(raio), dp(raio), p) }
        private fun entre(a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

        override fun onDraw(c: Canvas) {
            val w = minOf(width - dp(4f), dp(340f)); val x = (width - w) / 2; val h = height - dp(4f)
            val tela = RectF(x, dp(2f), x + w, dp(2f) + h)
            caixa(c, tela, 18f, C.outline); tela.inset(dp(1.5f), dp(1.5f)); caixa(c, tela, 17f, C.card)
            c.save(); c.clipRect(tela)
            val e = tela.left + dp(18f); val dir = tela.right - dp(18f); val y0 = tela.top

            fun topo(s: String) {
                escreve(c, "‹", e, y0 + dp(34f), 24f, C.ink, true); escreve(c, s, e + dp(22f), y0 + dp(33f), 17f, C.ink, true, dir - e - dp(60f))
                p.color = C.line; c.drawRect(tela.left, y0 + dp(50f), tela.right, y0 + dp(51f), p)
            }
            fun linhaApp(y: Float, s: String, sub: String): RectF {
                app?.apply { setBounds(e.toInt(), (y + dp(9f)).toInt(), (e + dp(32f)).toInt(), (y + dp(41f)).toInt()); draw(c) }
                escreve(c, s, e + dp(44f), y + dp(23f), 15f, C.ink, true, dir - e - dp(44f)); escreve(c, sub, e + dp(44f), y + dp(41f), 13f, C.mute)
                return RectF(tela.left + dp(8f), y, tela.right - dp(8f), y + dp(50f))
            }
            fun janela(s: String, sub: String, botao: String, a: Float): RectF {
                if (a <= 0f) return RectF()
                p.style = Paint.Style.FILL; p.color = Color.argb((120 * a).toInt(), 0, 0, 0); c.drawRect(tela, p)
                val r = RectF(e, y0 + dp(44f), dir, y0 + dp(178f)); caixa(c, r, 18f, C.cardHi)
                escreve(c, s, r.left + dp(16f), r.top + dp(32f), 16f, C.ink, true, r.width() - dp(32f)); escreve(c, sub, r.left + dp(16f), r.top + dp(58f), 14f, C.mute, false, r.width() - dp(32f))
                val b = RectF(r.right - dp(114f), r.bottom - dp(52f), r.right - dp(14f), r.bottom - dp(12f)); caixa(c, b, 99f, C.fill)
                escreve(c, botao, b.centerX(), b.centerY() + dp(5f), 15f, Color.WHITE, true, 0f, true)
                return b
            }
            /** Dedo parado no alvo, com um anel no momento do toque. */
            fun dedo(r: RectF, ini: Float, toque: Float, px: Float = r.centerX()) {
                if (r.width() <= 0f || t < ini) return
                val k = ((t - toque) / 0.07f)
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(3f)
                if (k in 0f..1f) { p.color = C.primary; p.alpha = (220 * (1 - k)).toInt(); c.drawCircle(px, r.centerY(), dp(14f + 20f * k), p) }
                p.style = Paint.Style.FILL; p.color = C.ink; p.alpha = 150; c.drawCircle(px, r.centerY(), dp(13f), p)
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(2.5f); p.color = Color.WHITE; c.drawCircle(px, r.centerY(), dp(13f), p); p.style = Paint.Style.FILL
            }
            fun lista(): RectF {
                topo("Acessibilidade"); escreve(c, secao, e, y0 + dp(78f), 14f, C.primary, true)
                val y = y0 + dp(90f); caixa(c, RectF(tela.left + dp(8f), y, tela.right - dp(8f), y + dp(50f)), 12f, C.soft)
                val r = linhaApp(y, "PackRota – leitura de entregas", "Desativado")
                escreve(c, "Outro app", e + dp(44f), y + dp(82f), 15f, C.mute); return r
            }

            when (cena) {
                Cena.AVISO -> {
                    val r = lista(); if (t < 0.4f) dedo(r, 0.08f, 0.25f, r.right - dp(40f))
                    val b = janela("Configuração restrita", "Toque em OK e volte.", "OK", entre(0.4f, 0.45f)); dedo(b, 0.55f, 0.75f)
                }
                Cena.CHAVE -> if (t < 0.36f) { val r = lista(); dedo(r, 0.06f, 0.24f, r.right - dp(40f)) } else {
                    topo("PackRota")
                    escreve(c, "Usar PackRota", e, y0 + dp(92f), 16f, C.ink, true)
                    val on = entre(0.54f, 0.58f); val ch = RectF(dir - dp(48f), y0 + dp(73f), dir, y0 + dp(101f))
                    caixa(c, ch, 99f, if (on > 0.5f) C.fill else C.offFill); p.color = Color.WHITE; c.drawCircle(ch.left + dp(14f) + dp(20f) * on, ch.centerY(), dp(10f), p)
                    if (t < 0.62f) dedo(ch, 0.42f, 0.52f)
                    val b = janela("Permitir o PackRota?", "Ele vai ver a tela e tocar nela.", "Permitir", entre(0.62f, 0.66f)); dedo(b, 0.74f, 0.86f)
                }
                Cena.LIBERAR -> if (t < 0.55f) {
                    topo("Informações do app"); linhaApp(y0 + dp(64f), "PackRota", "Versão instalada")
                    escreve(c, "Notificações", e, y0 + dp(146f), 15f, C.mute)
                    val m = RectF(dir - dp(20f), y0 + dp(12f), dir + dp(8f), y0 + dp(42f)); escreve(c, "⋮", m.centerX(), y0 + dp(35f), 24f, C.ink, true, 0f, true)
                    if (t < 0.24f) dedo(m, 0.06f, 0.16f)
                    if (t >= 0.24f) {
                        val r = RectF(tela.left + dp(26f), y0 + dp(44f), tela.right - dp(10f), y0 + dp(104f)); caixa(c, r, 14f, C.outline); r.inset(dp(1f), dp(1f)); caixa(c, r, 13f, C.cardHi)
                        escreve(c, "Permitir configurações restritas", r.left + dp(14f), r.centerY() + dp(5f), 15f, C.ink, true, r.width() - dp(28f)); dedo(r, 0.32f, 0.44f, r.right - dp(34f))
                    }
                } else {
                    escreve(c, "Ou no fim da página:", e, y0 + dp(34f), 15f, C.primary, true)
                    escreve(c, "Armazenamento", e, y0 + dp(74f), 15f, C.mute); escreve(c, "Bateria", e, y0 + dp(108f), 15f, C.mute)
                    val r = RectF(tela.left + dp(8f), y0 + dp(130f), tela.right - dp(8f), y0 + dp(182f)); caixa(c, r, 12f, C.soft)
                    escreve(c, "Permitir configurações restritas", e, r.centerY() + dp(5f), 15f, C.ink, true, dir - e); dedo(r, 0.66f, 0.8f, r.right - dp(34f))
                }
            }
            c.restore()
        }
    }
}
