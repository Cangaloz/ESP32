package tr.cenk.watchlink

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyTemperatureMeasurementLocation
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Pressure
import androidx.health.connect.client.units.Temperature
import tr.cenk.watchlink.YcProtocol.History
import tr.cenk.watchlink.YcProtocol.Sample
import java.time.Instant
import java.time.ZoneId

/**
 * Saat kayıtlarını Android Health Connect'e yazar (yalnızca yazma izni).
 * Her kayıt "tür-zaman" clientRecordId'si ile yazılır: aynı kayıt tekrar yazılırsa
 * Health Connect onu günceller, ikinci kopya oluşmaz.
 * HRV (birimi doğrulanmadı) ve kan şekeri (birimi bilinmiyor) yazılmaz.
 */
class HealthConnectExporter(private val context: Context) {

    val permissions: Set<String> = setOf(
        HealthPermission.getWritePermission(StepsRecord::class),
        HealthPermission.getWritePermission(HeartRateRecord::class),
        HealthPermission.getWritePermission(BloodPressureRecord::class),
        HealthPermission.getWritePermission(OxygenSaturationRecord::class),
        HealthPermission.getWritePermission(BodyTemperatureRecord::class),
        HealthPermission.getWritePermission(RespiratoryRateRecord::class),
        HealthPermission.getWritePermission(SleepSessionRecord::class),
    )

    fun isAvailable(): Boolean =
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    suspend fun grantedAll(): Boolean =
        client.permissionController.getGrantedPermissions().containsAll(permissions)

    /** Yazılan kayıt sayısını döner. Geçersiz (aralık dışı) değerler atlanır. */
    suspend fun export(samples: List<Sample>): Int {
        val granted = client.permissionController.getGrantedPermissions()
        val records = samples.mapNotNull { s ->
            try {
                toRecord(s)?.takeIf { r -> HealthPermission.getWritePermission(r::class) in granted }
            } catch (_: IllegalArgumentException) {
                null // Health Connect'in kabul etmediği değer (ör. 0 veya aralık dışı)
            }
        }
        records.chunked(500).forEach { client.insertRecords(it) }
        return records.size
    }

    private val device = Device(type = Device.TYPE_WATCH, manufacturer = "Spovan", model = "Electro Pro 2")

    private fun meta(s: Sample) = Metadata.autoRecorded(
        device = device,
        clientRecordId = "watchlink-${s.kind.name}-${s.time}",
    )

    private fun offset(t: Instant) = ZoneId.systemDefault().rules.getOffset(t)

    private fun toRecord(s: Sample): Record? {
        val t = Instant.ofEpochMilli(s.time)
        val off = offset(t)
        return when (s.kind) {
            History.SPORT -> if (s.a <= 0) null else {
                val end = t.plusSeconds(maxOf(s.d, 60).toLong())
                StepsRecord(
                    startTime = t, startZoneOffset = off, endTime = end, endZoneOffset = offset(end),
                    count = s.a.toLong(), metadata = meta(s),
                )
            }
            History.HEART -> {
                val end = t.plusSeconds(1)
                HeartRateRecord(
                    startTime = t, startZoneOffset = off, endTime = end, endZoneOffset = off,
                    samples = listOf(HeartRateRecord.Sample(t, s.a.toLong())), metadata = meta(s),
                )
            }
            History.BLOOD -> BloodPressureRecord(
                time = t, zoneOffset = off, metadata = meta(s),
                systolic = Pressure.millimetersOfMercury(s.a.toDouble()),
                diastolic = Pressure.millimetersOfMercury(s.b.toDouble()),
            )
            History.SPO2 -> OxygenSaturationRecord(
                time = t, zoneOffset = off, percentage = Percentage(s.a.toDouble()), metadata = meta(s),
            )
            History.TEMP -> BodyTemperatureRecord(
                time = t, zoneOffset = off, metadata = meta(s),
                temperature = Temperature.celsius("${s.a}.${s.b}".toDouble()),
                measurementLocation = BodyTemperatureMeasurementLocation.MEASUREMENT_LOCATION_WRIST,
            )
            History.RESP -> RespiratoryRateRecord(
                time = t, zoneOffset = off, rate = s.a.toDouble(), metadata = meta(s),
            )
            History.SLEEP -> if (s.d <= 0) null else {
                val end = t.plusSeconds(s.d.toLong())
                SleepSessionRecord(
                    startTime = t, startZoneOffset = off, endTime = end, endZoneOffset = offset(end),
                    metadata = meta(s), title = "WatchLink",
                )
            }
            else -> null
        }
    }
}
