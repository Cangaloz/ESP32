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
    /** Özellik listesi (YCBTClient.getDeviceSupportFunction): istek {0x47, 0x46}. */
    const val TYPE_SUPPORT_FUNCTION = 0x0201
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

    /** Geçmiş türleri: istek tipi (yanıt başlığı da bu tiple gelir) ve veri bloğu tipi. */
    /**
     * Geçmiş türleri. [requestType] >= 0 olanlar saatten istenir (yanıt başlığı da bu tiple gelir),
     * diğerleri yalnızca saklama türüdür (ALL kaydından türetilir).
     * HealthWear de SpO2/ateşi ayrı istemez, ALL (0x0509) içinden alır (DataSyncUtils.syncData).
     */
    enum class History(val requestType: Int, val dataType: Int, val label: String) {
        SPORT(0x0502, 0x0511, "adım"),
        SLEEP(0x0504, 0x0513, "uyku"),
        HEART(0x0506, 0x0515, "nabız"),
        BLOOD(0x0508, 0x0517, "tansiyon"),
        ALL(0x0509, 0x0518, "tüm veriler"),
        SPO2(-1, -1, "SpO2"),
        TEMP(-1, -1, "ateş"),
        RESP(-1, -1, "solunum"),
        HRV(-1, -1, "HRV"),
        SUGAR(-1, -1, "kan şekeri (ham)"),
        /** Uyku dilimi: a = tür (1 derin, 2 hafif, 3 REM, 4 uyanık, 5 şekerleme), b = süre (sn). */
        SLEEP_STAGE(-1, -1, "uyku dilimi");

        val requestable get() = requestType >= 0

        companion object {
            val syncOrder get() = entries.filter { it.requestable }
            fun byRequest(t: Int) = entries.firstOrNull { it.requestable && it.requestType == t }
            fun byData(t: Int) = entries.firstOrNull { it.requestable && it.dataType == t }
        }
    }

    fun requestHistory(h: History): ByteArray = frame(h.requestType, ByteArray(0))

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

    // ---- alarm ve hatırlatıcılar (HealthWear YCBTClient.setting* komutlarından) ----

    const val TYPE_ALARM = 0x0101
    const val TYPE_SEDENTARY = 0x0105
    const val TYPE_DND = 0x010F
    const val TYPE_RAISE_SCREEN = 0x0113

    /** Gün maskesi: bit0 Pazartesi … bit6 Pazar; bit7 = açık. */
    fun dayMask(days: BooleanArray, enabled: Boolean): Int {
        var m = if (enabled) 0x80 else 0
        for (i in 0 until 7) if (days.getOrElse(i) { false }) m = m or (1 shl i)
        return m
    }

    data class Alarm(val type: Int, val hour: Int, val minute: Int, val mask: Int, val snooze: Int) {
        val enabled get() = mask and 0x80 != 0
        fun day(i: Int) = mask and (1 shl i) != 0
    }

    fun alarmList(): ByteArray = frame(TYPE_ALARM, byteArrayOf(0))
    fun alarmAdd(hour: Int, minute: Int, mask: Int): ByteArray =
        frame(TYPE_ALARM, byteArrayOf(1, 0, hour.toByte(), minute.toByte(), mask.toByte(), 0))
    fun alarmDelete(hour: Int, minute: Int): ByteArray =
        frame(TYPE_ALARM, byteArrayOf(2, hour.toByte(), minute.toByte()))
    /** HealthWear settingModfiyAlarm(eskiSaat, eskiDk, 1, yeniSaat, yeniDk, maske, 0). */
    fun alarmModify(oldHour: Int, oldMinute: Int, hour: Int, minute: Int, mask: Int): ByteArray =
        frame(TYPE_ALARM, byteArrayOf(3, oldHour.toByte(), oldMinute.toByte(), 1, hour.toByte(), minute.toByte(), mask.toByte(), 0))

    /** Hareketsizlik: sabah ve öğleden sonra aralıkları, dakika cinsinden sıklık, gün maskesi (bit7 açık). */
    fun sedentary(
        amStart: Int, amEnd: Int, pmStart: Int, pmEnd: Int, intervalMin: Int, mask: Int,
    ): ByteArray = frame(
        TYPE_SEDENTARY,
        byteArrayOf(
            (amStart / 60).toByte(), (amStart % 60).toByte(), (amEnd / 60).toByte(), (amEnd % 60).toByte(),
            (pmStart / 60).toByte(), (pmStart % 60).toByte(), (pmEnd / 60).toByte(), (pmEnd % 60).toByte(),
            intervalMin.toByte(), mask.toByte(),
        ),
    )

    /** Rahatsız etmeyin: [açık, başlangıç saat, dk, bitiş saat, dk]; saatler gün içi dakika. */
    fun doNotDisturb(on: Boolean, start: Int, end: Int): ByteArray = frame(
        TYPE_DND,
        byteArrayOf(if (on) 1 else 0, (start / 60).toByte(), (start % 60).toByte(), (end / 60).toByte(), (end % 60).toByte()),
    )

    fun raiseScreen(on: Boolean): ByteArray = frame(TYPE_RAISE_SCREEN, byteArrayOf(if (on) 1 else 0))

    // ---- bildirimler (HealthWear koddan çıkarıldı; saatte doğrulanmadı) ----

    /** Ayar 0x010A: [açık/kapalı, maske1, maske2, maske3, 7 x 0] (YCBTClient.settingNotify). */
    const val TYPE_NOTIFY_SETTING = 0x010A

    /** Uygulama -> saat mesaj: [tür, başlık UTF-8, 0, metin UTF-8, 0] (AppMessageControl). */
    const val TYPE_MESSAGE = 0x0308

    const val MSG_CALL = 0
    const val MSG_SMS = 1
    /** Tür ayrımı desteklemeyen saatlerde HealthWear 1'den büyük her türü 3'e çeviriyor. */
    const val MSG_OTHER = 3
    /** Tür ayrımı destekleyen saatlerde HealthWear'in "diğer" kodu. */
    const val MSG_GENERIC = 20

    fun supportFunction(): ByteArray = frame(TYPE_SUPPORT_FUNCTION, byteArrayOf(0x47, 0x46))

    /** HealthWear NotificationMonitor'daki paket -> tür tablosu (tür ayrımı destekleyen saatler için). */
    private val appTypes = mapOf(
        "com.google.android.gm" to 2, "com.android.email" to 2, "com.samsung.android.email.composer" to 2,
        "com.twitter.android" to 7, "com.facebook.katana" to 8, "com.facebook.orca" to 9,
        "com.whatsapp" to 10, "com.whatsapp.w4b" to 10, "com.linkedin.android" to 11,
        "com.instagram.android" to 12, "com.skype.raider" to 13, "jp.naver.line.android" to 14,
        "com.snapchat.android" to 15, "org.telegram.messenger" to 18, "com.viber.voip" to 19,
        "us.zoom.videomeetings" to 21, "com.zhiliaoapp.musically" to 22, "com.kakao.talk" to 23,
    )

    /** [kinds] null = bilinmiyor; o durumda da HealthWear tablosu kullanılır. */
    fun appMessageType(pkg: String, kinds: Boolean?): Int =
        if (kinds == false) MSG_OTHER else appTypes[pkg] ?: MSG_GENERIC

    /**
     * HealthWear'in 21 karakterlik anahtar dizisi: indeks 0 arama, 1 SMS, 2..20 uygulamalar.
     * İlk 8 karakter 1. bayt (soldaki en yüksek bit), sonraki 8 karakter 2. bayt, kalan 5 karakter 3. bayt.
     */
    fun notifyMask(calls: Boolean, sms: Boolean, apps: Boolean): ByteArray {
        val bits = CharArray(21) { i -> if (when (i) { 0 -> calls; 1 -> sms; else -> apps }) '1' else '0' }
        val s = String(bits)
        return byteArrayOf(
            s.substring(0, 8).toInt(2).toByte(),
            s.substring(8, 16).toInt(2).toByte(),
            s.substring(16, 21).toInt(2).toByte(),
        )
    }

    fun notifySetting(calls: Boolean, sms: Boolean, apps: Boolean): ByteArray {
        val p = ByteArray(11)
        p[0] = if (calls || sms || apps) 1 else 0
        notifyMask(calls, sms, apps).copyInto(p, 1)
        return frame(TYPE_NOTIFY_SETTING, p)
    }

    /** UTF-8 karakter sınırını bozmadan en çok [max] bayta kırpar. */
    fun utf8Cut(text: String, max: Int): ByteArray {
        val sb = StringBuilder()
        var n = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val chunk = String(Character.toChars(cp))
            val len = chunk.toByteArray(Charsets.UTF_8).size
            if (n + len > max) break
            sb.append(chunk); n += len; i += Character.charCount(cp)
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * Saatin yazı tipinde ş ğ ı İ ö yok; kullanıcı tercihiyle tüm Türkçe harfler ASCII karşılıklarına çevrilir.
     * Diğer dillerin harflerine dokunulmaz.
     */
    private val trMap = mapOf(
        'ş' to 's', 'Ş' to 'S', 'ğ' to 'g', 'Ğ' to 'G', 'ı' to 'i', 'İ' to 'I',
        'ç' to 'c', 'Ç' to 'C', 'ö' to 'o', 'Ö' to 'O', 'ü' to 'u', 'Ü' to 'U',
    )

    fun watchText(text: String): String = buildString(text.length) { text.forEach { append(trMap[it] ?: it) } }

    /** Tek pakete sığsın diye (MTU 185) başlık 32, metin 120 bayta kırpılır. */
    fun message(type: Int, title: String, body: String): ByteArray {
        val t = utf8Cut(watchText(title).replace('\u0000', ' ').ifBlank { "-" }, 32)
        val b = utf8Cut(watchText(body).replace('\u0000', ' ').ifBlank { "-" }, 120)
        return frame(TYPE_MESSAGE, byteArrayOf(type.toByte()) + t + byteArrayOf(0) + b + byteArrayOf(0))
    }

    fun ack(dataType: Int, code: Int = 0): ByteArray = frame(dataType, byteArrayOf(code.toByte()))

    fun requestBloodPressureHistory(): ByteArray = requestHistory(History.BLOOD)

    private fun u8(d: ByteArray, i: Int) = d[i].toInt() and 0xFF
    private fun u16(d: ByteArray, i: Int) = u8(d, i) or (u8(d, i + 1) shl 8)
    private fun u32(d: ByteArray, i: Int) = (u16(d, i).toLong()) or (u16(d, i + 2).toLong() shl 16)
    /** Saat zamanı (2000'den yerel saniye) -> epoch ms. */
    fun watchTime(d: ByteArray, i: Int, tz: Long) = (u32(d, i) + EPOCH_2000) * 1000 - tz

    /** Kalıcı kayıt için ortak biçim. [time] + [kind] tekildir. */
    data class Sample(val kind: History, val time: Long, val a: Int, val b: Int = 0, val c: Int = 0, val d: Int = 0)

    /**
     * Birleşik geçmiş verisini kayıtlara çevirir (HealthWear DataUnpack.unpackHealthData).
     * SPORT: a=adım b=mesafe c=kalori d=bitiş-başlangıç (sn)
     * SLEEP: a=derin(sn) b=hafif(sn) c=REM(sn) d=bitiş-başlangıç (sn)
     * HEART: a=nabız b=mod | BLOOD: a=sistolik b=diastolik c=nabız d=mod(2=manşon)
     * ALL (20 B): zaman, adım LE16, nabız, sis, dia, SpO2, solunum, HRV, CVRR, ateş tam, ateş ondalık,
     *   yağ tam, yağ ondalık, kan şekeri -> SPO2(a), TEMP(a=tam b=ondalık), RESP(a), HRV(a), SUGAR(a ham)
     *   kayıtlarına bölünür; 0 değerler (ölçülmemiş) atlanır.
     */
    fun parseHistory(h: History, d: ByteArray, tz: Long): List<Sample> {
        val out = mutableListOf<Sample>()
        var i = 0
        fun fixed(size: Int, f: (Int) -> Sample) {
            while (i + size <= d.size) { out += f(i); i += size }
        }
        when (h) {
            History.SPORT -> fixed(14) { k ->
                val st = watchTime(d, k, tz)
                Sample(h, st, u16(d, k + 8), u16(d, k + 10), u16(d, k + 12), ((watchTime(d, k + 4, tz) - st) / 1000).toInt())
            }
            History.HEART -> fixed(6) { k -> Sample(h, watchTime(d, k, tz), u8(d, k + 5), u8(d, k + 4)) }
            History.BLOOD -> fixed(8) { k ->
                Sample(h, watchTime(d, k, tz), u8(d, k + 5), u8(d, k + 6), u8(d, k + 7), u8(d, k + 4))
            }
            History.ALL -> while (i + 20 <= d.size) {
                val t = watchTime(d, i, tz)
                fun add(kind: History, a: Int, b: Int = 0) { if (a > 0) out += Sample(kind, t, a, b) }
                add(History.SPO2, u8(d, i + 9))
                add(History.RESP, u8(d, i + 10))
                add(History.HRV, u8(d, i + 11))
                add(History.TEMP, u8(d, i + 13), u8(d, i + 14))
                add(History.SUGAR, u8(d, i + 17))
                i += 20
            }
            History.SLEEP -> while (i + 20 <= d.size) {
                val blockLen = u16(d, i + 2)
                val st = watchTime(d, i + 4, tz)
                val en = watchTime(d, i + 8, tz)
                val newFormat = u16(d, i + 12) == 0xFFFF
                var deep: Int; var light: Int; var rem: Int
                if (newFormat) {
                    rem = u16(d, i + 14); deep = u16(d, i + 16); light = u16(d, i + 18)
                } else {
                    rem = 0; deep = u16(d, i + 16) * 60; light = u16(d, i + 18) * 60
                }
                // Dilimler: [tür][başlangıç u32][süre u24], 8 bayt (DataUnpack ile aynı).
                val sums = IntArray(6)
                var seg = i + 20
                val segEnd = minOf(d.size, i + maxOf(blockLen, 20))
                while (seg + 8 <= segEnd) {
                    val mode = u8(d, seg) and 0x0F
                    val len = u16(d, seg + 5) or (u8(d, seg + 7) shl 16)
                    out += Sample(History.SLEEP_STAGE, watchTime(d, seg + 1, tz), mode, len)
                    if (mode in 1..5) sums[mode] += len
                    seg += 8
                }
                // HealthWear yeni biçimde toplamları dilimlerden hesaplıyor (HealthDataFilterKt.sleepTimeSummary).
                if (newFormat && sums[1] + sums[2] + sums[3] > 0) {
                    deep = sums[1]; light = sums[2]; rem = sums[3]
                }
                out += Sample(h, st, deep, light, rem, ((en - st) / 1000).toInt())
                if (blockLen < 20) break
                // HealthWear ile aynı: 20 bayt özet + (blockLen-20) baytlık 8'erli segmentler
                i += 20 + ((blockLen - 20) / 8) * 8
            }
            else -> Unit // SPO2/TEMP/... saklama türleri, doğrudan istenmez
        }
        return out
    }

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
            // Saat, veri yokken [0 paket, 0 bayt, CRC 0] gönderiyor (cihazda görüldü): boş ama geçerli.
            if (end.byteCount == 0 && data.isEmpty()) return data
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

        /** Alarm listesi (0x0101 {0} yanıtı). */
        data class AlarmList(val supported: Int, val alarms: List<Alarm>) : Packet()
        /** Alarm ekle/sil/değiştir yanıtı: op 1/2/3, code 0 = başarılı. */
        data class AlarmResult(val op: Int, val code: Int) : Packet()

        /** Özellik listesinden bildirimle ilgili bitler. */
        data class SupportFunction(
            val information: Boolean, val kindsPush: Boolean, val size: Int,
            /** Saatin desteklediği alarm sayısı; 0 ise telefondan alarm kurulamaz (HealthWear menüyü gizler). */
            val alarmCount: Int = -1,
            val sedentary: Boolean = true,
            /** HealthWear "rahatsız etmeyin" menüsünü bu bite göre gösterir (ISHASNOTITOGGLE). */
            val dnd: Boolean = true,
            val raiseScreen: Boolean = true,
            val raw: String = "",
        ) : Packet()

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
            History.byRequest(type) != null ->
                return Packet.HistoryHeader(type, p.size > 9, if (p.size >= 2) u16(0) else 0)
            History.byData(type) != null -> return Packet.HistoryData(type, p)
            type == TYPE_HISTORY_END && p.size >= 6 -> return Packet.HistoryEnd(u16(0), u16(2), u16(4))
        }
        if (type == TYPE_ALARM && p.size >= 2) {
            val op = p[0].toInt() and 0xFF
            if (op in 1..3) return Packet.AlarmResult(op, p[1].toInt() and 0xFF)
            if (p.size >= 3) {
                val n = p[2].toInt() and 0xFF
                val list = (0 until n).mapNotNull { k ->
                    val o = 3 + k * 5
                    if (o + 5 > p.size) null else Alarm(
                        p[o].toInt() and 0xFF, p[o + 1].toInt() and 0xFF, p[o + 2].toInt() and 0xFF,
                        p[o + 3].toInt() and 0xFF, p[o + 4].toInt() and 0xFF,
                    )
                }
                return Packet.AlarmList(p[1].toInt() and 0xFF, list)
            }
        }
        if (type == TYPE_SUPPORT_FUNCTION && p.size >= 14) {
            val b0 = p[0].toInt()
            val kinds = p.size > 15 && (p[15].toInt() shr 6) and 1 == 1
            val b6 = p[6].toInt()
            return Packet.SupportFunction(
                (b0 shr 2) and 1 == 1, kinds, p.size,
                alarmCount = p[2].toInt() and 0xFF,
                sedentary = (b6 shr 7) and 1 == 1,
                dnd = (b6 shr 1) and 1 == 1,
                raiseScreen = b6 and 1 == 1,
                raw = hex(p),
            )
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
