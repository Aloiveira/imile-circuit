package br.app.imilecircuit

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.OverScroller
import java.util.concurrent.Executors
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Mapa desenhado no próprio celular, sem internet: ruas reais ao fundo, a rota e as paradas numeradas.
 * O fundo é pintado fora da tela, numa imagem maior que ela; mexer no mapa só move a imagem, por isso corre liso.
 */
class RouteMapView(ctx: Context) : View(ctx) {
    private class Dot(val x: Float, val y: Float, val stop: Organizer.Stop)
    /** O que aparece na tela: uma parada, ou várias muito juntas. */
    private class Mark(val x: Float, val y: Float, val dots: List<Dot>)

    var onTap: ((Organizer.Stop) -> Unit)? = null
    var onCrowd: ((List<Organizer.Stop>) -> Unit)? = null       // paradas no mesmo ponto: a tela pergunta qual
    var onLasso: ((List<Organizer.Stop>) -> Unit)? = null
    /** Ligado: um dedo desenha o laço; dois dedos continuam movendo o mapa. */
    var drawing = false
    var lassoColor = C.fill
    var bottomInset = 0f; set(v) { field = v; cam.inset = v }

    private val den = ctx.resources.displayMetrics.density
    val cam = MapCamera(den).apply { side = 56 * den }
    private var dots: List<Dot> = emptyList()
    private var marks: List<Mark> = emptyList(); private var marksScale = 0f
    private var line: List<Dot> = emptyList()
    private var labels: Map<Organizer.Stop, String> = emptyMap()
    private var colors: Map<Organizer.Stop, Int>? = null         // modo de grupos: a cor de cada parada
    private var areas: List<Triple<Int, String, List<Dot>>> = emptyList(); private var owner: Map<Organizer.Stop, String> = emptyMap()
    private var selected: Organizer.Stop? = null
    private var lat0 = 0.0; private var lon0 = 0.0; private var ready = false; private var fitted = false
    private val dark = C.dark

    /** Vale a primeira: as ruas já desenhadas dependem dela. */
    fun origin(center: Pair<Double, Double>) { if (ready) return; lat0 = center.first; lon0 = center.second; ready = true }
    private fun mx(lon: Double) = ((lon - lon0) * 111_195 * cos(Math.toRadians(lat0))).toFloat()
    private fun my(lat: Double) = (-(lat - lat0) * 111_195).toFloat()
    private fun sx(x: Float) = x * cam.scale + cam.tx
    private fun sy(y: Float) = y * cam.scale + cam.ty

    init { contentDescription = "Mapa da rota"; setBackgroundColor(ink(0xEEF2F2, 0x121D20)) }
    private fun ink(light: Int, night: Int) = Color.rgb(((if (dark) night else light) shr 16) and 255, ((if (dark) night else light) shr 8) and 255, (if (dark) night else light) and 255)

    /**
     * [route] na ordem da linha; [labels] é o número de cada parada (vazio = ainda sem número).
     * [colors] e [groups] só no modo de grupos: cor de cada parada, e nome + paradas de cada grupo.
     */
    fun show(all: List<Organizer.Stop>, route: List<Organizer.Stop>, labels: Map<Organizer.Stop, String>, selected: Organizer.Stop?,
             colors: Map<Organizer.Stop, Int>? = null, groups: List<Triple<Int, String, List<Organizer.Stop>>> = emptyList()) {
        dots = all.mapNotNull { s -> s.pos?.let { Dot(mx(it.second), my(it.first), s) } }
        val by = dots.associateBy { it.stop }
        line = route.mapNotNull { by[it] }; this.labels = labels; this.selected = selected; this.colors = colors
        areas = groups.map { (c, n, l) -> Triple(c, n, l.mapNotNull { by[it] }) }.filter { it.third.isNotEmpty() }
        owner = areas.flatMap { a -> a.third.map { it.stop to a.second } }.toMap()
        limits()
        marksScale = 0f
        if (!fitted && width > 0) begin()
        invalidate()
    }

