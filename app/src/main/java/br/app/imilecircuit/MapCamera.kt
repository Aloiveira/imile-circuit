package br.app.imilecircuit

import kotlin.math.abs

/** Onde o mapa está olhando: [scale] em pixels por metro; tela = metro × scale + deslocamento. Nunca perde a rota de vista. */
class MapCamera(private val den: Float) {
    var scale = 1f; private set
    var tx = 0f; private set
    var ty = 0f; private set
    var w = 0; var h = 0
    var inset = 0f                       // parte de baixo coberta pelo painel
    var side = 0f                        // faixa da direita coberta pelos botões
    private var x0 = 0f; private var y0 = 0f; private var x1 = 0f; private var y1 = 0f
    private var fitScale = 1f

    val maxScale get() = 4f * den
    val minScale get() = minOf(fitScale * 0.6f, maxScale)
    val cx get() = (w - side) / 2f
    val cy get() = (h - inset) / 2f

    fun box(ax: Float, ay: Float, bx: Float, by: Float) { x0 = ax; y0 = ay; x1 = bx; y1 = by; fitScale = scaleFor(ax, ay, bx, by) }
    /** Zoom em que a área inteira cabe na parte visível. */
    fun scaleFor(ax: Float, ay: Float, bx: Float, by: Float): Float {
        val pad = 40 * den; val vw = maxOf(1f, w - side - 2 * pad); val vh = maxOf(1f, h - inset - 2 * pad)
        return minOf(vw / maxOf(120f, bx - ax), vh / maxOf(120f, by - ay)).coerceIn(0.002f, maxScale)
    }
    fun set(s: Float, worldX: Float, worldY: Float) { scale = s.coerceIn(minScale, maxScale); tx = cx - worldX * scale; ty = cy - worldY * scale; clamp() }
    fun pan(dx: Float, dy: Float) { tx += dx; ty += dy; clamp() }
    fun zoomBy(f: Float, fx: Float, fy: Float) {
        val n = (scale * f).coerceIn(minScale, maxScale); val k = n / scale
        tx = fx - (fx - tx) * k; ty = fy - (fy - ty) * k; scale = n; clamp()
    }
    fun worldX(px: Float) = (px - tx) / scale
    fun worldY(py: Float) = (py - ty) / scale
    /** O centro da tela fica preso à área das paradas, com uma folga. */
    private fun clamp() {
        val mx = 0.35f * w / scale; val my = 0.35f * h / scale
        val wx = worldX(cx).coerceIn(x0 - mx, x1 + mx); val wy = worldY(cy).coerceIn(y0 - my, y1 + my)
        val nx = cx - wx * scale; val ny = cy - wy * scale
        if (abs(nx - tx) > 0.01f) tx = nx
        if (abs(ny - ty) > 0.01f) ty = ny
    }
    val panRange get() = floatArrayOf(cx - (x1 + 0.35f * w / scale) * scale, cx - (x0 - 0.35f * w / scale) * scale, cy - (y1 + 0.35f * h / scale) * scale, cy - (y0 - 0.35f * h / scale) * scale)
    fun resize(nw: Int, nh: Int) {
        val wx = if (w > 0) worldX(cx) else 0f; val wy = if (h > 0) worldY(cy) else 0f; val had = w > 0 && h > 0
        w = nw; h = nh; fitScale = scaleFor(x0, y0, x1, y1); if (had) set(scale, wx, wy)
    }
}
