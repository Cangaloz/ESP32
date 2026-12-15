package tr.cenk.watchlink

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Saat sekmesi: bağlantı, pil, senkron, saati bulma, saat seçimi, Health Connect ve bağlantı kaydı. */
@SuppressLint("SetTextI18n")
class WatchActivity : Activity(), WatchClient.Listener {

    private val store by lazy { SampleStore(applicationContext) }
    private val hc by lazy { HealthConnectExporter(applicationContext) }
    private val prefs by lazy { getSharedPreferences("watch", MODE_PRIVATE) }
    private val scope = kotlinx.coroutines.MainScope()
    private val tr = Locale.forLanguageTag("tr")
    private lateinit var root: LinearLayout
    private val gap by lazy { Ui.dp(this, 10) }
    private var fullLog = false

    private lateinit var status: TextView
    private lateinit var dot: View
    private lateinit var idText: TextView
    private lateinit var battery: TextView
    private lateinit var firmware: TextView
    private lateinit var lastSync: TextView
    private lateinit var hcSub: TextView
    private lateinit var log: TextView
    private lateinit var logToggle: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = Shell.screen(this, "Saat", Shell.Tab.WATCH).content
        build()
    }

    override fun onStart() {
        super.onStart()
        WatchBus.listeners += this
        WatchBus.screenStarted()
        refresh()
    }

    override fun onStop() {
        WatchBus.listeners -= this
        WatchBus.screenStopped(this)
        super.onStop()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (WatchActions.hasPermissions(this)) WatchActions.startWatch(this)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this@WatchActivity, 14)
        setPadding(p, p, p, p)
        background = GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = Ui.dp(this@WatchActivity, 12).toFloat() }
    }

    private fun lp() = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = gap }

    private fun stat(label: String): Pair<View, TextView> {
        val v = TextView(this).apply { textSize = 22f; setTextColor(Ui.TEXT); gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            addView(v)
            addView(TextView(this@WatchActivity).apply { text = label; textSize = 12f; setTextColor(Ui.MUTED); gravity = Gravity.CENTER })
        } to v
    }

    private fun build() {
        root.addView(card().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(ImageView(this@WatchActivity).apply {
                setImageResource(R.drawable.ic_launcher_foreground)
                background = GradientDrawable().apply { setColor(Ui.ACCENT); cornerRadius = Ui.dp(this@WatchActivity, 22).toFloat() }
            }, LinearLayout.LayoutParams(Ui.dp(this@WatchActivity, 84), Ui.dp(this@WatchActivity, 84)))
            addView(LinearLayout(this@WatchActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                dot = View(this@WatchActivity)
                addView(dot, LinearLayout.LayoutParams(Ui.dp(this@WatchActivity, 10), Ui.dp(this@WatchActivity, 10)).apply { rightMargin = Ui.dp(this@WatchActivity, 6) })
                status = TextView(this@WatchActivity).apply { textSize = 18f; setTextColor(Ui.TEXT) }
                addView(status)
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = Ui.dp(this@WatchActivity, 8) })
            idText = TextView(this@WatchActivity).apply { textSize = 12.5f; setTextColor(Ui.MUTED); gravity = Gravity.CENTER }
            addView(idText)
            addView(LinearLayout(this@WatchActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                val (b, bt) = stat("pil"); battery = bt
                val (f, ft) = stat("yazılım"); firmware = ft
                val (s, st) = stat("son senkron"); lastSync = st
                listOf(b, f, s).forEach { addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = Ui.dp(this@WatchActivity, 12) })
            addView(LinearLayout(this@WatchActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                addView(Shell.pill(this@WatchActivity, "⟳ Senkronize et", Ui.ACCENT, Ui.ACCENT, 0xFFFFFFFF.toInt(), 15f).apply {
                    setOnClickListener { WatchActions.sync(this@WatchActivity) }
                })
                addView(Shell.pill(this@WatchActivity, "Saati bul", 0xFFFFFFFF.toInt(), Ui.ACCENT, Ui.ACCENT, 15f).apply {
                    setOnClickListener {
                        val c = WatchBus.client
                        if (c == null || !c.isReady) WatchActions.toast(this@WatchActivity, "Saat bağlı değil")
                        else c.send(YcProtocol.findDevice(), "Saati bul")
                    }
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = Ui.dp(this@WatchActivity, 10) })
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = Ui.dp(this@WatchActivity, 14) })
        }, lp())

        root.addView(card().apply {
            setPadding(Ui.dp(this@WatchActivity, 14), Ui.dp(this@WatchActivity, 2), Ui.dp(this@WatchActivity, 14), Ui.dp(this@WatchActivity, 2))
            addView(row("Yeniden bağlan", null, "›") { WatchActions.reconnect(this@WatchActivity) })
            addView(divider())
            addView(row("Başka saat seç", "Eşleşmiş Bluetooth cihazlarından", "›") { WatchActions.pickDevice(this@WatchActivity) })
            addView(divider())
            hcSub = TextView(this@WatchActivity)
            addView(row("Health Connect", "", "Aktar ›", hcSub) { connectHealth() })
        }, lp())

        root.addView(card().apply {
            addView(LinearLayout(this@WatchActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@WatchActivity).apply {
                    text = "Bağlantı kaydı"; textSize = 15f; setTextColor(Ui.TEXT); setTypeface(typeface, Typeface.BOLD)
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                logToggle = TextView(this@WatchActivity).apply {
                    textSize = 14f; setTextColor(Ui.ACCENT)
                    setOnClickListener { fullLog = !fullLog; refreshLog() }
                }
                addView(logToggle)
            })
            log = TextView(this@WatchActivity).apply {
                typeface = Typeface.MONOSPACE; textSize = 11f; setTextColor(0xFF374151.toInt()); setTextIsSelectable(true)
                val p = Ui.dp(this@WatchActivity, 8); setPadding(p, p, p, p)
                background = GradientDrawable().apply { setColor(0xFFF8FAFC.toInt()); cornerRadius = Ui.dp(this@WatchActivity, 8).toFloat() }
            }
            addView(log, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = Ui.dp(this@WatchActivity, 8) })
        }, lp())
    }

    private fun divider() = View(this).apply { setBackgroundColor(0xFFF1F3F6.toInt()) }.also {
        it.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, Ui.dp(this, 1))
    }

    private fun row(title: String, subText: String?, end: String, subView: TextView? = null, action: () -> Unit) =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, Ui.dp(this@WatchActivity, 14), 0, Ui.dp(this@WatchActivity, 14))
            addView(LinearLayout(this@WatchActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@WatchActivity).apply { text = title; textSize = 16f; setTextColor(Ui.TEXT) })
                val s = subView ?: subText?.let { TextView(this@WatchActivity).apply { text = it } }
                s?.apply { textSize = 12.5f; setTextColor(Ui.MUTED) }?.let { addView(it) }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(TextView(this@WatchActivity).apply { text = end; textSize = 15f; setTextColor(Ui.MUTED) })
            setOnClickListener { action() }
        }

    private fun whenText(t: Long): String =
        if (Stats.dayStart(t) == Stats.dayStart(System.currentTimeMillis())) SimpleDateFormat("HH:mm", tr).format(Date(t))
        else SimpleDateFormat("dd.MM HH:mm", tr).format(Date(t))

    private fun refresh() {
        val ready = WatchBus.client?.isReady == true
        status.text = if (ready) "Bağlı" else WatchBus.status
        dot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (ready) 0xFF16A34A.toInt() else 0xFF9CA3AF.toInt()) }
        val mac = WatchActions.mac(this)
        idText.text = when {
            mac == null -> "Saat seçilmedi"
            else -> listOfNotNull(WatchActions.deviceName(this), mac).joinToString(" • ")
        }
        val info = WatchBus.lastInfo
        battery.text = info?.let { "%${it.batteryPercent}" } ?: "–"
        firmware.text = info?.firmware?.takeIf { it.isNotBlank() } ?: "–"
        lastSync.text = prefs.getLong("last_sync", 0L).takeIf { it > 0 }?.let { whenText(it) } ?: "–"
        val hcLast = prefs.getLong("hc_last", 0L)
        hcSub.text = if (hcLast > 0) "son aktarım ${whenText(hcLast)} • ${prefs.getInt("hc_count", 0)} kayıt"
        else "Ölçümleri telefonun sağlık verilerine yazar"
        refreshLog()
    }

    private fun refreshLog() {
        val lines = WatchBus.logLines.toList()
        log.text = (if (fullLog) lines else lines.takeLast(4)).joinToString("\n").ifEmpty { "Henüz kayıt yok" }
        logToggle.text = if (fullLog) "Kısalt ‹" else "Tümü (${lines.size}) ›"
    }

    // ---- Health Connect ----

    private val hcRequest = 2
    private val hcContract by lazy {
        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()
    }

    /** İzin yoksa ister, varsa tüm kayıtlı veriyi aktarır. */
    private fun connectHealth() {
        if (!hc.isAvailable()) {
            WatchActions.toast(this, "Health Connect bu telefonda yok veya güncel değil")
            return
        }
        scope.launch {
            if (hc.grantedAll()) exportAll()
            else @Suppress("DEPRECATION") startActivityForResult(hcContract.createIntent(this@WatchActivity, hc.permissions), hcRequest)
        }
    }

    @Deprecated("Activity API")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != hcRequest) return
        val granted = hcContract.parseResult(resultCode, data)
        WatchActions.toast(this, "Health Connect izinleri: ${granted.size}/${hc.permissions.size}")
        if (granted.isNotEmpty()) exportAll()
    }

    private fun exportAll() {
        scope.launch {
            try {
                val n = hc.export(store.all())
                prefs.edit().putLong("hc_last", System.currentTimeMillis()).putInt("hc_count", n).apply()
                WatchActions.toast(this@WatchActivity, "Health Connect'e $n kayıt yazıldı")
                refresh()
            } catch (e: Exception) {
                WatchActions.toast(this@WatchActivity, "Health Connect hatası: ${e.message}")
            }
        }
    }

    // ---- WatchClient.Listener ----

    override fun onStatus(text: String) = refresh()
    override fun onReady() = refresh()
    override fun onLog(text: String) = refreshLog()
    override fun onPacket(packet: YcProtocol.Packet) { if (packet is YcProtocol.Packet.DeviceInfo) refresh() }
    override fun onSyncDone(results: Map<YcProtocol.History, List<YcProtocol.Sample>>) = refresh()
    override fun onHeartRate(bpm: Int) = Unit
}