    // ------------------------------------------------------------ zona de CEP
    private class Area(val name: String, val path: Path, val x0: Float, val y0: Float, val x1: Float, val y1: Float, val topX: Float)
    private var zones: List<Area> = emptyList()
    fun zones(l: List<Zone>) {
        zones = l.map { z ->
            val p = Path().apply { fillType = Path.FillType.EVEN_ODD }; var x0 = 1e9f; var y0 = 1e9f; var x1 = -1e9f; var y1 = -1e9f; var top = 0f
            for (r in z.rings) for (i in r.indices step 2) {
                val x = mx(r[i + 1]); val y = my(r[i]); if (i == 0) p.moveTo(x, y) else p.lineTo(x, y); if (i == r.size - 2) p.close()
                if (y < y0) { y0 = y; top = x }; x0 = minOf(x0, x); x1 = maxOf(x1, x); y1 = maxOf(y1, y)
            }
            Area("CEP " + if (z.cep.length > 5) z.cep.take(5) + "-" + z.cep.drop(5) else z.cep, p, x0, y0, x1, y1, top)
        }
        limits(); invalidate()
    }
    /** Até onde dá para andar no mapa: as paradas e a zona inteira. */
    private fun limits() {
        if (dots.isEmpty()) return
        val xs = dots.map { it.x } + zones.flatMap { listOf(it.x0, it.x1) }; val ys = dots.map { it.y } + zones.flatMap { listOf(it.y0, it.y1) }
        cam.box(xs.min(), ys.min(), xs.max(), ys.max())
    }
    /** Enquadra a zona junto com as paradas. */
    fun fitZone() {
        if (dots.isEmpty() || width == 0) return
        val xs = dots.map { it.x } + zones.flatMap { listOf(it.x0, it.x1) }; val ys = dots.map { it.y } + zones.flatMap { listOf(it.y0, it.y1) }
        go(cam.scaleFor(xs.min(), ys.min(), xs.max(), ys.max()), (xs.min() + xs.max()) / 2, (ys.min() + ys.max()) / 2)
    }
    private val zoneInk = ink(0x7A2FD0, 0xC3A2FF); private val zp = Path()
    private fun drawZones(c: Canvas) {
        if (zones.isEmpty()) return
        gm.setScale(cam.scale, cam.scale); gm.postTranslate(cam.tx, cam.ty)
        for (z in zones) {
            z.path.transform(gm, zp); zp.fillType = Path.FillType.EVEN_ODD
            pArea.style = Paint.Style.FILL; pArea.color = zoneInk; pArea.alpha = if (dark) 34 else 28; c.drawPath(zp, pArea)
            pArea.style = Paint.Style.STROKE; pArea.color = zoneInk; pArea.strokeWidth = 2.5f * den; c.drawPath(zp, pArea)
        }
        for (z in zones) {
            pText.textSize = 11.5f * den; val w = pText.measureText(z.name) + 16 * den
            val x = sx(z.topX); val y = sy(z.y0)
            if (x < -w || x > width + w || y < -20 * den || y > height + 20 * den) continue
            box.set(x - w / 2, y - 11 * den, x + w / 2, y + 11 * den); pDot.color = ink(0x7A2FD0, 0x6D3FC0); c.drawRoundRect(box, 11 * den, 11 * den, pDot)
            c.drawText(z.name, x, y - (pText.ascent() + pText.descent()) / 2, pText)
        }
    }

    // ------------------------------------------------------------ movimento
    private var move: ValueAnimator? = null
    private val scroller = OverScroller(ctx)
    private fun still() { move?.cancel(); move = null; scroller.forceFinished(true) }
    private fun moved() { paintLater(); invalidate() }

