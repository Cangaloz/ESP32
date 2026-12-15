package tr.cenk.watchlink

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * Kütüphanesiz grafik. Dört biçim: çizgi (zaman ekseni), yığılmış çubuk, günlük aralık (en düşük–en yüksek
 * ve ortalama) ve uyku evreleri. Dokunulan noktanın değeri grafiğin üstünde gösterilir.
 */
class ChartView(context: Context) : View(context) {

    data class Series(val label: String, val color: Int, val points: List<Pair<Long, Float>>)
    data class Bar(val label: String, val values: List<Float>, val info: String)
    data class Range(val label: String, val min: Float, val avg: Float, val max: Float, val info: String)
    data class Segment(val start: Long, val end: Long, val level: Int)

    private enum class Mode { LINE, BARS, RANGE, HYPNO }

    private var mode = Mode.LINE
    private var series: List<Series> = emptyList()
    private var pointInfo: (Int, Int) -> String = { _, _ -> "" }
    private var bars: List<Bar> = emptyList()
    private var colors: List<Int> = emptyList()
    private var ranges: List<Range> = emptyList()
    private var segments: List<Segment> = emptyList()
    private var levelNames: List<String> = emptyList()
    private var segmentInfo: (Segment) -> String = { "" }
    private var refs: List<Float> = emptyList()
    private var xFrom = 0L
    private var xTo = 1L
    private var xTicks: List<Pair<Long, String>> = emptyList()
    private var gapMs = Long.MAX_VALUE
    private var yFmt: (Float) -> String = { fmtNum(it) }
    private var topFmt: ((Float) -> String)? = null
    private var fromZero = false

    /** Seçili öğe: çizgide (seri, nokta), diğerlerinde (indeks, -). */
    private var sel: Pair<Int, Int>? = null
    var emptyText = "Bu aralıkta veri yok"
    /** Kapalıyken dokunma karta geçer (pano ekranında kart tıklanır). */
    var interactive = true

    // ---- veri ----

    fun setLines(
        s: List<Series>, from: Long, to: Long, ticks: List<Pair<Long, String>>,
        refLines: List<Float> = emptyList(), maxGapMs: Long = Long.MAX_VALUE,
        fmt: (Float) -> String = { fmtNum(it) }, info: (Int, Int) -> String,
    ) {
        mode = Mode.LINE; series = s.map { it.copy(points = it.points.sortedBy { p -> p.first }) }
        xFrom = from; xTo = to; xTicks = ticks; refs = refLines; gapMs = maxGapMs; yFmt = fmt; pointInfo = info
        fromZero = false; reset()
    }

    fun setBars(b: List<Bar>, barColors: List<Int>, fmt: (Float) -> String = { fmtNum(it) }, top: ((Float) -> String)? = null) {
        mode = Mode.BARS; bars = b; colors = barColors; yFmt = fmt; topFmt = top; refs = emptyList(); fromZero = true; reset()
    }

    fun setRanges(r: List<Range>, color: Int) {
        mode = Mode.RANGE; ranges = r; colors = listOf(color); refs = emptyList(); yFmt = { fmtNum(it) }; fromZero = false; reset()
    }

    fun setSegments(
        segs: List<Segment>, from: Long, to: Long, ticks: List<Pair<Long, String>>,
        names: List<String>, levelColors: List<Int>, info: (Segment) -> String,
    ) {
        mode = Mode.HYPNO; segments = segs; xFrom = from; xTo = to; xTicks = ticks
        levelNames = names; colors = levelColors; segmentInfo = info; reset()
    }

    private fun reset() { sel = null; requestLayout(); invalidate() }

    // ---- ölçü ve boyalar ----

