package tr.cenk.watchlink

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import tr.cenk.watchlink.YcProtocol.History as H

/**
 * Ana sayfa: saatin durumu ve her ölçümün son değeri. Saat bağlantısı WatchService'te durur;
 * bu ekran yalnızca gösterir. İnternet izni yoktur.
 */
@SuppressLint("SetTextI18n")
class MainActivity : Activity(), WatchClient.Listener {

    private val store by lazy { SampleStore(applicationContext) }
    private val prefs by lazy { getSharedPreferences("watch", MODE_PRIVATE) }
    private val tr = Locale.forLanguageTag("tr")
    private val hourF = SimpleDateFormat("HH:mm", tr)
    private val dayTimeF = SimpleDateFormat("dd.MM HH:mm", tr)
    private lateinit var screen: Shell.Screen
    private val root get() = screen.content
    private var statusText: TextView? = null
    private var statusSub: TextView? = null
    private var statusDot: View? = null
    private var heartValue: TextView? = null
    private var heartSub: TextView? = null
    private var syncPill: TextView? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var syncing = false
    /** Senkronu kullanıcı düğmeyle mi başlattı (bitince mesaj gösterilir). */
    private var manual = false
    private val syncReset = Runnable { syncing = false; refreshStatus() }
    private val gap by lazy { Ui.dp(this, 10) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screen = Shell.screen(this, "WatchLink", Shell.Tab.HOME)
        if (WatchActions.hasPermissions(this)) WatchActions.startWatch(this)
        else requestPermissions(WatchActions.requiredPermissions(), 1)
    }

    override fun onStart() {
        super.onStart()
        WatchBus.listeners += this
        WatchBus.screenStarted()
        render()
        if (WatchActions.hasPermissions(this) && WatchActions.mac(this) != null) WatchActions.startWatch(this)
        autoSync()
    }

    /**
     * Uygulama açılınca, saat zaten bağlıysa ve son senkron 5 dakikadan eskiyse kendiliğinden senkronlar.
     * Bağlantı yeni kuruluyorsa WatchClient bağlanınca zaten senkronlar.
     */
    private fun autoSync() {
        if (syncing || WatchBus.client?.isReady != true) return
        if (System.currentTimeMillis() - prefs.getLong("last_sync", 0L) < AUTO_SYNC_MIN_AGE_MS) return
        beginSync(manual = false)
    }

    override fun onStop() {
        WatchBus.listeners -= this
        WatchBus.screenStopped(this)
        super.onStop()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (WatchActions.hasPermissions(this)) WatchActions.startWatch(this)
        else onStatus("Bluetooth izni verilmedi")
    }

    // ---- çizim ----

    private fun render() {
        screen.right.text = "Bugün, " + SimpleDateFormat("d MMMM", tr).format(Date())
        root.removeAllViews()
        root.addView(statusCard(), lp())
        val v = Vitals(this, store)

        root.addView(bpTile(v), lp())
        pairRow(listOf(Metric.HEART, Metric.SPO2), v)
        root.addView(sleepTile(), lp())
        val small = listOf(Metric.STEPS, Metric.TEMP, Metric.HRV, Metric.RESP, Metric.SUGAR)
            .filter { it == Metric.STEPS || v.hasData(it) }
        small.chunked(2).forEach { pairRow(it, v) }
        refreshStatus()
    }

