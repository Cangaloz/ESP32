package tr.cenk.watchlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import tr.cenk.watchlink.YcProtocol.History as H

class YcProtocolTest {
    private fun bytes(hex: String): ByteArray =
        hex.split(" ").filter { it.isNotBlank() }.map { it.toInt(16).toByte() }.toByteArray()

    /** Saatin titreyerek kabul ettiği çerçeve. */
    @Test
    fun findDeviceFrameMatchesVerifiedBytes() {
        assertEquals("03 00 09 00 01 05 02 B7 69", YcProtocol.hex(YcProtocol.findDevice()))
    }

    @Test
    fun deviceInfoFrameMatchesVerifiedBytes() {
        assertEquals("02 00 08 00 47 43 6F EC", YcProtocol.hex(YcProtocol.deviceInfo()))
    }

    /** Saatten gelen gerçek yanıt (2026-12-06). */
    @Test
    fun parsesRealDeviceInfoResponse() {
        val raw = bytes(
            "02 00 1E 00 A3 00 08 01 00 54 00 01 00 03 49 09 00 00 01 00 00 00 00 00 00 00 00 00 71 C8"
        )
        val p = YcProtocol.parse(raw)
        assertTrue(p is YcProtocol.Packet.DeviceInfo)
        p as YcProtocol.Packet.DeviceInfo
        assertEquals(163, p.deviceId)
        assertEquals("1.08", p.firmware)
        assertEquals(84, p.batteryPercent)
        assertEquals("3.0", p.bleProtocol)
    }

    @Test
    fun rejectsCorruptedCrc() {
        val raw = YcProtocol.deviceInfo().also { it[it.size - 1] = 0 }
        assertTrue(YcProtocol.parse(raw) is YcProtocol.Packet.Invalid)
    }

