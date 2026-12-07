package tr.cenk.watchlink

import java.util.Calendar
import tr.cenk.watchlink.YcProtocol.History as H
import tr.cenk.watchlink.YcProtocol.Sample

/** Ekranlar arasında ortak hesaplar. */
object Stats {
    fun hm(sec: Int) = "%d sa %02d dk".format(sec / 3600, sec / 60 % 60)

    fun dayStart(t: Long): Long = Calendar.getInstance().apply {
        timeInMillis = t
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** [t] anından sonraki ilk 20:00 (HealthWear: bir günün uykusu önceki gün 20:00 – o gün 20:00). */
    fun nightEnd(t: Long): Long = Calendar.getInstance().apply {
        timeInMillis = t
        if (get(Calendar.HOUR_OF_DAY) >= 20) add(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 20); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    data class Night(
        val end: Long, val blocks: List<Sample>,
        val deep: Int, val light: Int, val rem: Int, val awake: Int, val nap: Int,
    ) {
        /** Saat ve HealthWear gibi: her aşama dakikaya aşağı yuvarlanıp toplanır (cihazda doğrulandı). */
        val total get() = (deep / 60 + light / 60 + rem / 60) * 60
    }

    fun night(store: SampleStore, end: Long): Night {
        val from = end - 24 * 3600_000L
        val blocks = store.between(H.SLEEP, from, end)
        val stages = store.between(H.SLEEP_STAGE, from, end)
        return Night(
            end, blocks, blocks.sumOf { it.a }, blocks.sumOf { it.b }, blocks.sumOf { it.c },
            stages.filter { it.a == 4 }.sumOf { it.b }, stages.filter { it.a == 5 }.sumOf { it.b },
        )
    }

    /** Bugünden geriye [days] gece (en eski önce). */
    fun nights(store: SampleStore, days: Int): List<Night> {
        val last = nightEnd(System.currentTimeMillis())
        return (days - 1 downTo 0).map { night(store, last - it * 24 * 3600_000L) }
    }

    /** Bugünden geriye [days] günün adım toplamları (gün başlangıcı, adım). */
    fun dailySteps(store: SampleStore, days: Int): List<Pair<Long, Int>> {
        val today = dayStart(System.currentTimeMillis())
        val from = today - (days - 1) * 24 * 3600_000L
        val byDay = store.since(H.SPORT, from).groupBy { dayStart(it.time) }
        return (0 until days).map { i ->
            val d = dayStart(from + i * 24 * 3600_000L + 3600_000L) // yaz saati kaymasına karşı
            d to (byDay[d]?.sumOf { it.a } ?: 0)
        }
    }
}
