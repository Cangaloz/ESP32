package tr.cenk.watchlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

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
}
