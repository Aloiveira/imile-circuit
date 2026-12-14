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

/** Cores e peças visuais do app. */
object C {
    val bg = Color.parseColor("#F5F6FA")
    val ink = Color.parseColor("#101530")
    val mute = Color.parseColor("#6B7190")
    val line = Color.parseColor("#E4E7F2")
    val primary = Color.parseColor("#2F4BFF")
    val deep = Color.parseColor("#0D1752")
    val accent = Color.parseColor("#FF8A2A")
    val danger = Color.parseColor("#E5484D")
    val soft = Color.parseColor("#EAEEFF")
    val orange = Color.parseColor("#FF7A1A")
    val orangeDeep = Color.parseColor("#E2480F")
    val orangeSoft = Color.parseColor("#FFF1E6")
    val orangeInk = Color.parseColor("#B5400A")
    val ok = Color.parseColor("#1FA971")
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
    for (i in 0 until steps) {
        val a = 3 + i * 2                                   // mais transparente por fora, um pouco mais forte perto do cartão
        layers += rounded(Color.argb(a, 24, 34, 90), radiusDp.toFloat() + (steps - i))
        val d = dp(i); val down = dp(1)
        insets += intArrayOf(d, d + down / 2, d, maxOf(0, d - down))
    }
    val s = dp(steps)
    layers += content ?: rounded(Color.WHITE, radiusDp)
    insets += intArrayOf(s, s, s, s)
    return android.graphics.drawable.LayerDrawable(layers.toTypedArray()).apply {
        insets.forEachIndexed { k, v -> setLayerInset(k, v[0], v[1], v[2], v[3]) }
    }
}
