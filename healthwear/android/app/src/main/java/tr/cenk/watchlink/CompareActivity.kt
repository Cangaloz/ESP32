package tr.cenk.watchlink

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import tr.cenk.watchlink.YcProtocol.History as H

/**
 * Karşılaştır: en çok üç ölçümü aynı saat ekseninde gösterir (ör. uyku evresi, nabız, oksijen).
 * İmleç kaydırıldıkça o andaki değerler üstte yazar; altta ölçülmüş verilerden hesaplanan özet.
 */
@SuppressLint("SetTextI18n")
class CompareActivity : Activity() {

    enum class Win(val label: String) { GECE("Gece"), GUNDUZ("Gündüz"), GUN("24 sa") }

    private val store by lazy { SampleStore(applicationContext) }
    private val prefs by lazy { getSharedPreferences("watch", MODE_PRIVATE) }
    private val tr = Locale.forLanguageTag("tr")
    private val hourF = SimpleDateFormat("HH:mm", tr)
    private val hour = 3600_000L
    private lateinit var root: LinearLayout
    private val gap by lazy { Ui.dp(this, 8) }

    private val choices = listOf(
        Metric.BP to "Tansiyon", Metric.HEART to "Nabız", Metric.SPO2 to "Oksijen", Metric.SLEEP to "Uyku evresi",
        Metric.TEMP to "Isı", Metric.HRV to "HRV", Metric.RESP to "Solunum", Metric.STEPS to "Adım", Metric.SUGAR to "Şeker (ham)",
    )
    private var selected = mutableListOf<Metric>()
    private var day = Stats.dayStart(System.currentTimeMillis())
    private var win = if (Date().hours < 14) Win.GECE else Win.GUNDUZ
    private var cursor = 0L

