package tr.cenk.watchlink

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import java.util.Calendar
import kotlin.math.abs

/**
 * En çok üç ölçümü alt alta, aynı saat ekseninde çizer. Parmakla kaydırılan dikey imleç tüm grafiklerde
 * aynı anı gösterir; seçilen an [onCursor] ile bildirilir.
 */
class CompareView(context: Context) : View(context) {

    sealed class Lane(val metric: Metric, val title: String, val color: Int) {
        /** Sürekli ölçüm; [tol] içinde ölçüm yoksa o an için değer yok sayılır. */
        class Line(m: Metric, title: String, color: Int, val pts: List<Pair<Long, Float>>, val gap: Long, val tol: Long,
                   val fmt: (Float) -> String) : Lane(m, title, color)
        class Bp(val list: List<YcProtocol.Sample>, val tol: Long) : Lane(Metric.BP, "Tansiyon (mmHg)", Ui.ACCENT)
        class Sleep(val segs: List<ChartView.Segment>) : Lane(Metric.SLEEP, "Uyku evresi", 0xFF4338CA.toInt())
        class Steps(val list: List<YcProtocol.Sample>) : Lane(Metric.STEPS, "Adım", Metric.STEPS.color)
    }

    var lanes: List<Lane> = emptyList()
        set(v) { field = v; requestLayout(); invalidate() }
    var from = 0L
    var to = 1L
    var cursor = 0L
        set(v) { field = v; invalidate() }
    var onCursor: (Long) -> Unit = {}

    private val dp = resources.displayMetrics.density
    private val left get() = 44 * dp
    private val right get() = width - 10 * dp
    private val titleH = 20 * dp
    private val laneGap = 8 * dp
    private val axisH = 22 * dp

    private fun plotH(l: Lane) = when (l) { is Lane.Sleep -> 76 * dp; is Lane.Steps -> 60 * dp; else -> 82 * dp }

    override fun onMeasure(w: Int, h: Int) {
        val total = lanes.sumOf { (titleH + plotH(it) + laneGap).toDouble() }.toFloat() + axisH + 4 * dp
        setMeasuredDimension(MeasureSpec.getSize(w), total.toInt())
    }

    fun x(t: Long) = left + (t - from).toFloat() / (to - from).coerceAtLeast(1) * (right - left)
    private fun tAt(px: Float) = from + ((px - left) / (right - left) * (to - from)).toLong()

