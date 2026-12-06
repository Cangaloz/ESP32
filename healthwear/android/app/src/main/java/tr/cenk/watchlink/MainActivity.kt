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

/** Tek ekranlı, internet izni olmayan basit saat istemcisi. */
@SuppressLint("MissingPermission", "SetTextI18n")
class MainActivity : Activity(), WatchClient.Listener {

    private lateinit var client: WatchClient
    private lateinit var status: TextView
    private lateinit var info: TextView
    private lateinit var heart: TextView
    private lateinit var bp: TextView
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
        if (hasPermissions()) autoConnect() else requestPermissions(requiredPermissions(), 1)
    }

    override fun onDestroy() {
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
            "Tansiyon ölç" to {
                bp.text = "Tansiyon: ölçülüyor… (kolunuzu kalp hizasında, hareketsiz tutun)"
                client.send(YcProtocol.startMeasurement(true), "Tansiyon ölçümü başlat")
            },
            "Durdur" to { client.send(YcProtocol.startMeasurement(false), "Ölçümü durdur") },
            "Tansiyon geçmişi" to { client.requestBloodPressureHistory() },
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

    override fun onBloodPressure(records: List<YcProtocol.BpRecord>) {
        if (records.isEmpty()) { bp.text = "Tansiyon: kayıt yok"; return }
        val sorted = records.sortedBy { it.timeMillis }
        val last = sorted.last()
        bp.text = "Tansiyon: ${last.systolic}/${last.diastolic}  nabız ${last.heartRate}  (${dateFmt.format(Date(last.timeMillis))})"
        onLog("Tansiyon geçmişi (${records.size} kayıt):")
        sorted.takeLast(20).forEach {
            onLog("  ${dateFmt.format(Date(it.timeMillis))}  ${it.systolic}/${it.diastolic}  nabız ${it.heartRate}  [pompa=${it.inflated}]")
        }
    }

    override fun onHeartRate(bpm: Int) {
        heart.text = "♥ $bpm"
    }
}
