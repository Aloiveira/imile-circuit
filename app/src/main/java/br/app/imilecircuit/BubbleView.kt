package br.app.imilecircuit

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator

/** A bolha de captura: círculo com ícone, contador, anel girando no modo Auto e pulso ao capturar. */
class BubbleView(ctx: Context) : View(ctx) {

    var count = 0
        set(v) { field = v; invalidate() }
    var auto = false
        set(v) { field = v; if (v) spin.start() else spin.cancel(); invalidate() }
    var busy = false
        set(v) { field = v; invalidate() }

    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val badgeP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val icon = ctx.getDrawable(R.drawable.ic_scan)!!.mutate().apply { setTint(Color.WHITE) }
    private val arc = RectF()
    private var angle = 0f
    private var pulse = 0f

    private val spin = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 1400; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { angle = it.animatedValue as Float; invalidate() }
    }
    private val pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 650; interpolator = DecelerateInterpolator()
        addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) { pulse = 0f; invalidate() }
        })
    }

    /** Animação de "flash" quando uma captura é feita. */
    fun flash() {
        pulseAnim.cancel(); pulseAnim.start()
        animate().scaleX(0.88f).scaleY(0.88f).setDuration(90).withEndAction {
            animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
        }.start()
    }

    override fun onMeasure(w: Int, h: Int) {
        val s = (76 * d).toInt()
        setMeasuredDimension(s, s)
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r = 27 * d

        // pulso
        if (pulse > 0f) {
            fill.shader = null
            fill.color = Color.argb((110 * (1 - pulse)).toInt(), 47, 75, 255)
            c.drawCircle(cx, cy, r + 10 * d * pulse, fill)
        }
        // sombra suave
        fill.shader = null
        fill.color = Color.argb(60, 13, 23, 82)
        c.drawCircle(cx, cy + 2.5f * d, r + 1.5f * d, fill)
        // corpo com degradê
        fill.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r,
            if (auto) intArrayOf(Color.parseColor("#FF9A3D"), Color.parseColor("#F0601A")) else intArrayOf(C.primary, Color.parseColor("#5B3BFF")),
            null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, fill)
        fill.shader = null
        // aro branco
        ring.strokeWidth = 2.5f * d; ring.color = Color.argb(230, 255, 255, 255)
        c.drawCircle(cx, cy, r, ring)
        // anel do modo Auto
        if (auto) {
            ring.strokeWidth = 3f * d; ring.color = Color.WHITE
            arc.set(cx - r + 6 * d, cy - r + 6 * d, cx + r - 6 * d, cy + r - 6 * d)
            c.drawArc(arc, angle, 90f, false, ring)
        }
        // ícone
        val s = (if (auto) 18 else 24) * d
        icon.alpha = if (busy) 140 else 255
        icon.setBounds((cx - s / 2).toInt(), (cy - s / 2).toInt(), (cx + s / 2).toInt(), (cy + s / 2).toInt())
        icon.draw(c)
        // contador
        if (count > 0) {
            val txt = count.toString()   // sem limite: mostra 245, 1.000...
            textP.textSize = 11.5f * d
            val bw = maxOf(20 * d, textP.measureText(txt) + 12 * d); val bh = 20 * d
            val bx = cx + r * 0.62f; val by = cy - r * 0.72f
            badgeP.color = Color.WHITE
            c.drawRoundRect(bx - bw / 2 - 2 * d, by - bh / 2 - 2 * d, bx + bw / 2 + 2 * d, by + bh / 2 + 2 * d, bh, bh, badgeP)
            badgeP.color = if (auto) C.primary else C.accent
            c.drawRoundRect(bx - bw / 2, by - bh / 2, bx + bw / 2, by + bh / 2, bh, bh, badgeP)
            c.drawText(txt, bx, by + textP.textSize * 0.36f, textP)
        }
    }

    override fun onDetachedFromWindow() { spin.cancel(); pulseAnim.cancel(); super.onDetachedFromWindow() }
}
