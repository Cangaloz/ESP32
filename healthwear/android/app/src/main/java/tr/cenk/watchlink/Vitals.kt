package tr.cenk.watchlink

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import tr.cenk.watchlink.YcProtocol.History as H
import tr.cenk.watchlink.YcProtocol.Sample

/** Ekran aralığı: "Son" tansiyonda son 7 ölçüm, sürekli ölçümlerde son 24 saat, uykuda son gece, adımda bugün. */
enum class Span(val label: String, val days: Int) { SON("Son", 1), HAFTA("Hafta", 7), AY("Ay", 30), YIL("Yıl", 365) }

enum class Metric(val title: String, val unit: String, val color: Int) {
    BP("Tansiyon", "mmHg", 0xFF9CA3AF.toInt()),
    HEART("Nabız", "atım/dk", 0xFFE11D48.toInt()),
    SPO2("Kandaki oksijen", "% SpO2", 0xFF0D9488.toInt()),
    SLEEP("Uyku", "saat", 0xFF1E3A8A.toInt()),
    STEPS("Adım", "adım", 0xFF16A34A.toInt()),
    TEMP("Vücut ısısı", "°C (bilek)", 0xFFEA580C.toInt()),
    HRV("Kalp atış değişkenliği", "HRV", 0xFF7C3AED.toInt()),
    RESP("Solunum", "nefes/dk", 0xFF475569.toInt()),
    /**
     * Saatin tahmini (kan alınmadan). Saat mmol/L × 10 gönderir; HealthWear de böyle çevirir
     * (HomeFragment: /10 mmol/L, ×18/10 mg/dL) ve yalnızca 11–333 aralığını gösterir.
     */
    SUGAR("Kan şekeri (tahmini)", "mg/dL", 0xFFB45309.toInt()),
}

/** Kan şekeri: saatin ham sayısı mmol/L × 10'dur. mg/dL için 18 ile çarpılır (HealthWear ile aynı). */
object Sugar {
    fun valid(raw: Int) = raw in 11..333
    fun mgdl(raw: Int) = raw * 1.8f
    fun mmol(raw: Int) = raw / 10f
}

/** Tansiyon sınıfları: ESH/ISH (WHO-ISH 1999) muayenehane eşikleri; iki değerden yüksek olanın sınıfı alınır. */
object BpClass {
    data class Cls(val name: String, val color: Int, val sysBelow: Int, val diaBelow: Int, val rule: String)

    val all = listOf(
        Cls("Optimal", 0xFF16A34A.toInt(), 120, 80, "SİS < 120 ve DİA < 80"),
        Cls("Normal", 0xFF84CC16.toInt(), 130, 85, "SİS 120–129 veya DİA 80–84"),
        Cls("Yüksek normal", 0xFFEAB308.toInt(), 140, 90, "SİS 130–139 veya DİA 85–89"),
        Cls("1. derece yüksek", 0xFFF97316.toInt(), 160, 100, "SİS 140–159 veya DİA 90–99"),
        Cls("2. derece yüksek", 0xFFEF4444.toInt(), 180, 110, "SİS 160–179 veya DİA 100–109"),
        Cls("3. derece yüksek", 0xFFB91C1C.toInt(), Int.MAX_VALUE, Int.MAX_VALUE, "SİS ≥ 180 veya DİA ≥ 110"),
    )

    fun of(sys: Int, dia: Int): Cls = all.first { sys < it.sysBelow && dia < it.diaBelow }
}

/** Ekranların ortak verisi: başlık değeri, grafik ve liste satırları. */
class Vitals(private val ctx: Context, private val store: SampleStore) {

    data class Header(val value: String, val unit: String, val sub: String, val summary: CharSequence)

    /** Listede bir satır. [cells]: (büyük değer, küçük etiket). */
    data class Row(
        val group: String, val time: String, val cells: List<Pair<String, String>>, val color: Int,
        val tag: String? = null, val bp: Sample? = null, val nightEnd: Long? = null,
    )

    private val tr = Locale.forLanguageTag("tr")
    private val hourF = SimpleDateFormat("HH:mm", tr)
    private val dayF = SimpleDateFormat("dd.MM", tr)
    private val dayTimeF = SimpleDateFormat("dd.MM HH:mm", tr)
    private val groupF = SimpleDateFormat("d MMMM yyyy, EEEE", tr)
    private val monthF = SimpleDateFormat("MMMM yyyy", tr)
    private val wdF = SimpleDateFormat("EEE dd.MM", tr)
    private val monShortF = SimpleDateFormat("MMM", tr)
    private val day = TrendView.DAY
    private val now = System.currentTimeMillis()

