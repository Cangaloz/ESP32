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
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Ölçüm noktaları grafiği: günlere göre açık/koyu şeritler, her ölçüm bir nokta, tansiyonda sistolik ile
 * diyastolik arasında ölçümün sınıf rengiyle kesikli çizgi, eksende yalnızca en düşük/en yüksek değer,
 * altta saat ve tarih. [evenly] ise ölçümler eşit aralıklı dizilir (son ölçümler), değilse zamana göre.
 */
class TrendView(context: Context) : View(context) {

    /** v[0] dolu nokta, v[1] (varsa) içi boş nokta; [color] noktanın ve kesikli çizginin rengi. */
    data class Pt(val time: Long, val v: List<Float>, val color: Int, val info: String)

    private var pts: List<Pt> = emptyList()
    private var lineColors: List<Int> = emptyList()
    private var evenly = true
    private var from = 0L
    private var to = 1L
    private var pair = false
    private var area = false
    private var refs: List<Float> = emptyList()
    private var gapMs = Long.MAX_VALUE
    private var fmt: (Float) -> String = { ChartView.fmtNum(it) }
    private var sel = -1

    var interactive = true
    var heightDp = 200
    var emptyText = "Bu aralıkta ölçüm yok"

    fun set(
        points: List<Pt>, seriesColors: List<Int>, evenly: Boolean, from: Long = 0, to: Long = 1,
        pair: Boolean = false, area: Boolean = false, refs: List<Float> = emptyList(),
        maxGapMs: Long = Long.MAX_VALUE, fmt: (Float) -> String = { ChartView.fmtNum(it) },
    ) {
        pts = points.sortedBy { it.time }; lineColors = seriesColors; this.evenly = evenly
        this.from = from; this.to = to; this.pair = pair; this.area = area; this.refs = refs
        gapMs = maxGapMs; this.fmt = fmt; sel = -1
        requestLayout(); invalidate()
    }

    private val dp = resources.displayMetrics.density
    private val tr = Locale.forLanguageTag("tr")
    private val hourF = SimpleDateFormat("HH:mm", tr)
    private val dayF = SimpleDateFormat("dd.MM", tr)
    private val wdF = SimpleDateFormat("EEE", tr)
    private val monF = SimpleDateFormat("MMM", tr)
    private val yearF = SimpleDateFormat("yyyy", tr)

