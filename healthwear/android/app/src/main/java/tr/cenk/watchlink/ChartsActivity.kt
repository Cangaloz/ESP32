package tr.cenk.watchlink

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Ölçümlerim: her ölçüm türü için son değer, aralık özeti ve küçük grafik. Karta dokununca ayrıntı açılır. */
@SuppressLint("SetTextI18n")
class ChartsActivity : Activity() {

    private val store by lazy { SampleStore(applicationContext) }
    private lateinit var root: LinearLayout
    private val pad by lazy { Ui.dp(this, 10) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Ölçümlerim"
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        setContentView(ScrollView(this).apply { setBackgroundColor(Ui.BG); addView(root) })
    }

    override fun onStart() { super.onStart(); WatchBus.screenStarted(); render() }
    override fun onStop() { WatchBus.screenStopped(this); super.onStop() }

    private fun render() {
        root.removeAllViews()
        root.addView(Ui.segmented(this, span) { span = it; render() })
        val v = Vitals(this, store)
        val always = setOf(Metric.BP, Metric.HEART, Metric.SLEEP, Metric.STEPS, Metric.SPO2)
        var hidden = 0
        Metric.entries.forEach { m ->
            if (m !in always && !v.hasData(m)) { hidden++; return@forEach }
            val card = Ui.card(this)
            card.addView(Ui.header(this, m.title, v.header(m, span), chevron = true))
            if (m == Metric.SLEEP && span == Span.SON) card.addView(TextView(this).apply { text = v.sleepLegend(); textSize = 12f })
            card.addView(v.chart(m, span, interactive = false, heightDp = 170), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            card.setOnClickListener {
                startActivity(Intent(this, MetricActivity::class.java).putExtra("metric", m.name))
            }
            root.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = pad })
        }
        root.addView(TextView(this).apply {
            text = "Ayrıntı ve ölçüm listesi için karta dokunun." +
                if (hidden > 0) " Saatin hiç göndermediği $hidden ölçüm türü gizlendi." else ""
            textSize = 12f; setTextColor(Ui.MUTED); setPadding(4, pad, 4, 0)
        })
    }

    companion object {
        /** Ekranlar arasında ortak seçili aralık. */
        var span = Span.SON
    }
}
