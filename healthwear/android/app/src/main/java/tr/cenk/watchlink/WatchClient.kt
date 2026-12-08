package tr.cenk.watchlink

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.ArrayDeque

/**
 * Saate bağlanır ve doğrulanmış sırayı uygular:
 * bağlan -> MTU 185 -> servis keşfi -> be940003 indication -> be940001 indication
 * -> (varsa) Heart Rate notification -> saat ayarı -> cihaz bilgisi.
 *
 * GATT işlemleri tek tek kuyruktan yürütülür (Android aynı anda yalnızca birine izin verir).
 */
@SuppressLint("MissingPermission") // İzinler MainActivity'de bağlanmadan önce isteniyor.
class WatchClient(private val context: Context, private val listener: Listener) {

    interface Listener {
        fun onStatus(text: String)
        fun onLog(text: String)
        fun onPacket(packet: YcProtocol.Packet)
        fun onHeartRate(bpm: Int)
        fun onSyncDone(results: Map<YcProtocol.History, List<YcProtocol.Sample>>)
        fun onReady()
    }

    private val main = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private val ops = ArrayDeque<() -> Boolean>()
    private var busy = false
    var isReady = false
        private set
    /** Saat uygulama türüne göre bildirim simgesi destekliyor mu (0x0201); null = henüz bilinmiyor. */
    @Volatile var kindsPush: Boolean? = null
        private set

    /** Saatin bildirdiği özellikler (0x0201); null = henüz gelmedi. */
    @Volatile var features: YcProtocol.Packet.SupportFunction? = null
        private set

    fun note(text: String) = log(text)
    private val history = YcProtocol.HistoryAssembler()

    /** [background] true: Android saat menzile girince kendisi bağlar (bekleme süresi yok, pil dostu). */
    fun connect(device: BluetoothDevice, background: Boolean = false) {
        disconnect()
        ui { listener.onStatus(if (background) "Saat bekleniyor (otomatik bağlanacak)" else "Bağlanıyor: ${device.address}") }
        gatt = device.connectGatt(context, background, callback, BluetoothDevice.TRANSPORT_LE)
    }

    val isConnecting get() = gatt != null && !isReady

    fun disconnect() {
        isReady = false
        main.removeCallbacks(syncTimeout); syncing = null; syncQueue.clear()
        synchronized(ops) { ops.clear(); busy = false }
        gatt?.let { it.disconnect(); it.close() }
        gatt = null
    }

    fun send(frame: ByteArray, label: String) {
        val g = gatt ?: return log("Bağlı değil")
        val ch = g.getService(YcProtocol.SERVICE)?.getCharacteristic(YcProtocol.CHAR_CMD)
            ?: return log("be940001 bulunamadı")
        enqueue {
            log("→ $label: ${YcProtocol.hex(frame)}")
            write(g, ch, frame)
        }
    }

    // ---- kuyruk ----

    private fun enqueue(op: () -> Boolean) {
        synchronized(ops) { ops.add(op) }
        next()
    }

    private fun next() {
        val op: () -> Boolean
        synchronized(ops) {
            if (busy || ops.isEmpty()) return
            op = ops.poll()!!
            busy = true
        }
        if (!op()) {
            log("GATT işlemi başlatılamadı")
            done()
        }
    }

    private fun done() {
        synchronized(ops) { busy = false }
        next()
    }

    // ---- GATT yardımcıları (API 33 öncesi ve sonrası) ----

