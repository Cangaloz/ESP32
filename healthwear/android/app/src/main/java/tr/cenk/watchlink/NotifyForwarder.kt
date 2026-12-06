package tr.cenk.watchlink

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Kullanıcı seçimleri. Hepsi varsayılan olarak KAPALI. */
class NotifyPrefs(context: Context) {
    private val p = context.getSharedPreferences("watch", Context.MODE_PRIVATE)
    var sms: Boolean
        get() = p.getBoolean("fwd_sms", false)
        set(v) = p.edit().putBoolean("fwd_sms", v).apply()
    var apps: Boolean
        get() = p.getBoolean("fwd_apps", false)
        set(v) = p.edit().putBoolean("fwd_apps", v).apply()
    var calls: Boolean
        get() = p.getBoolean("fwd_calls", false)
        set(v) = p.edit().putBoolean("fwd_calls", v).apply()

    val any get() = sms || apps || calls
}

/** Açık olan saat bağlantısı (MainActivity ayarlar). Uygulama kapalıyken iletim olmaz. */
object WatchBus {
    @Volatile var client: WatchClient? = null
}

/**
 * Telefondaki bildirimleri, kullanıcının açtığı türlere göre saate iletir.
 * SMS için SMS okuma izni istenmez: varsayılan SMS uygulamasının bildirimi kullanılır.
 */
class NotifyForwarder : NotificationListenerService() {

    private var lastKey = ""
    private var lastTime = 0L

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val client = WatchBus.client ?: return
        if (!client.isReady || sbn.packageName == packageName) return
        val prefs = NotifyPrefs(this)
        if (!prefs.any) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val isCall = n.category == Notification.CATEGORY_CALL
        if (!isCall && sbn.isOngoing) return // müzik, indirme vb.
        val isSms = sbn.packageName == Telephony.Sms.getDefaultSmsPackage(this)

        val type = when {
            isCall -> if (prefs.calls) YcProtocol.MSG_CALL else return
            isSms -> if (prefs.sms) YcProtocol.MSG_SMS else return
            else -> if (prefs.apps) YcProtocol.MSG_OTHER else return // tür 3 saatte doğrulandı (WhatsApp)
        }

        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT)
            ?: n.tickerText)?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) {
            client.note("Bildirim atlandı (boş metin): ${sbn.packageName}")
            return
        }

        // Aynı bildirim güncellenince tekrar tekrar titretmesin.
        val key = "${sbn.packageName}|$title|$text"
        val now = System.currentTimeMillis()
        if (key == lastKey && now - lastTime < 10_000) {
            client.note("Bildirim atlandı (tekrar): ${sbn.packageName}")
            return
        }
        lastKey = key; lastTime = now

        val label = if (type > YcProtocol.MSG_SMS) appLabel(sbn.packageName, n) else ""
        val shownTitle = if (label.isNotEmpty() && title.isNotEmpty()) "$label: $title" else label.ifEmpty { title }
        client.send(YcProtocol.message(type, shownTitle, text), "Bildirim → saat (${sbn.packageName}, tür $type)")
    }

    @Suppress("DEPRECATION")
    private fun appLabel(pkg: String, n: Notification): String = try {
        // Bildirim kendi uygulama bilgisini taşır; paket görünürlüğü izni gerekmez.
        val info = n.extras.getParcelable<android.content.pm.ApplicationInfo>("android.appInfo")
            ?: packageManager.getApplicationInfo(pkg, 0)
        packageManager.getApplicationLabel(info).toString()
    } catch (_: Exception) { "" }

    companion object {
        fun hasAccess(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(context, NotifyForwarder::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
