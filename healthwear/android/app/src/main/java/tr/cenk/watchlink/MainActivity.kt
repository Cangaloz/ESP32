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
import android.widget.Switch
import android.content.Intent
import android.provider.Settings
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
    private val notify by lazy { NotifyPrefs(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        client = WatchClient(applicationContext, this)
        WatchBus.client = client
        setContentView(buildUi())
        refreshSummary()
        if (hasPermissions()) autoConnect() else requestPermissions(requiredPermissions(), 1)
    }

    override fun onDestroy() {
        scope.cancel()
        if (WatchBus.client === client) WatchBus.client = null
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

        // ---- saate iletim: hepsi varsayılan KAPALI ----
        fun toggle(label: String, get: () -> Boolean, set: (Boolean) -> Unit, needsAccess: Boolean) =
            Switch(this).apply {
                text = label
                isChecked = get()
                setOnCheckedChangeListener { _, on ->
                    set(on)
                    onLog("$label: ${if (on) "AÇIK" else "KAPALI"}")
                    if (on && needsAccess && !NotifyForwarder.hasAccess(this@MainActivity)) askNotificationAccess()
                    pushNotifySetting()
                }
                root.addView(this)
            }
        toggle("SMS'leri saate ilet", { notify.sms }, { notify.sms = it }, true)
        toggle("Uygulama bildirimlerini (push) saate ilet", { notify.apps }, { notify.apps = it }, true)
        toggle("Gelen arama uyarısını saate ilet", { notify.calls }, { notify.calls = it }, true)
        row(
            "Test bildirimi" to { sendTestMessages() },
            needsReady = true,
        )
        row(
            "Bluetooth sesli görüşme (sistem ayarı)" to { openBluetoothCallSettings() },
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

    override fun onReady() {
        setReady(true)
        pushNotifySetting()
    }

    /** Saatin kendi bildirim anahtarlarını uygulamadaki seçimlerle eşitler. */
    private fun pushNotifySetting() {
        if (!client.isReady) return
        client.send(YcProtocol.notifySetting(notify.calls, notify.sms, notify.apps), "Bildirim ayarı")
    }

    /** Saatin hangi türleri gösterdiğini görmek için: 3 sn arayla tür 3, 10 (WhatsApp), 20 (diğer). */
    private fun sendTestMessages() {
        listOf(YcProtocol.MSG_OTHER, 10, YcProtocol.MSG_GENERIC).forEachIndexed { i, t ->
            logScroll.postDelayed({
                if (client.isReady) client.send(YcProtocol.message(t, "Test tür $t", "WatchLink deneme mesajı"), "Test tür $t")
            }, i * 3000L)
        }
    }

    private fun askNotificationAccess() {
        AlertDialog.Builder(this)
            .setTitle("Bildirim erişimi")
            .setMessage("SMS ve uygulama bildirimlerini saate iletebilmek için WatchLink'e bildirim erişimi verin. " +
                "Bildirimler yalnızca Bluetooth ile saate gider; internet izni yoktur.")
            .setPositiveButton("Ayarları aç") { _, _ ->
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun openBluetoothCallSettings() {
        AlertDialog.Builder(this)
            .setTitle("Bluetooth sesli görüşme")
            .setMessage("Saatle konuşma (hoparlör/mikrofon) klasik Bluetooth \"Telefon aramaları\" profiliyle çalışır. " +
                "Android bunu sıradan uygulamaların açıp kapatmasına izin vermiyor.\n\n" +
                "Kapatmak/açmak için: Bluetooth ayarları → saatin sesli görüşme adı (genelde \"…-CALL\" veya benzeri) → " +
                "⚙ → \"Telefon aramaları\" anahtarı. Eşleşmeyi tamamen kaldırırsanız saat arama yapamaz/cevaplayamaz.")
            .setPositiveButton("Bluetooth ayarlarını aç") { _, _ ->
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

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
        results[H.SLEEP]?.takeLast(6)?.forEach { b ->
            onLog("  uyku bloğu ${dateFmt.format(Date(b.time))} +${hm(b.d)}: derin ${hm(b.a)}, hafif ${hm(b.b)}, REM ${hm(b.c)}")
        }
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

    private fun hm(sec: Int) = "%d sa %02d dk".format(sec / 3600, sec / 60 % 60)

    /**
     * HealthWear gibi: bir günün uykusu = önceki gün 20:00 ile o gün 20:00 arasında başlayan tüm bloklar
     * (SleepUtil.isTodaySleep). Son bloğun düştüğü gün gösterilir.
     */
    private fun sleepSummary(): String? {
        val last = store.latest(H.SLEEP).firstOrNull() ?: return null
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = last.time }
        if (cal.get(java.util.Calendar.HOUR_OF_DAY) >= 20) cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
        cal.set(java.util.Calendar.HOUR_OF_DAY, 20); cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0); cal.set(java.util.Calendar.MILLISECOND, 0)
        val to = cal.timeInMillis
        val from = to - 24 * 3600_000L
        val blocks = store.between(H.SLEEP, from, to)
        val deep = blocks.sumOf { it.a }; val light = blocks.sumOf { it.b }; val rem = blocks.sumOf { it.c }
        val stages = store.between(H.SLEEP_STAGE, from, to)
        val awake = stages.filter { it.a == 4 }.sumOf { it.b }
        val nap = stages.filter { it.a == 5 }.sumOf { it.b }
        val day = SimpleDateFormat("dd.MM", Locale.getDefault()).format(Date(to))
        val times = blocks.joinToString(", ") { b ->
            "${timeOnly.format(Date(b.time))}–${timeOnly.format(Date(b.time + b.d * 1000L))}"
        }
        return buildString {
            // Saat/HealthWear gibi: her aşama dakikaya aşağı yuvarlanıp toplanır (cihazda 6 sa 59 dk ile doğrulandı).
            val total = (deep / 60 + light / 60 + rem / 60) * 60
            append("Uyku $day: toplam ${hm(total)} (${blocks.size} blok: $times)\n")
            append("  derin ${hm(deep)}, hafif ${hm(light)}, REM ${hm(rem)}")
            if (awake > 0) append(", uyanık ${hm(awake)}")
            if (nap > 0) append(", şekerleme ${hm(nap)}")
        }
    }

    private val timeOnly = SimpleDateFormat("HH:mm", Locale.getDefault())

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
        sleepSummary()?.let { lines += it }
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
