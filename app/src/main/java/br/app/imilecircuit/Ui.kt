package br.app.imilecircuit

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Cores do app, no modo claro e no escuro. Texto e ícone usam as cores comuns; fundo com texto branco usa as que terminam em Fill. */
object C {
    @Volatile var dark = false
    private fun c(light: Long, night: Long) = (0xFF000000 or (if (dark) night else light)).toInt()
    val bg get() = c(0xF3F6F6, 0x0C1517)
    val card get() = c(0xFFFFFF, 0x152225)
    val cardHi get() = c(0xFFFFFF, 0x1D2D31)
    val ink get() = c(0x0B1F24, 0xF0F7F7)
    val mute get() = c(0x40545A, 0xB3C5C8)
    val hint get() = c(0x586B70, 0x9DB1B5)
    val line get() = c(0xD3DEE0, 0x35494E)
    /** Contorno de botão, etiqueta e campo (3:1 no fundo); [line] é só divisória. */
    val outline get() = c(0x768A8F, 0x789197)
    val primary get() = c(0x00606D, 0x6FD8E3)
    val deep get() = c(0x003C46, 0xC8F1F5)
    val soft get() = c(0xD9EFF1, 0x17424A)
    val orange get() = c(0x934000, 0xFFB86B)
    val orangeSoft get() = c(0xFFF0DC, 0x3A2A14)
    val orangeLine get() = c(0xF2C48C, 0x6E4E22)
    val orangeInk get() = orange
    val danger get() = c(0xB3202A, 0xFFA3A3)
    val dangerSoft get() = c(0xFCE8E8, 0x462426)
    val ok get() = c(0x2B6B12, 0x9BDB7A)
    val okSoft get() = c(0xE6F3DC, 0x21381A)
    val warn get() = c(0x934000, 0xFFB86B)
    val warnSoft get() = c(0xFFF0DC, 0x3A2A14)
    // levam texto branco em cima; um pouco mais claras no escuro, para o botão aparecer no fundo
    val fill get() = c(0x006875, 0x007F8D)
    val orangeFill get() = c(0xB04A00, 0xBF5200)
    val okFill get() = c(0x2F7A17, 0x38851F)
    val dangerFill get() = c(0xC22B35, 0xD03A43)
    val warnFill get() = c(0xA85200, 0xBF5200)
    val offFill get() = c(0x56666B, 0x64767B)
    // topo das telas: igual nos dois modos
    val head = Color.parseColor("#003C46")
    val top = Color.parseColor("#004F5B")
    val topSub = Color.parseColor("#D5E8EA")
    val topOk = Color.parseColor("#A6E57F")
}

/** Letra do app (Figtree, um arquivo com todos os pesos). Se não abrir, usa a do celular. */
object F {
    private val made = java.util.concurrent.ConcurrentHashMap<Int, Typeface>()
    fun of(ctx: Context, weight: Int): Typeface = made.getOrPut(weight) {
        runCatching {
            val font = android.graphics.fonts.Font.Builder(ctx.applicationContext.resources, R.font.figtree)
                .setWeight(weight).setFontVariationSettings("'wght' $weight").build()
            Typeface.CustomFallbackBuilder(android.graphics.fonts.FontFamily.Builder(font).build())
                .setStyle(android.graphics.fonts.FontStyle(weight, android.graphics.fonts.FontStyle.FONT_SLANT_UPRIGHT))
                .setSystemFallback("sans-serif").build()
        }.getOrElse { Typeface.create(Typeface.SANS_SERIF, weight, false) }
    }
}

/** Texto de uma linha que diminui um pouco quando não cabe (letra grande do celular), em vez de cortar. */
@android.annotation.SuppressLint("AppCompatCustomView")
class FitText(ctx: Context) : TextView(ctx) {
    private var full = 0f
    override fun onMeasure(w: Int, h: Int) {
        if (full == 0f) full = textSize
        val room = MeasureSpec.getSize(w) - compoundPaddingLeft - compoundPaddingRight
        if (MeasureSpec.getMode(w) != MeasureSpec.UNSPECIFIED && room > 0) {
            val want = android.text.TextPaint(paint).apply { textSize = full }.measureText(text.toString()) + 1f
            val size = if (want <= room) full else maxOf(full * room / want, full * 0.65f)
            if (kotlin.math.abs(size - textSize) > 0.5f) setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size)
        }
        super.onMeasure(w, h)
    }
}

/** Aparência: automática (segue o celular), clara ou escura. */
object Theme {
    const val AUTO = "auto"; const val LIGHT = "claro"; const val DARK = "escuro"
    fun choice(ctx: Context): String = ctx.getSharedPreferences("config", Context.MODE_PRIVATE).getString("tema", AUTO) ?: AUTO
    fun set(ctx: Context, v: String) = ctx.getSharedPreferences("config", Context.MODE_PRIVATE).edit().putString("tema", v).apply()
    fun isDark(ctx: Context): Boolean = when (choice(ctx)) {
        DARK -> true
        LIGHT -> false
        else -> ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }
    /** Chame antes de super.onCreate: vale para a tela, as perguntas e os campos de texto. */
    fun apply(a: android.app.Activity): Boolean {
        C.dark = isDark(a); a.setTheme(if (C.dark) R.style.AppThemeDark else R.style.AppThemeLight)
        return C.dark
    }
    @Suppress("DEPRECATION")
    fun bars(a: android.app.Activity, status: Int, nav: Int) {
        a.window.statusBarColor = status; a.window.navigationBarColor = nav
        a.window.decorView.systemUiVisibility = if (C.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }
}

/** Tamanho da tela. Celular fica como sempre foi; no tablet o app gira e aproveita a largura. */
object Fit {
    /** Largura máxima do conteúdo numa coluna só, e de cada janela que sobe de baixo. */
    const val PAGE = 720; const val SHEET = 560
    fun isTablet(smallestDp: Int) = smallestDp >= 600
    /** Cabem duas colunas (tablet deitado). */
    fun isWide(smallestDp: Int, widthDp: Int) = isTablet(smallestDp) && widthDp >= 840
    /** Margem de cada lado para o conteúdo não passar de [max], nunca menor que [min]. */
    fun side(widthDp: Int, max: Int, min: Int) = maxOf(min, (widthDp - max) / 2)

