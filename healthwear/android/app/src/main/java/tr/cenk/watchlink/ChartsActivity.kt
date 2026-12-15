package tr.cenk.watchlink

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import tr.cenk.watchlink.YcProtocol.History as H

/** Telefonda saklanan saat verilerinin grafikleri (internetsiz, kütüphanesiz). */
@SuppressLint("SetTextI18n")
class ChartsActivity : Activity() {

    private val store by lazy { SampleStore(applicationContext) }
    private lateinit var root: LinearLayout
    private val dp by lazy { resources.displayMetrics.density }
    private val pad by lazy { (12 * dp).toInt() }
    private val day = SimpleDateFormat("dd.MM", Locale.getDefault())
    private val dayTime = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
    private val hour = SimpleDateFormat("HH:mm", Locale.getDefault())
    private var days = 7

    private val red = 0xFFDC2626.toInt()
    private val blue = 0xFF2563EB.toInt()
    private val deepC = 0xFF1E3A8A.toInt()
    private val lightC = 0xFF60A5FA.toInt()
    private val remC = 0xFFA78BFA.toInt()
    private val awakeC = 0xFFF59E0B.toInt()
    private val green = 0xFF16A34A.toInt()
    private val rose = 0xFFE11D48.toInt()
    private val teal = 0xFF0D9488.toInt()
    private val orange = 0xFFEA580C.toInt()
    private val violet = 0xFF7C3AED.toInt()
    private val slate = 0xFF475569.toInt()
    private val dayMs = 24 * 3600_000L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Grafikler"
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, pad) }
        setContentView(ScrollView(this).apply { setBackgroundColor(0xFFF3F4F6.toInt()); addView(root) })
        render()
    }

    override fun onStart() { super.onStart(); WatchBus.screenStarted() }
    override fun onStop() { WatchBus.screenStopped(this); super.onStop() }

    private fun render() {
        root.removeAllViews()
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            listOf(7, 30, 90).forEach { d ->
                addView(Button(this@ChartsActivity).apply {
                    text = "$d gün"; isAllCaps = false; isEnabled = d != days
                    setOnClickListener { days = d; render() }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }
        })
        root.addView(TextView(this).apply {
            text = "Değeri görmek için grafiğe dokunun veya parmağınızı yatay kaydırın."
            textSize = 13f; setPadding(4, 0, 4, pad / 2)
        })
        val now = System.currentTimeMillis()
        val from = Stats.dayStart(now) - (days - 1) * dayMs
        bloodPressure(from, now)
        sleepNights()
        lastNightStages()
        steps()
        heart24(now)
        heartDaily()
        spo2(from, now)
        temperature(from, now)
        hrv(from, now)
        respiration(from, now)
    }

    // ---- kart ----

    private fun legend(vararg items: Pair<Int, String>): CharSequence {
        val sb = SpannableStringBuilder()
        items.forEach { (color, label) ->
            val s = sb.length
            sb.append("■ ")
            sb.setSpan(ForegroundColorSpan(color), s, s + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.append(label).append("    ")
        }
        return sb
    }

    /** Başlık, birim/açıklama, grafik ve özetten oluşan kart. */
    private fun card(title: String, unit: String, legend: CharSequence?, summary: String?): ChartView {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt()); cornerRadius = 12 * dp; setStroke(dp.toInt(), 0xFFE5E7EB.toInt())
            }
        }
        card.addView(TextView(this).apply {
            text = title; textSize = 18f; setTypeface(typeface, Typeface.BOLD); setTextColor(0xFF111827.toInt())
        })
        card.addView(TextView(this).apply { text = unit; textSize = 12f; setTextColor(0xFF6B7280.toInt()) })
        legend?.let { card.addView(TextView(this).apply { text = it; textSize = 13f; setPadding(0, pad / 3, 0, 0) }) }
        val chart = ChartView(this)
        card.addView(chart, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        summary?.let { card.addView(TextView(this).apply { text = it; textSize = 14f; setTextColor(0xFF374151.toInt()) }) }
        root.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = pad })
        return chart
    }

    // ---- eksen etiketleri ----

    /** Gün başlarında, en çok ~6 etiket. */
    private fun dayTicks(from: Long, to: Long): List<Pair<Long, String>> {
        val n = ((to - from) / dayMs + 1).toInt()
        val every = maxOf(1, (n + 5) / 6)
        val today = Stats.dayStart(to)
        return (0 until n).filter { it % every == 0 }.map { k ->
            val t = Stats.dayStart(today - k * dayMs + 3600_000L)
            t to day.format(Date(t))
        }.filter { it.first >= from }
    }

    /** Saat başlarında, [stepH] saatte bir. */
    private fun hourTicks(from: Long, to: Long, stepH: Int): List<Pair<Long, String>> {
        val c = Calendar.getInstance().apply {
            timeInMillis = from; set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.HOUR_OF_DAY, 1)
            while (get(Calendar.HOUR_OF_DAY) % stepH != 0) add(Calendar.HOUR_OF_DAY, 1)
        }
        val out = mutableListOf<Pair<Long, String>>()
        while (c.timeInMillis <= to) { out += c.timeInMillis to hour.format(c.time); c.add(Calendar.HOUR_OF_DAY, stepH) }
        return out
    }

    private fun hmShort(sec: Int) = "%d:%02d".format(sec / 3600, sec / 60 % 60)

    // ---- grafikler ----

    private fun bloodPressure(from: Long, to: Long) {
        val bp = store.since(H.BLOOD, from).sortedBy { it.time }
        val summary = if (bp.isEmpty()) null else
            "${bp.size} ölçüm • ortalama ${bp.map { it.a }.average().toInt()}/${bp.map { it.b }.average().toInt()} mmHg • " +
                "en yüksek ${bp.maxOf { it.a }}/${bp.maxBy { it.a }.b} • en düşük ${bp.minOf { it.a }}/${bp.minBy { it.a }.b}"
        card("Tansiyon", "mmHg • kesikli çizgiler 120 ve 80 sınırı",
            legend(red to "büyük (sistolik)", blue to "küçük (diyastolik)"), summary).setLines(
            listOf(
                ChartView.Series("sistolik", red, bp.map { it.time to it.a.toFloat() }),
                ChartView.Series("diyastolik", blue, bp.map { it.time to it.b.toFloat() }),
            ),
            from, to, dayTicks(from, to), refLines = listOf(120f, 80f), maxGapMs = 36 * 3600_000L,
        ) { _, i ->
            val s = bp[i]
            "${dayTime.format(Date(s.time))}  ${s.a}/${s.b}  nabız ${s.c}" + if (s.d == 2) "  (manşon)" else ""
        }
    }

    private fun sleepNights() {
        val nights = Stats.nights(store, days)
        val withData = nights.filter { it.total > 0 }
        val summary = if (withData.isEmpty()) null else
            "${withData.size} gece • ortalama ${Stats.hm(withData.map { it.total }.average().toInt())} • " +
                "derin ort. ${Stats.hm(withData.map { it.deep }.average().toInt())} • " +
                "REM ort. ${Stats.hm(withData.map { it.rem }.average().toInt())}"
        card("Uyku süresi", "saat • önceki gün 20:00 – o gün 20:00 arası tüm uykular",
            legend(deepC to "derin", lightC to "hafif", remC to "REM"), summary).setBars(
            nights.map { n ->
                ChartView.Bar(
                    day.format(Date(n.end)),
                    listOf(n.deep / 3600f, n.light / 3600f, n.rem / 3600f),
                    if (n.total == 0) "${day.format(Date(n.end))}: kayıt yok" else
                        "${day.format(Date(n.end))}: ${hmShort(n.total)} • derin ${hmShort(n.deep)} hafif ${hmShort(n.light)} REM ${hmShort(n.rem)}" +
                            if (n.awake > 0) " uyanık ${hmShort(n.awake)}" else "",
                )
            },
            listOf(deepC, lightC, remC),
            top = { "%.1f".format(it) },
        )
    }

    /** Son gecenin evre çizelgesi (saatin 8 baytlık uyku dilimlerinden). */
    private fun lastNightStages() {
        val last = store.latest(H.SLEEP).firstOrNull()
        val night = last?.let { Stats.night(store, Stats.nightEnd(it.time)) }
        val blocks = night?.blocks.orEmpty()
        val from = blocks.minOfOrNull { it.time } ?: 0L
        val to = blocks.maxOfOrNull { it.time + it.d * 1000L } ?: 1L
        // Sıra: üstte uyanık, altta derin.
        val level = mapOf(4 to 0, 3 to 1, 2 to 2, 1 to 3, 5 to 2)
        val names = mapOf(0 to "uyanık", 1 to "REM", 2 to "hafif", 3 to "derin")
        val segs = if (blocks.isEmpty()) emptyList() else store.between(H.SLEEP_STAGE, from - 60_000, to + 60_000)
            .filter { it.b > 0 && it.a in level }
            .map { ChartView.Segment(it.time, it.time + it.b * 1000L, level.getValue(it.a)) }
        val title = night?.let { "Son gece uyku evreleri (${day.format(Date(it.end))})" } ?: "Son gece uyku evreleri"
        val summary = night?.takeIf { it.total > 0 }?.let { n ->
            "${hour.format(Date(from))} – ${hour.format(Date(to))} • toplam ${Stats.hm(n.total)} • ${n.blocks.size} blok" +
                if (n.awake > 0) " • uyanık ${Stats.hm(n.awake)}" else ""
        }
        card(title, "gece boyunca uyku derinliği", legend(awakeC to "uyanık", remC to "REM", lightC to "hafif", deepC to "derin"), summary)
            .setSegments(
                segs, from, to, hourTicks(from, to, if (to - from > 9 * 3600_000L) 2 else 1),
                listOf("uyanık", "REM", "hafif", "derin"), listOf(awakeC, remC, lightC, deepC),
            ) { s -> "${hour.format(Date(s.start))}–${hour.format(Date(s.end))}  ${names[s.level]}  ${(s.end - s.start) / 60_000} dk" }
    }

    private fun steps() {
        val d = Stats.dailySteps(store, days)
        val withData = d.filter { it.second > 0 }
        val summary = if (withData.isEmpty()) null else
            "ortalama ${withData.map { it.second }.average().toInt()} adım/gün • en çok ${withData.maxOf { it.second }} • " +
                "toplam ${withData.sumOf { it.second }}"
        card("Adım", "adım / gün", null, summary).setBars(
            d.map { (t, s) -> ChartView.Bar(day.format(Date(t)), listOf(s.toFloat()), "${day.format(Date(t))}: $s adım") },
            listOf(green),
            fmt = { if (it >= 1000) "%.1fb".format(it / 1000).replace(".0b", "b") else ChartView.fmtNum(it) },
            top = { "%.0f".format(it) },
        )
    }

    private fun heart24(now: Long) {
        val from = now - dayMs
        val hr = store.since(H.HEART, from).filter { it.a in 25..230 }.sortedBy { it.time }
        val summary = if (hr.isEmpty()) null else
            "${hr.size} ölçüm • en düşük ${hr.minOf { it.a }} • ortalama ${hr.map { it.a }.average().toInt()} • en yüksek ${hr.maxOf { it.a }}"
        card("Nabız – son 24 saat", "atım / dakika", null, summary).setLines(
            listOf(ChartView.Series("nabız", rose, hr.map { it.time to it.a.toFloat() })),
            from, now, hourTicks(from, now, 6), maxGapMs = 3 * 3600_000L,
        ) { _, i -> "${dayTime.format(Date(hr[i].time))}  ${hr[i].a} atım/dk" }
    }

    private fun heartDaily() {
        val today = Stats.dayStart(System.currentTimeMillis())
        val from = today - (days - 1) * dayMs
        val byDay = store.since(H.HEART, from).filter { it.a in 25..230 }.groupBy { Stats.dayStart(it.time) }
        val ranges = (0 until days).map { i ->
            val d = Stats.dayStart(from + i * dayMs + 3600_000L)
            val v = byDay[d].orEmpty().map { it.a }
            if (v.isEmpty()) ChartView.Range(day.format(Date(d)), 0f, 0f, 0f, "${day.format(Date(d))}: ölçüm yok")
            else ChartView.Range(
                day.format(Date(d)), v.min().toFloat(), v.average().toFloat(), v.max().toFloat(),
                "${day.format(Date(d))}: en düşük ${v.min()} • ort. ${v.average().toInt()} • en yüksek ${v.max()} (${v.size} ölçüm)",
            )
        }
        card("Nabız – günlük aralık", "atım / dakika • çubuk: en düşük–en yüksek, nokta: ortalama", null, null).setRanges(ranges, rose)
    }

    private fun simpleLine(
        title: String, unit: String, color: Int, samples: List<YcProtocol.Sample>, from: Long, to: Long,
        value: (YcProtocol.Sample) -> Float, show: (Float) -> String,
    ) {
        val s = samples.sortedBy { it.time }
        val v = s.map(value)
        val summary = if (v.isEmpty()) null else
            "${v.size} ölçüm • ortalama ${show(v.average().toFloat())} • en düşük ${show(v.min())} • en yüksek ${show(v.max())}"
        card(title, unit, null, summary).setLines(
            listOf(ChartView.Series(title, color, s.map { it.time to value(it) })),
            from, to, dayTicks(from, to), maxGapMs = 36 * 3600_000L,
        ) { _, i -> "${dayTime.format(Date(s[i].time))}  ${show(v[i])}" }
    }

    private fun spo2(from: Long, to: Long) = simpleLine(
        "Kandaki oksijen (SpO2)", "% • 95 ve üzeri normal kabul edilir", teal,
        store.since(H.SPO2, from).filter { it.a in 70..100 }, from, to, { it.a.toFloat() }, { "%" + it.toInt() },
    )

    private fun temperature(from: Long, to: Long) = simpleLine(
        "Vücut ısısı (bilek)", "°C • bilekten ölçülür, vücut içi ısıdan farklı olabilir", orange,
        store.since(H.TEMP, from).filter { it.a in 30..43 }, from, to, { "${it.a}.${it.b}".toFloat() }, { "%.1f °C".format(it) },
    )

    private fun hrv(from: Long, to: Long) = simpleLine(
        "Kalp atış değişkenliği (HRV)", "saatin bildirdiği değer (birimi doğrulanmadı)", violet,
        store.since(H.HRV, from), from, to, { it.a.toFloat() }, { ChartView.fmtNum(it) },
    )

    private fun respiration(from: Long, to: Long) = simpleLine(
        "Solunum", "nefes / dakika", slate,
        store.since(H.RESP, from).filter { it.a in 4..60 }, from, to, { it.a.toFloat() }, { "${it.toInt()}/dk" },
    )
}
