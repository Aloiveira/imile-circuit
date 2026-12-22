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
    val bg get() = c(0xF5F6FA, 0x0F1322)
    val card get() = c(0xFFFFFF, 0x1A2033)
    val cardHi get() = c(0xFFFFFF, 0x232B42)
    val ink get() = c(0x101530, 0xF1F3FC)
    val mute get() = c(0x5C6282, 0xA9B1CC)
    val hint get() = c(0x6B7190, 0x9AA3C0)
    val line get() = c(0xE4E7F2, 0x323B57)
    val primary get() = c(0x2F4BFF, 0xA5B4FF)
    val deep get() = c(0x0D1752, 0xD5DCFF)
    val soft get() = c(0xEAEEFF, 0x28345F)
    val orange get() = c(0xB5400A, 0xFFB27A)
    val orangeSoft get() = c(0xFFF1E6, 0x3A2618)
    val orangeLine get() = c(0xFFD9B8, 0x6B4526)
    val orangeInk get() = orange
    val danger get() = c(0xC62F35, 0xFF9A9D)
    val dangerSoft get() = c(0xFDECEC, 0x42232A)
    val ok get() = c(0x0B7A4B, 0x5FD3A0)
    val okSoft get() = c(0xE8F7EF, 0x17372B)
    val warn get() = c(0xA84300, 0xFFC078)
    val warnSoft get() = c(0xFFF4E5, 0x3B2C16)
    // iguais nos dois modos: levam texto branco em cima
    val fill = Color.parseColor("#2F4BFF")
    val fill2 = Color.parseColor("#5B3BFF")
    val orangeFill = Color.parseColor("#C24A00")
    val orangeDeep = Color.parseColor("#B23A06")
    val okFill = Color.parseColor("#178055")
    val dangerFill = Color.parseColor("#C9353B")
    val warnFill = Color.parseColor("#B45309")
    val offFill = Color.parseColor("#5F6785")
    val head = Color.parseColor("#0D1752")
    val top = Color.parseColor("#3557FF")
    val top2 = Color.parseColor("#1B2A9E")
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

fun Context.label(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView = TextView(this).apply {
    this.text = text; textSize = sizeSp; setTextColor(color)
    typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
    includeFontPadding = false
}

/** Botão com ícone + texto. */
fun Context.pill(text: String, iconRes: Int, bg: Drawable, fg: Int, onClick: () -> Unit): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        minimumHeight = dp(54); setPadding(dp(18), dp(12), dp(18), dp(12))
        background = touchable(bg, if (fg == Color.WHITE) Color.argb(50, 255, 255, 255) else Color.argb(30, 47, 75, 255))
        isClickable = true; isFocusable = true
        addView(icon(iconRes, fg, 20))
        addView(label(text, 16f, fg, true).apply { setPadding(dp(10), 0, 0, 0) })
        setOnClickListener { onClick() }
        contentDescription = text
    }

fun View.lift(dpElev: Number) { elevation = context.dp(dpElev).toFloat() }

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
        layers += rounded(Color.argb(a, 24, 34, 90), radiusDp.toFloat() + (steps - i))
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