    @Test
    fun setTimeEncodesSundayAsSix() {
        val cal = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 6, 15, 40, 0) }
        assertEquals(
            "01 00 0E 00 EA 07 0C 06 0F 28 00 06 50 1B",
            YcProtocol.hex(YcProtocol.setTime(cal))
        )
    }

    @Test
    fun parsesErrorCode() {
        val raw = YcProtocol.frame(0x0300, byteArrayOf(0xFB.toByte()))
        val p = YcProtocol.parse(raw)
        assertTrue(p is YcProtocol.Packet.Error)
        assertEquals("desteklenmeyen komut", (p as YcProtocol.Packet.Error).meaning)
    }

    @Test
    fun parsesHeartRate() {
        assertEquals(72, YcProtocol.parseHeartRate(bytes("00 48")))
        assertEquals(300, YcProtocol.parseHeartRate(bytes("01 2C 01")))
    }

    @Test
    fun startMeasurementFrames() {
        val start = YcProtocol.startMeasurement(true)
        assertEquals("03 2F 08 00 01 01", YcProtocol.hex(start.copyOfRange(0, 6)))
        assertEquals(YcProtocol.crc16(start, 6), (start[6].toInt() and 0xFF) or ((start[7].toInt() and 0xFF) shl 8))
        assertEquals(0, YcProtocol.startMeasurement(false)[4].toInt())
    }

    @Test
    fun parsesMeasureResult() {
        val p = YcProtocol.parse(YcProtocol.frame(YcProtocol.TYPE_MEASURE_RESULT, byteArrayOf(1, 1)))
        assertEquals(YcProtocol.Packet.MeasureResult(1, 1), p)
    }

    /** Sentetik kayıt: 2026-12-06 15:40:00 yerel, UTC+3. */
    @Test
    fun assemblesAndParsesBloodPressureHistory() {
        val tz = 3 * 3600_000L
        val localSecs = 1796571600L + 3 * 3600 - 946684800L // 2026-12-06 15:40 UTC+3 -> yerel saniye (2000'den)
        val rec = byteArrayOf(
            localSecs.toByte(), (localSecs shr 8).toByte(), (localSecs shr 16).toByte(), (localSecs shr 24).toByte(),
            1, 128.toByte(), 82, 71,
        )
        val asm = YcProtocol.HistoryAssembler()
        val header = YcProtocol.parse(YcProtocol.frame(YcProtocol.TYPE_HISTORY_BLOOD, ByteArray(10).also { it[0] = 1 }))
        assertTrue((header as YcProtocol.Packet.HistoryHeader).hasData)
        val data = YcProtocol.parse(YcProtocol.frame(YcProtocol.TYPE_HISTORY_BLOOD_DATA, rec))
        asm.add((data as YcProtocol.Packet.HistoryData).payload)
        val crc = YcProtocol.crc16(rec)
        val endFrame = YcProtocol.frame(
            YcProtocol.TYPE_HISTORY_END,
            byteArrayOf(1, 0, 8, 0, crc.toByte(), (crc shr 8).toByte()),
        )
        val joined = asm.finish(YcProtocol.parse(endFrame) as YcProtocol.Packet.HistoryEnd)!!
        val r = YcProtocol.parseBpRecords(joined, tz).single()
        assertEquals(128, r.systolic)
        assertEquals(82, r.diastolic)
        assertEquals(71, r.heartRate)
        assertEquals(1, r.inflated)
        assertEquals(1796571600L * 1000 - 0, r.timeMillis)
    }

    @Test
    fun historyAssemblerRejectsBadCrc() {
        val asm = YcProtocol.HistoryAssembler()
        asm.add(byteArrayOf(1, 2, 3))
        assertEquals(null, asm.finish(YcProtocol.Packet.HistoryEnd(1, 3, 0)))
    }

    @Test
    fun emptyHistoryHeaderHasNoData() {
        val p = YcProtocol.parse(YcProtocol.frame(YcProtocol.TYPE_HISTORY_BLOOD, byteArrayOf(0)))
        assertEquals(false, (p as YcProtocol.Packet.HistoryHeader).hasData)
    }

    private fun le32(v: Long) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
    private fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())

    @Test
    fun parsesSportHeartSpo2Temp() {
        val t = 1000L // 2000-01-01 00:16:40 yerel
        val sport = le32(t) + le32(t + 600) + le16(1234) + le16(900) + le16(55)
        YcProtocol.parseHistory(H.SPORT, sport, 0).single().let {
            assertEquals((t + 946684800L) * 1000, it.time)
            assertEquals(1234, it.a); assertEquals(900, it.b); assertEquals(55, it.c); assertEquals(600, it.d)
        }
        val heart = le32(t) + byteArrayOf(0, 72) + le32(t + 60) + byteArrayOf(1, 80)
        assertEquals(listOf(72, 80), YcProtocol.parseHistory(H.HEART, heart, 0).map { it.a })
    }

    @Test
    fun splitsAllRecordIntoKinds() {
        val t = 1000L
        // zaman, adım, nabız, sis, dia, SpO2, solunum, HRV, CVRR, ateş tam, ateş ondalık, yağ, yağ, şeker, 2 bayt dolgu
        val rec = le32(t) + le16(500) + byteArrayOf(70, 120, 80, 97, 16, 45, 0, 36, 6, 0, 0, 0, 0, 0)
        assertEquals(20, rec.size)
        val r = YcProtocol.parseHistory(H.ALL, rec, 0).associateBy { it.kind }
        assertEquals(97, r[H.SPO2]!!.a)
        assertEquals(16, r[H.RESP]!!.a)
        assertEquals(45, r[H.HRV]!!.a)
        assertEquals(36, r[H.TEMP]!!.a); assertEquals(6, r[H.TEMP]!!.b)
        assertEquals(null, r[H.SUGAR]) // 0 = ölçülmemiş
    }

    @Test
    fun parsesSleepOldAndNewFormat() {
        val st = 2000L; val en = st + 8 * 3600
        val seg = byteArrayOf(0xF1.toByte()) + le32(st) + byteArrayOf(0x10, 0x0E, 0) // 1 segment (8 bayt)
        val old = byteArrayOf(0xAF.toByte(), 0xFA.toByte()) + le16(28) + le32(st) + le32(en) +
            le16(3) + le16(4) + le16(90) + le16(300) + seg
        val new = byteArrayOf(0xAF.toByte(), 0xFA.toByte()) + le16(20) + le32(st + 86400) + le32(en + 86400) +
            le16(0xFFFF) + le16(1800) + le16(5400) + le16(18000)
        val all = YcProtocol.parseHistory(H.SLEEP, old + new, 0)
        val stage = all.single { it.kind == H.SLEEP_STAGE }
        assertEquals(1, stage.a); assertEquals(3600, stage.b)
        val r = all.filter { it.kind == H.SLEEP }
        assertEquals(2, r.size)
        assertEquals(90 * 60, r[0].a); assertEquals(300 * 60, r[0].b); assertEquals(0, r[0].c); assertEquals(8 * 3600, r[0].d)
        assertEquals(5400, r[1].a); assertEquals(18000, r[1].b); assertEquals(1800, r[1].c)
    }

    @Test
    fun historyHeadersAreRecognisedForAllKinds() {
        for (h in H.syncOrder) {
            val p = YcProtocol.parse(YcProtocol.frame(h.requestType, ByteArray(10)))
            assertTrue(h.name, p is YcProtocol.Packet.HistoryHeader)
            assertTrue(h.name, YcProtocol.parse(YcProtocol.frame(h.dataType, ByteArray(4))) is YcProtocol.Packet.HistoryData)
        }
    }

    /** Cihazda görülen boş bitiş paketi: 05 80 0C 00 00 00 00 00 00 00 4C 8D */
    @Test
    fun emptyHistoryEndIsAcceptedNotCrcError() {
        val end = YcProtocol.parse(bytes("05 80 0C 00 00 00 00 00 00 00 4C 8D"))
        assertTrue(end is YcProtocol.Packet.HistoryEnd)
        val data = YcProtocol.HistoryAssembler().finish(end as YcProtocol.Packet.HistoryEnd)
        assertEquals(0, data!!.size)
    }

    @Test
    fun notifyMaskFollowsHealthWearBitOrder() {
        assertEquals("80 00 00", YcProtocol.hex(YcProtocol.notifyMask(calls = true, sms = false, apps = false)))
        assertEquals("40 00 00", YcProtocol.hex(YcProtocol.notifyMask(calls = false, sms = true, apps = false)))
        assertEquals("3F FF 1F", YcProtocol.hex(YcProtocol.notifyMask(calls = false, sms = false, apps = true)))
        val off = YcProtocol.notifySetting(false, false, false)
        assertEquals("01 0A 11 00 00 00 00 00", YcProtocol.hex(off.copyOfRange(0, 8)))
    }

    @Test
    fun messageFrameIsNullSeparatedAndFitsMtu() {
        val f = YcProtocol.message(YcProtocol.MSG_SMS, "Ali", "Merhaba")
        val p = f.copyOfRange(4, f.size - 2)
        assertEquals(1, p[0].toInt())
        assertEquals("Ali\u0000Merhaba\u0000", String(p, 1, p.size - 1, Charsets.UTF_8))
        val long = YcProtocol.message(YcProtocol.MSG_OTHER, "ş".repeat(100), "ğ".repeat(500))
        assertTrue(long.size <= YcProtocol.MTU - 3)
        // UTF-8 karakteri ortadan bölünmemeli
        val body = String(long, 4, long.size - 6, Charsets.UTF_8)
        assertTrue(!body.contains('\uFFFD'))
    }

    @Test
    fun supportFunctionAndAppTypes() {
        assertEquals("02 01 08 00 47 46", YcProtocol.hex(YcProtocol.supportFunction().copyOfRange(0, 6)))
        val payload = ByteArray(16).also { it[0] = 0x04; it[15] = 0x40 }
        val p = YcProtocol.parse(YcProtocol.frame(YcProtocol.TYPE_SUPPORT_FUNCTION, payload))
        p as YcProtocol.Packet.SupportFunction
        assertTrue(p.information && p.kindsPush)
        assertEquals(0, p.alarmCount)
        val f = YcProtocol.parse(YcProtocol.frame(YcProtocol.TYPE_SUPPORT_FUNCTION,
            ByteArray(16).also { it[2] = 5; it[6] = 0x83.toByte() })) as YcProtocol.Packet.SupportFunction
        assertEquals(5, f.alarmCount); assertTrue(f.sedentary && f.dnd && f.raiseScreen)
        assertEquals(10, YcProtocol.appMessageType("com.whatsapp", true))
        assertEquals(10, YcProtocol.appMessageType("com.whatsapp", null))
        assertEquals(3, YcProtocol.appMessageType("com.whatsapp", false))
        assertEquals(20, YcProtocol.appMessageType("com.example", true))
    }

    @Test
    fun turkishLettersBecomeAsciiForWatchFont() {
        assertEquals("Sukru Gunes cig IIii OoCc", YcProtocol.watchText("Şükrü Güneş çiğ İIıi ÖöÇç"))
        val f = YcProtocol.message(YcProtocol.MSG_SMS, "Ayşe", "Görüşürüz")
        assertEquals("Ayse\u0000Gorusuruz\u0000", String(f, 5, f.size - 7, Charsets.UTF_8))
    }

    /** Yeni biçimde toplamlar başlıktan değil dilimlerden (HealthWear ile aynı). */
    @Test
    fun newFormatSleepTotalsComeFromSegments() {
        val st = 5000L
        fun seg(type: Int, start: Long, len: Int) =
            byteArrayOf(type.toByte()) + le32(start) + byteArrayOf(len.toByte(), (len shr 8).toByte(), (len shr 16).toByte())
        val segs = seg(0xF2, st, 1800) + seg(0xF1, st + 1800, 3600) + seg(0xF4, st + 5400, 600) +
            seg(0xF3, st + 6000, 1200) + seg(0xF2, st + 7200, 2400)
        val block = byteArrayOf(0xAF.toByte(), 0xFA.toByte()) + le16(20 + segs.size) + le32(st) + le32(st + 9600) +
            le16(0xFFFF) + le16(1) + le16(2) + le16(3) + segs
        val all = YcProtocol.parseHistory(H.SLEEP, block, 0)
        val b = all.single { it.kind == H.SLEEP }
        assertEquals(3600, b.a); assertEquals(4200, b.b); assertEquals(1200, b.c); assertEquals(9600, b.d)
        assertEquals(listOf(2, 1, 4, 3, 2), all.filter { it.kind == H.SLEEP_STAGE }.map { it.a })
    }

    @Test
    fun alarmAndReminderFrames() {
        val weekdays = BooleanArray(7) { it < 5 }
        assertEquals(0x9F, YcProtocol.dayMask(weekdays, true))
        assertEquals("01 01 0C 00 01 00 07 1E 9F 00", YcProtocol.hex(YcProtocol.alarmAdd(7, 30, 0x9F).copyOfRange(0, 10)))
        assertEquals("01 01 09 00 02 07 1E", YcProtocol.hex(YcProtocol.alarmDelete(7, 30).copyOfRange(0, 7)))
        assertEquals("01 0F 0B 00 01 16 00 07 00", YcProtocol.hex(YcProtocol.doNotDisturb(true, 22 * 60, 7 * 60).copyOfRange(0, 9)))
        assertEquals("01 05 10 00 09 00 0C 00 0D 1E 12 00 3C 9F",
            YcProtocol.hex(YcProtocol.sedentary(540, 720, 810, 1080, 60, 0x9F).copyOfRange(0, 14)))
        assertEquals("01 13 07 00 00", YcProtocol.hex(YcProtocol.raiseScreen(false).copyOfRange(0, 5)))
    }

    @Test
    fun parsesAlarmListAndResult() {
        val list = YcProtocol.parse(YcProtocol.frame(YcProtocol.TYPE_ALARM, byteArrayOf(0, 5, 1, 0, 7, 30, 0x9F.toByte(), 0)))
        assertEquals(YcProtocol.Packet.AlarmList(5, listOf(YcProtocol.Alarm(0, 7, 30, 0x9F, 0))), list)
        val a = (list as YcProtocol.Packet.AlarmList).alarms[0]
        assertTrue(a.enabled && a.day(0) && !a.day(5))
        assertEquals(YcProtocol.Packet.AlarmResult(1, 0), YcProtocol.parse(YcProtocol.frame(YcProtocol.TYPE_ALARM, byteArrayOf(1, 0))))
    }
}
