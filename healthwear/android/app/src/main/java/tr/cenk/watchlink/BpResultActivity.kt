package tr.cenk.watchlink

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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

/** Tek tansiyon ölçümü: büyük değerler, sınıfı ve sınıf çizelgesi üzerinde yeri. */
@SuppressLint("SetTextI18n")
class BpResultActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Tansiyon sonucu"
        val sys = intent.getIntExtra("sys", 0)
        val dia = intent.getIntExtra("dia", 0)
        val pulse = intent.getIntExtra("pulse", 0)
        val time = intent.getLongExtra("time", 0L)
        val cuff = intent.getIntExtra("mode", 0) == 2
        val cls = BpClass.of(sys, dia)
        val pad = Ui.dp(this, 16)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.ACCENT)
            setPadding(pad, pad / 2, pad, pad)
        }
        panel.addView(TextView(this).apply {
            text = SimpleDateFormat("d MMMM yyyy EEEE, HH:mm", Locale.forLanguageTag("tr")).format(Date(time)) +
                if (cuff) "  •  manşonla" else ""
            textSize = 15f; setTextColor(0xFFDBEAFE.toInt()); gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        fun big(label: String, unit: String, value: String, size: Float) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@BpResultActivity).apply {
                text = "$label\n$unit"; textSize = 18f; setTextColor(0xFFFFFFFF.toInt())
                typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(TextView(this@BpResultActivity).apply {
                text = value; textSize = size; setTextColor(0xFFFFFFFF.toInt())
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL); includeFontPadding = false
            })
        }
        panel.addView(big("SİS", "büyük, mmHg", "$sys", 84f))
        panel.addView(big("DİA", "küçük, mmHg", "$dia", 84f))
        panel.addView(View(this).apply { setBackgroundColor(0x55FFFFFF) },
            LinearLayout.LayoutParams(MATCH_PARENT, Ui.dp(this, 1)).apply { topMargin = pad / 2; bottomMargin = pad / 2 })
        panel.addView(big("NABIZ", "atım/dk", if (pulse > 0) "$pulse" else "–", 56f))
        root.addView(panel)

        root.addView(TextView(this).apply {
            text = cls.name; textSize = 20f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            background = GradientDrawable().apply { setColor(cls.color); cornerRadius = Ui.dp(this@BpResultActivity, 8).toFloat() }
            setPadding(pad, pad / 2, pad, pad / 2)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(pad, pad, pad, 0) })

        val chartCard = Ui.card(this)
        chartCard.addView(TextView(this).apply { text = "Sınıf çizelgesi"; textSize = 17f; setTextColor(Ui.TEXT) })
        chartCard.addView(BpClassView(this, sys, dia), LinearLayout.LayoutParams(MATCH_PARENT, Ui.dp(this, 300)))
        BpClass.all.forEach { c ->
            chartCard.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, Ui.dp(this@BpResultActivity, 3), 0, Ui.dp(this@BpResultActivity, 3))
                addView(View(this@BpResultActivity).apply { setBackgroundColor(c.color) },
                    LinearLayout.LayoutParams(Ui.dp(this@BpResultActivity, 14), Ui.dp(this@BpResultActivity, 14)))
                addView(TextView(this@BpResultActivity).apply {
                    text = "  ${c.name}"; textSize = 14f; setTextColor(Ui.TEXT)
                    if (c == cls) setTypeface(typeface, Typeface.BOLD)
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(TextView(this@BpResultActivity).apply { text = c.rule; textSize = 12f; setTextColor(Ui.MUTED) })
            })
        }
        chartCard.addView(TextView(this).apply {
            text = "İki değer farklı sınıfa düşerse yüksek olan sınıf alınır. Eşikler ESH/ISH (WHO-ISH 1999) " +
                "muayenehane ölçümü içindir. Tek ölçüm tanı koydurmaz; saatin ölçümü tıbbi cihaz doğruluğunda olmayabilir. " +
                "Değerlendirme için hekiminize danışın."
            textSize = 12f; setTextColor(Ui.MUTED); setPadding(0, Ui.dp(this@BpResultActivity, 8), 0, Ui.dp(this@BpResultActivity, 8))
        })
        root.addView(chartCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(pad / 2, pad, pad / 2, pad) })

        setContentView(ScrollView(this).apply { setBackgroundColor(Ui.BG); addView(root) })
    }

    override fun onStart() { super.onStart(); WatchBus.screenStarted() }
    override fun onStop() { WatchBus.screenStopped(this); super.onStop() }
}

/** Sınıfları iç içe renkli alanlar olarak çizer (yatay: diyastolik, dikey: sistolik) ve ölçümü işaretler. */
class BpClassView(context: Context, private val sys: Int, private val dia: Int) : View(context) {
    private val dp = resources.displayMetrics.density
    private val fill = Paint()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4B5563.toInt(); textSize = 11 * dp }
    private val axisP = Paint().apply { color = 0xFF374151.toInt(); strokeWidth = 1.5f * dp }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * dp; color = 0xFF111827.toInt() }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF111827.toInt(); textSize = 13 * dp; typeface = Typeface.DEFAULT_BOLD }

    private val dMin = 50f; private val dMax = 120f
    private val sMin = 90f; private val sMax = 200f

    override fun onDraw(c: Canvas) {
        val l = 36 * dp; val r = width - 8 * dp; val t = 22 * dp; val b = height - 30 * dp
        fun x(d: Float) = l + (d.coerceIn(dMin, dMax) - dMin) / (dMax - dMin) * (r - l)
        fun y(s: Float) = b - (s.coerceIn(sMin, sMax) - sMin) / (sMax - sMin) * (b - t)
        BpClass.all.reversed().forEach { cl ->
            fill.color = cl.color
            fill.alpha = 210
            val xr = if (cl.diaBelow == Int.MAX_VALUE) r else x(cl.diaBelow.toFloat())
            val yt = if (cl.sysBelow == Int.MAX_VALUE) t else y(cl.sysBelow.toFloat())
            c.drawRect(l, yt, xr, b, fill)
        }
        c.drawLine(l, t, l, b, axisP); c.drawLine(l, b, r, b, axisP)
        text.textAlign = Paint.Align.RIGHT
        listOf(120, 130, 140, 160, 180).forEach { s -> c.drawText("$s", l - 4 * dp, y(s.toFloat()) + 4 * dp, text) }
        text.textAlign = Paint.Align.CENTER
        listOf(80, 85, 90, 100, 110).forEach { d -> c.drawText("$d", x(d.toFloat()), b + 14 * dp, text) }
        text.textAlign = Paint.Align.LEFT
        c.drawText("Sistolik (büyük), mmHg", l, t - 8 * dp, text)
        text.textAlign = Paint.Align.RIGHT
        c.drawText("Diyastolik (küçük), mmHg", r, b + 27 * dp, text)
        val cx = x(dia.toFloat()); val cy = y(sys.toFloat())
        mark.color = 0xFFFFFFFF.toInt()
        c.drawCircle(cx, cy, 9 * dp, mark)
        c.drawCircle(cx, cy, 9 * dp, markRing)
        val s = "$sys/$dia"
        val w = label.measureText(s)
        val lx = if (cx + 14 * dp + w < r) cx + 14 * dp else cx - 14 * dp - w
        c.drawText(s, lx, cy + 5 * dp, label)
    }
}
