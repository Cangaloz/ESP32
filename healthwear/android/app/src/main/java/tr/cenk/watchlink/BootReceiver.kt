package tr.cenk.watchlink

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Telefon açılınca, kullanıcı arka plan bağlantısını açık bıraktıysa servisi başlatır. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = context.getSharedPreferences("watch", Context.MODE_PRIVATE)
        if (prefs.getBoolean("background", true) && prefs.getString("mac", null) != null) {
            try { WatchService.start(context) } catch (_: Exception) { /* Android başlatmaya izin vermediyse uygulama açılınca başlar */ }
        }
    }
}
