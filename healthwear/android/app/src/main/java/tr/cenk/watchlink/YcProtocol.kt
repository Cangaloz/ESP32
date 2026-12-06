package tr.cenk.watchlink

import java.util.Calendar
import java.util.UUID

/**
 * Yucheng (YCBT) saat protokolü.
 *
 * Çerçeve: [grup][anahtar][uzunluk LE16 = payload+6][payload][CRC16 LE]
 * CRC16: Nordic crc16_compute (CCITT, başlangıç 0xFFFF), başlık + payload üzerinden.
 * Saat üzerinde doğrulandı (findDevice, getDeviceInfo).
 */
object YcProtocol {
    val SERVICE: UUID = UUID.fromString("be940000-7333-be46-b7ae-689e71722bd5")
    /** Komut yazma + yanıt (INDICATE). */
    val CHAR_CMD: UUID = UUID.fromString("be940001-7333-be46-b7ae-689e71722bd5")
    /** Yanıt kanalı 2 (INDICATE). */
    val CHAR_IND: UUID = UUID.fromString("be940003-7333-be46-b7ae-689e71722bd5")
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    val HR_SERVICE: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
    val HR_MEASUREMENT: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")

    const val MTU = 185

    const val TYPE_SET_TIME = 0x0100
    const val TYPE_DEVICE_INFO = 0x0200
    const val TYPE_FIND_DEVICE = 0x0300
    /** AppControl/StartMeasurement: payload [1=başlat|0=durdur, tür (1=tansiyon)]. */
    const val TYPE_START_MEASURE = 0x032F
    /** Saat -> uygulama, DevControl/14: payload [tür, sonuç 1=başarılı 2=başarısız diğer=iptal]. Uygulama aynı tiple {0} ile onaylar. */
    const val TYPE_MEASURE_RESULT = 0x040E
    /** Health/HistoryBlood isteği; yanıt başlığı da bu tiple gelir. */
    const val TYPE_HISTORY_BLOOD = 0x0508
    /** Geçmiş veri blokları (Health/HistoryBloodAck). */
    const val TYPE_HISTORY_BLOOD_DATA = 0x0517
    /** Geçmiş aktarım sonu: [paket sayısı LE16][bayt LE16][CRC16 LE16]. Uygulama {0}=tamam / {4}=hata ile onaylar. */
    const val TYPE_HISTORY_END = 0x0580

    const val MEASURE_BLOOD_PRESSURE = 1

    /** Saatteki zaman damgaları 2000-01-01'den itibaren yerel saniye. */
    private const val EPOCH_2000 = 946684800L

    fun crc16(data: ByteArray, length: Int = data.size): Int {
        var crc = 0xFFFF
        for (i in 0 until length) {
            crc = ((crc ushr 8) or (crc shl 8)) and 0xFFFF
            crc = crc xor (data[i].toInt() and 0xFF)
            crc = crc xor ((crc and 0xFF) ushr 4)
            crc = crc xor ((crc shl 12) and 0xFFFF)
            crc = crc xor (((crc and 0xFF) shl 5) and 0xFFFF)
        }
        return crc
    }

    fun frame(dataType: Int, payload: ByteArray): ByteArray {
        val total = payload.size + 6
        val out = ByteArray(total)
        out[0] = (dataType shr 8).toByte()
        out[1] = dataType.toByte()
        out[2] = total.toByte()
        out[3] = (total shr 8).toByte()
        payload.copyInto(out, 4)
        val crc = crc16(out, total - 2)
        out[total - 2] = crc.toByte()
        out[total - 1] = (crc shr 8).toByte()
        return out
    }

    fun findDevice(): ByteArray = frame(TYPE_FIND_DEVICE, byteArrayOf(1, 5, 2))

    fun deviceInfo(): ByteArray = frame(TYPE_DEVICE_INFO, byteArrayOf(0x47, 0x43))

    fun startMeasurement(start: Boolean, type: Int = MEASURE_BLOOD_PRESSURE): ByteArray =
        frame(TYPE_START_MEASURE, byteArrayOf(if (start) 1 else 0, type.toByte()))

    fun ack(dataType: Int, code: Int = 0): ByteArray = frame(dataType, byteArrayOf(code.toByte()))

    fun requestBloodPressureHistory(): ByteArray = frame(TYPE_HISTORY_BLOOD, ByteArray(0))

    data class BpRecord(
        val timeMillis: Long,
        val systolic: Int,
        val diastolic: Int,
        val heartRate: Int,
        /** 1 = hava pompasıyla (manşonla) ölçülmüş. */
        val inflated: Int,
    )

    /** 8 baytlık kayıtlar: [zaman LE32][pompa][sistolik][diastolik][nabız]. */
    fun parseBpRecords(data: ByteArray, tzOffsetMillis: Long): List<BpRecord> {
        val out = mutableListOf<BpRecord>()
        var i = 0
        while (i + 8 <= data.size) {
            fun u(k: Int) = data[i + k].toLong() and 0xFF
            val secs = u(0) or (u(1) shl 8) or (u(2) shl 16) or (u(3) shl 24)
            out += BpRecord(
                timeMillis = (secs + EPOCH_2000) * 1000 - tzOffsetMillis,
                inflated = u(4).toInt(),
                systolic = u(5).toInt(),
                diastolic = u(6).toInt(),
                heartRate = u(7).toInt(),
            )
            i += 8
        }
        return out
    }