    fun spanFrom(span: Span): Long = when (span) {
        Span.SON -> now - day
        else -> Stats.dayStart(now) - (span.days - 1) * day
    }

    // ---- ham veri ----

    fun bpAll(from: Long = 0): List<Sample> = store.since(H.BLOOD, from).filter { it.a > 0 && it.b > 0 }

    private fun bpFor(span: Span): List<Sample> =
        if (span == Span.SON) bpAll().takeLast(7) else bpAll(spanFrom(span))

    private fun tempOf(s: Sample) = s.a + if (s.b < 10) s.b / 10f else s.b / 100f

    fun values(m: Metric, from: Long): List<Pair<Long, Float>> = when (m) {
        Metric.HEART -> store.since(H.HEART, from).filter { it.a in 25..230 }.map { it.time to it.a.toFloat() }
        Metric.SPO2 -> store.since(H.SPO2, from).filter { it.a in 70..100 }.map { it.time to it.a.toFloat() }
        Metric.TEMP -> store.since(H.TEMP, from).filter { it.a in 30..43 }.map { it.time to tempOf(it) }
        Metric.HRV -> store.since(H.HRV, from).filter { it.a > 0 }.map { it.time to it.a.toFloat() }
        Metric.RESP -> store.since(H.RESP, from).filter { it.a in 4..60 }.map { it.time to it.a.toFloat() }
        Metric.SUGAR -> store.since(H.SUGAR, from).filter { Sugar.valid(it.a) }.map { it.time to Sugar.mgdl(it.a) }
        else -> emptyList()
    }

    fun fmt(m: Metric, v: Float): String = if (m == Metric.TEMP) "%.1f".format(tr, v) else Math.round(v).toString()

    /** SpO2 için durum rengi; diğer sürekli ölçümlerde ölçüm türünün rengi. */
    private fun statusColor(m: Metric, v: Float): Int = when (m) {
        Metric.SPO2 -> when { v >= 95 -> 0xFF16A34A.toInt(); v >= 90 -> 0xFFF59E0B.toInt(); else -> 0xFFDC2626.toInt() }
        else -> m.color
    }

    private data class DayAgg(val day: Long, val min: Float, val avg: Float, val max: Float, val n: Int)

    private fun daily(points: List<Pair<Long, Float>>): List<DayAgg> =
        points.groupBy { Stats.dayStart(it.first) }.toSortedMap().map { (d, l) ->
            val v = l.map { it.second }
            DayAgg(d, v.min(), v.average().toFloat(), v.max(), v.size)
        }

    fun hasData(m: Metric): Boolean = when (m) {
        Metric.BP -> store.latest(H.BLOOD).isNotEmpty()
        Metric.SLEEP -> store.latest(H.SLEEP).isNotEmpty()
        Metric.STEPS -> store.latest(H.SPORT).isNotEmpty()
        Metric.HEART -> store.latest(H.HEART).isNotEmpty()
        Metric.SPO2 -> store.latest(H.SPO2).isNotEmpty()
        Metric.TEMP -> store.latest(H.TEMP).isNotEmpty()
        Metric.HRV -> store.latest(H.HRV).isNotEmpty()
        Metric.RESP -> store.latest(H.RESP).isNotEmpty()
        Metric.SUGAR -> store.since(H.SUGAR, 0).any { Sugar.valid(it.a) }
    }

    private fun lastText(t: Long): String {
        val d = Stats.dayStart(t)
        val today = Stats.dayStart(now)
        val dayPart = when (d) { today -> "bugün"; today - day -> "dün"; else -> dayF.format(Date(t)) }
        return "son ölçüm $dayPart ${hourF.format(Date(t))}"
    }

    private fun spanWord(span: Span) = when (span) {
        Span.SON -> "son 24 saat"; Span.HAFTA -> "7 gün"; Span.AY -> "30 gün"; Span.YIL -> "1 yıl"
    }

    // ---- başlık ----

