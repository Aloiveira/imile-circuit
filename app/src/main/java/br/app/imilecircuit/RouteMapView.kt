package br.app.imilecircuit

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.cos
import kotlin.math.hypot

/** Mapa desenhado no próprio celular, sem internet: ruas ao fundo, paradas numeradas e a linha da rota. */
class RouteMapView(ctx: Context) : View(ctx) {
    class Dot(val x: Float, val y: Float, val stop: Organizer.Stop)

    var onTap: ((Organizer.Stop) -> Unit)? = null
    private var dots: List<Dot> = emptyList()
    private var line: List<Dot> = emptyList()
    private var drawOrder: List<Dot> = emptyList()
    private var labels: Map<Organizer.Stop, String> = emptyMap()
    private var selected: Organizer.Stop? = null
    private var streets: Path? = null
    private var lat0 = 0.0; private var lon0 = 0.0
    private val m = Matrix(); private val inv = Matrix()
    private var scale = 1f; private var tx = 0f; private var ty = 0f; private var fitted = false
    private val den = ctx.resources.displayMetrics.density

    private val pStreet = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Color.parseColor("#C9D1E3") }
    private val pLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = 3.2f * den; color = Color.parseColor("#2F4BFF") }
    private val pDot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = Color.WHITE; isFakeBoldText = true }

    init { setBackgroundColor(Color.parseColor("#F4F6FB")); contentDescription = "Mapa da rota" }

    fun origin(center: Pair<Double, Double>) { lat0 = center.first; lon0 = center.second }
    private fun x(p: Pair<Double, Double>) = ((p.second - lon0) * 111_195 * cos(Math.toRadians(lat0))).toFloat()
    private fun y(p: Pair<Double, Double>) = (-(p.first - lat0) * 111_195).toFloat()

    /** [route] na ordem da linha; [labels] é o número escrito em cada parada (vazio = ainda não escolhida). */
    fun show(all: List<Organizer.Stop>, route: List<Organizer.Stop>, labels: Map<Organizer.Stop, String>, selected: Organizer.Stop?) {
        val used = HashMap<Long, Int>()
        dots = all.mapNotNull { s ->
            val p = s.pos ?: return@mapNotNull null
            // paradas no mesmo ponto: abre um pouco para dar para tocar em cada uma
            val k = (p.first * 20000).toLong() * 10_000_000 + (p.second * 20000).toLong(); val n = used.merge(k, 1, Int::plus)!! - 1
            Dot(x(p) + (n % 3) * 9f * (if (n > 0) 1 else 0), y(p) + (n / 3) * 9f + (if (n > 0) 5f else 0f), s)
        }
        val by = dots.associateBy { it.stop }
        drawOrder = dots.asReversed().sortedBy { it.stop === selected }      // a escolhida por cima das vizinhas
        line = route.mapNotNull { by[it] }; this.labels = labels; this.selected = selected
        if (!fitted && width > 0) fit()
        invalidate()
    }

    // a linha da rota se desenha só quando uma ordem nova é calculada; qualquer toque termina na hora
    private var progress = 1f
    private var reveal: ValueAnimator? = null
    fun reveal() {
        reveal?.cancel()
        reveal = ValueAnimator.ofFloat(0f, 1f).apply { duration = 350; addUpdateListener { progress = it.animatedValue as Float; invalidate() }; start() }
    }
    private fun stopReveal() { reveal?.cancel(); reveal = null; progress = 1f }
    override fun onDetachedFromWindow() { stopReveal(); super.onDetachedFromWindow() }

    fun background(p: Path) { streets = p; invalidate() }

    /** Linhas das ruas perto da rota. Rode fora da tela. */
    fun buildStreets(ctx: Context, stops: List<Organizer.Stop>): Path? {
        val p = stops.mapNotNull { it.pos }; if (p.isEmpty()) return null
        val pad = 0.008
        val la = (p.minOf { it.first } - pad)..(p.maxOf { it.first } + pad); val lo = (p.minOf { it.second } - pad)..(p.maxOf { it.second } + pad)
        val path = Path()
        Streets.all(ctx) { s ->
            s.points.values.forEach { both ->
                // um lado só da rua (pares ou ímpares), para o traço não ficar em zigue-zague
                val pts = both.partition { it.number % 2 == 0 }.let { (a, b) -> if (a.size >= b.size) a else b }
                if (pts.any { it.lat in la && it.lon in lo }) {
                    var last: Pair<Double, Double>? = null
                    pts.forEach { q ->
                        val c = q.lat to q.lon; val l = last
                        if (l == null || Route.meters(l, c) > 260) path.moveTo(x(c), y(c)) else path.lineTo(x(c), y(c))
                        last = c
                    }
                }
            }
        }
        return path
    }

    fun fit() {
        val d = dots; if (d.isEmpty() || width == 0) return
        val x0 = d.minOf { it.x }; val x1 = d.maxOf { it.x }; val y0 = d.minOf { it.y }; val y1 = d.maxOf { it.y }
        val pad = 34 * den
        scale = minOf((width - 2 * pad) / maxOf(60f, x1 - x0), (height - 2 * pad) / maxOf(60f, y1 - y0)).coerceIn(0.002f, 6f)
        tx = width / 2f - scale * (x0 + x1) / 2; ty = height / 2f - scale * (y0 + y1) / 2; fitted = true; invalidate()
    }

    fun center(s: Organizer.Stop) { dots.firstOrNull { it.stop === s }?.let { scale = maxOf(scale, 0.25f * den); tx = width / 2f - scale * it.x; ty = height / 2f - scale * it.y; invalidate() } }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { if (!fitted) fit() }

    override fun onDraw(c: Canvas) {
        streets?.let { p ->
            m.setScale(scale, scale); m.postTranslate(tx, ty)
            pStreet.strokeWidth = (if (scale > 0.25f * den) 5f else 1.6f) * den / scale
            c.save(); c.concat(m); c.drawPath(p, pStreet); c.restore()
        }
        val upTo = progress * (line.size - 1)
        for (i in 1 until line.size) {
            val f = (upTo - i + 1).coerceIn(0f, 1f); if (f == 0f) break
            val a = line[i - 1]; val b = line[i]; val ax = sx(a); val ay = sy(a)
            c.drawLine(ax, ay, ax + (sx(b) - ax) * f, ay + (sy(b) - ay) * f, pLine)
        }
        val r = (if (scale * 60 > 14 * den) 13f else 8f) * den
        val firstDot = line.firstOrNull(); val lastDot = line.lastOrNull()
        for (d in drawOrder) {
            val px = sx(d); val py = sy(d)
            if (px < -r || py < -r || px > width + r || py > height + r) continue
            val t = labels[d.stop].orEmpty(); val sel = d.stop === selected; val rr = if (sel) r * 1.45f else r
            pDot.color = Color.WHITE; c.drawCircle(px, py, rr + 1.5f * den, pDot)
            pDot.color = Color.parseColor(when { sel -> "#FF7A1A"; t.isEmpty() -> "#9AA3BD"; d === firstDot -> "#1FA971"; d === lastDot -> "#E5484D"; else -> "#2F4BFF" })
            c.drawCircle(px, py, rr, pDot)
            pText.textSize = rr * if (t.length > 2) 0.85f else 1.05f
            if (t.isNotEmpty()) c.drawText(t, px, py - (pText.ascent() + pText.descent()) / 2, pText)
        }
    }
    private fun sx(d: Dot) = d.x * scale + tx
    private fun sy(d: Dot) = d.y * scale + ty

    private val zoom = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(g: ScaleGestureDetector): Boolean { zoomBy(g.scaleFactor, g.focusX, g.focusY); return true }
    })
    private fun zoomBy(f: Float, fx: Float, fy: Float) {
        val n = (scale * f).coerceIn(0.002f, 12f); val k = n / scale
        tx = fx - (fx - tx) * k; ty = fy - (fy - ty) * k; scale = n; invalidate()
    }
    private val taps = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean { tx -= dx; ty -= dy; invalidate(); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean { zoomBy(1.9f, e.x, e.y); return true }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val d = dots.minByOrNull { hypot(sx(it) - e.x, sy(it) - e.y) } ?: return false
            if (hypot(sx(d) - e.x, sy(d) - e.y) >= 30 * den) return true
            // várias paradas encavaladas: aproxima, em vez de escolher a errada
            val crowded = dots.any { it !== d && hypot(sx(it) - sx(d), sy(it) - sy(d)) < 13 * den }
            if (crowded && scale < 7f) { zoomBy(2.6f, e.x, e.y); return true }
            performClick(); onTap?.invoke(d.stop)
            return true
        }
    })
    override fun performClick(): Boolean { super.performClick(); return true }
    override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_DOWN && progress < 1f) stopReveal(); zoom.onTouchEvent(e); if (!zoom.isInProgress) taps.onTouchEvent(e); return true }
}
