package tr.cenk.watchlink

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/** Kütüphanesiz basit grafik: çizgi (zaman ekseni) veya yığılmış çubuk. */
class ChartView(context: Context) : View(context) {

    data class Series(val label: String, val color: Int, val points: List<Pair<Long, Float>>)
    data class Bar(val label: String, val values: List<Float>)

    private var series: List<Series> = emptyList()
    private var bars: List<Bar> = emptyList()
    private var barColors: List<Int> = emptyList()
    private var refs: List<Float> = emptyList()
    private var xFrom = 0L
    private var xTo = 1L
    private var xLabels: List<Pair<Long, String>> = emptyList()
    private var yFmt: (Float) -> String = { "%.0f".format(it) }
    private var barTopFmt: ((Float) -> String)? = null
    var emptyText = "Veri yok"

    private val dp = resources.displayMetrics.density
    private val axis = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9CA3AF.toInt(); strokeWidth = dp; textSize = 11 * dp }
    private val grid = Paint().apply { color = 0x22000000; strokeWidth = dp }
    private val refPaint = Paint().apply {
        color = 0x66000000; strokeWidth = dp; style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(6 * dp, 4 * dp), 0f)
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2 * dp; style = Paint.Style.STROKE }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF374151.toInt(); textSize = 10 * dp; textAlign = Paint.Align.CENTER }

    fun setLines(s: List<Series>, from: Long, to: Long, labels: List<Pair<Long, String>>, refLines: List<Float> = emptyList(),
                 fmt: (Float) -> String = { "%.0f".format(it) }) {
        series = s; bars = emptyList(); xFrom = from; xTo = to; xLabels = labels; refs = refLines; yFmt = fmt
        invalidate()
    }

    fun setBars(b: List<Bar>, colors: List<Int>, fmt: (Float) -> String = { "%.0f".format(it) }, topFmt: ((Float) -> String)? = null) {
        bars = b; barColors = colors; series = emptyList(); refs = emptyList(); yFmt = fmt; barTopFmt = topFmt
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (200 * dp).toInt())
    }

    /** 0'dan başlayan veya veriye göre "güzel" bir eksen aralığı. */
    private fun range(values: List<Float>, fromZero: Boolean): Pair<Float, Float> {
        val all = values + refs
        var lo = if (fromZero) 0f else (all.minOrNull() ?: 0f)
        var hi = all.maxOrNull() ?: 1f
        if (hi <= lo) hi = lo + 1f
        val pad = (hi - lo) * 0.1f
        if (!fromZero) lo -= pad
        hi += pad
        return lo to hi
    }

    override fun onDraw(c: Canvas) {
        val left = 36 * dp; val right = width - 8 * dp; val top = 14 * dp; val bottom = height - 20 * dp
        val hasLines = series.any { it.points.isNotEmpty() }
        val hasBars = bars.any { b -> b.values.any { it > 0 } }
        if (!hasLines && !hasBars) {
            c.drawText(emptyText, width / 2f, height / 2f, text)
            return
        }
        val values = if (hasLines) series.flatMap { s -> s.points.map { it.second } } else bars.map { it.values.sum() }
        val (lo, hi) = range(values, fromZero = !hasLines)
        fun y(v: Float) = bottom - (v - lo) / (hi - lo) * (bottom - top)

        // yatay ızgara ve y etiketleri
        axis.textAlign = Paint.Align.RIGHT
        for (k in 0..4) {
            val v = lo + (hi - lo) * k / 4
            c.drawLine(left, y(v), right, y(v), grid)
            c.drawText(yFmt(v), left - 4 * dp, y(v) + 4 * dp, axis)
        }
        refs.forEach { r -> c.drawLine(left, y(r), right, y(r), refPaint) }
        axis.textAlign = Paint.Align.CENTER

        if (hasLines) {
            fun x(t: Long) = left + (t - xFrom).toFloat() / (xTo - xFrom).coerceAtLeast(1) * (right - left)
            xLabels.forEach { (t, l) -> c.drawText(l, x(t), height - 4 * dp, axis) }
            series.forEach { s ->
                line.color = s.color; dot.color = s.color
                val path = Path()
                s.points.sortedBy { it.first }.forEachIndexed { i, (t, v) ->
                    if (i == 0) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v))
                    c.drawCircle(x(t), y(v), 2.5f * dp, dot)
                }
                if (s.points.size > 1) c.drawPath(path, line)
            }
        } else {
            val slot = (right - left) / bars.size
            val w = slot * 0.7f
            val labelEvery = if (bars.size > 10) (bars.size + 6) / 7 else 1
            bars.forEachIndexed { i, b ->
                val x0 = left + i * slot + (slot - w) / 2
                var acc = 0f
                b.values.forEachIndexed { k, v ->
                    if (v <= 0) return@forEachIndexed
                    fill.color = barColors[k % barColors.size]
                    c.drawRect(x0, y(acc + v), x0 + w, y(acc), fill)
                    acc += v
                }
                if (i % labelEvery == 0 || i == bars.size - 1) c.drawText(b.label, x0 + w / 2, height - 4 * dp, axis)
                barTopFmt?.takeIf { acc > 0 && bars.size <= 10 }?.let { f -> c.drawText(f(acc), x0 + w / 2, y(acc) - 3 * dp, text) }
            }
        }
    }
}