    // ---- boyalar ----
    private val band = Paint().apply { color = 0xFFF4F5F8.toInt() }
    private val titleP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12.5f * dp; isFakeBoldText = true }
    private val axis = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF6B7280.toInt(); textSize = 10.5f * dp }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f * dp; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dashed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f * dp; pathEffect = DashPathEffect(floatArrayOf(4 * dp, 3 * dp), 0f)
    }
    private val ref = Paint().apply {
        color = 0x55000000; style = Paint.Style.STROKE; strokeWidth = dp; pathEffect = DashPathEffect(floatArrayOf(5 * dp, 4 * dp), 0f)
    }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * dp }
    private val cur = Paint().apply { color = 0xFF111827.toInt(); strokeWidth = 1.5f * dp }
    private val empty = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9CA3AF.toInt(); textSize = 12 * dp; textAlign = Paint.Align.CENTER }

    private val stageNames = listOf("uyanık", "REM", "hafif", "derin")
    private val stageColors = STAGE_COLORS

    companion object {
        val STAGE_COLORS = listOf(0xFFF59E0B.toInt(), 0xFFA78BFA.toInt(), 0xFF60A5FA.toInt(), 0xFF1E3A8A.toInt())
    }

    private fun hourTicks(): List<Long> {
        val step = if (to - from > 13 * 3600_000L) 3 else 2
        val c = Calendar.getInstance().apply {
            timeInMillis = from; set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis < from) add(Calendar.HOUR_OF_DAY, 1)
            while (get(Calendar.HOUR_OF_DAY) % step != 0) add(Calendar.HOUR_OF_DAY, 1)
        }
        val out = mutableListOf<Long>()
        while (c.timeInMillis <= to) { out += c.timeInMillis; c.add(Calendar.HOUR_OF_DAY, step) }
        return out
    }

    override fun onDraw(c: Canvas) {
        val ticks = hourTicks()
        var y0 = 0f
        lanes.forEach { l ->
            titleP.color = l.color
            c.drawText(l.title, 8 * dp, y0 + 14 * dp, titleP)
            val top = y0 + titleH; val h = plotH(l); val bot = top + h
            ticks.zipWithNext().forEachIndexed { i, (a, b) -> if (i % 2 == 0) c.drawRect(x(a), top, x(b), bot, band) }
            when (l) {
                is Lane.Line -> drawLine(c, l, top, bot)
                is Lane.Bp -> drawBp(c, l, top, bot)
                is Lane.Sleep -> drawSleep(c, l, top, bot)
                is Lane.Steps -> drawSteps(c, l, top, bot)
            }
            c.drawLine(x(cursor), top - 2 * dp, x(cursor), bot + 2 * dp, cur)
            y0 = bot + laneGap
        }
        axis.textAlign = Paint.Align.CENTER
        ticks.forEach { t ->
            val label = "%02d:00".format(Calendar.getInstance().apply { timeInMillis = t }.get(Calendar.HOUR_OF_DAY))
            val w = axis.measureText(label)
            val cx = x(t).coerceIn(w / 2 + 2 * dp, width - w / 2 - 2 * dp)
            c.drawText(label, cx, y0 + 14 * dp, axis)
        }
    }

    private fun noData(c: Canvas, top: Float, bot: Float) = c.drawText("bu aralıkta veri yok", (left + right) / 2, (top + bot) / 2 + 4 * dp, empty)

    private fun yLabels(c: Canvas, hi: String, lo: String, top: Float, bot: Float) {
        axis.textAlign = Paint.Align.RIGHT
        c.drawText(hi, left - 5 * dp, top + 10 * dp, axis)
        c.drawText(lo, left - 5 * dp, bot - 2 * dp, axis)
    }

    private fun range(v: List<Float>, minSpan: Float): Pair<Float, Float> {
        var lo = v.min(); var hi = v.max()
        if (hi - lo < minSpan) { val m = (hi + lo) / 2; lo = m - minSpan / 2; hi = m + minSpan / 2 }
        val pad = (hi - lo) * 0.1f
        return (lo - pad) to (hi + pad)
    }

    private fun drawLine(c: Canvas, l: Lane.Line, top: Float, bot: Float) {
        if (l.pts.isEmpty()) return noData(c, top, bot)
        val (lo, hi) = range(l.pts.map { it.second }, if (l.metric == Metric.TEMP) 0.6f else 4f)
        fun y(v: Float) = bot - (v - lo) / (hi - lo) * (bot - top)
        yLabels(c, l.fmt(l.pts.maxOf { it.second }), l.fmt(l.pts.minOf { it.second }), top, bot)
        val stroke = Path(); val area = Path()
        var segStart = -1
        fun closeArea(end: Int) {
            if (segStart < 0) return
            area.lineTo(x(l.pts[end].first), bot); area.lineTo(x(l.pts[segStart].first), bot); area.close()
        }
        l.pts.forEachIndexed { i, (t, v) ->
            val brk = i == 0 || t - l.pts[i - 1].first > l.gap
            if (brk) { if (i > 0) closeArea(i - 1); segStart = i; stroke.moveTo(x(t), y(v)); area.moveTo(x(t), y(v)) }
            else { stroke.lineTo(x(t), y(v)); area.lineTo(x(t), y(v)) }
        }
        closeArea(l.pts.size - 1)
        fill.color = (l.color and 0x00FFFFFF) or 0x24000000
        c.drawPath(area, fill)
        line.color = l.color
        c.drawPath(stroke, line)
        if (l.pts.size <= 40) { fill.color = l.color; l.pts.forEach { (t, v) -> c.drawCircle(x(t), y(v), 2.6f * dp, fill) } }
        nearest(l.pts.map { it.first }, l.tol)?.let { i ->
            ring.color = 0xFF111827.toInt()
            c.drawCircle(x(l.pts[i].first), y(l.pts[i].second), 5 * dp, white)
            c.drawCircle(x(l.pts[i].first), y(l.pts[i].second), 5 * dp, ring)
        }
    }

    private fun drawBp(c: Canvas, l: Lane.Bp, top: Float, bot: Float) {
        if (l.list.isEmpty()) return noData(c, top, bot)
        val (lo, hi) = range(l.list.flatMap { listOf(it.a.toFloat(), it.b.toFloat()) } + listOf(80f, 120f), 20f)
        fun y(v: Float) = bot - (v - lo) / (hi - lo) * (bot - top)
        yLabels(c, "${l.list.maxOf { it.a }}", "${l.list.minOf { it.b }}", top, bot)
        c.drawLine(left, y(120f), right, y(120f), ref); c.drawLine(left, y(80f), right, y(80f), ref)
        if (l.list.size > 1) {
            line.color = 0x669CA3AF
            listOf<(YcProtocol.Sample) -> Int>({ it.a }, { it.b }).forEach { f ->
                val p = Path()
                l.list.forEachIndexed { i, s ->
                    val brk = i == 0 || s.time - l.list[i - 1].time > maxOf(l.tol * 3, 3 * 3600_000L)
                    if (brk) p.moveTo(x(s.time), y(f(s).toFloat())) else p.lineTo(x(s.time), y(f(s).toFloat()))
                }
                c.drawPath(p, line)
            }
        }
        // Sık otomatik ölçümde (ör. 10 dakikada bir) kesikli dikey çizgiler okunmaz; yalnızca noktalar çizilir.
        val dense = l.list.size > 30
        val r = if (dense) 2.2f * dp else 4 * dp
        l.list.forEach { s ->
            val col = BpClass.of(s.a, s.b).color
            dashed.color = col
            if (!dense || s.d == 2) c.drawLine(x(s.time), y(s.a.toFloat()), x(s.time), y(s.b.toFloat()), dashed)
            fill.color = col; c.drawCircle(x(s.time), y(s.a.toFloat()), r, fill)
            ring.color = col; c.drawCircle(x(s.time), y(s.b.toFloat()), r, white); c.drawCircle(x(s.time), y(s.b.toFloat()), r, ring)
            if (s.d == 2) { ring.color = 0xFF111827.toInt(); c.drawCircle(x(s.time), y(s.a.toFloat()), r + 2.5f * dp, ring) }
        }
        nearest(l.list.map { it.time }, l.tol)?.let { i ->
            ring.color = 0xFF111827.toInt()
            c.drawCircle(x(l.list[i].time), y(l.list[i].a.toFloat()), 6 * dp, ring)
        }
    }

    private fun drawSleep(c: Canvas, l: Lane.Sleep, top: Float, bot: Float) {
        val rh = (bot - top) / 4
        axis.textAlign = Paint.Align.RIGHT
        stageNames.forEachIndexed { i, n -> c.drawText(n, left - 5 * dp, top + rh * i + rh / 2 + 4 * dp, axis) }
        if (l.segs.isEmpty()) return noData(c, top, bot)
        l.segs.forEach { s ->
            fill.color = stageColors[s.level]
            c.drawRect(maxOf(left, x(s.start)), top + rh * s.level + 2 * dp, minOf(right, maxOf(x(s.end), x(s.start) + dp)), top + rh * (s.level + 1) - 2 * dp, fill)
        }
    }

    private fun drawSteps(c: Canvas, l: Lane.Steps, top: Float, bot: Float) {
        val vis = l.list.filter { it.a > 0 }
        if (vis.isEmpty()) return noData(c, top, bot)
        val mx = vis.maxOf { it.a }.toFloat()
        yLabels(c, "${mx.toInt()}", "0", top, bot)
        fill.color = l.color
        vis.forEach { s ->
            val x0 = x(s.time); val x1 = maxOf(x(s.time + maxOf(s.d, 300) * 1000L) - dp, x0 + 2 * dp)
            c.drawRect(x0, bot - s.a / mx * (bot - top), x1, bot, fill)
        }
    }

    /** [cursor] anına en yakın ölçüm (tolerans içinde). */
    fun nearest(times: List<Long>, tol: Long): Int? {
        if (times.isEmpty()) return null
        val i = times.indices.minBy { abs(times[it] - cursor) }
        return if (abs(times[i] - cursor) <= tol) i else null
    }

    // ---- dokunma ----
    private var downX = 0f
    private var downY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; move(e.x) }
            MotionEvent.ACTION_MOVE -> {
                if (abs(e.x - downX) > abs(e.y - downY)) parent?.requestDisallowInterceptTouchEvent(true)
                move(e.x)
            }
            MotionEvent.ACTION_UP -> performClick()
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun move(px: Float) {
        cursor = tAt(px.coerceIn(left, right))
        onCursor(cursor)
    }
}
