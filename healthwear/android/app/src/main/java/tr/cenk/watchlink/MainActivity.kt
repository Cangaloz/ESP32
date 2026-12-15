package tr.cenk.watchlink

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import tr.cenk.watchlink.YcProtocol.History as H

/**
 * Ana ekran. Saat bağlantısı WatchService'te durur; bu ekran yalnızca gösterir ve komut verir.
 * İnternet izni yoktur.
 */
@SuppressLint("MissingPermission", "SetTextI18n")
class MainActivity : Activity(), WatchClient.Listener {

    private lateinit var status: TextView
    private lateinit var info: TextView
    private lateinit var heart: TextView
    private lateinit var bp: TextView
    private lateinit var summary: TextView
    private lateinit var log: TextView
    private lateinit var logScroll: ScrollView
    private val store by lazy { SampleStore(applicationContext) }
    private val hc by lazy { HealthConnectExporter(applicationContext) }
    private val scope = kotlinx.coroutines.MainScope()
    private val dateFmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
    private val timeOnly = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val readyButtons = mutableListOf<Button>()
    private val prefs by lazy { getSharedPreferences("watch", MODE_PRIVATE) }

    private val client get() = WatchBus.client

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        if (hasPermissions()) startWatch() else requestPermissions(requiredPermissions(), 1)
    }

    override fun onStart() {
        super.onStart()
        WatchBus.listeners += this
        WatchBus.screenStarted()
        log.text = WatchBus.logLines.joinToString("\n", postfix = "\n")
        logScroll.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
        status.text = WatchBus.status
        WatchBus.lastInfo?.let { showInfo(it) }
        WatchBus.lastHeart?.let { heart.text = "♥ $it" }
        setReady(client?.isReady == true)
        refreshSummary()
        if (hasPermissions() && prefs.getString("mac", null) != null) startWatch()
    }

    override fun onStop() {
        WatchBus.listeners -= this
        WatchBus.screenStopped(this)
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    // ---- izinler ----

    private fun requiredPermissions(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= 31) {
            add(Manifest.permission.BLUETOOTH_CONNECT); add(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    /** Bildirim izni isteğe bağlı; yalnızca Bluetooth izinleri zorunlu. */
    private fun hasPermissions() = requiredPermissions()
        .filter { it != Manifest.permission.POST_NOTIFICATIONS }
        .all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (hasPermissions()) startWatch() else onStatus("Bluetooth izni verilmedi")
    }

    /**
     * Saat seçiliyse bağlantı servisini başlatır; değilse seçim ister.
     * "Arka planda bağlı kal" kapalıysa servis yalnızca bu ekran açıkken çalışır (onStop'ta durur).
     */
    private fun startWatch() {
        if (prefs.getString("mac", null) == null) { pickDevice(); return }
        val svc = WatchBus.service
        if (svc == null) WatchService.start(this) else if (svc.idle) svc.connectSaved(background = false)
    }

    // ---- cihaz seçimi ----

    private fun pickDevice() {
        if (!hasPermissions()) { requestPermissions(requiredPermissions(), 1); return }
        val a = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (a == null || !a.isEnabled) { onStatus("Bluetooth kapalı"); return }
        val devices: List<BluetoothDevice> = a.bondedDevices.toList()
        if (devices.isEmpty()) {
            onStatus("Eşleşmiş cihaz yok. Saati önce Android Bluetooth ayarlarından eşleştirin.")
            return
        }
        val names = devices.map { "${it.name ?: "?"}\n${it.address}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Saati seçin (eşleşmiş cihazlar)")
            .setItems(names) { _, i ->
                prefs.edit().putString("mac", devices[i].address).apply()
                val svc = WatchBus.service
                if (svc != null) svc.connectSaved(background = false) else startWatch()
            }
            .show()
    }

    // ---- arayüz ----

    private fun buildUi(): LinearLayout {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        status = TextView(this).apply { textSize = 18f; text = "Hazır" }
        info = TextView(this).apply { textSize = 16f; text = "Pil: —   Firmware: —" }
        heart = TextView(this).apply { textSize = 28f; text = "♥ —" }
        bp = TextView(this).apply { textSize = 16f; text = "Tansiyon: —" }
        summary = TextView(this).apply { textSize = 15f }
        listOf(status, info, heart, bp, summary).forEach { root.addView(it) }

        fun row(vararg buttons: Pair<String, () -> Unit>, needsReady: Boolean = false) =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                buttons.forEach { (label, action) ->
                    val b = Button(this@MainActivity).apply {
                        text = label
                        isAllCaps = false
                        setOnClickListener { action() }
                    }
                    if (needsReady) readyButtons += b
                    addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                }
                root.addView(this)
            }

        row(
            "Senkronize et" to { client?.syncAll() },
            "Saati bul" to { client?.send(YcProtocol.findDevice(), "Saati bul") },
            needsReady = true,
        )
        row(
            "Ölçümlerim" to { startActivity(Intent(this, ChartsActivity::class.java)) },
            "Ayarlar" to { startActivity(Intent(this, SettingsActivity::class.java)) },
            "Health Connect" to { connectHealth() },
        )
        row(
            "Bağlan" to { startWatch() },
            "Cihaz seç" to { pickDevice() },
        )

        log = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
        }
        logScroll = ScrollView(this).apply { addView(log) }
        root.addView(logScroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return root
    }

    private fun setReady(ready: Boolean) = readyButtons.forEach { it.isEnabled = ready }

    private fun showInfo(p: YcProtocol.Packet.DeviceInfo) {
        val charging = if (p.batteryState != 0) " (durum ${p.batteryState})" else ""
        info.text = "Pil: %${p.batteryPercent}$charging   Firmware: ${p.firmware}"
    }

    // ---- WatchClient.Listener (servisten, ana thread) ----

    override fun onStatus(text: String) {
        status.text = text
        setReady(client?.isReady == true)
    }

    override fun onReady() = setReady(true)

    override fun onLog(text: String) {
        log.append("$text\n")
        logScroll.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    override fun onPacket(packet: YcProtocol.Packet) {
        when (packet) {
            is YcProtocol.Packet.DeviceInfo -> showInfo(packet)
            is YcProtocol.Packet.MeasureResult ->
                if (packet.result != 1) bp.text = "Tansiyon: ölçüm ${packet.meaning}"
            else -> Unit
        }
    }

    override fun onSyncDone(results: Map<YcProtocol.History, List<YcProtocol.Sample>>) {
        results[H.SLEEP]?.takeLast(6)?.forEach { b ->
            onLog("  uyku bloğu ${dateFmt.format(Date(b.time))} +${Stats.hm(b.d)}: " +
                "derin ${Stats.hm(b.a)}, hafif ${Stats.hm(b.b)}, REM ${Stats.hm(b.c)}")
        }
        refreshSummary()
    }

    override fun onHeartRate(bpm: Int) {
        heart.text = "♥ $bpm"
    }

    // ---- Health Connect ----

    private val hcRequest = 2
    private val hcContract by lazy {
        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()
    }

    /** İzin yoksa ister, varsa tüm kayıtlı veriyi aktarır. */
    private fun connectHealth() {
        if (!hc.isAvailable()) {
            onLog("Health Connect bu telefonda yok veya güncel değil (Play Store'dan kurun/güncelleyin)")
            return
        }
        scope.launch {
            if (hc.grantedAll()) exportAll()
            else @Suppress("DEPRECATION") startActivityForResult(hcContract.createIntent(this@MainActivity, hc.permissions), hcRequest)
        }
    }

    @Deprecated("Activity API")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != hcRequest) return
        val granted = hcContract.parseResult(resultCode, data)
        onLog("Health Connect izinleri: ${granted.size}/${hc.permissions.size}")
        if (granted.isNotEmpty()) exportAll()
    }

    private fun exportAll() {
        scope.launch {
            try {
                onLog("Health Connect'e ${hc.export(store.all())} kayıt yazıldı")
            } catch (e: Exception) {
                onLog("Health Connect hatası: ${e.message}")
            }
        }
    }

    // ---- özet ----

    private fun sleepSummary(): String? {
        val last = store.latest(H.SLEEP).firstOrNull() ?: return null
        val n = Stats.night(store, Stats.nightEnd(last.time))
        val day = SimpleDateFormat("dd.MM", Locale.getDefault()).format(Date(n.end))
        val times = n.blocks.joinToString(", ") { b ->
            "${timeOnly.format(Date(b.time))}–${timeOnly.format(Date(b.time + b.d * 1000L))}"
        }
        return buildString {
            append("Uyku $day: toplam ${Stats.hm(n.total)} (${n.blocks.size} blok: $times)\n")
            append("  derin ${Stats.hm(n.deep)}, hafif ${Stats.hm(n.light)}, REM ${Stats.hm(n.rem)}")
            if (n.awake > 0) append(", uyanık ${Stats.hm(n.awake)}")
            if (n.nap > 0) append(", şekerleme ${Stats.hm(n.nap)}")
        }
    }

    private fun refreshSummary() {
        store.latest(H.BLOOD).firstOrNull()?.let {
            val mode = if (it.d == 2) "manşon" else "normal"
            bp.text = "Tansiyon: ${it.a}/${it.b}  nabız ${it.c}  [$mode]  (${dateFmt.format(Date(it.time))})"
        }
        val steps = store.since(H.SPORT, Stats.dayStart(System.currentTimeMillis())).sumOf { it.a }
        val lines = mutableListOf("Bugün adım: $steps")
        sleepSummary()?.let { lines += it }
        store.latest(H.HEART).firstOrNull()?.let { lines += "Son nabız: ${it.a} (${dateFmt.format(Date(it.time))})" }
        store.latest(H.SPO2).firstOrNull()?.let { lines += "Son SpO2: %${it.a} (${dateFmt.format(Date(it.time))})" }
        store.latest(H.TEMP).firstOrNull()?.let { lines += "Son ateş: ${it.a}.${it.b} °C (${dateFmt.format(Date(it.time))})" }
        store.latest(H.RESP).firstOrNull()?.let { lines += "Son solunum: ${it.a}/dk (${dateFmt.format(Date(it.time))})" }
        store.latest(H.HRV).firstOrNull()?.let { lines += "Son HRV: ${it.a} (${dateFmt.format(Date(it.time))})" }
        summary.text = lines.joinToString("\n")
    }
}