    private val dp = resources.displayMetrics.density
    private val axis = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF6B7280.toInt(); textSize = 11 * dp }
    private val grid = Paint().apply { color = 0x1F000000; strokeWidth = dp }
    private val refPaint = Paint().apply {
        color = 0x80000000.toInt(); strokeWidth = dp; style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(6 * dp, 4 * dp), 0f)
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 2 * dp; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF374151.toInt(); textSize = 10 * dp }
    private val cursor = Paint().apply { color = 0x99000000.toInt(); strokeWidth = dp }
    private val tipBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF0111827.toInt() }
    private val tipText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 12 * dp }

    private val tipH get() = if (interactive) 22 * dp else 4 * dp
    private val left get() = (if (mode == Mode.HYPNO) 48 else 38) * dp
    private val right get() = width - 10 * dp
    private val top get() = tipH + 8 * dp
    private val bottom get() = height - 22 * dp

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = if (mode == Mode.HYPNO) 170 else 220
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (h * dp).toInt())
    }

    private fun x(t: Long) = left + (t - xFrom).toFloat() / (xTo - xFrom).coerceAtLeast(1) * (right - left)

    private fun hasData() = when (mode) {
        Mode.LINE -> series.any { it.points.isNotEmpty() }
        Mode.BARS -> bars.any { b -> b.values.any { it > 0 } }
        Mode.RANGE -> ranges.any { it.max > 0 }
        Mode.HYPNO -> segments.isNotEmpty()
    }

    /** Yuvarlak (1, 2, 5 × 10ⁿ) adımlı eksen. */
    private fun niceAxis(lo0: Float, hi0: Float): Triple<Float, Float, Float> {
        var lo = lo0; var hi = hi0
        if (hi - lo < 1e-6f) { lo -= 1f; hi += 1f }
        val raw = (hi - lo) / 4
        val mag = 10.0.pow(floor(log10(raw.toDouble()))).toFloat()
        val step = listOf(1f, 2f, 2.5f, 5f, 10f).map { it * mag }.first { it >= raw }
        return Triple(floor(lo / step) * step, ceil(hi / step) * step, step)
    }

    // ---- çizim ----

    override fun onDraw(c: Canvas) {
        if (!hasData()) {
            small.textAlign = Paint.Align.CENTER
            c.drawText(emptyText, width / 2f, height / 2f, small)
            small.textAlign = Paint.Align.LEFT
            return
        }
        when (mode) {
            Mode.HYPNO -> drawHypno(c)
            else -> drawValueChart(c)
        }
        if (interactive) drawTooltip(c)
    }

    private var yLo = 0f
    private var yHi = 1f
    private fun y(v: Float) = bottom - (v - yLo) / (yHi - yLo) * (bottom - top)

    private fun drawValueChart(c: Canvas) {
        val values = when (mode) {
            Mode.LINE -> series.flatMap { s -> s.points.map { it.second } } + refs
            Mode.BARS -> bars.map { it.values.sum() }
            else -> ranges.filter { it.max > 0 }.flatMap { listOf(it.min, it.max) }
        }
        val dataLo = if (fromZero) 0f else values.min()
        val dataHi = values.max().let { if (mode == Mode.BARS) it * 1.12f else it }
        val (lo, hi, step) = niceAxis(dataLo, dataHi)
        yLo = lo; yHi = hi

        axis.textAlign = Paint.Align.RIGHT
        var v = lo
        while (v <= hi + step / 2) {
            c.drawLine(left, y(v), right, y(v), grid)
            c.drawText(yFmt(v), left - 5 * dp, y(v) + 4 * dp, axis)
            v += step
        }
        refs.forEach { r -> c.drawLine(left, y(r), right, y(r), refPaint) }

        when (mode) {
            Mode.LINE -> drawLines(c)
            Mode.BARS -> drawBars(c)
            Mode.RANGE -> drawRanges(c)
            else -> Unit
        }
    }

    private fun drawXTicks(c: Canvas) {
        xTicks.forEach { (t, l) -> drawXLabel(c, x(t), l) }
    }

    /** Etiketi grafik kenarından taşırmadan yazar. */
    private fun drawXLabel(c: Canvas, cx: Float, label: String) {
        axis.textAlign = Paint.Align.LEFT
        val w = axis.measureText(label)
        val x0 = (cx - w / 2).coerceIn(left - 4 * dp, width - w - 2 * dp)
        c.drawText(label, x0, height - 5 * dp, axis)
    }

    private fun drawLines(c: Canvas) {
        drawXTicks(c)
        series.forEachIndexed { si, s ->
            line.color = s.color; dot.color = s.color
            val path = Path()
            var prev: Long? = null
            s.points.forEach { (t, v) ->
                // Uzun boşluklarda çizgiyi kes (ölçüm olmayan günleri birleştirip yanıltmasın).
                if (prev == null || t - prev!! > gapMs) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v))
                prev = t
            }
            c.drawPath(path, line)
            val r = if (s.points.size > 60) 1.6f * dp else 2.6f * dp
            s.points.forEachIndexed { pi, (t, v) ->
                val chosen = sel?.let { it.second == pi && (it.first == si || series.size > 1) } == true
                c.drawCircle(x(t), y(v), if (chosen) 5 * dp else r, dot)
            }
        }
    }

    private fun slot(n: Int) = (right - left) / n.coerceAtLeast(1)

    private fun labelEvery(n: Int, labelW: Float): Int {
        val room = slot(n)
        return if (room <= 0f) 1 else ceil((labelW + 6 * dp) / room).toInt().coerceAtLeast(1)
    }

    private fun drawBars(c: Canvas) {
        val s = slot(bars.size)
        val w = s * 0.72f
        val every = labelEvery(bars.size, axis.measureText("00.00"))
        bars.forEachIndexed { i, b ->
            val x0 = left + i * s + (s - w) / 2
            var acc = 0f
            b.values.forEachIndexed { k, v ->
                if (v <= 0) return@forEachIndexed
                fill.color = colors[k % colors.size]
                if (sel != null && sel!!.first != i) fill.alpha = 110
                c.drawRect(x0, y(acc + v), x0 + w, y(acc), fill)
                acc += v
            }
            if ((bars.size - 1 - i) % every == 0) drawXLabel(c, x0 + w / 2, b.label)
            if (acc > 0 && bars.size <= 14) topFmt?.let { f ->
                small.textAlign = Paint.Align.CENTER
                c.drawText(f(acc), x0 + w / 2, y(acc) - 3 * dp, small)
                small.textAlign = Paint.Align.LEFT
            }
        }
    }

    private fun drawRanges(c: Canvas) {
        val s = slot(ranges.size)
        val w = (s * 0.5f).coerceAtMost(14 * dp)
        val every = labelEvery(ranges.size, axis.measureText("00.00"))
        fill.color = colors[0]; dot.color = 0xFF111827.toInt()
        ranges.forEachIndexed { i, r ->
            val cx = left + i * s + s / 2
            if (r.max > 0) {
                fill.alpha = if (sel == null || sel!!.first == i) 200 else 90
                c.drawRoundRect(RectF(cx - w / 2, y(r.max), cx + w / 2, y(r.min)), w / 2, w / 2, fill)
                c.drawCircle(cx, y(r.avg), 2.5f * dp, dot)
            }
            if ((ranges.size - 1 - i) % every == 0) drawXLabel(c, cx, r.label)
        }
        fill.alpha = 255
    }

    private fun drawHypno(c: Canvas) {
        val n = levelNames.size
        val rowH = (bottom - top) / n
        axis.textAlign = Paint.Align.RIGHT
        levelNames.forEachIndexed { i, name ->
            val yc = top + rowH * i + rowH / 2
            c.drawLine(left, top + rowH * (i + 1), right, top + rowH * (i + 1), grid)
            c.drawText(name, left - 5 * dp, yc + 4 * dp, axis)
        }
        drawXTicks(c)
        segments.forEachIndexed { i, sg ->
            fill.color = colors[sg.level]
            if (sel != null && sel!!.first != i) fill.alpha = 120
            val row = sg.level
            c.drawRect(x(sg.start), top + rowH * row + 2 * dp, maxOf(x(sg.end), x(sg.start) + dp), top + rowH * (row + 1) - 2 * dp, fill)
        }
        fill.alpha = 255
    }

    private fun drawTooltip(c: Canvas) {
        val (text, cx) = selectionText() ?: run {
            small.textAlign = Paint.Align.RIGHT
            c.drawText("değer için dokunun", right, tipH - 6 * dp, small)
            small.textAlign = Paint.Align.LEFT
            return
        }
        c.drawLine(cx, top, cx, bottom, cursor)
        var t = text
        val maxW = width - 8 * dp
        while (tipText.measureText(t) + 16 * dp > maxW && t.length > 4) t = t.dropLast(2) + "…"
        val w = tipText.measureText(t) + 16 * dp
        val x0 = (cx - w / 2).coerceIn(4 * dp, width - w - 4 * dp)
        c.drawRoundRect(RectF(x0, 2 * dp, x0 + w, tipH + 2 * dp), 6 * dp, 6 * dp, tipBg)
        c.drawText(t, x0 + 8 * dp, tipH - 4 * dp, tipText)
    }

    private fun selectionText(): Pair<String, Float>? {
        val (a, b) = sel ?: return null
        return when (mode) {
            Mode.LINE -> series.getOrNull(a)?.points?.getOrNull(b)?.let { pointInfo(a, b) to x(it.first) }
            Mode.BARS -> bars.getOrNull(a)?.let { it.info to (left + a * slot(bars.size) + slot(bars.size) / 2) }
            Mode.RANGE -> ranges.getOrNull(a)?.let { it.info to (left + a * slot(ranges.size) + slot(ranges.size) / 2) }
            Mode.HYPNO -> segments.getOrNull(a)?.let { segmentInfo(it) to (x(it.start) + x(it.end)) / 2 }
        }
    }

    // ---- dokunma ----

    private var downX = 0f
    private var downY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!interactive || !hasData()) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; select(e.x) }
            MotionEvent.ACTION_MOVE -> {
                // Yatay sürüklemede seçimi gezdir; dikey harekette sayfa kaysın.
                if (abs(e.x - downX) > abs(e.y - downY)) parent?.requestDisallowInterceptTouchEvent(true)
                select(e.x)
            }
            MotionEvent.ACTION_UP -> performClick()
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun select(px: Float) {
        sel = when (mode) {
            Mode.LINE -> {
                var best: Pair<Int, Int>? = null
                var bestD = Float.MAX_VALUE
                series.forEachIndexed { si, s ->
                    s.points.forEachIndexed { pi, (t, _) ->
                        val d = abs(x(t) - px)
                        if (d < bestD) { bestD = d; best = si to pi }
                    }
                }
                best
            }
            Mode.BARS -> ((px - left) / slot(bars.size)).toInt().coerceIn(0, bars.size - 1) to 0
            Mode.RANGE -> ((px - left) / slot(ranges.size)).toInt().coerceIn(0, ranges.size - 1) to 0
            Mode.HYPNO -> {
                val t = xFrom + ((px - left) / (right - left) * (xTo - xFrom)).toLong()
                val i = segments.indexOfFirst { t in it.start until it.end }
                (if (i >= 0) i else segments.indices.minByOrNull { abs(segments[it].start - t) } ?: 0) to 0
            }
        }
        invalidate()
    }

    companion object {
        fun fmtNum(v: Float): String =
            if (abs(v - Math.round(v)) < 0.01f) "%d".format(Math.round(v)) else "%.1f".format(v)
    }
}
