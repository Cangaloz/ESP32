package tr.cenk.watchlink

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast

/** Ekranların ortak saat işlemleri: izinler, bağlanma, saat seçimi. */
@SuppressLint("MissingPermission")
object WatchActions {

    fun requiredPermissions(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= 31) {
            add(Manifest.permission.BLUETOOTH_CONNECT); add(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    /** Bildirim izni isteğe bağlı; yalnızca Bluetooth izinleri zorunlu. */
    fun hasPermissions(c: Context) = requiredPermissions()
        .filter { it != Manifest.permission.POST_NOTIFICATIONS }
        .all { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun prefs(c: Context) = c.getSharedPreferences("watch", Context.MODE_PRIVATE)

    fun mac(c: Context): String? = prefs(c).getString("mac", null)

    /** Kayıtlı saatin Bluetooth adı (izin yoksa veya bulunamazsa boş). */
    fun deviceName(c: Context): String? = try {
        mac(c)?.let { (c.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.getRemoteDevice(it)?.name }
    } catch (_: Exception) { null }

    /** Saat seçiliyse bağlantı servisini başlatır; değilse seçim ister. */
    fun startWatch(a: Activity) {
        if (!hasPermissions(a)) { a.requestPermissions(requiredPermissions(), 1); return }
        if (mac(a) == null) { pickDevice(a); return }
        val svc = WatchBus.service
        if (svc == null) WatchService.start(a) else if (svc.idle) svc.connectSaved(background = false)
    }

    /** Bağlantıyı baştan kurar (bağlıysa da). */
    fun reconnect(a: Activity) {
        if (!hasPermissions(a)) { a.requestPermissions(requiredPermissions(), 1); return }
        val svc = WatchBus.service
        if (svc == null) startWatch(a) else svc.connectSaved(background = false)
    }

    fun pickDevice(a: Activity) {
        if (!hasPermissions(a)) { a.requestPermissions(requiredPermissions(), 1); return }
        val ad = (a.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (ad == null || !ad.isEnabled) { toast(a, "Bluetooth kapalı"); return }
        val devices: List<BluetoothDevice> = ad.bondedDevices.toList()
        if (devices.isEmpty()) {
            toast(a, "Eşleşmiş cihaz yok. Saati önce Android Bluetooth ayarlarından eşleştirin.")
            return
        }
        val names = devices.map { "${it.name ?: "?"}\n${it.address}" }.toTypedArray()
        AlertDialog.Builder(a)
            .setTitle("Saati seçin (eşleşmiş cihazlar)")
            .setItems(names) { _, i ->
                prefs(a).edit().putString("mac", devices[i].address).apply()
                val svc = WatchBus.service
                if (svc != null) svc.connectSaved(background = false) else startWatch(a)
            }
            .show()
    }

    fun sync(a: Activity) {
        val c = WatchBus.client
        if (c == null || !c.isReady) toast(a, "Saat bağlı değil") else c.syncAll()
    }

    fun toast(c: Context, t: String) = Toast.makeText(c, t, Toast.LENGTH_SHORT).show()
}
