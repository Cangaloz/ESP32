package tr.cenk.watchlink

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import tr.cenk.watchlink.YcProtocol.History as H

/** Telefonda saklanan saat verilerinin grafikleri (internetsiz, kütüphanesiz). */
@SuppressLint("SetTextI18n")
class ChartsActivity : Activity() {

    private val store by lazy { SampleStore(applicationContext) }
    private lateinit var root: LinearLayout
    private val pad by lazy { (16 * resources.displayMetrics.density).toInt() }
    private val day = SimpleDateFormat("dd.MM", Locale.getDefault())
    private val hour = SimpleDateFormat("HH:mm", Locale.getDefault())
    private var days = 7

    private val red = 0xFFDC2626.toInt()
    private val blue = 0xFF2563EB.toInt()
    private val deepC = 0xFF1E3A8A.toInt()
    private val lightC = 0xFF60A5FA.toInt()
    private val remC = 0xFFA78BFA.toInt()
    private val green = 0xFF16A34A.toInt()
    private val rose = 0xFFE11D48.toInt()
    private val teal = 0xFF0D9488.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Grafikler"
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, pad) }
        setContentView(ScrollView(this).apply { addView(root) })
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
        val now = System.currentTimeMillis()
        val from = Stats.dayStart(now) - (days - 1) * 24 * 3600_000L
        bloodPressure(from, now)
        sleep()
        steps()
        heartRate(now)
        spo2(from, now)
    }

    private fun section(title: String, legend: String? = null, summary: String? = null): ChartView {
        root.addView(TextView(this).apply {
            text = title; textSize = 17f; setTypeface(typeface, Typeface.BOLD); setPadding(0, pad, 0, 0)
        })
        legend?.let { root.addView(TextView(this).apply { text = it; textSize = 12f }) }
        val chart = ChartView(this)
        root.addView(chart)
        summary?.let { root.addView(TextView(this).apply { text = it; textSize = 13f }) }
        return chart
    }

    /** Aralığa göre 4-7 tarih etiketi. */
    private fun dayLabels(from: Long, to: Long): List<Pair<Long, String>> {
        val n = 5
        return (0 until n).map { i -> val t = from + (to - from) * i / (n - 1); t to day.format(Date(t)) }
    }

    private fun bloodPressure(from: Long, to: Long) {
        val bp = store.since(H.BLOOD, from)
        val summary = if (bp.isEmpty()) null else
            "${bp.size} ölçüm • ortalama ${bp.map { it.a }.average().toInt()}/${bp.map { it.b }.average().toInt()} • " +
                "en yüksek ${bp.maxOf { it.a }}/${bp.maxBy { it.a }.b}"
        section("Tansiyon", "● büyük (sistolik)   ● küçük (diyastolik)   - - 120/80", summary).setLines(
            listOf(
                ChartView.Series("sistolik", red, bp.map { it.time to it.a.toFloat() }),
                ChartView.Series("diyastolik", blue, bp.map { it.time to it.b.toFloat() }),
            ),
            from, to, dayLabels(from, to), refLines = listOf(120f, 80f),
        )
    }

    private fun sleep() {
        val nights = Stats.nights(store, days)
        val withData = nights.filter { it.total > 0 }
        val summary = if (withData.isEmpty()) null else
            "${withData.size} gece • ortalama ${Stats.hm(withData.map { it.total }.average().toInt())}" +
                " • derin ort. ${Stats.hm(withData.map { it.deep }.average().toInt())}"
        section("Uyku (gece toplamı, saat)", "■ derin  ■ hafif  ■ REM", summary).setBars(
            nights.map { n ->
                ChartView.Bar(day.format(Date(n.end)), listOf(n.deep / 3600f, n.light / 3600f, n.rem / 3600f))
            },
            listOf(deepC, lightC, remC),
            fmt = { "%.0f".format(it) },
            topFmt = { "%.1f".format(it) },
        )
    }

    private fun steps() {
        val d = Stats.dailySteps(store, days)
        val withData = d.filter { it.second > 0 }
        val summary = if (withData.isEmpty()) null else
            "ortalama ${withData.map { it.second }.average().toInt()} adım/gün • en çok ${withData.maxOf { it.second }}"
        section("Adım (günlük)", null, summary).setBars(
            d.map { (t, s) -> ChartView.Bar(day.format(Date(t)), listOf(s.toFloat())) },
            listOf(green),
            fmt = { if (it >= 1000) "%.0fb".format(it / 1000) else "%.0f".format(it) },
            topFmt = { "%.0f".format(it) },
        )
    }

    private fun heartRate(now: Long) {
        val from = now - 24 * 3600_000L
        val hr = store.since(H.HEART, from).filter { it.a in 25..230 }
        val summary = if (hr.isEmpty()) null else
            "${hr.size} ölçüm • en düşük ${hr.minOf { it.a }} • ortalama ${hr.map { it.a }.average().toInt()} • en yüksek ${hr.maxOf { it.a }}"
        val labels = (0..4).map { i -> val t = from + (now - from) * i / 4; t to hour.format(Date(t)) }
        section("Nabız (son 24 saat)", null, summary).setLines(
            listOf(ChartView.Series("nabız", rose, hr.map { it.time to it.a.toFloat() })), from, now, labels,
        )
    }

    private fun spo2(from: Long, to: Long) {
        val s = store.since(H.SPO2, from).filter { it.a in 70..100 }
        val summary = if (s.isEmpty()) null else "ortalama %${s.map { it.a }.average().toInt()} • en düşük %${s.minOf { it.a }}"
        section("SpO2 (kandaki oksijen, %)", null, summary).setLines(
            listOf(ChartView.Series("SpO2", teal, s.map { it.time to it.a.toFloat() })), from, to, dayLabels(from, to),
        )
    }
}