    private fun lp() = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = gap }

    private fun pairRow(ms: List<Metric>, v: Vitals) {
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            ms.forEachIndexed { i, m ->
                addView(simpleTile(m, v), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { if (i > 0) leftMargin = gap })
            }
            if (ms.size == 1) addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = gap })
        }, lp())
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this@MainActivity, 12)
        setPadding(p, p, p, p)
        background = GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = Ui.dp(this@MainActivity, 12).toFloat() }
    }

    private fun statusCard(): View = card().apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(ImageView(this@MainActivity).apply {
            setImageResource(R.drawable.ic_launcher_foreground)
            background = GradientDrawable().apply { setColor(Ui.ACCENT); cornerRadius = Ui.dp(this@MainActivity, 14).toFloat() }
        }, LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 52), Ui.dp(this@MainActivity, 52)))
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@MainActivity, 12), 0, Ui.dp(this@MainActivity, 6), 0)
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                statusDot = View(this@MainActivity)
                addView(statusDot, LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 9), Ui.dp(this@MainActivity, 9)).apply {
                    rightMargin = Ui.dp(this@MainActivity, 6)
                })
                statusText = TextView(this@MainActivity).apply { textSize = 16f; setTextColor(Ui.TEXT); maxLines = 2 }
                addView(statusText)
            })
            statusSub = TextView(this@MainActivity).apply { textSize = 12.5f; setTextColor(Ui.MUTED) }
            addView(statusSub)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        syncPill = Shell.pill(this@MainActivity, "⟳ Senkron", Ui.ACCENT, Ui.ACCENT, 0xFFFFFFFF.toInt()).apply {
            setOnClickListener { startSync() }
        }
        addView(syncPill)
        setOnClickListener { Shell.go(this@MainActivity, Shell.Tab.WATCH) }
    }

    /** Bugünse yalnızca saat, değilse tarih ve saat. */
    private fun whenText(t: Long): String =
        if (Stats.dayStart(t) == Stats.dayStart(System.currentTimeMillis())) "bugün " + hourF.format(Date(t)) else dayTimeF.format(Date(t))

    /** Senkronu başlatır; bitene kadar düğme ve durum yazısı "senkronize ediliyor" gösterir. */
    private fun startSync() {
        if (syncing) return WatchActions.toast(this, "Senkron sürüyor…")
        if (WatchBus.client?.isReady != true) return WatchActions.toast(this, "Saat bağlı değil")
        beginSync(manual = true)
    }

    private fun beginSync(manual: Boolean) {
        this.manual = manual
        syncing = true
        refreshStatus()
        WatchActions.sync(this)
        handler.removeCallbacks(syncReset)
        handler.postDelayed(syncReset, 120_000)
    }

    private fun refreshStatus() {
        val ready = WatchBus.client?.isReady == true
        if (!ready) syncing = false
        statusText?.text = when { syncing -> "Senkronize ediliyor…"; ready -> "Saat bağlı"; else -> WatchBus.status }
        syncPill?.apply { text = if (syncing) "⟳ …" else "⟳ Senkron"; alpha = if (syncing) 0.6f else 1f }
        statusDot?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL; setColor(if (ready) 0xFF16A34A.toInt() else 0xFF9CA3AF.toInt())
        }
        val parts = mutableListOf<String>()
        WatchBus.lastInfo?.let { parts += "Pil %${it.batteryPercent}" }
        prefs.getLong("last_sync", 0L).takeIf { it > 0 }?.let { parts += "son senkron ${whenText(it).removePrefix("bugün ")}" }
        statusSub?.text = if (parts.isEmpty()) "Ayrıntı için dokunun" else parts.joinToString(" • ")
    }

    private fun iconOf(m: Metric) = when (m) {
        Metric.BP -> "♥"; Metric.HEART -> "♥"; Metric.SPO2 -> "O₂"; Metric.SLEEP -> "☾"; Metric.STEPS -> "↗"
        Metric.TEMP -> "°"; Metric.HRV -> "∿"; Metric.RESP -> "≈"; Metric.SUGAR -> "◆"
    }

    private fun shortTitle(m: Metric) = when (m) {
        Metric.SPO2 -> "Oksijen"; Metric.HRV -> "HRV"; Metric.SUGAR -> "Kan şekeri"; else -> m.title
    }

    private fun titleRow(m: Metric) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(TextView(this@MainActivity).apply {
            text = iconOf(m); textSize = 12f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (m == Metric.BP) Ui.ACCENT else m.color) }
        }, LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 26), Ui.dp(this@MainActivity, 26)))
        addView(TextView(this@MainActivity).apply {
            text = shortTitle(m); textSize = 14.5f; setTextColor(0xFF374151.toInt()); maxLines = 1
            setPadding(Ui.dp(this@MainActivity, 7), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(TextView(this@MainActivity).apply { text = "›"; textSize = 20f; setTextColor(0xFF9CA3AF.toInt()) })
    }

    private fun big(value: String, unit: String, size: Float = 34f) = TextView(this).apply {
        val sb = SpannableStringBuilder(value)
        if (unit.isNotEmpty()) {
            val s = sb.length
            sb.append("  ").append(unit)
            sb.setSpan(AbsoluteSizeSpan(13, true), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(Ui.MUTED), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        text = sb; textSize = size; setTextColor(Ui.TEXT); maxLines = 1
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }

    private fun sub(t: String) = TextView(this).apply { text = t; textSize = 12.5f; setTextColor(Ui.MUTED); maxLines = 2 }

    private fun open(m: Metric) = startActivity(Intent(this, MetricActivity::class.java).putExtra("metric", m.name))

    private fun simpleTile(m: Metric, v: Vitals): View = card().apply {
        val h = v.header(m, Span.SON)
        addView(titleRow(m))
        val unit = when (m) { Metric.SPO2 -> "%"; Metric.TEMP -> "°C"; Metric.RESP -> "/dk"; Metric.SUGAR -> "mg/dL"; Metric.HRV -> ""; else -> h.unit }
        val value = big(h.value, unit)
        addView(value)
        val s = sub(when {
            m == Metric.SUGAR -> "tahmini • " + h.sub.removePrefix("son ölçüm ")
            m == Metric.TEMP && h.sub.startsWith("son") -> "bilek • " + h.sub.removePrefix("son ölçüm ")
            else -> h.sub.removePrefix("son ölçüm ")
        })
        addView(s)
        if (m == Metric.HEART) { heartValue = value; heartSub = s }
        setOnClickListener { open(m) }
    }

    private fun chip(text: String, color: Int) = TextView(this).apply {
        this.text = text; textSize = 12f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, Typeface.BOLD); maxLines = 1
        setPadding(Ui.dp(this@MainActivity, 9), Ui.dp(this@MainActivity, 2), Ui.dp(this@MainActivity, 9), Ui.dp(this@MainActivity, 2))
        background = GradientDrawable().apply { setColor(color); cornerRadius = Ui.dp(this@MainActivity, 10).toFloat() }
    }

    /** Büyük değer solda, nabız sağda; sınıf etiketi ve zaman alt satırda (büyük yazı tipinde de sığsın). */
    private fun bpTile(v: Vitals): View = card().apply {
        addView(titleRow(Metric.BP))
        val last = v.bpAll().lastOrNull()
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM
            addView(big(last?.let { "${it.a}/${it.b}" } ?: "– –", "mmHg"), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (last != null && last.c > 0) addView(big("${last.c}", "nabız", 22f).apply { setPadding(0, 0, 0, Ui.dp(this@MainActivity, 4)) })
        })
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            if (last != null) {
                val c = BpClass.of(last.a, last.b)
                addView(chip(c.name, c.color), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = Ui.dp(this@MainActivity, 8) })
            }
            addView(sub(last?.let { "${whenText(it.time)} • ${if (it.d == 2) "manşonla" else "otomatik"}" } ?: "henüz ölçüm yok"),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = Ui.dp(this@MainActivity, 2) })
        setOnClickListener { open(Metric.BP) }
    }

    private fun sleepTile(): View = card().apply {
        addView(titleRow(Metric.SLEEP))
        val lastBlock = store.latest(H.SLEEP).firstOrNull()
        val n = lastBlock?.let { Stats.night(store, Stats.nightEnd(it.time)) }
        addView(big(n?.let { "${it.total / 3600} sa %02d dk".format(it.total / 60 % 60) } ?: "– –", ""))
        if (n != null && n.blocks.isNotEmpty()) {
            val from = n.blocks.minOf { it.time }; val to = n.blocks.maxOf { it.time + it.d * 1000L }
            addView(sub("${hourF.format(Date(from))} – ${hourF.format(Date(to))} • ${n.blocks.size} blok"))
        }
        if (n != null && n.total > 0) {
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                clipToOutline = true
                background = GradientDrawable().apply { cornerRadius = Ui.dp(this@MainActivity, 5).toFloat(); setColor(0xFFE5E7EB.toInt()) }
                listOf(n.deep to 0xFF1E3A8A.toInt(), n.light to 0xFF60A5FA.toInt(), n.rem to 0xFFA78BFA.toInt()).forEach { (sec, col) ->
                    if (sec > 0) addView(View(this@MainActivity).apply { setBackgroundColor(col) }, LinearLayout.LayoutParams(0, MATCH_PARENT, sec.toFloat()))
                }
            }, LinearLayout.LayoutParams(MATCH_PARENT, Ui.dp(this@MainActivity, 9)).apply { topMargin = Ui.dp(this@MainActivity, 8) })
            fun hm(s: Int) = "%d:%02d".format(s / 3600, s / 60 % 60)
            addView(sub("derin ${hm(n.deep)} • hafif ${hm(n.light)} • REM ${hm(n.rem)}").apply { setPadding(0, Ui.dp(this@MainActivity, 5), 0, 0) })
        } else addView(sub("henüz kayıt yok"))
        setOnClickListener { open(Metric.SLEEP) }
    }

    // ---- WatchClient.Listener (servisten, ana thread) ----

    override fun onStatus(text: String) {
        // Bağlanınca servis kendisi senkronlar; o sırada da "Senkronize ediliyor…" görünsün.
        if (text.startsWith("Senkronize") && !syncing) {
            syncing = true; manual = false
            handler.removeCallbacks(syncReset)
            handler.postDelayed(syncReset, 120_000)
        }
        refreshStatus()
    }
    override fun onReady() = refreshStatus()
    override fun onLog(text: String) = Unit

    override fun onPacket(packet: YcProtocol.Packet) {
        if (packet is YcProtocol.Packet.DeviceInfo) refreshStatus()
    }

    override fun onSyncDone(results: Map<YcProtocol.History, List<YcProtocol.Sample>>) {
        val mine = syncing && manual
        syncing = false; manual = false
        handler.removeCallbacks(syncReset)
        render()
        if (mine) WatchActions.toast(this, "Senkron tamamlandı: ${results.values.sumOf { it.size }} kayıt")
    }

    override fun onHeartRate(bpm: Int) {
        heartValue?.text = SpannableStringBuilder("$bpm").apply {
            val s = length; append("  atım/dk")
            setSpan(AbsoluteSizeSpan(13, true), s, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(Ui.MUTED), s, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        heartSub?.text = "şimdi (canlı)"
    }

    private companion object {
        const val AUTO_SYNC_MIN_AGE_MS = 5 * 60_000L
    }
}