    private lateinit var chart: CompareView
    private lateinit var readout: TextView

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sc = Shell.screen(this, "Karşılaştır", Shell.Tab.COMPARE)
        sc.right.text = "en fazla 3 seçim"
        root = sc.content
        selected = (prefs.getString("compare_sel", "SLEEP,HEART,SPO2") ?: "")
            .split(",").mapNotNull { n -> Metric.entries.firstOrNull { it.name == n } }.toMutableList()
    }

    override fun onStart() { super.onStart(); WatchBus.screenStarted(); render() }
    override fun onStop() { WatchBus.screenStopped(this); super.onStop() }

    private fun range(): Pair<Long, Long> = when (win) {
        Win.GECE -> (day - 4 * hour) to (day + 8 * hour)
        Win.GUNDUZ -> (day + 8 * hour) to (day + 20 * hour)
        Win.GUN -> day to (day + 24 * hour)
    }

    private fun lp(top: Int = gap) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = top }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this@CompareActivity, 12)
        setPadding(p, p, p, p)
        background = GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = Ui.dp(this@CompareActivity, 12).toFloat() }
    }

    // ---- ekran ----

    private fun render() {
        root.removeAllViews()
        root.addView(chips())
        root.addView(dayBar(), lp())
        val (from, to) = range()
        val lanes = selected.map { lane(it, from, to) }
        if (cursor !in from..to) cursor = lastDataTime(lanes) ?: ((from + to) / 2)

        readout = TextView(this).apply {
            textSize = 14.5f; setTextColor(0xFFFFFFFF.toInt())
            val p = Ui.dp(this@CompareActivity, 10); setPadding(p, Ui.dp(this@CompareActivity, 8), p, Ui.dp(this@CompareActivity, 8))
            background = GradientDrawable().apply { setColor(0xFF111827.toInt()); cornerRadius = Ui.dp(this@CompareActivity, 10).toFloat() }
        }
        root.addView(readout, lp())

        if (lanes.isEmpty()) {
            readout.text = "Karşılaştırmak için yukarıdan en çok 3 ölçüm seçin."
            return
        }
        chart = CompareView(this).apply {
            this.from = from; this.to = to; this.lanes = lanes; this.cursor = this@CompareActivity.cursor
            onCursor = { t -> this@CompareActivity.cursor = t; updateReadout(lanes) }
        }
        root.addView(card().apply {
            setPadding(0, Ui.dp(this@CompareActivity, 8), 0, Ui.dp(this@CompareActivity, 4))
            addView(chart, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(TextView(this@CompareActivity).apply {
                text = "Grafiğe dokunup parmağınızı yatay kaydırın; üstte o andaki değerler yazar."
                textSize = 11.5f; setTextColor(Ui.MUTED); setPadding(Ui.dp(this@CompareActivity, 12), Ui.dp(this@CompareActivity, 4), Ui.dp(this@CompareActivity, 12), Ui.dp(this@CompareActivity, 4))
            })
        }, lp())
        updateReadout(lanes)
        summary(lanes, from, to)?.let { root.addView(it, lp()) }
    }

    private fun chips(): View = Shell.Flow(this, Ui.dp(this, 6)).apply {
        choices.forEach { (m, label) ->
            val idx = selected.indexOf(m)
            val on = idx >= 0
            val col = if (m == Metric.BP) Ui.ACCENT else if (m == Metric.SLEEP) 0xFF4338CA.toInt() else m.color
            addView(Shell.pill(this@CompareActivity, if (on) "${idx + 1}  $label" else label,
                if (on) col else 0xFFFFFFFF.toInt(), if (on) col else 0xFFCBD5E1.toInt(),
                if (on) 0xFFFFFFFF.toInt() else Ui.TEXT, 12.5f).apply {
                setPadding(Ui.dp(this@CompareActivity, 10), Ui.dp(this@CompareActivity, 4), Ui.dp(this@CompareActivity, 10), Ui.dp(this@CompareActivity, 4))
                if (on) setTypeface(typeface, Typeface.BOLD)
                setOnClickListener {
                    when {
                        on -> selected.remove(m)
                        selected.size >= 3 -> { WatchActions.toast(this@CompareActivity, "En fazla 3 ölçüm; önce birini kaldırın"); return@setOnClickListener }
                        else -> selected.add(m)
                    }
                    prefs.edit().putString("compare_sel", selected.joinToString(",") { it.name }).apply()
                    render()
                }
            })
        }
    }

    /** Üst satırda gün (ok tuşlarıyla), alt satırda Gece / Gündüz / 24 sa. */
    private fun dayBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this@CompareActivity, 6); setPadding(p, p, p, p)
        background = GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = Ui.dp(this@CompareActivity, 10).toFloat() }
        val today = Stats.dayStart(System.currentTimeMillis())
        fun arrow(t: String, enabled: Boolean, d: Int) = TextView(this@CompareActivity).apply {
            text = t; textSize = 26f; setTextColor(if (enabled) Ui.ACCENT else 0xFFD1D5DB.toInt())
            setPadding(Ui.dp(this@CompareActivity, 12), 0, Ui.dp(this@CompareActivity, 12), Ui.dp(this@CompareActivity, 3))
            if (enabled) setOnClickListener { day = Stats.dayStart(day + d * 24 * hour + 2 * hour); cursor = 0; render() }
        }
        val dayText = if (win == Win.GECE)
            SimpleDateFormat("EEE d", tr).format(Date(day - 4 * hour)) + " → " + SimpleDateFormat("EEE d MMMM", tr).format(Date(day))
        else SimpleDateFormat("EEEE, d MMMM", tr).format(Date(day))
        addView(LinearLayout(this@CompareActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(arrow("‹", true, -1))
            addView(TextView(this@CompareActivity).apply { text = dayText; textSize = 15f; setTextColor(Ui.TEXT); gravity = Gravity.CENTER; maxLines = 1 },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(arrow("›", day < today, 1))
        })
        addView(LinearLayout(this@CompareActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            Win.entries.forEachIndexed { i, w ->
                val on = w == win
                addView(Shell.pill(this@CompareActivity, w.label, if (on) Ui.ACCENT else 0xFFFFFFFF.toInt(),
                    if (on) Ui.ACCENT else 0xFFCBD5E1.toInt(), if (on) 0xFFFFFFFF.toInt() else Ui.TEXT, 13f).apply {
                    setPadding(0, Ui.dp(this@CompareActivity, 5), 0, Ui.dp(this@CompareActivity, 5))
                    setOnClickListener { win = w; cursor = 0; render() }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = Ui.dp(this@CompareActivity, 6) })
            }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = Ui.dp(this@CompareActivity, 4) })
    }

    // ---- veri ----

    private fun median(times: List<Long>): Long? {
        val d = times.sorted().zipWithNext { a, b -> b - a }.filter { it > 0 }.sorted()
        return if (d.isEmpty()) null else d[d.size / 2]
    }

    /** Saatin bu ölçümü kaydetme aralığı (son 3 günün verisinden). */
    private fun interval(m: Metric): Long? {
        val since = System.currentTimeMillis() - 72 * hour
        val t = if (m == Metric.BP) store.since(H.BLOOD, since).map { it.time } else Vitals(this, store).values(m, since).map { it.first }
        return median(t)
    }

    private fun lane(m: Metric, from: Long, to: Long): CompareView.Lane {
        val iv = interval(m) ?: (10 * 60_000L)
        val tol = maxOf(iv * 3 / 4, 10 * 60_000L)
        val gapMs = maxOf(iv * 5 / 2, 30 * 60_000L)
        return when (m) {
            Metric.SLEEP -> {
                val level = mapOf(4 to 0, 3 to 1, 2 to 2, 1 to 3, 5 to 2)
                CompareView.Lane.Sleep(store.between(H.SLEEP_STAGE, from - 6 * hour, to)
                    .filter { it.b > 0 && it.a in level }
                    .map { ChartView.Segment(it.time, it.time + it.b * 1000L, level.getValue(it.a)) }
                    .filter { it.end > from && it.start < to })
            }
            Metric.BP -> CompareView.Lane.Bp(store.between(H.BLOOD, from, to).filter { it.a > 0 && it.b > 0 }, tol)
            Metric.STEPS -> CompareView.Lane.Steps(store.between(H.SPORT, from - hour, to))
            else -> {
                val v = Vitals(this, store)
                val title = when (m) {
                    Metric.HEART -> "Nabız (atım/dk)"; Metric.SPO2 -> "Oksijen (% SpO2)"; Metric.TEMP -> "Vücut ısısı (°C, bilek)"
                    Metric.HRV -> "HRV"; Metric.RESP -> "Solunum (nefes/dk)"; Metric.SUGAR -> "Kan şekeri (ham, birim bilinmiyor)"; else -> m.title
                }
                CompareView.Lane.Line(m, title, m.color, v.values(m, from).filter { it.first <= to }, gapMs, tol) { x -> v.fmt(m, x) }
            }
        }
    }

    private fun lastDataTime(lanes: List<CompareView.Lane>): Long? = lanes.mapNotNull { l ->
        when (l) {
            is CompareView.Lane.Line -> l.pts.lastOrNull()?.first
            is CompareView.Lane.Bp -> l.list.lastOrNull()?.time
            is CompareView.Lane.Sleep -> l.segs.lastOrNull()?.let { (it.start + it.end) / 2 }
            is CompareView.Lane.Steps -> l.list.lastOrNull { it.a > 0 }?.time
        }
    }.maxOrNull()

    private val stageNames = listOf("uyanık", "REM", "hafif", "derin")

    private fun nearestIdx(times: List<Long>, t: Long, tol: Long): Int? {
        if (times.isEmpty()) return null
        val i = times.indices.minBy { abs(times[it] - t) }
        return if (abs(times[i] - t) <= tol) i else null
    }

    /** [t] anında ölçümün değeri (yazı olarak); o anda ölçüm yoksa null. */
    private fun valueAt(l: CompareView.Lane, t: Long): String? = when (l) {
        is CompareView.Lane.Line -> nearestIdx(l.pts.map { it.first }, t, l.tol)?.let { i ->
            val v = l.fmt(l.pts[i].second)
            when (l.metric) { Metric.SPO2 -> "%$v"; Metric.TEMP -> "$v °C"; Metric.HEART -> "$v atım/dk"; Metric.RESP -> "$v/dk"; else -> v }
        }
        is CompareView.Lane.Bp -> nearestIdx(l.list.map { it.time }, t, l.tol)?.let { i ->
            val s = l.list[i]; "${s.a}/${s.b}" + if (s.d == 2) " (manşon)" else ""
        }
        is CompareView.Lane.Sleep -> l.segs.firstOrNull { t >= it.start && t < it.end }?.let { stageNames[it.level] }
        is CompareView.Lane.Steps -> l.list.firstOrNull { t >= it.time && t < it.time + maxOf(it.d, 60) * 1000L }?.let { "${it.a} adım" }
    }

    private fun shortName(m: Metric) = when (m) {
        Metric.BP -> "Tansiyon"; Metric.HEART -> "Nabız"; Metric.SPO2 -> "Oksijen"; Metric.SLEEP -> "Uyku"; Metric.TEMP -> "Isı"
        Metric.HRV -> "HRV"; Metric.RESP -> "Solunum"; Metric.STEPS -> "Adım"; Metric.SUGAR -> "Şeker (ham)"
    }

    private fun laneColor(l: CompareView.Lane) = if (l is CompareView.Lane.Bp) 0xFF93C5FD.toInt() else when (l.metric) {
        Metric.HEART -> 0xFFFDA4AF.toInt(); Metric.SPO2 -> 0xFF5EEAD4.toInt(); Metric.SLEEP -> 0xFFC4B5FD.toInt()
        Metric.TEMP -> 0xFFFDBA74.toInt(); Metric.HRV -> 0xFFC4B5FD.toInt(); Metric.STEPS -> 0xFF86EFAC.toInt()
        Metric.SUGAR -> 0xFFFCD34D.toInt(); else -> 0xFFE5E7EB.toInt()
    }

    private fun updateReadout(lanes: List<CompareView.Lane>) {
        val sb = SpannableStringBuilder(hourF.format(Date(cursor)))
        sb.setSpan(StyleSpan(Typeface.BOLD), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        lanes.forEach { l ->
            sb.append("   ")
            val s = sb.length
            sb.append(shortName(l.metric)).append(" ")
            val v = valueAt(l, cursor) ?: if (l is CompareView.Lane.Sleep) "kayıt yok" else "—"
            val vs = sb.length
            sb.append(v)
            sb.setSpan(ForegroundColorSpan(laneColor(l)), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.BOLD), vs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        readout.text = sb
    }

    // ---- özet ----

    private fun summary(lanes: List<CompareView.Lane>, from: Long, to: Long): View? {
        val c = card()
        val sleep = lanes.filterIsInstance<CompareView.Lane.Sleep>().firstOrNull()
        val others = lanes.filter { it !is CompareView.Lane.Sleep && it !is CompareView.Lane.Steps }
        var any = false
        if (sleep != null && sleep.segs.isNotEmpty()) {
            any = true
            c.addView(TextView(this).apply { text = "Evrelere göre"; textSize = 15f; setTextColor(Ui.TEXT); setTypeface(typeface, Typeface.BOLD) })
            val cols = listOf("evre", "süre") + others.map { "ort. " + shortName(it.metric).lowercase(tr) }
            c.addView(tableRow(cols, header = true))
            listOf(3, 2, 1, 0).forEach { lvl ->
                val segs = sleep.segs.filter { it.level == lvl }
                if (segs.isEmpty()) return@forEach
                val dur = segs.sumOf { minOf(it.end, to) - maxOf(it.start, from) }.coerceAtLeast(0)
                fun inStage(t: Long) = segs.any { t >= it.start && t < it.end }
                val cells = mutableListOf(stageNames[lvl], "%d:%02d".format(dur / hour, dur / 60_000 % 60))
                others.forEach { l ->
                    cells += when (l) {
                        is CompareView.Lane.Line -> l.pts.filter { inStage(it.first) }.map { it.second }
                            .takeIf { it.isNotEmpty() }?.let { l.fmt(it.average().toFloat()) } ?: "—"
                        is CompareView.Lane.Bp -> l.list.filter { inStage(it.time) }.takeIf { it.isNotEmpty() }
                            ?.let { "${it.map { s -> s.a }.average().toInt()}/${it.map { s -> s.b }.average().toInt()}" } ?: "—"
                        else -> "—"
                    }
                }
                c.addView(tableRow(cells, color = CompareView.STAGE_COLORS[lvl]))
            }
            c.addView(note("Ortalamalar, o evre sürerken kaydedilmiş ölçümlerden hesaplanır."))
        }
        val lines = others
        if (lines.isNotEmpty() && (sleep == null || sleep.segs.isEmpty() || lanes.size == 1)) {
            any = true
            c.addView(TextView(this).apply { text = "Bu aralıkta"; textSize = 15f; setTextColor(Ui.TEXT); setTypeface(typeface, Typeface.BOLD) })
            lines.forEach { l ->
                val pts: List<Pair<Long, Float>> = when (l) {
                    is CompareView.Lane.Line -> l.pts
                    is CompareView.Lane.Bp -> l.list.map { it.time to it.a.toFloat() }
                    else -> emptyList()
                }
                if (pts.isEmpty()) return@forEach
                val hi = pts.maxBy { it.second }; val lo = pts.minBy { it.second }
                fun at(t: Long) = lanes.filter { it !== l }.joinToString(", ") { o -> "${shortName(o.metric).lowercase(tr)} ${valueAt(o, t) ?: "—"}" }
                fun show(p: Pair<Long, Float>) = valueAt(l, p.first) ?: ""
                val name = shortName(l.metric)
                val rest = lanes.size > 1
                c.addView(TextView(this).apply {
                    textSize = 13.5f; setTextColor(0xFF374151.toInt()); setPadding(0, Ui.dp(this@CompareActivity, 5), 0, 0)
                    text = "$name en yüksek: ${show(hi)} (${hourF.format(Date(hi.first))})" + (if (rest) " → o sırada ${at(hi.first)}" else "") +
                        "\n$name en düşük: ${show(lo)} (${hourF.format(Date(lo.first))})" + (if (rest) " → o sırada ${at(lo.first)}" else "")
                })
            }
        }
        val firstTimed = lanes.firstOrNull { it is CompareView.Lane.Line || it is CompareView.Lane.Bp }
        firstTimed?.let { l ->
            interval(l.metric)?.let { iv ->
                c.addView(note("Saat ${shortName(l.metric).lowercase(tr)} ölçümünü yaklaşık ${(iv + 30_000) / 60_000} dakikada bir kaydediyor " +
                    "(son 3 günün verisinden). Aradaki anlarda değer \"—\" görünür."))
                any = true
            }
        }
        if (lanes.any { it is CompareView.Lane.Bp }) c.addView(note("Tansiyonda halkalı nokta manşonla ölçümdür; diğerleri saatin otomatik ölçümüdür."))
        if (lanes.any { it.metric == Metric.SUGAR }) c.addView(note("Kan şekeri saatin gönderdiği ham sayıdır; birimi doğrulanmadı."))
        return if (any) c else null
    }

    private fun note(t: String) = TextView(this).apply { text = t; textSize = 11.5f; setTextColor(Ui.MUTED); setPadding(0, Ui.dp(this@CompareActivity, 6), 0, 0) }

    private fun tableRow(cells: List<String>, header: Boolean = false, color: Int? = null) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, Ui.dp(this@CompareActivity, 5), 0, Ui.dp(this@CompareActivity, 5))
        cells.forEachIndexed { i, t ->
            addView(TextView(this@CompareActivity).apply {
                val sb = SpannableStringBuilder()
                if (i == 0 && color != null) {
                    sb.append("■ "); sb.setSpan(ForegroundColorSpan(color), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                sb.append(t)
                text = sb; textSize = if (header) 12f else 14f
                setTextColor(if (header) Ui.MUTED else Ui.TEXT)
                gravity = if (i == 0) Gravity.START else Gravity.END
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, if (i == 0) 1.2f else 1f))
        }
    }
}