    fun header(m: Metric, span: Span): Header = when (m) {
        Metric.BP -> {
            val last = bpAll().lastOrNull()
            val l = bpFor(span)
            val sum = if (l.isEmpty()) "Bu aralıkta ölçüm yok" else colored(
                "● SİS " to BpClass.all[0].color, "${l.minOf { it.a }}–${l.maxOf { it.a }}    " to null,
                "○ DİA " to BpClass.all[0].color, "${l.minOf { it.b }}–${l.maxOf { it.b }}    " to null,
                (if (span == Span.SON) "son ${l.size} ölçüm" else "${l.size} ölçüm") to 0xFF6B7280.toInt(),
            )
            Header(last?.let { "${it.a}/${it.b}" } ?: "– –", "mmHg",
                last?.let { "${lastText(it.time)} • ${if (it.d == 2) "manşon" else "otomatik"}" } ?: "henüz ölçüm yok", sum)
        }
        Metric.SLEEP -> {
            val lastBlock = store.latest(H.SLEEP).firstOrNull()
            val n = lastBlock?.let { Stats.night(store, Stats.nightEnd(it.time)) }
            val nights = if (span == Span.SON) listOfNotNull(n) else Stats.nights(store, span.days).filter { it.total > 0 }
            val sum = when {
                nights.isEmpty() -> "Bu aralıkta uyku kaydı yok"
                span == Span.SON -> "derin ${Stats.hm(n!!.deep)} • hafif ${Stats.hm(n.light)} • REM ${Stats.hm(n.rem)}"
                else -> "ortalama ${Stats.hm(nights.map { it.total }.average().toInt())} • " +
                    "en kısa ${Stats.hm(nights.minOf { it.total })} • en uzun ${Stats.hm(nights.maxOf { it.total })} • ${nights.size} gece"
            }
            Header(n?.let { "%d:%02d".format(it.total / 3600, it.total / 60 % 60) } ?: "– –", "saat",
                n?.let { "${dayF.format(Date(it.end))} gecesi" } ?: "henüz kayıt yok", sum)
        }
        Metric.STEPS -> {
            val today = Stats.dailySteps(store, 1).first().second
            val d = Stats.dailySteps(store, if (span == Span.SON) 1 else span.days).filter { it.second > 0 }
            val sum = when {
                span == Span.SON -> "bugün saat saat"
                d.isEmpty() -> "Bu aralıkta adım yok"
                else -> "günlük ortalama ${d.map { it.second }.average().toInt()} • en çok ${d.maxOf { it.second }} • " +
                    "toplam ${d.sumOf { it.second }}"
            }
            Header("$today", "adım", "bugün", sum)
        }
        else -> {
            val last = values(m, 0).lastOrNull()
            val v = values(m, spanFrom(span)).map { it.second }
            val sum = if (v.isEmpty()) "Bu aralıkta ölçüm yok" else
                "en düşük–en yüksek ${fmt(m, v.min())}–${fmt(m, v.max())} • ortalama ${fmt(m, v.average().toFloat())} • " +
                    "${v.size} ölçüm (${spanWord(span)})"
            Header(last?.let { fmt(m, it.second) } ?: "– –", m.unit, last?.let { lastText(it.first) } ?: "henüz ölçüm yok", sum)
        }
    }

