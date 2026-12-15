package tr.cenk.watchlink

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Servis ile ekranlar arasındaki bağ. Tüm çağrılar ana thread'de. */
object WatchBus {
    @Volatile var client: WatchClient? = null
    var service: WatchService? = null
    val listeners = LinkedHashSet<WatchClient.Listener>()
    val logLines = ArrayDeque<String>()
    var status = "Hazır"
    var lastInfo: YcProtocol.Packet.DeviceInfo? = null
    var lastHeart: Int? = null

    private var visible = 0
    private val handler = Handler(Looper.getMainLooper())

    fun screenStarted() { visible++ }

    /**
     * "Arka planda bağlı kal" kapalıysa, uygulamanın hiçbir ekranı görünmüyorsa servisi durdurur
     * (ekranlar arası geçişte durmasın diye kısa bir gecikmeyle).
     */
    fun screenStopped(context: Context) {
        visible = (visible - 1).coerceAtLeast(0)
        val app = context.applicationContext
        handler.postDelayed({
            val bg = app.getSharedPreferences("watch", Context.MODE_PRIVATE).getBoolean("background", true)
            if (visible == 0 && !bg && service != null) WatchService.stop(app)
        }, 2_000)
    }
}

/**
 * Saat bağlantısını uygulama kapalıyken de tutan ön plan servisi:
 * bağlantı koparsa Android'in arka plan bağlanmasıyla saati bekler, belli aralıklarla senkron yapar,
 * gelen kayıtları saklar ve Health Connect'e yazar.
 */
@SuppressLint("MissingPermission")
class WatchService : Service(), WatchClient.Listener {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var client: WatchClient
    private val store by lazy { SampleStore(applicationContext) }
    private val hc by lazy { HealthConnectExporter(applicationContext) }
    private val scope = MainScope()
    private val prefs by lazy { getSharedPreferences("watch", MODE_PRIVATE) }
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val shortFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private var lastSync = 0L
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        client = WatchClient(applicationContext, this)
        WatchBus.client = client
        WatchBus.service = this
        try {
            startInForeground("Başlatılıyor…")
        } catch (e: Exception) {
            // Android arka plandan ön plan servisi başlatmaya izin vermediyse: uygulama açılınca yeniden başlar.
            stopping = true
            stopSelf()
        }
    }

    /** Ne bağlı ne de bağlanmaya çalışıyor. */
    val idle get() = !client.isReady && !client.isConnecting

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopping = true; stopSelf(); return START_NOT_STICKY }
            ACTION_SYNC -> if (client.isReady) client.syncAll()
            else -> if (!stopping && idle) connectSaved(background = false)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        scope.cancel()
        client.disconnect()
        if (WatchBus.client === client) WatchBus.client = null
        if (WatchBus.service === this) WatchBus.service = null
        onStatus("Bağlantı kesildi (arka plan kapalı)")
        super.onDestroy()
    }

    fun connectSaved(background: Boolean) {
        val mac = prefs.getString("mac", null) ?: return onStatus("Saat seçilmedi")
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) {
            onStatus("Bluetooth kapalı; açılınca yeniden denenecek")
            main.postDelayed({ connectSaved(background = true) }, 60_000)
            return
        }
        val dev = adapter.bondedDevices.firstOrNull { it.address == mac }
            ?: return onStatus("Seçilen saat eşleşmiş cihazlarda yok")
        client.connect(dev, background)
    }

    // ---- periyodik senkron ----

    private val periodicSync = object : Runnable {
        override fun run() {
            if (client.isReady) client.syncAll()
            main.postDelayed(this, SYNC_INTERVAL_MS)
        }
    }

    // ---- WatchClient.Listener ----

    override fun onStatus(text: String) {
        WatchBus.status = text
        if (text.startsWith("Bağlantı koptu") && !stopping) {
            main.removeCallbacks(periodicSync)
            // Android saat yeniden menzile girince kendisi bağlar.
            main.postDelayed({ if (!client.isReady && !stopping) connectSaved(background = true) }, 3_000)
        }
        updateNotification()
        onLog(text)
        WatchBus.listeners.toList().forEach { it.onStatus(text) }
    }

    override fun onLog(text: String) {
        val line = "${timeFmt.format(Date())} $text"
        WatchBus.logLines.addLast(line)
        while (WatchBus.logLines.size > 400) WatchBus.logLines.removeFirst()
        WatchBus.listeners.toList().forEach { it.onLog(line) }
    }

    override fun onPacket(packet: YcProtocol.Packet) {
        if (packet is YcProtocol.Packet.DeviceInfo) WatchBus.lastInfo = packet
        WatchBus.listeners.toList().forEach { it.onPacket(packet) }
    }

    override fun onHeartRate(bpm: Int) {
        WatchBus.lastHeart = bpm
        WatchBus.listeners.toList().forEach { it.onHeartRate(bpm) }
    }

    override fun onReady() {
        main.removeCallbacks(periodicSync)
        main.postDelayed(periodicSync, SYNC_INTERVAL_MS)
        val n = NotifyPrefs(this)
        client.send(YcProtocol.notifySetting(n.calls, n.sms, n.apps), "Bildirim ayarı")
        updateNotification()
        WatchBus.listeners.toList().forEach { it.onReady() }
    }

    override fun onSyncDone(results: Map<YcProtocol.History, List<YcProtocol.Sample>>) {
        val all = results.values.flatten()
        val added = store.insert(all)
        lastSync = System.currentTimeMillis()
        prefs.edit().putLong("last_sync", lastSync).apply()
        onLog("Senkron bitti: ${all.size} kayıt geldi, $added yeni (toplam ${store.count()})")
        results.forEach { (h, list) -> if (list.isNotEmpty()) onLog("  ${h.label}: ${list.size}") }
        updateNotification()
        exportToHealth(all)
        WatchBus.listeners.toList().forEach { it.onSyncDone(results) }
    }

    fun exportToHealth(samples: List<YcProtocol.Sample>, quiet: Boolean = true) {
        if (samples.isEmpty() || !hc.isAvailable()) return
        scope.launch {
            try {
                val n = hc.export(samples)
                if (n > 0) prefs.edit().putLong("hc_last", System.currentTimeMillis()).putInt("hc_count", n).apply()
                if (n > 0 || !quiet) onLog("Health Connect'e $n kayıt yazıldı")
            } catch (e: Exception) {
                onLog("Health Connect hatası: ${e.message}")
            }
        }
    }

    // ---- bildirim ----

    private fun notificationText(): String {
        val sync = if (lastSync > 0) " • son senkron ${shortFmt.format(Date(lastSync))}" else ""
        return (if (client.isReady) "Saate bağlı" else WatchBus.status) + sync
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Saat bağlantısı", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "WatchLink'in saatle arka planda bağlı kaldığını gösterir"
                    setShowBadge(false)
                }
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("WatchLink")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun startInForeground(text: String) {
        val n = buildNotification(text)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(notificationText()))
    }

    companion object {
        private const val CHANNEL = "watch"
        private const val NOTIFICATION_ID = 1
        const val SYNC_INTERVAL_MS = 60 * 60_000L
        const val ACTION_STOP = "tr.cenk.watchlink.STOP"
        const val ACTION_SYNC = "tr.cenk.watchlink.SYNC"

        fun start(context: Context, action: String? = null) {
            val i = Intent(context, WatchService::class.java).setAction(action)
            context.startForegroundService(i)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, WatchService::class.java).setAction(ACTION_STOP))
        }
    }
}