    private fun go(s: Float, wx: Float, wy: Float, ms: Long = 280) {
        still()
        val s0 = cam.scale; val x0 = cam.worldX(cam.cx); val y0 = cam.worldY(cam.cy)
        move = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms; interpolator = DecelerateInterpolator(1.7f)
            addUpdateListener { val f = it.animatedValue as Float; cam.set(s0 * Math.pow((s / s0).toDouble(), f.toDouble()).toFloat(), x0 + (wx - x0) * f, y0 + (wy - y0) * f); moved() }
            start()
        }
    }
    private fun frame(l: List<Dot>, animate: Boolean) {
        val ax = l.minOf { it.x }; val bx = l.maxOf { it.x }; val ay = l.minOf { it.y }; val by = l.maxOf { it.y }
        val s = cam.scaleFor(ax, ay, bx, by)
        if (animate) go(s, (ax + bx) / 2, (ay + by) / 2) else { cam.set(s, (ax + bx) / 2, (ay + by) / 2); moved() }
    }
    fun fit(animate: Boolean = true) { if (dots.isEmpty() || width == 0) return; frame(dots, animate && fitted); fitted = true }
    fun center(s: Organizer.Stop) { dots.firstOrNull { it.stop === s }?.let { go(maxOf(cam.scale, 0.45f * den), it.x, it.y) } }
    /** Só anda se a parada estiver escondida ou coberta pelo painel. */
    fun reveal(s: Organizer.Stop) { dots.firstOrNull { it.stop === s }?.let { val m = 36 * den; if (sx(it.x) !in m..width - m || sy(it.y) !in m..height - bottomInset - m) go(cam.scale, it.x, it.y) } }
    fun zoom(f: Float) = go((cam.scale * f).coerceIn(cam.minScale, cam.maxScale), cam.worldX(cam.cx), cam.worldY(cam.cy), 200)
    fun state() = floatArrayOf(cam.scale, cam.worldX(cam.cx), cam.worldY(cam.cy))
    fun restore(s: FloatArray) { start = s; if (width > 0 && dots.isNotEmpty()) { cam.set(s[0], s[1], s[2]); fitted = true; moved() } }
    private var start: FloatArray? = null
    /** Primeira vez na tela: volta para onde estava (troca de tema) ou mostra a rota toda. */
    private fun begin() { val s = start; if (dots.isEmpty()) return; if (s != null) { cam.set(s[0], s[1], s[2]); fitted = true; moved() } else fit(false) }

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        cam.pan(scroller.currX - cam.tx, scroller.currY - cam.ty); moved(); postInvalidateOnAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        cam.resize(w, h)
        if (!fitted) begin()
        // nas laterais, a parte do meio é do mapa; acima e abaixo o "voltar" por gesto continua valendo
        val half = (90 * den).toInt(); val e = (28 * den).toInt()
        systemGestureExclusionRects = listOf(android.graphics.Rect(0, h / 2 - half, e, h / 2 + half), android.graphics.Rect(w - e, h / 2 - half, w, h / 2 + half))
        moved()
    }

    // a linha da rota se desenha só quando uma ordem nova é calculada; qualquer toque termina na hora
    private var progress = 1f
    private var reveal: ValueAnimator? = null
    fun reveal() {
        reveal?.cancel()
        reveal = ValueAnimator.ofFloat(0f, 1f).apply { duration = 600; addUpdateListener { progress = it.animatedValue as Float; invalidate() }; start() }
    }
    private fun stopReveal() { reveal?.cancel(); reveal = null; progress = 1f }

    // ------------------------------------------------------------ fundo: ruas, água e parques
    private class Layer(val kind: Int, val path: Path)
    private class Name(val text: String, val path: Path, val back: Path, val length: Float, val kind: Int)
    private class Drawn(val layers: List<Layer>, val names: List<Name>, val x0: Float, val y0: Float, val x1: Float, val y1: Float)
    private class Ground(val bmp: Bitmap, val scale: Float, val tx: Float, val ty: Float)

    private val painter = Executors.newSingleThreadExecutor()
    @Volatile private var turn = 0
    private var ground: Ground? = null
    private var asked: FloatArray? = null
    private val tiles = object : LinkedHashMap<Long, Drawn?>(64, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<Long, Drawn?>?) = size > 80 }
    private var far: Drawn? = null

    override fun onDetachedFromWindow() { stopReveal(); still(); turn++; painter.shutdownNow(); ground = null; super.onDetachedFromWindow() }

    /** Pede uma pintura nova só quando a atual não cobre mais a tela ou o zoom mudou demais. */
    private fun paintLater() {
        if (!ready || width == 0 || painter.isShutdown) return
        val g = asked; val s = cam.scale
        if (g != null) {
            val k = s / g[0]; val left = g[1] * k + cam.tx - g[2] * k; val top = g[3] * k + cam.ty - g[4] * k
            val covers = left <= 0 && top <= 0 && left + g[5] * k >= width && top + g[6] * k >= height
            val sharp = k in 0.72f..1.38f
            removeCallbacks(settle); if (k !in 0.97f..1.03f) postDelayed(settle, 140)
            if (covers && sharp) return
        }
        paintNow()
    }
    private val settle = Runnable { paintNow() }
    private fun paintNow() {
        if (painter.isShutdown) return
        val s = cam.scale; val bw = (width * 1.5f).toInt(); val bh = (height * 1.5f).toInt()
        val tx = cam.tx + (bw - width) / 2f; val ty = cam.ty + (bh - height) / 2f
        asked = floatArrayOf(s, -(bw - width) / 2f, 0f, -(bh - height) / 2f, 0f, bw.toFloat(), bh.toFloat()).also { it[2] = cam.tx; it[4] = cam.ty }
        val my = ++turn
        painter.execute {
            if (my != turn) return@execute
            val b = runCatching { paint(bw, bh, s, tx, ty) }.getOrNull() ?: run { post { asked = null }; return@execute }
            post { if (isAttachedToWindow) { ground = Ground(b, s, tx, ty); invalidate() } }
        }
    }

    private fun build(t: MapTiles.Tile, names: Boolean): Drawn {
        val paths = sortedMapOf<Int, Path>(); val out = ArrayList<Name>()
        val x0 = mx(t.lon0); val x1 = mx(t.lon0 + t.span); val y0 = my(t.lat0); val y1 = my(t.lat0 + t.span)
        for (s in t.shapes) {
            val n = s.xy.size / 2; if (n < 2) continue
            val xs = FloatArray(n) { x0 + (x1 - x0) * s.xy[2 * it] }; val ys = FloatArray(n) { y0 + (y1 - y0) * s.xy[2 * it + 1] }
            val p = paths.getOrPut(s.kind) { Path() }
            p.moveTo(xs[0], ys[0]); for (i in 1 until n) p.lineTo(xs[i], ys[i]); if (s.kind >= MapTiles.WATER) p.close()
            if (names && s.name != null && s.kind <= MapTiles.STREET) {
                var len = 0f; for (i in 1 until n) len += hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
                if (len > 45) {
                    val a = Path().apply { moveTo(xs[0], ys[0]); for (i in 1 until n) lineTo(xs[i], ys[i]) }
                    val b = Path().apply { moveTo(xs[n - 1], ys[n - 1]); for (i in n - 2 downTo 0) lineTo(xs[i], ys[i]) }
                    if (xs[n - 1] >= xs[0]) out += Name(s.name, a, b, len, s.kind) else out += Name(s.name, b, a, len, s.kind)     // sempre da esquerda para a direita
                }
            }
        }
        return Drawn(paths.map { Layer(it.key, it.value) }, out, x0, y1, x1, y0)
    }

    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pRoad = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val pName = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.LEFT; typeface = F.of(context, 600) }
    private val m = Matrix()

    /** Largura do miolo da rua (dp) em cada nível de zoom; 0 = não desenha. */
    private fun roadWidth(kind: Int, level: Int) = when (kind) {
        MapTiles.FAST -> floatArrayOf(3f, 4.5f, 8f, 13f)[level]
        MapTiles.MAIN -> floatArrayOf(2f, 3.5f, 7f, 11f)[level]
        MapTiles.SECOND -> floatArrayOf(1.2f, 2.5f, 5.5f, 9f)[level]
        else -> floatArrayOf(0f, 1f, 4f, 7f)[level]
    }
    private fun level(s: Float): Int { val z = s / den; return if (z < 0.05f) 0 else if (z < 0.2f) 1 else if (z < 0.7f) 2 else 3 }

    private fun paint(bw: Int, bh: Int, s: Float, tx: Float, ty: Float): Bitmap {
        val b = Bitmap.createBitmap(bw, bh, Bitmap.Config.RGB_565); val c = Canvas(b); c.drawColor(ink(0xEEF2F2, 0x121D20))
        val lonAt = { px: Float -> lon0 + (px - tx) / s / (111_195 * cos(Math.toRadians(lat0))) }; val latAt = { py: Float -> lat0 - (py - ty) / s / 111_195 }
        val r0 = MapTiles.row(latAt(bh.toFloat())); val r1 = MapTiles.row(latAt(0f)); val c0 = MapTiles.col(lonAt(0f)); val c1 = MapTiles.col(lonAt(bw.toFloat()))
        val list = if ((r1 - r0 + 1L) * (c1 - c0 + 1L) > 70) { if (far == null) far = MapTiles.overview(context)?.let { build(it, false) }; listOfNotNull(far) }
        else (r0..r1).flatMap { r -> (c0..c1).mapNotNull { k -> val id = r * 100_000L + k; if (id !in tiles) tiles[id] = MapTiles.load(context, r, k)?.let { build(it, true) }; tiles[id] } }
        val lv = level(s); m.setScale(s, s); m.postTranslate(tx, ty); c.save(); c.concat(m)
        fun each(kind: Int, f: (Path) -> Unit) = list.forEach { d -> d.layers.forEach { if (it.kind == kind) f(it.path) } }
        pFill.color = ink(0xD3E8CC, 0x1C3324); each(MapTiles.PARK) { c.drawPath(it, pFill) }
        pFill.color = ink(0xB5D8E6, 0x15394A); each(MapTiles.WATER) { c.drawPath(it, pFill) }
        pRoad.color = pFill.color; pRoad.strokeWidth = maxOf(2f * den / s, 6f); each(MapTiles.WATER_LINE) { c.drawPath(it, pRoad) }
        val kinds = intArrayOf(MapTiles.STREET, MapTiles.SECOND, MapTiles.MAIN, MapTiles.FAST)
        for (k in kinds) {                                              // todas as bordas primeiro, para os cruzamentos ficarem limpos
            val w = roadWidth(k, lv); if (w == 0f || (k == MapTiles.STREET && lv < 2)) continue
            pRoad.color = when (k) { MapTiles.FAST -> ink(0xD9A441, 0x0A1214); MapTiles.MAIN -> ink(0xBCC8CB, 0x0A1214); MapTiles.SECOND -> ink(0xBCC8CB, 0x0A1214); else -> ink(0xD0D9DB, 0x0A1214) }
            pRoad.strokeWidth = (w + if (lv < 2) 1.5f else 2f) * den / s; each(k) { c.drawPath(it, pRoad) }
        }
        for (k in kinds) {
            val w = roadWidth(k, lv); if (w == 0f) continue
            pRoad.color = when (k) { MapTiles.FAST -> ink(0xF7D58B, 0x6B5936); MapTiles.MAIN -> ink(0xFFFFFF, 0x4F6468); MapTiles.SECOND -> ink(0xFFFFFF, 0x3C4F53); else -> if (lv < 2) ink(0xD0D9DB, 0x2D3D41) else ink(0xFFFFFF, 0x2D3D41) }
            pRoad.strokeWidth = w * den / s; each(k) { c.drawPath(it, pRoad) }
        }
        c.restore()
        if (s / den > 0.6f) drawNames(c, list, s, bw, bh)
        return b
    }

    private fun drawNames(c: Canvas, list: List<Drawn>, s: Float, bw: Int, bh: Int) {
        val used = HashMap<String, MutableList<FloatArray>>(); val at = FloatArray(2); val p = Path(); val pm = android.graphics.PathMeasure()
        for (d in list) for (n in d.names) {
            pName.textSize = (if (n.kind < MapTiles.STREET) 12f else 10.5f) * den
            val w = pName.measureText(n.text); if (n.length * s < w + 14 * den) continue
            n.path.transform(m, p); pm.setPath(p, false); val off = (pm.length - w) / 2
            if (off < 0 || !pm.getPosTan(pm.length / 2, at, null) || at[0] < 0 || at[1] < 0 || at[0] > bw || at[1] > bh) continue
            val near = used.getOrPut(n.text) { ArrayList() }
            if (near.any { hypot(it[0] - at[0], it[1] - at[1]) < 190 * den }) continue      // o mesmo nome não se repete ao lado
            near += at.clone()
            val down = pName.textSize * 0.36f
            pName.style = Paint.Style.STROKE; pName.strokeJoin = Paint.Join.ROUND; pName.strokeWidth = 3f * den; pName.color = ink(0xFFFFFF, 0x121D20); c.drawTextOnPath(n.text, p, off, down, pName)
            pName.style = Paint.Style.FILL; pName.color = ink(0x40545A, 0xC3D2D5); c.drawTextOnPath(n.text, p, off, down, pName)
        }
    }

    // ------------------------------------------------------------ rota e paradas
    private val pRoute = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val pDot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = Color.WHITE; typeface = F.of(context, 700) }
    private val pArea = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val gm = Matrix(); private val shape = Path(); private val box = RectF(); private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pin = Path()

    private fun radius() = floatArrayOf(7f, 11f, 13f, 15f)[level(cam.scale)] * den

    /** Junta as paradas que ficariam uma em cima da outra. Primeira, última e escolhida aparecem sempre; grupos não se misturam. */
    private fun regroup() {
        if (marksScale != 0f && cam.scale / marksScale in 0.93f..1.07f) return
        marksScale = cam.scale
        val near = radius() * 1.9f / cam.scale; val alone = listOfNotNull(line.firstOrNull(), line.lastOrNull(), dots.firstOrNull { it.stop === selected }).toSet() + (if (colors != null) dots.filter { !labels[it.stop].isNullOrEmpty() } else emptyList())      // as numeradas 1, 2, 3 nunca somem
        val out = ArrayList<MutableList<Dot>>()
        for (d in dots) {
            val home = if (d in alone) null else out.firstOrNull { g -> val a = g[0]; a !in alone && owner[a.stop] == owner[d.stop] && hypot(a.x - d.x, a.y - d.y) < near }
            if (home != null) home += d else out += mutableListOf(d)
        }
        // quem fica por cima: a escolhida, depois a primeira e a última
        marks = out.map { g -> Mark(g.map { it.x }.average().toFloat(), g.map { it.y }.average().toFloat(), g) }.asReversed()
            .sortedBy { val d = it.dots[0]; if (d.stop === selected) 2 else if (d in alone) 1 else 0 }
    }

    override fun onDraw(c: Canvas) {
        ground?.let { g ->
            val k = cam.scale / g.scale; gm.setScale(k, k); gm.postTranslate(cam.tx - g.tx * k, cam.ty - g.ty * k); c.drawBitmap(g.bmp, gm, bmpPaint)
        }
        drawZones(c)
        areas.forEach { drawArea(c, it.first, it.second, it.third, false) }
        if (line.size > 1) drawRoute(c)
        regroup()
        val r = radius(); val firstDot = line.firstOrNull(); val lastDot = line.lastOrNull().takeIf { line.size > 1 }
        for (k in marks) {
            val px = sx(k.x); val py = sy(k.y); val pad = r * 2.4f
            if (px < -pad || py < -pad || px > width + pad || py > height + pad) continue
            val d = k.dots[0]; val many = k.dots.size > 1; val sel = d.stop === selected
            val t = if (many) "${k.dots.size}×" else labels[d.stop].orEmpty()
            val end = colors == null && !many && (d === firstDot || d === lastDot)
            val col = colors?.get(d.stop) ?: when { sel -> C.orangeFill; many -> C.head; d === firstDot -> C.okFill; d === lastDot -> C.dangerFill; t.isEmpty() -> C.offFill; else -> C.fill }
            drawMark(c, px, py, if (sel) r * 1.4f else if (many || end) r + 2 * den else r, col, t, end, sel)
        }
        areas.forEach { drawArea(c, it.first, it.second, it.third, true) }          // nomes por cima de tudo
        lasso?.let { l ->
            if (l.size < 4) return@let
            shape.rewind(); shape.moveTo(l[0], l[1]); for (i in 2 until l.size step 2) shape.lineTo(l[i], l[i + 1])
            pArea.style = Paint.Style.FILL; pArea.color = lassoColor; pArea.alpha = if (dark) 70 else 40; c.drawPath(shape, pArea)
            pArea.style = Paint.Style.STROKE; pArea.color = Color.WHITE; pArea.strokeWidth = 7 * den; c.drawPath(shape, pArea)
            pArea.color = lassoColor; pArea.strokeWidth = 4 * den; c.drawPath(shape, pArea)
        }
    }

    private fun drawMark(c: Canvas, x: Float, y: Float, r: Float, color: Int, t: String, end: Boolean, sel: Boolean) {
        if (sel) { pDot.color = color; pDot.alpha = 90; c.drawCircle(x, y, r + 5 * den, pDot); pDot.alpha = 255 }
        var cy = y
        if (end) {                                                      // primeira e última: alfinete, a ponta marca o lugar
            cy = y - r * 1.35f
            fun drop(rr: Float) { pin.rewind(); box.set(x - rr, cy - rr, x + rr, cy + rr); pin.addArc(box, 150f, 240f); pin.lineTo(x, y + (rr - r)); pin.close() }
            pDot.color = Color.argb(60, 0, 0, 0); drop(r + 2 * den); pin.offset(0f, 1.5f * den); c.drawPath(pin, pDot)
            pDot.color = Color.WHITE; drop(r + 2 * den); c.drawPath(pin, pDot)
            pDot.color = color; drop(r); c.drawPath(pin, pDot)
        } else {
            pDot.color = Color.argb(60, 0, 0, 0); c.drawCircle(x, y + 1.5f * den, r + 2 * den, pDot)
            pDot.color = Color.WHITE; c.drawCircle(x, y, r + 1.8f * den, pDot)
            pDot.color = color; c.drawCircle(x, y, r, pDot)
        }
        if (t.isEmpty() || r < 8 * den) return
        pText.textSize = r * (if (t.length > 2) 0.86f else 1.08f)
        c.drawText(t, x, cy - (pText.ascent() + pText.descent()) / 2, pText)
    }

    private fun drawRoute(c: Canvas) {
        shape.rewind(); shape.moveTo(sx(line[0].x), sy(line[0].y))
        val upTo = progress * (line.size - 1)
        for (i in 1 until line.size) {
            val f = (upTo - i + 1).coerceIn(0f, 1f); if (f == 0f) break
            val a = line[i - 1]; val b = line[i]; shape.lineTo(sx(a.x + (b.x - a.x) * f), sy(a.y + (b.y - a.y) * f))
        }
        val w = (if (level(cam.scale) == 3) 5f else 3.6f) * den; val col = ink(0x006875, 0x6FD8E3)
        pRoute.color = ink(0xFFFFFF, 0x0A1214); pRoute.strokeWidth = w + 3 * den; c.drawPath(shape, pRoute)
        pRoute.color = col; pRoute.strokeWidth = w; c.drawPath(shape, pRoute)
        if (level(cam.scale) == 0 || progress < 1f) return
        // setas: para que lado a rota vai
        pRoute.strokeWidth = 1.8f * den
        for (i in 1 until line.size) {
            val ax = sx(line[i - 1].x); val ay = sy(line[i - 1].y); val bx = sx(line[i].x); val by = sy(line[i].y); val len = hypot(bx - ax, by - ay)
            if (len < 54 * den) continue
            val n = (len / (110 * den)).toInt().coerceIn(1, 12); val a = atan2(by - ay, bx - ax)
            for (k in 1..n) {
                val f = k / (n + 1f); val x = ax + (bx - ax) * f; val y = ay + (by - ay) * f
                if (x < 0 || y < 0 || x > width || y > height) continue
                pDot.color = col; c.drawCircle(x, y, 6.5f * den, pDot)
                pRoute.color = ink(0xFFFFFF, 0x0A1214); val s = 3.4f * den
                for (side in intArrayOf(1, -1)) c.drawLine(x + s * 0.7f * cos(a), y + s * 0.7f * sin(a), x + s * cos(a + side * 2.35f), y + s * sin(a + side * 2.35f), pRoute)
            }
        }
    }

    /** Mancha em volta das paradas do grupo, com o nome em cima. */
    private fun drawArea(c: Canvas, color: Int, name: String, l: List<Dot>, tag: Boolean) {
        val p = hull(l.map { sx(it.x) to sy(it.y) }); val pad = radius() + 13 * den
        shape.rewind(); shape.moveTo(p[0].first, p[0].second); p.drop(1).forEach { shape.lineTo(it.first, it.second) }
        if (p.size == 1) shape.lineTo(p[0].first + 0.1f, p[0].second) else shape.close()
        val top = p.minByOrNull { it.second }!!
        if (!tag) {
        c.saveLayerAlpha(null, if (dark) 105 else 60)                   // camada: borda e miolo com a mesma transparência
        pArea.style = Paint.Style.FILL_AND_STROKE; pArea.color = color; pArea.strokeWidth = pad * 2; c.drawPath(shape, pArea); c.restore(); return
        }
        pText.textSize = 12 * den; val w = pText.measureText(name) + 18 * den; val y = maxOf(top.second - pad, 14 * den)
        box.set(top.first - w / 2, y - 12 * den, top.first + w / 2, y + 12 * den)
        pDot.color = Color.WHITE; box.inset(-1.5f * den, -1.5f * den); c.drawRoundRect(box, 14 * den, 14 * den, pDot); box.inset(1.5f * den, 1.5f * den)
        pDot.color = color; c.drawRoundRect(box, 12 * den, 12 * den, pDot)
        c.drawText(name, top.first, y - (pText.ascent() + pText.descent()) / 2, pText)
    }
    private fun hull(l: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val p = l.distinct().sortedWith(compareBy({ it.first }, { it.second })); if (p.size < 3) return p
        fun half(q: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
            val h = ArrayList<Pair<Float, Float>>()
            for (a in q) { while (h.size > 1 && (h[h.size - 1].first - h[h.size - 2].first) * (a.second - h[h.size - 2].second) - (h[h.size - 1].second - h[h.size - 2].second) * (a.first - h[h.size - 2].first) <= 0) h.removeAt(h.size - 1); h += a }
            return h.dropLast(1)
        }
        return (half(p) + half(p.asReversed())).ifEmpty { p }
    }

    // ------------------------------------------------------------ dedos
    private var many = false; private var px = 0f; private var py = 0f; private var gap = 0f
    private var lasso: ArrayList<Float>? = null
    private var tapped = false

    private val taps = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        private var tx = 0f; private var ty = 0f
        override fun onDown(e: MotionEvent): Boolean { tapped = false; return true }
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean { cam.pan(-dx, -dy); moved(); return true }
        override fun onFling(a: MotionEvent?, b: MotionEvent, vx: Float, vy: Float): Boolean {
            val r = cam.panRange
            scroller.fling(cam.tx.toInt(), cam.ty.toInt(), vx.toInt(), vy.toInt(), r[0].toInt(), r[1].toInt(), r[2].toInt(), r[3].toInt()); postInvalidateOnAnimation(); return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean { tx = e.x; ty = e.y; if (!stopped) tapped = tap(e.x, e.y); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (tapped) { if (hypot(e.x - tx, e.y - ty) > 16 * den) tap(e.x, e.y); return true }      // dois toques rápidos em paradas vizinhas valem os dois
            val f = 2f; val wx = cam.worldX(e.x); val wy = cam.worldY(e.y); val s = (cam.scale * f).coerceAtMost(cam.maxScale); val k = cam.scale / s
            go(s, wx + (cam.worldX(cam.cx) - wx) * k, wy + (cam.worldY(cam.cy) - wy) * k, 220); return true
        }
    }).apply { setIsLongpressEnabled(false) }
    private var stopped = false                                         // este toque só parou o mapa que estava correndo

    private fun tap(x: Float, y: Float): Boolean {
        val d = marks.minByOrNull { hypot(sx(it.x) - x, sy(it.y) - y) } ?: return false
        val up = if (colors == null && d.dots.size == 1 && (d.dots[0] === line.firstOrNull() || d.dots[0] === line.lastOrNull())) radius() * 1.35f else 0f
        if (minOf(hypot(sx(d.x) - x, sy(d.y) - y), hypot(sx(d.x) - x, sy(d.y) - up - y)) > maxOf(26 * den, radius() + 8 * den)) return false
        performClick(); performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        if (d.dots.size == 1) { onTap?.invoke(d.dots[0].stop); return true }
        val spread = maxOf(d.dots.maxOf { it.x } - d.dots.minOf { it.x }, d.dots.maxOf { it.y } - d.dots.minOf { it.y })
        if (spread * cam.maxScale > 40 * den && cam.scale < cam.maxScale * 0.9f) { val s = minOf(cam.scaleFor(d.dots.minOf { it.x }, d.dots.minOf { it.y }, d.dots.maxOf { it.x }, d.dots.maxOf { it.y }), cam.maxScale); go(maxOf(s, cam.scale * 1.6f).coerceAtMost(cam.maxScale), d.x, d.y) }
        else onCrowd?.invoke(d.dots.map { it.stop })
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                stopped = !scroller.isFinished; many = false; still(); if (progress < 1f) stopReveal()
                if (drawing) lasso = arrayListOf(e.x, e.y)
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                if (!many) { many = true; lasso = null; if (!drawing) { val x = MotionEvent.obtain(e); x.action = MotionEvent.ACTION_CANCEL; taps.onTouchEvent(x); x.recycle() }; invalidate() }
                grip(e, if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) e.actionIndex else -1); return true
            }
        }
        if (many) {
            if (e.actionMasked == MotionEvent.ACTION_MOVE) {            // dois dedos: arrasta e aproxima ao mesmo tempo
                val ox = px; val oy = py; val og = gap; grip(e, -1); cam.pan(px - ox, py - oy)
                if (og > 0 && gap > 0) cam.zoomBy(gap / og, px, py)
                moved()
            }
            return true
        }
        if (!drawing) { taps.onTouchEvent(e); return true }
        val l = lasso ?: return true
        fun add(x: Float, y: Float) { if (hypot(x - l[l.size - 2], y - l[l.size - 1]) >= 4 * den) { l += x; l += y } }
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> { for (h in 0 until e.historySize) add(e.getHistoricalX(h), e.getHistoricalY(h)); add(e.x, e.y); invalidate() }
            MotionEvent.ACTION_CANCEL -> { lasso = null; invalidate() }
            MotionEvent.ACTION_UP -> {
                lasso = null; invalidate()
                var len = 0f; for (i in 2 until l.size step 2) len += hypot(l[i] - l[i - 2], l[i + 1] - l[i - 1])
                if (len < 14 * den) tap(e.x, e.y)
                else if (len > 60 * den) {
                    val xy = FloatArray(l.size) { if (it % 2 == 0) cam.worldX(l[it]) else cam.worldY(l[it]) }
                    onLasso?.invoke(dots.filter { Groups.inside(it.x, it.y, xy) }.map { it.stop })
                }
            }
        }
        return true
    }
    private fun grip(e: MotionEvent, skip: Int) {
        var x = 0f; var y = 0f; var n = 0
        for (i in 0 until e.pointerCount) if (i != skip) { x += e.getX(i); y += e.getY(i); n++ }
        px = x / n; py = y / n; var g = 0f
        for (i in 0 until e.pointerCount) if (i != skip) g += hypot(e.getX(i) - px, e.getY(i) - py)
        gap = if (n > 1) g / n else 0f
    }
}
