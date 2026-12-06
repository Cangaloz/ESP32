package tr.cenk.watchlink

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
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

/** Tek ekranlı, internet izni olmayan basit saat istemcisi. */
@SuppressLint("MissingPermission", "SetTextI18n")
class MainActivity : Activity(), WatchClient.Listener {

    private lateinit var client: WatchClient
    private lateinit var status: TextView
    private lateinit var info: TextView
    private lateinit var heart: TextView
    private lateinit var bp: TextView
    private lateinit var summary: TextView
    private val store by lazy { SampleStore(applicationContext) }
    private val hc by lazy { HealthConnectExporter(applicationContext) }
    private val scope = kotlinx.coroutines.MainScope()
    private val dateFmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
    private lateinit var log: TextView
    private lateinit var logScroll: ScrollView
    private val actionButtons = mutableListOf<Button>()
    private val prefs by lazy { getSharedPreferences("watch", MODE_PRIVATE) }
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        client = WatchClient(applicationContext, this)
        setContentView(buildUi())
        refreshSummary()
        if (hasPermissions()) autoConnect() else requestPermissions(requiredPermissions(), 1)
    }

    override fun onDestroy() {
        scope.cancel()
        client.disconnect()
        super.onDestroy()
    }

    // ---- izinler ----

    private fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun hasPermissions() = requiredPermissions().all {
        checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (hasPermissions()) autoConnect() else onStatus("Bluetooth izni verilmedi")
    }

    // ---- cihaz seçimi ----

    private fun adapter() = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter

    private fun autoConnect() {
        val mac = prefs.getString("mac", null)
        val dev = mac?.let { m -> adapter()?.bondedDevices?.firstOrNull { it.address == m } }
        if (dev != null) client.connect(dev) else pickDevice()
    }

    private fun pickDevice() {
        if (!hasPermissions()) { requestPermissions(requiredPermissions(), 1); return }
        val a = adapter()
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
                client.connect(devices[i])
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
        root.addView(status)
        root.addView(info)
        root.addView(heart)
        bp = TextView(this).apply { textSize = 16f; text = "Tansiyon: —" }
        root.addView(bp)
        summary = TextView(this).apply { textSize = 15f }
        root.addView(summary)

        fun row(vararg buttons: Pair<String, () -> Unit>, needsReady: Boolean) =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                buttons.forEach { (label, action) ->
                    val b = Button(this@MainActivity).apply {
                        text = label
                        isAllCaps = false
                        setOnClickListener { action() }
                        isEnabled = !needsReady
                    }
                    if (needsReady) actionButtons += b
                    addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                }
                root.addView(this)
            }

        row(
            "Saati bul" to { client.send(YcProtocol.findDevice(), "Saati bul") },
            "Saati ayarla" to { client.send(YcProtocol.setTime(), "Saat ayarı") },
            "Cihaz bilgisi" to { client.send(YcProtocol.deviceInfo(), "Cihaz bilgisi") },
            needsReady = true,
        )
        row(
            // Not: Bu saat telefondan ölçüm başlatmayı desteklemiyor (0x032F -> FC). Ölçüm saatin menüsünden yapılır.
            "Senkronize et" to { client.syncAll() },
            "Health Connect" to { connectHealth() },
            needsReady = true,
        )
        row(
            "Yeniden bağlan" to { autoConnect() },
            "Cihaz seç" to { pickDevice() },
            "Bağlantıyı kes" to { client.disconnect(); onStatus("Bağlantı kesildi"); setReady(false) },
            needsReady = false,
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

    private fun setReady(ready: Boolean) = actionButtons.forEach { it.isEnabled = ready }

    // ---- WatchClient.Listener (ana thread) ----

    override fun onStatus(text: String) {
        status.text = text
        if (!client.isReady) setReady(false)
        onLog(text)
    }

    override fun onReady() = setReady(true)

    override fun onLog(text: String) {
        log.append("${timeFmt.format(Date())} $text\n")
        logScroll.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    override fun onPacket(packet: YcProtocol.Packet) {
        when (packet) {
            is YcProtocol.Packet.DeviceInfo -> {
                val charging = if (packet.batteryState != 0) " (durum ${packet.batteryState})" else ""
                info.text = "Pil: %${packet.batteryPercent}$charging   Firmware: ${packet.firmware}"
            }
            is YcProtocol.Packet.Error ->
                onLog("Saat hatası 0x%04X: %s".format(packet.dataType, packet.meaning))
            is YcProtocol.Packet.Invalid -> onLog("Geçersiz paket: ${packet.reason}")
            is YcProtocol.Packet.MeasureResult ->
                if (packet.result != 1) bp.text = "Tansiyon: ölçüm ${packet.meaning}"
            else -> Unit
        }
    }

    override fun onSyncDone(results: Map<YcProtocol.History, List<YcProtocol.Sample>>) {
        val all = results.values.flatten()
        val added = store.insert(all)
        onLog("Senkron bitti: ${all.size} kayıt geldi, $added yeni (toplam ${store.count()})")
        results.forEach { (h, list) -> if (list.isNotEmpty()) onLog("  ${h.label}: ${list.size}") }
        refreshSummary()
        exportToHealth(all, quiet = true)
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
            if (hc.grantedAll()) exportToHealth(store.all(), quiet = false)
            else @Suppress("DEPRECATION") startActivityForResult(hcContract.createIntent(this@MainActivity, hc.permissions), hcRequest)
        }
    }

    @Deprecated("Activity API")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != hcRequest) return
        val granted = hcContract.parseResult(resultCode, data)
        onLog("Health Connect izinleri: ${granted.size}/${hc.permissions.size}")
        if (granted.isNotEmpty()) exportToHealth(store.all(), quiet = false)
    }

    private fun exportToHealth(samples: List<YcProtocol.Sample>, quiet: Boolean) {
        if (samples.isEmpty() || !hc.isAvailable()) return
        scope.launch {
            try {
                val n = hc.export(samples)
                if (n > 0 || !quiet) onLog("Health Connect'e $n kayıt yazıldı")
            } catch (e: Exception) {
                if (!quiet) onLog("Health Connect hatası: ${e.message}")
            }
        }
    }

    private fun refreshSummary() {
        store.latest(H.BLOOD).firstOrNull()?.let {
            val mode = if (it.d == 2) "manşon" else "normal"
            bp.text = "Tansiyon: ${it.a}/${it.b}  nabız ${it.c}  [$mode]  (${dateFmt.format(Date(it.time))})"
        }
        val startOfDay = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val steps = store.since(H.SPORT, startOfDay).sumOf { it.a }
        val lines = mutableListOf("Bugün adım: $steps")
        store.latest(H.SLEEP).firstOrNull()?.let {
            fun hm(sec: Int) = "%d sa %02d dk".format(sec / 3600, sec / 60 % 60)
            lines += "Son uyku (${dateFmt.format(Date(it.time))}): derin ${hm(it.a)}, hafif ${hm(it.b)}" +
                (if (it.c > 0) ", REM ${hm(it.c)}" else "")
        }
        store.latest(H.HEART).firstOrNull()?.let { lines += "Son nabız: ${it.a} (${dateFmt.format(Date(it.time))})" }
        store.latest(H.SPO2).firstOrNull()?.let { lines += "Son SpO2: %${it.a} (${dateFmt.format(Date(it.time))})" }
        store.latest(H.TEMP).firstOrNull()?.let { lines += "Son ateş: ${it.a}.${it.b} °C (${dateFmt.format(Date(it.time))})" }
        store.latest(H.RESP).firstOrNull()?.let { lines += "Son solunum: ${it.a}/dk (${dateFmt.format(Date(it.time))})" }
        store.latest(H.HRV).firstOrNull()?.let { lines += "Son HRV: ${it.a} (${dateFmt.format(Date(it.time))})" }
        summary.text = lines.joinToString("\n")
    }

    override fun onHeartRate(bpm: Int) {
        heart.text = "♥ $bpm"
    }
}