    private fun colored(vararg parts: Pair<String, Int?>): CharSequence {
        val sb = SpannableStringBuilder()
        parts.forEach { (t, c) ->
            val s = sb.length; sb.append(t)
            c?.let { sb.setSpan(ForegroundColorSpan(it), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        }
        return sb
    }

    // ---- grafik ----

    fun chart(m: Metric, span: Span, interactive: Boolean, heightDp: Int): View = when (m) {
        Metric.BP -> bpChart(span, interactive, heightDp)
        Metric.SLEEP -> sleepChart(span, interactive)
        Metric.STEPS -> stepsChart(span, interactive)
        else -> valueChart(m, span, interactive, heightDp)
    }

    private fun trend(interactive: Boolean, heightDp: Int) =
        TrendView(ctx).apply { this.interactive = interactive; this.heightDp = heightDp }

    private fun bpChart(span: Span, interactive: Boolean, h: Int): View {
        val v = trend(interactive, h)
        val l = bpFor(span)
        fun pt(t: Long, s: Int, d: Int, p: Int, info: String) =
            TrendView.Pt(t, listOf(s.toFloat(), d.toFloat()), BpClass.of(s, d).color, info)
        val refs = if (interactive) listOf(120f, 80f) else emptyList()
        val grey = listOf(Metric.BP.color, Metric.BP.color)
        if (span == Span.YIL) {
            val pts = l.groupBy { Stats.dayStart(it.time) }.map { (d, g) ->
                val s = g.map { it.a }.average().toInt(); val di = g.map { it.b }.average().toInt()
                pt(d + day / 2, s, di, 0, "${dayF.format(Date(d))} ortalama $s/$di (${g.size} ölçüm)")
            }
            v.set(pts, grey, evenly = false, from = spanFrom(span), to = now, pair = true, refs = refs, maxGapMs = 8 * day)
        } else {
            val pts = l.map {
                pt(it.time, it.a, it.b, it.c, "${dayTimeF.format(Date(it.time))}  ${it.a}/${it.b}  nabız ${it.c}")
            }
            val evenly = span == Span.SON || l.size <= 24
            v.set(pts, grey, evenly, spanFrom(span), now, pair = true, refs = refs, maxGapMs = 36 * 3600_000L)
        }
        return v
    }

    private fun valueChart(m: Metric, span: Span, interactive: Boolean, h: Int): View {
        val v = trend(interactive, h)
        val from = spanFrom(span)
        val raw = values(m, from)
        val unit = if (m == Metric.TEMP) " °C" else if (m == Metric.SPO2) " %" else ""
        if (span == Span.SON || span == Span.HAFTA) {
            val pts = raw.map { (t, x) ->
                TrendView.Pt(t, listOf(x), statusColor(m, x), "${dayTimeF.format(Date(t))}  ${fmt(m, x)}$unit")
            }
            v.set(pts, listOf(m.color), evenly = false, from = from, to = now, area = true,
                maxGapMs = if (span == Span.SON) 3 * 3600_000L else 6 * 3600_000L, fmt = { fmt(m, it) })
        } else {
            val pts = daily(raw).map {
                TrendView.Pt(it.day + day / 2, listOf(it.max, it.min), m.color,
                    "${dayF.format(Date(it.day))}  ${fmt(m, it.min)}–${fmt(m, it.max)}, ort. ${fmt(m, it.avg)}$unit")
            }
            v.set(pts, listOf(m.color, m.color), evenly = false, from = from, to = now, pair = true,
                maxGapMs = 36 * 3600_000L, fmt = { fmt(m, it) })
        }
        return v
    }

    private val deepC = 0xFF1E3A8A.toInt()
    private val lightC = 0xFF60A5FA.toInt()
    private val remC = 0xFFA78BFA.toInt()
    private val awakeC = 0xFFF59E0B.toInt()

    private fun hmShort(sec: Int) = "%d:%02d".format(sec / 3600, sec / 60 % 60)

    private fun sleepChart(span: Span, interactive: Boolean): View {
        if (span == Span.SON) {
            val last = store.latest(H.SLEEP).firstOrNull()
            return hypnogram(last?.let { Stats.nightEnd(it.time) } ?: 0L, interactive)
        }
        val v = ChartView(ctx).apply { this.interactive = interactive }
        val nights = Stats.nights(store, span.days)
        val bars = if (span == Span.YIL) {
            nights.filter { it.total > 0 }.groupBy { monthStart(it.end) }.toSortedMap().map { (mo, g) ->
                fun avg(f: (Stats.Night) -> Int) = g.map(f).average().toFloat() / 3600f
                ChartView.Bar(monShortF.format(Date(mo)), listOf(avg { it.deep }, avg { it.light }, avg { it.rem }),
                    "${monthF.format(Date(mo))}: ortalama ${hmShort(g.map { it.total }.average().toInt())} (${g.size} gece)")
            }
        } else nights.map { n ->
            ChartView.Bar(dayF.format(Date(n.end)), listOf(n.deep / 3600f, n.light / 3600f, n.rem / 3600f),
                if (n.total == 0) "${dayF.format(Date(n.end))}: kayıt yok" else
                    "${dayF.format(Date(n.end))}: ${hmShort(n.total)} • derin ${hmShort(n.deep)} hafif ${hmShort(n.light)} REM ${hmShort(n.rem)}")
        }
        v.setBars(bars, listOf(deepC, lightC, remC), top = { "%.1f".format(tr, it) })
        return v
    }

    /** [nightEnd] gecesinin evre çizelgesi (saatin uyku dilimlerinden). */
    fun hypnogram(nightEnd: Long, interactive: Boolean): ChartView {
        val v = ChartView(ctx).apply { this.interactive = interactive; emptyText = "Uyku kaydı yok" }
        val blocks = if (nightEnd == 0L) emptyList() else Stats.night(store, nightEnd).blocks
        val from = blocks.minOfOrNull { it.time } ?: 0L
        val to = blocks.maxOfOrNull { it.time + it.d * 1000L } ?: 1L
        val level = mapOf(4 to 0, 3 to 1, 2 to 2, 1 to 3, 5 to 2)
        val names = listOf("uyanık", "REM", "hafif", "derin")
        val segs = if (blocks.isEmpty()) emptyList() else store.between(H.SLEEP_STAGE, from - 60_000, to + 60_000)
            .filter { it.b > 0 && it.a in level }
            .map { ChartView.Segment(it.time, it.time + it.b * 1000L, level.getValue(it.a)) }
        val ticks = mutableListOf<Pair<Long, String>>()
        val step = if (to - from > 9 * 3600_000L) 2 else 1
        val cal = Calendar.getInstance().apply {
            timeInMillis = from; set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.HOUR_OF_DAY, 1)
            while (get(Calendar.HOUR_OF_DAY) % step != 0) add(Calendar.HOUR_OF_DAY, 1)
        }
        while (cal.timeInMillis <= to) { ticks += cal.timeInMillis to hourF.format(cal.time); cal.add(Calendar.HOUR_OF_DAY, step) }
        v.setSegments(segs, from, to, ticks, names, listOf(awakeC, remC, lightC, deepC)) { s ->
            "${hourF.format(Date(s.start))}–${hourF.format(Date(s.end))}  ${names[s.level]}  ${(s.end - s.start) / 60_000} dk"
        }
        return v
    }

    fun sleepLegend(): CharSequence = colored(
        "■ " to deepC, "derin   " to null, "■ " to lightC, "hafif   " to null,
        "■ " to remC, "REM   " to null, "■ " to awakeC, "uyanık" to null,
    )

    private fun monthStart(t: Long) = Calendar.getInstance().apply {
        timeInMillis = Stats.dayStart(t); set(Calendar.DAY_OF_MONTH, 1)
    }.timeInMillis

    private fun hourlySteps(): List<Pair<Long, Int>> {
        val today = Stats.dayStart(now)
        val byHour = store.since(H.SPORT, today).groupBy { (it.time - today) / 3600_000L }
        return (0 until 24).map { h -> (today + h * 3600_000L) to (byHour[h.toLong()]?.sumOf { it.a } ?: 0) }
    }

    private fun stepsChart(span: Span, interactive: Boolean): View {
        val v = ChartView(ctx).apply { this.interactive = interactive }
        val green = Metric.STEPS.color
        val kFmt: (Float) -> String = { if (it >= 1000) "%.1fb".format(tr, it / 1000).replace(",0b", "b") else ChartView.fmtNum(it) }
        val bars = when (span) {
            Span.SON -> hourlySteps().map { (t, s) ->
                ChartView.Bar(hourF.format(Date(t)).take(2), listOf(s.toFloat()), "${hourF.format(Date(t))}–${hourF.format(Date(t + 3600_000L))}: $s adım")
            }
            Span.YIL -> Stats.dailySteps(store, 365).filter { it.second > 0 }.groupBy { monthStart(it.first) }.toSortedMap()
                .map { (mo, g) ->
                    val a = g.map { it.second }.average().toInt()
                    ChartView.Bar(monShortF.format(Date(mo)), listOf(a.toFloat()), "${monthF.format(Date(mo))}: günlük ortalama $a adım")
                }
            else -> Stats.dailySteps(store, span.days).map { (t, s) ->
                ChartView.Bar(dayF.format(Date(t)), listOf(s.toFloat()), "${wdF.format(Date(t))}: $s adım")
            }
        }
        v.setBars(bars, listOf(green), fmt = kFmt, top = if (span == Span.SON) null else { x -> kFmt(x) })
        return v
    }

    // ---- liste ----

    fun rows(m: Metric, span: Span): List<Row> = when (m) {
        Metric.BP -> (if (span == Span.SON) bpAll().takeLast(20) else bpFor(span)).reversed().map {
            val c = BpClass.of(it.a, it.b)
            Row(groupF.format(Date(it.time)), hourF.format(Date(it.time)),
                listOf("${it.a}" to "SİS\nmmHg", "${it.b}" to "DİA\nmmHg", (if (it.c > 0) "${it.c}" else "–") to "Nabız\natım/dk"),
                c.color, tag = c.name + if (it.d == 2) " • manşon" else " • otomatik", bp = it)
        }
        Metric.SLEEP -> Stats.nights(store, if (span == Span.SON) 7 else span.days).filter { it.total > 0 }.reversed().map { n ->
            Row(monthF.format(Date(n.end)), wdF.format(Date(n.end)),
                listOf(hmShort(n.total) to "toplam", hmShort(n.deep) to "derin", hmShort(n.light) to "hafif", hmShort(n.rem) to "REM"),
                deepC, tag = if (n.awake > 0) "uyanık ${hmShort(n.awake)}" else null, nightEnd = n.end)
        }
        Metric.STEPS -> if (span == Span.SON) hourlySteps().filter { it.second > 0 }.reversed().map { (t, s) ->
            Row("Bugün, saat saat", "${hourF.format(Date(t))}–${hourF.format(Date(t + 3600_000L))}", listOf("$s" to "adım"), m.color)
        } else Stats.dailySteps(store, span.days).filter { it.second > 0 }.reversed().map { (t, s) ->
            Row(monthF.format(Date(t)), wdF.format(Date(t)), listOf("$s" to "adım"), m.color)
        }
        else -> {
            val raw = values(m, spanFrom(span))
            if (span == Span.SON || span == Span.HAFTA) raw.takeLast(300).reversed().map { (t, x) ->
                Row(groupF.format(Date(t)), hourF.format(Date(t)), listOf(fmt(m, x) to m.unit), statusColor(m, x))
            } else daily(raw).reversed().map {
                Row(monthF.format(Date(it.day)), wdF.format(Date(it.day)),
                    listOf(fmt(m, it.min) to "en düşük", fmt(m, it.avg) to "ortalama", fmt(m, it.max) to "en yüksek"),
                    m.color, tag = "${it.n} ölçüm")
            }
        }
    }
}

/** Programla kurulan arayüz parçaları. */
object Ui {
    const val BG = 0xFFEEF1F5.toInt()
    const val TEXT = 0xFF1F2937.toInt()
    const val MUTED = 0xFF6B7280.toInt()
    const val ACCENT = 0xFF1E3A8A.toInt()

