package br.app.imilecircuit

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator

/**
 * Botão redondo da cápsula flutuante: laranja (cor do PackRota) com o ícone de leitura.
 * Lendo: fica petróleo, mostra "pausa" e um anel girando. Pulso suave quando entra entrega nova.
 */
class BubbleView(ctx: Context) : View(ctx) {

    var count = 0                     // mantido por compatibilidade; o número fica na cápsula
    var auto = false
        set(v) { field = v; if (v) spin.start() else spin.cancel(); invalidate() }
    var busy = false

    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val scan = ctx.getDrawable(R.drawable.ic_scan)!!.mutate().apply { setTint(Color.WHITE) }
    private val pause = ctx.getDrawable(R.drawable.ic_pause)!!.mutate().apply { setTint(Color.WHITE) }
    private val arc = RectF()
    private var angle = 0f
    // prontos uma vez só: recriar a cada quadro do anel girando gastava à toa
    private fun shade(a: String, b: String) = LinearGradient(5 * d, 5 * d, 55 * d, 55 * d, Color.parseColor(a), Color.parseColor(b), Shader.TileMode.CLAMP)
    private val reading = shade("#007F8D", "#004F5B")
    private val idle = shade("#C24E00", "#A83C00")
    private var pulse = 0f

    private val spin = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 1100; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { angle = it.animatedValue as Float; invalidate() }
    }
    private val pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 600; interpolator = DecelerateInterpolator()
        addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
    }

    fun flash() { pulseAnim.cancel(); pulseAnim.start() }

    override fun onMeasure(w: Int, h: Int) {
        val s = (60 * d).toInt()
        setMeasuredDimension(s, s)
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r = 25 * d
        if (pulse > 0f && pulse < 1f) {
            fill.shader = null
            fill.color = Color.argb((90 * (1 - pulse)).toInt(), 194, 78, 0)
            c.drawCircle(cx, cy, r + 5 * d * pulse, fill)
        }
        fill.color = Color.WHITE   // opaco: o pulso deixava a tinta transparente e a bolinha sumia
        fill.shader = if (auto) reading else idle
        c.drawCircle(cx, cy, r, fill)
        fill.shader = null
        if (auto) {
            ring.strokeWidth = 3.5f * d; ring.color = Color.argb(70, 255, 255, 255)
            arc.set(cx - r + 5 * d, cy - r + 5 * d, cx + r - 5 * d, cy + r - 5 * d)
            c.drawOval(arc, ring)
            ring.color = Color.WHITE
            c.drawArc(arc, angle, 110f, false, ring)
        }
        val icon = if (auto) pause else scan
        val s = (if (auto) 16 else 22) * d
        icon.setBounds((cx - s / 2).toInt(), (cy - s / 2).toInt(), (cx + s / 2).toInt(), (cy + s / 2).toInt())
        icon.draw(c)
    }

    override fun onDetachedFromWindow() { spin.cancel(); pulseAnim.cancel(); super.onDetachedFromWindow() }
}
