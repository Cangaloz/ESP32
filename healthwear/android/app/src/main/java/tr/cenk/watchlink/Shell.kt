package tr.cenk.watchlink

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Uygulamanın ortak iskeleti: lacivert üst çubuk, kaydırılan içerik ve alt menü (5 sekme). */
object Shell {

    enum class Tab(val label: String, val cls: Class<out Activity>) {
        HOME("Ana sayfa", MainActivity::class.java),
        METRICS("Ölçümler", ChartsActivity::class.java),
        COMPARE("Karşılaştır", CompareActivity::class.java),
        WATCH("Saat", WatchActivity::class.java),
        SETTINGS("Ayarlar", SettingsActivity::class.java),
    }

    class Screen(val scroll: ScrollView, val content: LinearLayout, val right: TextView)

    /**
     * Etkinliğin içeriğini kurar. [tab] boşsa alt menü yerine geri oku gösterilir.
     * Uygulama sistem çubuklarının arkasına çizilir; boşluklar burada ayarlanır (Android 15 kenardan kenara).
     */
    @Suppress("DEPRECATION")
    fun screen(a: Activity, title: String, tab: Tab?, padContent: Boolean = true): Screen {
        val dp = a.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        a.window.statusBarColor = Color.TRANSPARENT
        a.window.navigationBarColor = Color.WHITE
        if (Build.VERSION.SDK_INT >= 30) {
            a.window.setDecorFitsSystemWindows(false)
        } else {
            a.window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }

        val outer = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG) }
        val statusSpace = View(a).apply { setBackgroundColor(Ui.ACCENT) }
        outer.addView(statusSpace, LinearLayout.LayoutParams(MATCH_PARENT, 0))

        val right = TextView(a).apply { textSize = 14f; setTextColor(0xE6FFFFFF.toInt()) }
        outer.addView(LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.ACCENT)
            setPadding(px(if (tab == null) 4 else 16), 0, px(16), 0)
            if (tab == null) addView(TextView(a).apply {
                text = "‹"; textSize = 30f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                setPadding(px(10), 0, px(10), px(4))
                setOnClickListener { a.finish() }
            })
            addView(TextView(a).apply {
                text = title; textSize = 21f; setTextColor(Color.WHITE); maxLines = 1
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(right)
        }, LinearLayout.LayoutParams(MATCH_PARENT, px(56)))

        val content = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            if (padContent) setPadding(px(10), px(10), px(10), px(14))
        }
        val scroll = ScrollView(a).apply { addView(content); isFillViewport = true }
        outer.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        val bottom: View = if (tab != null) nav(a, tab) else View(a).apply { setBackgroundColor(Color.WHITE) }
        outer.addView(bottom, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        outer.setOnApplyWindowInsetsListener { _, ins ->
            val top: Int; val bot: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val b = ins.getInsets(WindowInsets.Type.systemBars()); top = b.top; bot = b.bottom
            } else { top = ins.systemWindowInsetTop; bot = ins.systemWindowInsetBottom }
            statusSpace.layoutParams = statusSpace.layoutParams.apply { height = top }
            if (tab != null) bottom.setPadding(0, 0, 0, bot)
            else bottom.layoutParams = bottom.layoutParams.apply { height = bot }
            outer.requestLayout()
            ins
        }
        a.setContentView(outer)
        if (Build.VERSION.SDK_INT >= 30) a.window.insetsController?.setSystemBarsAppearance(
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS or WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
        )
        return Screen(scroll, content, right)
    }

    @Suppress("DEPRECATION")
    fun go(a: Activity, tab: Tab) {
        if (a.javaClass == tab.cls) return
        a.startActivity(Intent(a, tab.cls).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        a.overridePendingTransition(0, 0)
    }

    private fun nav(a: Activity, selected: Tab): View = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.WHITE)
        addView(View(a).apply { setBackgroundColor(0xFFE5E7EB.toInt()) }, LinearLayout.LayoutParams(MATCH_PARENT, 1))
        addView(LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            Tab.entries.forEach { t ->
                val on = t == selected
                addView(LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    val d = a.resources.displayMetrics.density
                    setPadding(0, (8 * d).toInt(), 0, (8 * d).toInt())
                    addView(NavIcon(a, t, on), LinearLayout.LayoutParams((52 * d).toInt(), (28 * d).toInt()))
                    addView(TextView(a).apply {
                        text = t.label; textSize = 11.5f; gravity = Gravity.CENTER; maxLines = 1
                        setTextColor(if (on) Ui.ACCENT else Ui.MUTED)
                        if (on) setTypeface(typeface, Typeface.BOLD)
                    })
                    setOnClickListener { go(a, t) }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }
        })
    }

    /** Alt menü simgeleri (yazı tipinden bağımsız olsun diye çizilir). */
    private class NavIcon(c: Context, val tab: Tab, val on: Boolean) : View(c) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2f * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            color = if (on) Ui.ACCENT else Ui.MUTED
        }
        private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFDBEAFE.toInt() }

        override fun onDraw(cv: Canvas) {
            if (on) cv.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), height / 2f, height / 2f, pill)
            val cx = width / 2f; val cy = height / 2f; val s = 8f * d
            when (tab) {
                Tab.HOME -> cv.drawPath(Path().apply {
                    moveTo(cx - s, cy - 1 * d); lineTo(cx, cy - s); lineTo(cx + s, cy - 1 * d)
                    moveTo(cx - s * 0.75f, cy - 2 * d); lineTo(cx - s * 0.75f, cy + s); lineTo(cx + s * 0.75f, cy + s); lineTo(cx + s * 0.75f, cy - 2 * d)
                }, p)
                Tab.METRICS -> {
                    cv.drawLine(cx - s, cy + s, cx - s, cy + 1 * d, p)
                    cv.drawLine(cx - s / 3, cy + s, cx - s / 3, cy - s * 0.6f, p)
                    cv.drawLine(cx + s / 3, cy + s, cx + s / 3, cy - 1 * d, p)
                    cv.drawLine(cx + s, cy + s, cx + s, cy - s, p)
                }
                Tab.COMPARE -> {
                    cv.drawPath(Path().apply {
                        moveTo(cx - s, cy + s * 0.2f); lineTo(cx - s * 0.4f, cy - s * 0.5f); lineTo(cx + s * 0.1f, cy); lineTo(cx + s, cy - s * 0.8f)
                    }, p)
                    cv.drawPath(Path().apply {
                        moveTo(cx - s, cy + s * 0.9f); lineTo(cx - s * 0.3f, cy + s * 0.4f); lineTo(cx + s * 0.3f, cy + s * 0.8f); lineTo(cx + s, cy + s * 0.2f)
                    }, p)
                }
                Tab.WATCH -> {
                    cv.drawRoundRect(RectF(cx - s * 0.7f, cy - s * 0.7f, cx + s * 0.7f, cy + s * 0.7f), 3 * d, 3 * d, p)
                    cv.drawLine(cx - s * 0.4f, cy - s * 0.7f, cx - s * 0.4f, cy - s * 1.2f, p)
                    cv.drawLine(cx + s * 0.4f, cy - s * 0.7f, cx + s * 0.4f, cy - s * 1.2f, p)
                    cv.drawLine(cx - s * 0.4f, cy + s * 0.7f, cx - s * 0.4f, cy + s * 1.2f, p)
                    cv.drawLine(cx + s * 0.4f, cy + s * 0.7f, cx + s * 0.4f, cy + s * 1.2f, p)
                }
                Tab.SETTINGS -> {
                    cv.drawCircle(cx, cy, s * 0.35f, p)
                    cv.drawCircle(cx, cy, s * 0.7f, p)
                    for (k in 0 until 8) {
                        val ang = Math.toRadians(k * 45.0)
                        cv.drawLine(cx + (s * 0.7f * Math.cos(ang)).toFloat(), cy + (s * 0.7f * Math.sin(ang)).toFloat(),
                            cx + (s * Math.cos(ang)).toFloat(), cy + (s * Math.sin(ang)).toFloat(), p)
                    }
                }
            }
        }
    }

    /** Satıra sığmayan öğeleri alt satıra geçiren basit yerleşim (seçim düğmeleri için). */
    class Flow(c: Context, private val gap: Int) : ViewGroup(c) {
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val maxW = MeasureSpec.getSize(wSpec)
            var x = 0; var y = 0; var rowH = 0
            for (i in 0 until childCount) {
                val ch = getChildAt(i)
                ch.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                if (x > 0 && x + ch.measuredWidth > maxW) { x = 0; y += rowH + gap; rowH = 0 }
                x += ch.measuredWidth + gap; rowH = maxOf(rowH, ch.measuredHeight)
            }
            setMeasuredDimension(maxW, y + rowH)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val maxW = r - l
            var x = 0; var y = 0; var rowH = 0
            for (i in 0 until childCount) {
                val ch = getChildAt(i)
                if (x > 0 && x + ch.measuredWidth > maxW) { x = 0; y += rowH + gap; rowH = 0 }
                ch.layout(x, y, x + ch.measuredWidth, y + ch.measuredHeight)
                x += ch.measuredWidth + gap; rowH = maxOf(rowH, ch.measuredHeight)
            }
        }
    }

    fun pill(c: Context, text: String, fill: Int, stroke: Int, textColor: Int, sizeSp: Float = 14f): TextView = TextView(c).apply {
        val d = c.resources.displayMetrics.density
        this.text = text; textSize = sizeSp; setTextColor(textColor); gravity = Gravity.CENTER
        setPadding((12 * d).toInt(), (6 * d).toInt(), (12 * d).toInt(), (6 * d).toInt())
        background = GradientDrawable().apply { setColor(fill); cornerRadius = 18 * d; setStroke((1.5f * d).toInt(), stroke) }
    }
}