    private val band = Paint().apply { color = 0xFFF1F3F6.toInt() }
    private val axis = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4B5563.toInt(); textSize = 12 * dp }
    private val xText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4B5563.toInt(); textSize = 10.5f * dp }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9CA3AF.toInt(); textSize = 10 * dp }
    private val refPaint = Paint().apply {
        color = 0x66000000; strokeWidth = dp; style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(5 * dp, 4 * dp), 0f)
    }
    private val dashed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.5f * dp; style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(4 * dp, 3 * dp), 0f)
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.6f * dp; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND
    }
    private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f * dp }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val cursor = Paint().apply { color = 0x66000000; strokeWidth = dp }
    private val tipBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF0111827.toInt() }
    private val tipText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 12 * dp }

    private val tipH get() = if (interactive) 24 * dp else 4 * dp
    private val left get() = 40 * dp
    private val right get() = width - 8 * dp
    private val top get() = tipH + 10 * dp
    private val bottom get() = height - 32 * dp

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (heightDp * dp).toInt())
    }

    private fun slot() = (right - left) / pts.size.coerceAtLeast(1)
    private fun xAt(i: Int): Float =
        if (evenly) left + (i + 0.5f) * slot()
        else left + (pts[i].time - from).toFloat() / (to - from).coerceAtLeast(1) * (right - left)
    private fun xT(t: Long) = left + (t - from).toFloat() / (to - from).coerceAtLeast(1) * (right - left)

    private var lo = 0f
    private var hi = 1f
    private fun y(v: Float) = bottom - (v - lo) / (hi - lo) * (bottom - top)

    override fun onDraw(c: Canvas) {
        if (pts.isEmpty()) {
            hint.textAlign = Paint.Align.CENTER; hint.textSize = 13 * dp
            c.drawText(emptyText, width / 2f, height / 2f, hint)
            hint.textAlign = Paint.Align.LEFT; hint.textSize = 10 * dp
            return
        }
        val all = pts.flatMap { it.v }
        val dMin = all.min(); val dMax = all.max()
        val span = (dMax - dMin).coerceAtLeast(maxOf(2f, dMax * 0.05f))
        lo = dMin - span * 0.12f; hi = dMax + span * 0.12f

        drawBands(c)
        refs.filter { it in lo..hi }.forEach { r ->
            c.drawLine(left, y(r), right, y(r), refPaint)
            hint.textAlign = Paint.Align.RIGHT
            c.drawText(fmt(r), right - 2 * dp, y(r) - 3 * dp, hint)
            hint.textAlign = Paint.Align.LEFT
        }
        // Eksende yalnızca en yüksek ve en düşük değer (iHealth gibi).
        axis.textAlign = Paint.Align.RIGHT
        c.drawText(fmt(dMax), left - 6 * dp, y(dMax) + 4 * dp, axis)
        if (abs(y(dMin) - y(dMax)) > 14 * dp) c.drawText(fmt(dMin), left - 6 * dp, y(dMin) + 4 * dp, axis)

        val nSeries = pts.maxOf { it.v.size }
        val r = when { pts.size > 120 -> 1.6f * dp; pts.size > 40 -> 2.4f * dp; else -> 4f * dp }

        if (area) {
            areaPaint.color = (lineColors[0] and 0x00FFFFFF) or 0x22000000
            val p = Path()
            var start = -1
            fun close(end: Int) {
                if (start < 0) return
                p.lineTo(xAt(end), bottom); p.lineTo(xAt(start), bottom); p.close(); start = -1
            }
            pts.forEachIndexed { i, pt ->
                val brk = start >= 0 && !evenly && pt.time - pts[i - 1].time > gapMs
                if (brk) close(i - 1)
                if (start < 0) { start = i; p.moveTo(xAt(i), y(pt.v[0])) } else p.lineTo(xAt(i), y(pt.v[0]))
            }
            close(pts.size - 1)
            c.drawPath(p, areaPaint)
        }
        for (s in 0 until nSeries) {
            line.color = (lineColors.getOrElse(s) { lineColors[0] } and 0x00FFFFFF) or 0xA0000000.toInt()
            val p = Path()
            var prev: Pt? = null
            pts.forEachIndexed { i, pt ->
                val v = pt.v.getOrNull(s) ?: return@forEachIndexed
                val brk = prev == null || (!evenly && pt.time - prev!!.time > gapMs)
                if (brk) p.moveTo(xAt(i), y(v)) else p.lineTo(xAt(i), y(v))
                prev = pt
            }
            c.drawPath(p, line)
        }
        if (pair) pts.forEachIndexed { i, pt ->
            if (pt.v.size < 2) return@forEachIndexed
            dashed.color = pt.color
            c.drawLine(xAt(i), y(pt.v[0]), xAt(i), y(pt.v[1]), dashed)
        }
        if (sel >= 0) c.drawLine(xAt(sel), top - 4 * dp, xAt(sel), bottom, cursor)
        pts.forEachIndexed { i, pt ->
            val rr = if (i == sel) maxOf(r, 4f * dp) * 1.5f else r
            pt.v.forEachIndexed { s, v ->
                val cx = xAt(i); val cy = y(v)
                if (s == 0) { dot.color = pt.color; c.drawCircle(cx, cy, rr, dot) }
                else { ring.color = pt.color; c.drawCircle(cx, cy, rr, white); c.drawCircle(cx, cy, rr, ring) }
            }
        }
        drawXLabels(c)
        if (interactive) drawTooltip(c)
    }

    /** Günleri (uzun aralıkta ayları) sırayla açık/koyu şeritle ayırır. */
    private fun drawBands(c: Canvas) {
        if (evenly) {
            var k = 0; var i = 0
            while (i < pts.size) {
                val d = Stats.dayStart(pts[i].time)
                var j = i
                while (j + 1 < pts.size && Stats.dayStart(pts[j + 1].time) == d) j++
                if (k % 2 == 0) c.drawRect(left + i * slot(), top - 6 * dp, left + (j + 1) * slot(), bottom, band)
                k++; i = j + 1
            }
        } else {
            boundaries().zipWithNext().forEachIndexed { k, (a, b) ->
                if (k % 2 == 0) c.drawRect(maxOf(left, xT(a)), top - 6 * dp, minOf(right, xT(b)), bottom, band)
            }
        }
    }

    private fun longSpan() = to - from > 62 * DAY

    private fun boundaries(): List<Long> {
        val cal = Calendar.getInstance().apply {
            timeInMillis = Stats.dayStart(from)
            if (longSpan()) set(Calendar.DAY_OF_MONTH, 1)
        }
        val out = mutableListOf<Long>()
        while (cal.timeInMillis < to) {
            out += cal.timeInMillis
            if (longSpan()) cal.add(Calendar.MONTH, 1) else cal.add(Calendar.DAY_OF_MONTH, 1)
        }
        out += cal.timeInMillis
        return out
    }

    private fun label(c: Canvas, cx: Float, l1: String, l2: String?) {
        xText.textAlign = Paint.Align.LEFT
        val w = maxOf(xText.measureText(l1), l2?.let { xText.measureText(it) } ?: 0f)
        val x0 = (cx - w / 2).coerceIn(2 * dp, width - w - 2 * dp)
        c.drawText(l1, x0 + (w - xText.measureText(l1)) / 2, bottom + 14 * dp, xText)
        l2?.let { c.drawText(it, x0 + (w - xText.measureText(it)) / 2, bottom + 27 * dp, xText) }
    }

    private fun drawXLabels(c: Canvas) {
        val labelW = xText.measureText("00:00") + 8 * dp
        if (evenly) {
            val every = ceil(labelW / slot()).toInt().coerceAtLeast(1)
            var lastDay = -1L
            for (i in pts.indices.reversed()) {
                if ((pts.size - 1 - i) % every != 0) continue
                label(c, xAt(i), hourF.format(Date(pts[i].time)), null)
            }
            // Tarih, günün ilk etiketli ölçümünün altına.
            for (i in pts.indices) {
                if ((pts.size - 1 - i) % every != 0) continue
                val d = Stats.dayStart(pts[i].time)
                if (d != lastDay) {
                    val l = dayF.format(Date(pts[i].time))
                    xText.textAlign = Paint.Align.LEFT
                    val w = xText.measureText(l)
                    c.drawText(l, (xAt(i) - w / 2).coerceIn(2 * dp, width - w - 2 * dp), bottom + 27 * dp, xText)
                    lastDay = d
                }
            }
            return
        }
        if (to - from <= 2 * DAY) {
            val cal = Calendar.getInstance().apply {
                timeInMillis = from; set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                add(Calendar.HOUR_OF_DAY, 1)
                while (get(Calendar.HOUR_OF_DAY) % 6 != 0) add(Calendar.HOUR_OF_DAY, 1)
            }
            while (cal.timeInMillis <= to) {
                val t = cal.timeInMillis
                label(c, xT(t), hourF.format(Date(t)), if (cal.get(Calendar.HOUR_OF_DAY) == 0) dayF.format(Date(t)) else null)
                cal.add(Calendar.HOUR_OF_DAY, 6)
            }
            return
        }
        val b = boundaries().zipWithNext()
        val every = ceil(labelW / ((right - left) / b.size.coerceAtLeast(1))).toInt().coerceAtLeast(1)
        b.forEachIndexed { k, (a, e) ->
            if ((b.size - 1 - k) % every != 0) return@forEachIndexed
            val cx = (maxOf(xT(a), left) + minOf(xT(e), right)) / 2
            if (longSpan()) {
                val cal = Calendar.getInstance().apply { timeInMillis = a }
                label(c, cx, monF.format(Date(a)), if (k == 0 || cal.get(Calendar.MONTH) == 0) yearF.format(Date(a)) else null)
            } else label(c, cx, if (b.size <= 10) wdF.format(Date(a)) else dayF.format(Date(a)), if (b.size <= 10) dayF.format(Date(a)) else null)
        }
    }

    private fun drawTooltip(c: Canvas) {
        if (sel !in pts.indices) {
            hint.textAlign = Paint.Align.RIGHT
            c.drawText("değer için dokunun", right, tipH - 6 * dp, hint)
            hint.textAlign = Paint.Align.LEFT
            return
        }
        var t = pts[sel].info
        val maxW = width - 8 * dp
        while (tipText.measureText(t) + 16 * dp > maxW && t.length > 4) t = t.dropLast(2) + "…"
        val w = tipText.measureText(t) + 16 * dp
        val x0 = (xAt(sel) - w / 2).coerceIn(4 * dp, width - w - 4 * dp)
        c.drawRoundRect(RectF(x0, 2 * dp, x0 + w, tipH), 6 * dp, 6 * dp, tipBg)
        c.drawText(t, x0 + 8 * dp, tipH - 7 * dp, tipText)
    }

    private var downX = 0f
    private var downY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!interactive || pts.isEmpty()) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; select(e.x) }
            MotionEvent.ACTION_MOVE -> {
                if (abs(e.x - downX) > abs(e.y - downY)) parent?.requestDisallowInterceptTouchEvent(true)
                select(e.x)
            }
            MotionEvent.ACTION_UP -> performClick()
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun select(px: Float) {
        sel = pts.indices.minByOrNull { abs(xAt(it) - px) } ?: -1
        invalidate()
    }

    companion object { const val DAY = 24 * 3600_000L }
}
