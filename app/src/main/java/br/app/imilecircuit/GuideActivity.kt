package br.app.imilecircuit

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Guia passo a passo para ligar a leitura (acessibilidade), liberar "configurações restritas"
 * (Android 13+, app fora da Play Store) e a bolha (aparecer sobre outros apps).
 * As animações são desenhadas pelo app: sem vídeo, sem internet.
 */
class GuideActivity : Activity() {

    private enum class Step { INTRO, LIST, RESTRICT, ENABLE, OVERLAY, DONE }

    private val restricted by lazy {
        Build.VERSION.SDK_INT >= 33 && runCatching {
            packageManager.getInstallSourceInfo(packageName).installingPackageName != "com.android.vending"
        }.getOrDefault(true)
    }
    private val brand = Build.MANUFACTURER.lowercase()
    private val appsSection get() = when {
        brand.contains("samsung") -> "Apps instalados"
        brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") -> "Apps baixados"
        brand.contains("motorola") -> "Apps baixados"
        else -> "Apps baixados"
    }

    private lateinit var steps: List<Step>
    private var pos = 0
    private lateinit var phone: PhoneView
    private lateinit var dots: LinearLayout
    private lateinit var title: TextView
    private lateinit var body: TextView
    private lateinit var action: TextView
    private lateinit var next: TextView
    private lateinit var back: TextView
    private lateinit var help: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        Theme.apply(this)
        super.onCreate(savedInstanceState)
        Theme.bars(this, C.top, C.bg)
        steps = buildList {
            add(Step.INTRO)
            if (restricted) add(Step.RESTRICT)   // primeiro libera; sem isso a chave do PackRota fica bloqueada
            add(Step.LIST)
            add(Step.ENABLE)
            add(Step.OVERLAY)
            add(Step.DONE)
        }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg) }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = gradient(C.top, C.top2, orientation = android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT)
            setPadding(dp(18), dp(14), dp(10), dp(14))
        }
        top.addView(label("Ativar a leitura", 18f, Color.WHITE, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(label("Fechar", 14f, Color.WHITE, true).apply { setPadding(dp(12), dp(6), dp(12), dp(6)); setOnClickListener { finish() } })
        root.addView(top)

        dots = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(6)) }
        root.addView(dots)

        val scroll = android.widget.ScrollView(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(4), dp(20), dp(20)) }
        phone = PhoneView(this)
        col.addView(phone, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(400)))
        title = label("", 21f, C.ink, true).apply { setPadding(0, dp(18), 0, dp(6)) }
        body = label("", 15f, C.mute).apply { setLineSpacing(0f, 1.25f) }
        col.addView(title); col.addView(body)
        scroll.addView(col)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(18)) }
        action = label("", 16f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(15), 0, dp(15))
            background = gradient(C.fill, C.fill2, radiusDp = 16, orientation = android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT)
        }
        bottom.addView(action)
        help = label("A opção não apareceu", 14f, C.primary, true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0); visibility = View.GONE
            setOnClickListener {
                android.widget.Toast.makeText(this@GuideActivity, "Toque no PackRota, dê OK no aviso \"Configuração restrita\" e volte aqui", android.widget.Toast.LENGTH_LONG).show()
                openAccessibility()
            }
        }
        bottom.addView(help)
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        back = label("‹ Voltar", 15f, C.mute, true).apply { setPadding(dp(8), dp(10), dp(8), dp(10)); setOnClickListener { go(pos - 1) } }
        next = label("Já fiz, próximo ›", 15f, C.primary, true).apply { gravity = Gravity.END; setPadding(dp(8), dp(10), dp(8), dp(10)); setOnClickListener { go(pos + 1) } }
        nav.addView(back)
        nav.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        nav.addView(next)
        bottom.addView(nav)
        root.addView(bottom)
        setContentView(root)
        go(0)
    }

    override fun onResume() {
        super.onResume()
        if (!::steps.isInitialized) return
        // voltou das configurações: se já ligou, pula sozinho para o próximo passo que falta
        val s = steps[pos]
        val acc = ReaderService.isEnabled(this)
        val ov = Settings.canDrawOverlays(this)
        when {
            s in setOf(Step.LIST, Step.RESTRICT, Step.ENABLE) && acc -> go(steps.indexOf(if (ov) Step.DONE else Step.OVERLAY))
            s == Step.OVERLAY && ov -> go(steps.indexOf(if (acc) Step.DONE else Step.LIST))
        }
    }

    private fun go(i: Int) {
        if (i < 0) return
        if (i >= steps.size) { finish(); return }
        pos = i
        val s = steps[i]
        dots.removeAllViews()
        steps.indices.forEach { k ->
            dots.addView(View(this).apply { background = rounded(if (k == i) C.fill else if (k < i) Color.parseColor("#8E9EFF") else C.line, 99) },
                LinearLayout.LayoutParams(if (k == i) dp(22) else dp(8), dp(8)).apply { marginStart = dp(3); marginEnd = dp(3) })
        }
        back.visibility = if (i == 0 || s == Step.DONE) View.INVISIBLE else View.VISIBLE
        next.visibility = if (s == Step.INTRO || s == Step.DONE) View.INVISIBLE else View.VISIBLE
        phone.setScene(s.ordinal, false, appsSection)
        help.visibility = if (s == Step.RESTRICT) View.VISIBLE else View.GONE
        val acc = ReaderService.isEnabled(this)
        when (s) {
            Step.INTRO -> {
                title.text = "Vamos ligar a leitura"
                body.text = "Para copiar os endereços, o PackRota precisa \"enxergar\" a lista do seu app de entregas — como um leitor de tela.\n\n" +
                    "No Circuit, só quando você toca em \"Preencher pacotes\", ele também lê a rota e põe a quantidade de cada parada.\n\n" +
                    "Fique tranquilo: nada sai do seu celular. O PackRota nem tem acesso à internet.\n\n" +
                    "São ${steps.size - 2} passos rápidos. Vamos junto?"
                setAction("Começar") { go(1) }
            }
            Step.LIST -> {
                title.text = "${steps.indexOf(Step.LIST)}. Encontre o PackRota"
                body.text = "Toque no botão abaixo. Vai abrir a tela de Acessibilidade.\n\n" +
                    "Procure \"$appsSection\" (em alguns celulares: \"Serviços instalados\") e toque em \"PackRota – leitura de entregas\"."
                setAction("Abrir Acessibilidade") { openAccessibility() }
            }
            Step.RESTRICT -> {
                title.text = "${steps.indexOf(Step.RESTRICT)}. Libere as configurações restritas"
                body.text = "Como o PackRota não veio da Play Store, o Android pede essa liberação uma vez.\n\n" +
                    "Toque no botão abaixo. Na tela do app, toque nos três pontinhos ⋮ no canto de cima e escolha \"Permitir configurações restritas\". Confirme com sua senha ou digital.\n\n" +
                    "Não apareceu a opção? Em alguns Androids ela só aparece depois de tentar ativar uma vez. Toque em \"A opção não apareceu\" abaixo, toque no PackRota, dê OK no aviso e volte aqui."
                setAction("Abrir informações do app") {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
            }
            Step.ENABLE -> {
                title.text = "${steps.indexOf(Step.ENABLE)}. Ligue a leitura"
                body.text = "Abra a Acessibilidade de novo, toque em \"PackRota – leitura de entregas\" e ligue a chave \"Usar PackRota\".\n\n" +
                    "O Android vai mostrar um aviso forte — é padrão para esse tipo de recurso. Toque em \"Permitir\".\n\n" +
                    "Quando voltar aqui, o PackRota percebe sozinho que ligou."
                setAction(if (acc) "Leitura já está ligada ✓" else "Abrir Acessibilidade") { if (acc) go(pos + 1) else openAccessibility() }
            }
            Step.OVERLAY -> {
                title.text = "${steps.indexOf(Step.OVERLAY)}. Deixe a bolha aparecer"
                body.text = "A bolha mostra quantas entregas já foram lidas, por cima do app de entregas.\n\n" +
                    "Toque no botão abaixo e ligue \"Permitir\" (ou \"Aparecer sobre outros apps\") para o PackRota."
                val ok = Settings.canDrawOverlays(this)
                setAction(if (ok) "Bolha já liberada ✓" else "Abrir permissão da bolha") {
                    if (ok) go(pos + 1) else startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
            }
            Step.DONE -> {
                val ov = Settings.canDrawOverlays(this)
                title.text = if (acc) "Pronto ✓" else "Quase lá"
                body.text = if (acc) "A leitura está ligada${if (ov) " e a bolha liberada" else ""}. Agora é só abrir o app de entregas pela guia Painel e tocar na bolha para ler a lista."
                    else "A leitura ainda não está ligada. Volte ao passo 1 e tente de novo — se travar, peça ajuda a alguém e mostre esta tela."
                setAction(if (acc) "Começar a usar" else "Voltar ao passo 1") { if (acc) finish() else go(1) }
            }
        }
    }

    private fun setAction(text: String, onClick: () -> Unit) { action.text = text; action.setOnClickListener { onClick() } }

    private fun openAccessibility() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onDestroy() { phone.stop(); super.onDestroy() }

    // ------------------------------------------------------------------ celular desenhado e animado

    private class PhoneView(ctx: Context) : View(ctx) {
        private var scene = 0
        private var warn = false
        private var section = "Apps baixados"
        private var t = 0f
        private var fs = 1f
        private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3600; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
        }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val d = ctx.resources.displayMetrics.density
        private fun dp(v: Float) = v * d

        fun setScene(s: Int, restricted: Boolean, apps: String) {
            scene = s; warn = restricted; section = apps
            if (!anim.isStarted) anim.start()
            invalidate()
        }
        fun stop() = anim.cancel()

        private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT) {
            p.style = Paint.Style.FILL; p.color = color; p.textSize = dp(size) * fs; p.textAlign = align
            p.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            c.drawText(s, x, y, p)
        }
        private fun rr(c: Canvas, r: RectF, rad: Float, color: Int) { p.style = Paint.Style.FILL; p.color = color; c.drawRoundRect(r, dp(rad), dp(rad), p) }
        private fun ease(x: Float) = (x.coerceIn(0f, 1f)).let { it * it * (3 - 2 * it) }
        private fun seg(a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            // proporção de celular (≈ 9:19,5), não de tablet
            val ph = h - dp(8f); val pw = minOf(ph / 2.05f, w * 0.8f); val left = (w - pw) / 2
            val phone = RectF(left, dp(4f), left + pw, dp(4f) + ph)
            // botões laterais
            rr(c, RectF(phone.right - dp(1f), phone.top + ph * 0.18f, phone.right + dp(3f), phone.top + ph * 0.27f), 2f, Color.parseColor("#2A3045"))
            rr(c, RectF(phone.right - dp(1f), phone.top + ph * 0.31f, phone.right + dp(3f), phone.top + ph * 0.36f), 2f, Color.parseColor("#2A3045"))
            rr(c, phone, 28f, Color.parseColor("#1D2233"))
            val scr = RectF(phone.left + dp(6f), phone.top + dp(6f), phone.right - dp(6f), phone.bottom - dp(6f))
            rr(c, scr, 23f, Color.WHITE)
            c.save(); c.clipRect(scr)
            fs = scr.width() / dp(230f)
            // barra de status + câmera
            text(c, "9:41", scr.left + dp(16f), scr.top + dp(15f), 8f, Color.parseColor("#2B2F3A"), true)
            p.color = Color.parseColor("#1D2233"); c.drawCircle(scr.centerX(), scr.top + dp(11f), dp(4.5f), p)
            rr(c, RectF(scr.right - dp(30f), scr.top + dp(8f), scr.right - dp(16f), scr.top + dp(14f)), 2f, Color.parseColor("#2B2F3A"))
            c.translate(0f, dp(10f))
            val x0 = scr.left + dp(14f); val rowH = dp(42f)

            fun header(s: String, menu: Boolean = false) {
                text(c, "‹", x0, scr.top + dp(34f), 20f, Color.parseColor("#2B2F3A"), true)
                text(c, s, x0 + dp(20f), scr.top + dp(33f), 14f, Color.parseColor("#2B2F3A"), true)
                if (menu) text(c, "⋮", scr.right - dp(16f), scr.top + dp(34f), 20f, Color.parseColor("#2B2F3A"), true, Paint.Align.CENTER)
            }
            fun row(i: Int, s: String, sub: String? = null, hl: Float = 0f): RectF {
                val top = scr.top + dp(52f) + i * rowH
                val r = RectF(scr.left + dp(6f), top, scr.right - dp(6f), top + rowH - dp(4f))
                if (hl > 0f) rr(c, r, 10f, Color.argb((70 * hl).toInt(), 47, 75, 255))
                text(c, s, x0, top + dp(if (sub == null) 25f else 19f), 12.5f, Color.parseColor("#2B2F3A"), sub == null && i < 0)
                if (sub != null) text(c, sub, x0, top + dp(33f), 10f, Color.parseColor("#7A8094"))
                return r
            }
            fun toggle(cx: Float, cy: Float, on: Float) {
                val r = RectF(cx - dp(16f), cy - dp(9f), cx + dp(16f), cy + dp(9f))
                val col = blend(Color.parseColor("#C8CCD8"), Color.parseColor("#2F4BFF"), on)
                rr(c, r, 99f, col)
                p.color = Color.WHITE; c.drawCircle(cx - dp(8f) + dp(16f) * on, cy, dp(7f), p)
            }
            fun dialog(titleS: String, msg: String, btn: String, alpha: Float): RectF {
                if (alpha <= 0f) return RectF()
                p.color = Color.argb((110 * alpha).toInt(), 0, 0, 0); c.drawRect(scr, p)
                val r = RectF(scr.left + dp(14f), scr.centerY() - dp(62f), scr.right - dp(14f), scr.centerY() + dp(62f))
                rr(c, r, 16f, Color.argb((255 * alpha).toInt(), 255, 255, 255))
                text(c, titleS, r.left + dp(14f), r.top + dp(26f), 13f, Color.parseColor("#2B2F3A"), true)
                text(c, msg, r.left + dp(14f), r.top + dp(48f), 10.5f, Color.parseColor("#7A8094"))
                val b = RectF(r.right - dp(76f), r.bottom - dp(38f), r.right - dp(12f), r.bottom - dp(12f))
                rr(c, b, 99f, Color.parseColor("#2F4BFF"))
                text(c, btn, b.centerX(), b.centerY() + dp(4f), 11.5f, Color.WHITE, true, Paint.Align.CENTER)
                return b
            }

            var a = RectF(); var b = RectF()   // alvos do dedo (1º e 2º toque)
            when (scene) {
                0 -> { // INTRO: app de entregas + bolha lendo
                    header("App de entregas")
                    for (i in 0 until 5) {
                        val r = row(i, listOf("Maria (1)", "João (2)", "Ana (1)", "Carlos (3)", "Bia (1)")[i], "Rua Exemplo, ${100 + i * 37}")
                        val read = seg(0.1f + i * 0.15f, 0.2f + i * 0.15f)
                        if (read > 0f) text(c, "✓", r.right - dp(14f), r.centerY() + dp(5f), 14f, blend(Color.WHITE, Color.parseColor("#16A34A"), read), true, Paint.Align.CENTER)
                    }
                    val cx = scr.right - dp(30f); val cy = scr.bottom - dp(40f)
                    p.color = Color.parseColor("#3557FF"); c.drawCircle(cx, cy, dp(20f), p)
                    val n = (seg(0.1f, 0.85f) * 5).toInt()
                    text(c, "$n", cx, cy + dp(5f), 14f, Color.WHITE, true, Paint.Align.CENTER)
                }
                1 -> { // LIST
                    header("Acessibilidade")
                    row(0, "Atalhos de acessibilidade")
                    text(c, section.uppercase(), x0, scr.top + dp(52f) + rowH + dp(22f), 9.5f, Color.parseColor("#2F4BFF"), true)
                    a = row(2, "PackRota – leitura de entregas", "Desativado", if (t in 0.3f..0.5f) 1f else 0f)
                    row(3, "TalkBack", "Desativado")
                    if (warn) dialog("Configuração restrita", "Liberada no próximo passo.", "OK", seg(0.45f, 0.52f)).let { if (it.width() > 0) b = it }
                }
                2 -> { // RESTRICT
                    header("Informações do app", menu = true)
                    row(0, "PackRota", "Versão instalada")
                    row(1, "Notificações"); row(2, "Permissões"); row(3, "Armazenamento")
                    a = RectF(scr.right - dp(30f), scr.top + dp(14f), scr.right - dp(4f), scr.top + dp(44f))
                    val m = seg(0.36f, 0.42f)
                    if (m > 0f) {
                        val r = RectF(scr.left + dp(10f), scr.top + dp(40f), scr.right - dp(8f), scr.top + dp(122f))
                        rr(c, r, 12f, Color.argb((255 * m).toInt(), 255, 255, 255))
                        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f); p.color = Color.argb((60 * m).toInt(), 0, 0, 0)
                        c.drawRoundRect(r, dp(12f), dp(12f), p)
                        text(c, "Desinstalar", r.left + dp(12f), r.top + dp(28f), 11.5f, Color.parseColor("#2B2F3A"))
                        b = RectF(r.left + dp(4f), r.top + dp(42f), r.right - dp(4f), r.bottom - dp(6f))
                        if (t in 0.7f..0.95f) rr(c, b, 8f, Color.argb(60, 47, 75, 255))
                        text(c, "Permitir configurações", r.left + dp(12f), r.top + dp(58f), 11.5f, Color.parseColor("#2B2F3A"), true)
                        text(c, "restritas", r.left + dp(12f), r.top + dp(73f), 11.5f, Color.parseColor("#2B2F3A"), true)
                    }
                }
                3 -> { // ENABLE
                    header("PackRota – leitura")
                    val r = row(0, "Usar PackRota")
                    val on = seg(0.34f, 0.4f)
                    toggle(r.right - dp(26f), r.centerY(), on)
                    a = RectF(r.right - dp(44f), r.top, r.right - dp(8f), r.bottom)
                    row(1, "Atalho do PackRota", "Desativado")
                    b = dialog("Permitir controle total?", "O PackRota vai ler a tela.", "Permitir", seg(0.45f, 0.52f) * (1f - seg(0.8f, 0.86f)))
                }
                4 -> { // OVERLAY
                    header("Aparecer sobre outros apps")
                    row(0, "PackRota", "Permitir")
                    val r = row(0, "")
                    toggle(r.right - dp(26f), r.centerY(), seg(0.34f, 0.4f))
                    a = RectF(r.right - dp(44f), r.top, r.right - dp(8f), r.bottom)
                }
                else -> { // DONE
                    val k = ease(seg(0f, 0.3f))
                    p.color = Color.parseColor("#E8F7EF"); c.drawCircle(scr.centerX(), scr.centerY() - dp(10f), dp(56f) * k, p)
                    text(c, "✓", scr.centerX(), scr.centerY() + dp(10f), 52f * k + 1f, Color.parseColor("#16A34A"), true, Paint.Align.CENTER)
                    text(c, "Leitura ligada", scr.centerX(), scr.centerY() + dp(72f), 14f, Color.parseColor("#2B2F3A"), true, Paint.Align.CENTER)
                }
            }
            c.restore()
            rr(c, RectF(scr.centerX() - dp(30f), scr.bottom - dp(9f), scr.centerX() + dp(30f), scr.bottom - dp(5f)), 99f, Color.parseColor("#2B2F3A"))
            c.save(); c.translate(0f, dp(10f))

            // dedo: entra, toca no alvo 1, depois no alvo 2 (se tiver)
            if (scene in 1..4) {
                val start = floatArrayOf(scr.centerX(), scr.bottom + dp(10f))
                val ta = floatArrayOf(a.centerX(), a.centerY())
                val tb = if (b.width() > 0f) floatArrayOf(b.centerX(), b.centerY()) else ta
                val (fx, fy) = when {
                    t < 0.3f -> lerp(start, ta, ease(seg(0.05f, 0.3f)))
                    t < 0.55f -> Pair(ta[0], ta[1])
                    t < 0.72f -> lerp(ta, tb, ease(seg(0.55f, 0.72f)))
                    else -> Pair(tb[0], tb[1])
                }
                val tap1 = seg(0.3f, 0.4f); val tap2 = if (b.width() > 0f) seg(0.72f, 0.82f) else 0f
                listOf(tap1 to ta, tap2 to tb).forEach { (k, pt) ->
                    if (k in 0.01f..0.99f) { p.style = Paint.Style.STROKE; p.strokeWidth = dp(3f); p.color = Color.argb((200 * (1 - k)).toInt(), 47, 75, 255); c.drawCircle(pt[0], pt[1], dp(10f + 22f * k), p) }
                }
                val press = maxOf(if (tap1 in 0.01f..0.99f) 1f else 0f, if (tap2 in 0.01f..0.99f) 1f else 0f)
                val rad = dp(12f) * (1f - 0.15f * press)
                p.style = Paint.Style.FILL
                p.color = Color.argb(45, 0, 0, 0); c.drawCircle(fx, fy + dp(2f), rad + dp(2f), p)
                p.color = Color.argb(150, 43, 47, 58); c.drawCircle(fx, fy, rad, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(2.5f); p.color = Color.WHITE; c.drawCircle(fx, fy, rad, p)
                p.style = Paint.Style.FILL
            }
            c.restore()
        }

        private fun lerp(a: FloatArray, b: FloatArray, k: Float) = Pair(a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k)
        private fun blend(x: Int, y: Int, k: Float): Int {
            val f = k.coerceIn(0f, 1f)
            return Color.rgb((Color.red(x) + (Color.red(y) - Color.red(x)) * f).toInt(),
                (Color.green(x) + (Color.green(y) - Color.green(x)) * f).toInt(),
                (Color.blue(x) + (Color.blue(y) - Color.blue(x)) * f).toInt())
        }
    }
}