    /** Çok paketli geçmiş aktarımını birleştirir ve CRC'sini doğrular. */
    class HistoryAssembler {
        private val buf = java.io.ByteArrayOutputStream()
        fun reset() = buf.reset()
        fun add(payload: ByteArray) = buf.write(payload)
        /** Bitiş paketini doğrular; başarılıysa birleşik veriyi, değilse null döner. */
        fun finish(end: Packet.HistoryEnd): ByteArray? {
            val data = buf.toByteArray()
            buf.reset()
            return if (data.size == end.byteCount && crc16(data) == end.crc) data else null
        }
    }

    /** Haftanın günü: Pazartesi=0 ... Pazar=6. */
    fun setTime(cal: Calendar = Calendar.getInstance()): ByteArray {
        val year = cal.get(Calendar.YEAR)
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val payload = byteArrayOf(
            year.toByte(), (year shr 8).toByte(),
            (cal.get(Calendar.MONTH) + 1).toByte(),
            cal.get(Calendar.DAY_OF_MONTH).toByte(),
            cal.get(Calendar.HOUR_OF_DAY).toByte(),
            cal.get(Calendar.MINUTE).toByte(),
            cal.get(Calendar.SECOND).toByte(),
            (if (dow == Calendar.SUNDAY) 6 else dow - 2).toByte(),
        )
        return frame(TYPE_SET_TIME, payload)
    }

    sealed class Packet {
        data class DeviceInfo(
            val deviceId: Int,
            val firmware: String,
            val batteryState: Int,
            val batteryPercent: Int,
            val bleProtocol: String?,
        ) : Packet()

        data class Error(val dataType: Int, val code: Int) : Packet() {
            val meaning: String
                get() = when (code) {
                    0xFB -> "desteklenmeyen komut"
                    0xFC -> "desteklenmeyen anahtar"
                    0xFD -> "uzunluk hatası"
                    0xFE -> "veri hatası"
                    0xFF -> "CRC hatası"
                    else -> "bilinmeyen hata"
                }
        }

        data class MeasureResult(val type: Int, val result: Int) : Packet() {
            val meaning: String
                get() = when (result) {
                    1 -> "başarılı"
                    2 -> "başarısız"
                    else -> "iptal"
                }
        }

        /** Geçmiş isteğine yanıt başlığı; [hasData] false ise kayıt yok. */
        data class HistoryHeader(val dataType: Int, val hasData: Boolean, val records: Int) : Packet()
        data class HistoryData(val dataType: Int, val payload: ByteArray) : Packet()
        data class HistoryEnd(val packets: Int, val byteCount: Int, val crc: Int) : Packet()

        data class Ack(val dataType: Int, val payload: ByteArray) : Packet()
        data class Invalid(val reason: String) : Packet()
    }

    fun parse(raw: ByteArray): Packet {
        if (raw.size < 6) return Packet.Invalid("kısa paket (${raw.size} bayt)")
        val len = (raw[2].toInt() and 0xFF) or ((raw[3].toInt() and 0xFF) shl 8)
        if (len != raw.size) return Packet.Invalid("uzunluk $len, gelen ${raw.size}")
        val crc = (raw[len - 2].toInt() and 0xFF) or ((raw[len - 1].toInt() and 0xFF) shl 8)
        if (crc16(raw, len - 2) != crc) return Packet.Invalid("CRC uyuşmuyor")
        val type = ((raw[0].toInt() and 0xFF) shl 8) or (raw[1].toInt() and 0xFF)
        val p = raw.copyOfRange(4, len - 2)
        if (p.size == 1 && (p[0].toInt() and 0xF0) == 0xF0) {
            return Packet.Error(type, p[0].toInt() and 0xFF)
        }
        fun u16(i: Int) = (p[i].toInt() and 0xFF) or ((p[i + 1].toInt() and 0xFF) shl 8)
        when {
            type == TYPE_MEASURE_RESULT && p.size >= 2 ->
                return Packet.MeasureResult(p[0].toInt() and 0xFF, p[1].toInt() and 0xFF)
            type == TYPE_HISTORY_BLOOD ->
                return Packet.HistoryHeader(type, p.size > 9, if (p.size >= 2) u16(0) else 0)
            type == TYPE_HISTORY_BLOOD_DATA -> return Packet.HistoryData(type, p)
            type == TYPE_HISTORY_END && p.size >= 6 -> return Packet.HistoryEnd(u16(0), u16(2), u16(4))
        }
        if (type == TYPE_DEVICE_INFO && p.size >= 8) {
            fun u(i: Int) = p[i].toInt() and 0xFF
            return Packet.DeviceInfo(
                deviceId = u(0) or (u(1) shl 8),
                firmware = "%d.%02d".format(u(3), u(2)),
                batteryState = u(4),
                batteryPercent = u(5),
                bleProtocol = if (p.size >= 10) "${u(9)}.${u(8)}" else null,
            )
        }
        return Packet.Ack(type, p)
    }

    /** Standart Heart Rate Measurement (0x2A37). */
    fun parseHeartRate(v: ByteArray): Int? {
        if (v.isEmpty()) return null
        val flags = v[0].toInt()
        return if (flags and 0x01 == 0) {
            if (v.size < 2) null else v[1].toInt() and 0xFF
        } else {
            if (v.size < 3) null else (v[1].toInt() and 0xFF) or ((v[2].toInt() and 0xFF) shl 8)
        }
    }

    fun hex(b: ByteArray): String = b.joinToString(" ") { "%02X".format(it) }
}