    @Suppress("DEPRECATION")
    private fun write(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray): Boolean {
        val type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(ch, value, type) == BluetoothGatt.GATT_SUCCESS
        } else {
            ch.writeType = type
            ch.value = value
            g.writeCharacteristic(ch)
        }
    }

    @Suppress("DEPRECATION")
    private fun enableCccd(g: BluetoothGatt, ch: BluetoothGattCharacteristic, indication: Boolean): Boolean {
        val d = ch.getDescriptor(YcProtocol.CCCD) ?: return false
        if (!g.setCharacteristicNotification(ch, true)) return false
        val v = if (indication) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(d, v) == BluetoothGatt.GATT_SUCCESS
        } else {
            d.value = v
            g.writeDescriptor(d)
        }
    }

    private fun setup(g: BluetoothGatt) {
        val yc = g.getService(YcProtocol.SERVICE)
        if (yc == null) {
            ui { listener.onStatus("be940000 servisi yok — desteklenmeyen saat?") }
            return
        }
        yc.getCharacteristic(YcProtocol.CHAR_IND)?.let { ch ->
            enqueue { log("be940003 indication açılıyor"); enableCccd(g, ch, true) }
        }
        yc.getCharacteristic(YcProtocol.CHAR_CMD)?.let { ch ->
            enqueue { log("be940001 indication açılıyor"); enableCccd(g, ch, true) }
        }
        g.getService(YcProtocol.HR_SERVICE)?.getCharacteristic(YcProtocol.HR_MEASUREMENT)?.let { ch ->
            enqueue { log("Nabız bildirimi açılıyor"); enableCccd(g, ch, false) }
        }
        enqueue {
            // GATT işlemi değil: durumu güncelle ve kuyruğu bir sonraki adımda serbest bırak.
            isReady = true
            ui { listener.onStatus("Bağlı"); listener.onReady() }
            main.post { done() }
            true
        }
        send(YcProtocol.setTime(), "Saat ayarı")
        send(YcProtocol.deviceInfo(), "Cihaz bilgisi")
        send(YcProtocol.supportFunction(), "Özellik listesi")
        main.postDelayed({ if (isReady) syncAll() }, 1500)
    }

    private fun handleValue(uuid: java.util.UUID, value: ByteArray) {
        when (uuid) {
            YcProtocol.HR_MEASUREMENT ->
                YcProtocol.parseHeartRate(value)?.let { bpm -> ui { listener.onHeartRate(bpm) } }
            YcProtocol.CHAR_CMD, YcProtocol.CHAR_IND -> {
                log("← ${YcProtocol.hex(value)}")
                val p = YcProtocol.parse(value)
                // Senkron durumu yalnızca ana thread'de değişir; paket sırası korunur.
                main.post { handleProtocol(p); listener.onPacket(p) }
            }
            else -> log("← $uuid: ${YcProtocol.hex(value)}")
        }
    }

    // ---- geçmiş senkronu: türler sırayla, biri bitmeden diğeri istenmez ----

    private val syncQueue = ArrayDeque<YcProtocol.History>()
    private var syncing: YcProtocol.History? = null
    private val syncResults = mutableMapOf<YcProtocol.History, List<YcProtocol.Sample>>()
    private val syncTimeout = Runnable {
        syncing?.let { log("${it.label}: yanıt yok (zaman aşımı), atlanıyor") }
        nextHistory()
    }

    fun syncAll(kinds: List<YcProtocol.History> = YcProtocol.History.syncOrder) {
        if (syncing != null) return log("Senkron zaten sürüyor")
        syncQueue.clear(); syncQueue.addAll(kinds); syncResults.clear()
        ui { listener.onStatus("Senkronize ediliyor…") }
        nextHistory()
    }

    private fun nextHistory() {
        main.removeCallbacks(syncTimeout)
        val h = syncQueue.poll()
        syncing = h
        if (h == null) {
            val res = syncResults.toMap()
            ui { listener.onSyncDone(res); listener.onStatus("Bağlı") }
            return
        }
        history.reset()
        send(YcProtocol.requestHistory(h), "${h.label} geçmişi isteği")
        main.postDelayed(syncTimeout, 15_000)
    }

    private fun tz() = java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()).toLong()

    /** Saatin beklediği onaylar ve çok paketli geçmiş aktarımı. */
    private fun handleProtocol(p: YcProtocol.Packet) {
        when (p) {
            is YcProtocol.Packet.SupportFunction -> {
                kindsPush = p.kindsPush
                features = p
                log("Özellikler: alarm=${p.alarmCount}, hareketsizlik=${p.sedentary}, rahatsız etmeyin=${p.dnd}, " +
                    "bilek=${p.raiseScreen}, bildirim=${p.information}")
                log("Özellik baytları: ${p.raw}")
            }
            is YcProtocol.Packet.MeasureResult -> {
                send(YcProtocol.ack(YcProtocol.TYPE_MEASURE_RESULT), "Ölçüm sonucu onayı")
                log("Ölçüm bitti: ${p.meaning}")
                if (p.result == 1) syncAll(listOf(YcProtocol.History.BLOOD))
            }
            is YcProtocol.Packet.HistoryHeader -> {
                history.reset()
                val h = YcProtocol.History.byRequest(p.dataType)
                if (!p.hasData) {
                    log("${h?.label} geçmişi boş")
                    if (h != null && h == syncing) nextHistory()
                } else {
                    log("${h?.label} geçmişi: ${p.records} kayıt geliyor")
                    main.removeCallbacks(syncTimeout)
                    main.postDelayed(syncTimeout, 60_000)
                }
            }
            is YcProtocol.Packet.HistoryData -> history.add(p.payload)
            is YcProtocol.Packet.Error -> {
                val h = syncing
                if (h != null && p.dataType == h.requestType) {
                    log("${h.label}: saat desteklemiyor (${p.meaning}), atlanıyor")
                    nextHistory()
                }
            }
            is YcProtocol.Packet.HistoryEnd -> {
                val h = syncing
                if (h == null) {
                    // Senkron dışında gelen (tekrarlanan) bitiş: sadece onayla, döngüye girme.
                    history.reset()
                    send(YcProtocol.ack(YcProtocol.TYPE_HISTORY_END, 0), "Bitiş onayı (senkron dışı)")
                    return
                }
                val data = history.finish(p)
                if (data == null) {
                    send(YcProtocol.ack(YcProtocol.TYPE_HISTORY_END, 4), "Geçmiş hatalı (CRC)")
                } else {
                    send(YcProtocol.ack(YcProtocol.TYPE_HISTORY_END, 0), "Geçmiş alındı onayı")
                    if (h != null) YcProtocol.parseHistory(h, data, tz()).groupBy { it.kind }
                        .forEach { (k, v) -> syncResults[k] = v }
                }
                nextHistory()
            }
            else -> Unit
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                log("Bağlandı (status=$status), MTU ${YcProtocol.MTU} isteniyor")
                if (!g.requestMtu(YcProtocol.MTU)) g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                isReady = false
                main.post { main.removeCallbacks(syncTimeout); syncing = null; syncQueue.clear() }
                synchronized(ops) { ops.clear(); busy = false }
                ui { listener.onStatus("Bağlantı koptu (status=$status)") }
                g.close()
                if (gatt === g) gatt = null
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            log("MTU=$mtu (status=$status)")
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            log("Servisler bulundu (status=$status)")
            setup(g)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) log("Descriptor yazma hatası: $status")
            done()
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) log("Yazma hatası: $status")
            done()
        }

        // API 33+
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            handleValue(ch.uuid, value)
        }

        // API 26-32
        @Deprecated("API 33 öncesi")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            handleValue(ch.uuid, ch.value ?: return)
        }
    }

    private fun log(t: String) = ui { listener.onLog(t) }
    private fun ui(block: () -> Unit) {
        main.post(block)
    }
}