    fun tablet(c: Context) = isTablet(c.resources.configuration.smallestScreenWidthDp)
    fun wide(c: Context) = c.resources.configuration.let { isWide(it.smallestScreenWidthDp, it.screenWidthDp) }
    fun side(c: Context, max: Int, min: Int) = c.dp(side(c.resources.configuration.screenWidthDp, max, min))
    /** Celular em pé, como no manifesto; tablet segue o giro da pessoa. */
    fun turn(a: android.app.Activity) {
        val want = if (tablet(a)) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (a.requestedOrientation != want) a.requestedOrientation = want
    }
    /** Janela que sobe de baixo: largura toda no celular, centralizada no tablet. */
    fun sheet(c: Context) = if (c.resources.configuration.screenWidthDp >= 600) c.dp(SHEET) else android.view.ViewGroup.LayoutParams.MATCH_PARENT
    /** Aviso por cima dos outros apps: quase a tela toda no celular, sem esticar no tablet. */
    fun floating(c: Context, marginDp: Int) = minOf(c.resources.displayMetrics.widthPixels - c.dp(marginDp), c.dp(480))
}

fun Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

fun Context.rounded(color: Int, radiusDp: Number, strokeColor: Int? = null, strokeDp: Number = 1): GradientDrawable =
    GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != null) setStroke(dp(strokeDp), strokeColor)
    }

fun Context.gradient(vararg colors: Int, radiusDp: Number = 0, orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR) =
    GradientDrawable(orientation, colors).apply { cornerRadius = dp(radiusDp).toFloat() }

/** Fundo com efeito de toque (ripple). */
fun Context.touchable(bg: Drawable, rippleColor: Int = Color.argb(40, 255, 255, 255)): Drawable =
    RippleDrawable(ColorStateList.valueOf(rippleColor), bg, null)

fun Context.icon(res: Int, color: Int, sizeDp: Int = 22): ImageView = ImageView(this).apply {
    setImageResource(res); imageTintList = ColorStateList.valueOf(color)
    layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
}

/** [bold] = peso 600; [strong] = 700, para números e títulos; [fit] = uma linha que encolhe se não couber. */
fun Context.label(text: String, sizeSp: Float, color: Int, bold: Boolean = false, strong: Boolean = false, fit: Boolean = false): TextView = (if (fit) FitText(this) else TextView(this)).apply {
    this.text = text; textSize = sizeSp; setTextColor(color)
    typeface = F.of(context, if (strong) 700 else if (bold) 600 else 400)
    if (strong) fontFeatureSettings = "tnum"
    if (fit) { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    includeFontPadding = false
}

/** Botão com ícone + texto. */
fun Context.pill(text: String, iconRes: Int, bg: Drawable, fg: Int, sizeSp: Float = 16f, onClick: () -> Unit): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        minimumHeight = dp(54); setPadding(dp(18), dp(12), dp(18), dp(12))
        background = touchable(bg, ripple(fg))
        isClickable = true; isFocusable = true
        addView(icon(iconRes, fg, 20))
        addView(label(text, sizeSp, fg, true).apply { setPadding(dp(10), 0, 0, 0) })
        setOnClickListener { onClick() }
        contentDescription = text
    }


/**
 * Cartão branco com sombra suave em volta toda (sem a mancha cinza nas pontas da sombra do sistema).
 * A sombra ocupa [spreadDp] em cada lado: some isso ao padding do cartão.
 */
fun Context.softCard(radiusDp: Number = 20, spreadDp: Int = 7, content: android.graphics.drawable.Drawable? = null): android.graphics.drawable.Drawable {
    val layers = mutableListOf<android.graphics.drawable.Drawable>()
    val insets = mutableListOf<IntArray>()
    val steps = spreadDp
    if (C.dark) return android.graphics.drawable.LayerDrawable(arrayOf(rounded(C.line, radiusDp.toFloat() + 1), content ?: rounded(C.card, radiusDp))).apply {
        val s = dp(steps); val b = maxOf(1, dp(1)); setLayerInset(0, s - b, s - b, s - b, s - b); setLayerInset(1, s, s, s, s)      // no escuro a borda faz o papel da sombra
    }
    for (i in 0 until steps) {
        val a = 3 + i * 2                                   // mais transparente por fora, um pouco mais forte perto do cartão
        layers += rounded(Color.argb(a, 11, 31, 36), radiusDp.toFloat() + (steps - i))
        val d = dp(i); val down = dp(1)
        insets += intArrayOf(d, d + down / 2, d, maxOf(0, d - down))
    }
    val s = dp(steps)
    layers += content ?: rounded(C.card, radiusDp)
    insets += intArrayOf(s, s, s, s)
    return android.graphics.drawable.LayerDrawable(layers.toTypedArray()).apply {
        insets.forEachIndexed { k, v -> setLayerInset(k, v[0], v[1], v[2], v[3]) }
    }
}
