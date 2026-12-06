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
