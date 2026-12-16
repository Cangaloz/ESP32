package tr.cenk.watchlink

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Tek ölçüm türü: büyük grafik (dokununca değer) ve günlere ayrılmış ölçüm listesi. */
@SuppressLint("SetTextI18n")
class MetricActivity : Activity() {

    private val store by lazy { SampleStore(applicationContext) }
    private lateinit var root: LinearLayout
    private lateinit var metric: Metric
    private val pad by lazy { Ui.dp(this, 10) }
    private var nightCard: LinearLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        metric = Metric.valueOf(intent.getStringExtra("metric") ?: Metric.BP.name)
        root = Shell.screen(this, metric.title, null).content
    }

    override fun onStart() { super.onStart(); WatchBus.screenStarted(); render() }
    override fun onStop() { WatchBus.screenStopped(this); super.onStop() }

    private fun render() {
        val span = ChartsActivity.span
        root.removeAllViews()
        root.addView(Ui.segmented(this, span) { ChartsActivity.span = it; render() })
        val v = Vitals(this, store)

        val card = Ui.card(this)
        card.addView(Ui.header(this, metric.title, v.header(metric, span), chevron = false))
        if (metric == Metric.SLEEP && span == Span.SON) card.addView(TextView(this).apply { text = v.sleepLegend(); textSize = 12f })
        card.addView(v.chart(metric, span, interactive = true, heightDp = 240), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        if (metric == Metric.BP) card.addView(note("Noktanın rengi ölçümün sınıfıdır. Dolu nokta: büyük (sistolik), içi boş: küçük (diyastolik). Kesikli çizgiler 120 ve 80."))
        if (metric == Metric.HEART || metric == Metric.SPO2 || metric == Metric.TEMP || metric == Metric.HRV || metric == Metric.RESP || metric == Metric.SUGAR)
            if (span == Span.AY || span == Span.YIL) card.addView(note("Her gün için en düşük (içi boş) ve en yüksek (dolu) değer."))
        if (metric == Metric.HRV) card.addView(note("Saatin bildirdiği değer; birimi doğrulanmadı."))
        if (metric == Metric.SUGAR) card.addView(note("Saat kan almadan, ışık sensörüyle tahmin eder; doğruluğu bilinmiyor. Değer mg/dL'dir (mmol/L × 18). Glukometre ölçümünün yerine kullanmayın."))
        if (metric == Metric.BP) card.addView(note("Saat tansiyonu manşon dışında otomatik olarak da ölçüyor; listede her ölçümün türü yazar."))
        root.addView(card, lp())

        val rows = v.rows(metric, span)
        if (metric == Metric.SLEEP && span != Span.SON) {
            nightCard = Ui.card(this)
            root.addView(nightCard, lp())
            showNight(v, rows.firstOrNull()?.nightEnd)
        }

        root.addView(TextView(this).apply {
            text = when {
                rows.isEmpty() -> "Bu aralıkta kayıt yok."
                metric == Metric.BP -> "Ölçümler (ayrıntı için dokunun)"
                metric == Metric.SLEEP -> "Geceler (evreler için dokunun)"
                else -> "Kayıtlar"
            }
            textSize = 15f; setTextColor(Ui.TEXT); setTypeface(typeface, Typeface.BOLD)
            setPadding(4, pad * 2, 4, pad / 2)
        })
        var group: String? = null
        rows.forEach { r ->
            if (r.group != group) {
                group = r.group
                root.addView(TextView(this).apply {
                    text = r.group; textSize = 14f; setTextColor(0xFF374151.toInt())
                    setBackgroundColor(0xFFE2E6EC.toInt()); setPadding(pad, pad / 2, pad, pad / 2)
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = pad / 2 })
            }
            root.addView(row(r, v), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = 1 })
        }
        if (metric == Metric.BP && rows.isNotEmpty()) root.addView(note(
            "Sınıflandırma ESH/ISH (WHO-ISH 1999) eşiklerine göredir; tek ölçüm tanı koydurmaz. Değerlendirme için hekiminize danışın."
        ))
    }

    private fun lp() = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = pad }

    private fun note(t: String) = TextView(this).apply { text = t; textSize = 12f; setTextColor(Ui.MUTED); setPadding(0, pad / 2, 0, pad / 2) }

    private val dayF = SimpleDateFormat("d MMMM, EEEE", Locale.forLanguageTag("tr"))

    private fun showNight(v: Vitals, end: Long?) {
        val c = nightCard ?: return
        c.removeAllViews()
        c.addView(TextView(this).apply {
            text = if (end == null) "Gece ayrıntısı" else "Uyku evreleri • ${dayF.format(Date(end))} sabahı"
            textSize = 17f; setTextColor(Ui.TEXT)
        })
        c.addView(TextView(this).apply { text = v.sleepLegend(); textSize = 12f })
        c.addView(v.hypnogram(end ?: 0L, interactive = true), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    /** Solda renk çubuğu, saat ve etiket; sağda büyük değerler (iHealth listesi gibi). */
    private fun row(r: Vitals.Row, v: Vitals): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setBackgroundColor(0xFFFFFFFF.toInt())
        addView(View(this@MetricActivity).apply { setBackgroundColor(r.color) },
            LinearLayout.LayoutParams(Ui.dp(this@MetricActivity, 5), MATCH_PARENT))
        addView(LinearLayout(this@MetricActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad / 2, pad)
            addView(TextView(this@MetricActivity).apply { text = r.time; textSize = 15f; setTextColor(Ui.TEXT) })
            r.tag?.let { t -> addView(TextView(this@MetricActivity).apply { text = t; textSize = 11f; setTextColor(r.color) }) }
        }, LinearLayout.LayoutParams(Ui.dp(this@MetricActivity, 108), WRAP_CONTENT))
        r.cells.forEach { (big, small) ->
            val stacked = r.cells.size >= 4
            addView(LinearLayout(this@MetricActivity).apply {
                // Dört sütunda etiket değerin altına (yan yana sığmıyor).
                orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                gravity = if (stacked) Gravity.CENTER else Gravity.CENTER_VERTICAL or Gravity.END
                setPadding(0, pad / 2, if (stacked) pad / 3 else pad, pad / 2)
                addView(TextView(this@MetricActivity).apply {
                    text = big; textSize = if (r.cells.size >= 4) 19f else 26f; setTextColor(Ui.TEXT)
                    typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                })
                addView(TextView(this@MetricActivity).apply {
                    text = small; textSize = 10f; setTextColor(Ui.MUTED); if (!stacked) setPadding(Ui.dp(this@MetricActivity, 3), 0, 0, 0)
                })
            }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        }
        r.bp?.let { s ->
            setOnClickListener {
                startActivity(Intent(this@MetricActivity, BpResultActivity::class.java)
                    .putExtra("time", s.time).putExtra("sys", s.a).putExtra("dia", s.b)
                    .putExtra("pulse", s.c).putExtra("mode", s.d))
            }
        }
        r.nightEnd?.let { e -> if (nightCard != null) setOnClickListener { showNight(v, e); (root.parent as ScrollView).smoothScrollTo(0, nightCard!!.top) } }
    }
}
