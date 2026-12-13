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