    fun dp(ctx: Context, v: Number) = (v.toFloat() * ctx.resources.displayMetrics.density).toInt()

    fun card(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(ctx, 12)
        setPadding(p, p, p, dp(ctx, 6))
        background = GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = dp(ctx, 10).toFloat() }
    }

    /** Son / Hafta / Ay / Yıl seçici. */
    fun segmented(ctx: Context, selected: Span, onSelect: (Span) -> Unit): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        background = GradientDrawable().apply {
            setColor(0xFFFFFFFF.toInt()); cornerRadius = dp(ctx, 8).toFloat(); setStroke(dp(ctx, 1), 0xFFCBD5E1.toInt())
        }
        Span.entries.forEach { s ->
            addView(TextView(ctx).apply {
                text = s.label; textSize = 16f; gravity = Gravity.CENTER
                setPadding(0, dp(ctx, 9), 0, dp(ctx, 9))
                if (s == selected) {
                    setTextColor(0xFFFFFFFF.toInt())
                    background = GradientDrawable().apply { setColor(ACCENT); cornerRadius = dp(ctx, 8).toFloat() }
                } else setTextColor(TEXT)
                setOnClickListener { if (s != selected) onSelect(s) }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
    }

    /** Solda başlık, sağda büyük son değer ve birimi, altında son ölçüm zamanı ve özet. */
    fun header(ctx: Context, title: String, h: Vitals.Header, chevron: Boolean): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            addView(TextView(ctx).apply {
                text = if (chevron) "$title  ›" else title
                textSize = 22f; setTextColor(TEXT); typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(TextView(ctx).apply {
                val sb = SpannableStringBuilder(h.value)
                val s = sb.length
                sb.append(" ").append(h.unit)
                sb.setSpan(AbsoluteSizeSpan(12, true), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(ForegroundColorSpan(MUTED), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                text = sb; textSize = 30f; setTextColor(TEXT)
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            })
        })
        addView(TextView(ctx).apply {
            text = h.sub; textSize = 12f; setTextColor(MUTED); gravity = Gravity.END
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(TextView(ctx).apply {
            text = h.summary; textSize = 13f; setTextColor(0xFF374151.toInt()); setPadding(0, dp(ctx, 4), 0, dp(ctx, 2))
        })
    }
}
