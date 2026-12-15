package tr.cenk.watchlink

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Saat ayarları. Saatten okunamayan ayarlar (hareketsizlik, rahatsız etmeyin, ekran) telefonda saklanır
 * ve yalnızca kullanıcı değiştirince saate gönderilir; saatin menüsünden yapılan değişiklikleri ezmez.
 * Komut biçimleri HealthWear kodundan çıkarıldı.
 */
@SuppressLint("SetTextI18n")
class SettingsActivity : Activity(), WatchClient.Listener {

    private val prefs by lazy { getSharedPreferences("watch", MODE_PRIVATE) }
    private val notify by lazy { NotifyPrefs(applicationContext) }
    private lateinit var page: LinearLayout
    /** Şu anki ayar kartı; header() yeni kart açar. */
    private lateinit var root: LinearLayout
    private lateinit var alarmBox: LinearLayout
    private lateinit var alarmInfo: TextView
    private lateinit var batteryInfo: TextView
    private var alarms: List<YcProtocol.Alarm> = emptyList()
    private var maxAlarms = 0
    private val dayNames = arrayOf("Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz")
    private val pad by lazy { (16 * resources.displayMetrics.density).toInt() }

    private val client get() = WatchBus.client

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = Shell.screen(this, "Ayarlar", Shell.Tab.SETTINGS).content
        root = page
        buildNotifications()
        alarmSection = section { buildAlarms() }
        sedSection = section { buildSedentary() }
        dndSection = section { buildDnd() }
        screenSection = section { buildScreen() }
        applyFeatures()
        buildClock()
        buildBackground()
    }

    override fun onStart() {
        super.onStart()
        WatchBus.listeners += this
        WatchBus.screenStarted()
        refreshBattery()
        requestAlarms()
    }

    override fun onStop() {
        WatchBus.listeners -= this
        WatchBus.screenStopped(this)
        super.onStop()
    }

    // ---- saatin desteklemediği bölümleri gizleme ----

    /** Başlık + içerik; saat desteklemiyorsa içerik gizlenir, yerine açıklama görünür. */
    private class Section(val body: List<View>, val unsupported: TextView)

    private lateinit var alarmSection: Section
    private lateinit var sedSection: Section
    private lateinit var dndSection: Section
    private lateinit var screenSection: Section

    private fun section(build: () -> Unit): Section {
        build()
        val body = (0 until root.childCount).map { root.getChildAt(it) }
        val note = TextView(this).apply {
            textSize = 13.5f; setTextColor(Ui.MUTED); visibility = View.GONE; setPadding(0, pad / 2, 0, pad / 2)
        }
        root.addView(note, 0)
        return Section(body, note)
    }

    private fun Section.supported(ok: Boolean, why: String) {
        body.forEach { it.visibility = if (ok) View.VISIBLE else View.GONE }
        unsupported.visibility = if (ok) View.GONE else View.VISIBLE
        unsupported.text = why
    }

    /** Saatin bağlanırken bildirdiği özelliklere göre (0x0201). Henüz bilinmiyorsa hepsi gösterilir. */
    private fun applyFeatures() {
        val f = client?.features ?: return
        alarmSection.supported(f.alarmCount != 0,
            "Bu saat telefondan alarm kurmayı desteklemiyor (saat \"0 alarm\" bildiriyor; HealthWear de bu menüyü göstermez). " +
                "Alarmı saatin kendi menüsünden kurun.")
        sedSection.supported(f.sedentary, "Bu saat hareketsizlik hatırlatıcısını desteklemediğini bildiriyor.")
        dndSection.supported(f.dnd, "Bu saat telefondan rahatsız etmeyin ayarını desteklemediğini bildiriyor.")
        screenSection.supported(f.raiseScreen, "Bu saat bu ayarı telefondan değiştirmeyi desteklemediğini bildiriyor.")
    }

    // ---- yardımcılar ----

    /** Grup başlığı ve altında beyaz, köşeleri yuvarlak bir ayar kartı. */
    private fun header(text: String) {
        page.addView(TextView(this).apply {
            this.text = text; textSize = 15f; setTextColor(0xFF374151.toInt()); setTypeface(typeface, Typeface.BOLD)
            setPadding(pad / 4, pad, 0, pad / 2)
        })
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 3, pad, pad / 3)
            background = GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = 12 * resources.displayMetrics.density }
        }
        page.addView(root)
    }

    private fun note(text: String) = TextView(this).apply {
        this.text = text; textSize = 12.5f; setTextColor(Ui.MUTED); setPadding(0, 0, 0, pad / 3)
    }.also { root.addView(it) }

    private fun button(label: String, action: () -> Unit) = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
        text = label; isAllCaps = false; textSize = 14.5f; setTextColor(Ui.ACCENT); setOnClickListener { action() }
    }

    private fun buttons(vararg b: Button) = root.addView(LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        b.forEach { addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
    })

    private fun tint(sw: Switch) {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        sw.thumbTintList = android.content.res.ColorStateList(states, intArrayOf(Ui.ACCENT, 0xFFF8FAFC.toInt()))
        sw.trackTintList = android.content.res.ColorStateList(states, intArrayOf(0x881E3A8A.toInt(), 0xFFCBD5E1.toInt()))
    }

    /** Solda yazı, sağda anahtar. */
    private fun switch(label: String, checked: Boolean, onChange: (Boolean) -> Unit): Switch {
        val sw = Switch(this).apply { isChecked = checked; tint(this); setOnCheckedChangeListener { _, on -> onChange(on) } }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, pad * 2 / 3, 0, pad * 2 / 3)
            addView(TextView(this@SettingsActivity).apply { text = label; textSize = 16f; setTextColor(Ui.TEXT) },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(sw)
            setOnClickListener { sw.toggle() }
        })
        return sw
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    /** Saate gönderir; bağlı değilse kullanıcıyı uyarır. */
    private fun send(frame: ByteArray, label: String): Boolean {
        val c = client
        if (c == null || !c.isReady) { toast("Saat bağlı değil; ayar bağlanınca gönderilmez, tekrar deneyin"); return false }
        c.send(frame, label)
        return true
    }

    private fun hhmm(min: Int) = "%02d:%02d".format(min / 60, min % 60)

    private fun pickTime(title: String, current: Int, done: (Int) -> Unit) {
        TimePickerDialog(this, { _, h, m -> done(h * 60 + m) }, current / 60, current % 60, true)
            .apply { setTitle(title) }.show()
    }

    private fun pickDays(current: BooleanArray, done: (BooleanArray) -> Unit) {
        val sel = current.copyOf()
        AlertDialog.Builder(this)
            .setTitle("Günler")
            .setMultiChoiceItems(arrayOf("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar"), sel) { _, i, on -> sel[i] = on }
            .setPositiveButton("Tamam") { _, _ -> done(sel) }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun daysText(mask: Int): String {
        val d = (0 until 7).filter { mask and (1 shl it) != 0 }
        return when {
            d.isEmpty() -> "tek sefer"
            d.size == 7 -> "her gün"
            d == listOf(0, 1, 2, 3, 4) -> "hafta içi"
            d == listOf(5, 6) -> "hafta sonu"
            else -> d.joinToString(" ") { dayNames[it] }
        }
    }

    // ---- arka plan ----

    private fun buildBackground() {
        header("Uygulama")
        switch("Uygulama kapalıyken de saate bağlı kal", prefs.getBoolean("background", true)) { on ->
            prefs.edit().putBoolean("background", on).apply()
            // Kapalıyken servis ana ekran açıkken çalışır, ana ekrandan çıkınca durur.
            if (on) WatchService.start(this)
        }
        note("Açıkken bildirimler saate gider, bağlantı koparsa saat menzile girince yeniden bağlanır ve " +
            "saatte bir senkron yapılır. Bildirim çubuğunda küçük bir \"WatchLink\" bildirimi durur (Android bunu zorunlu tutar).")
        batteryInfo = note("")
        buttons(button("Pil kısıtlamasını kaldır") { askBatteryExemption() })
    }

    private fun refreshBattery() {
        val pm = getSystemService(PowerManager::class.java)
        batteryInfo.text = if (pm.isIgnoringBatteryOptimizations(packageName))
            "Pil kısıtlaması: kaldırıldı ✓"
        else
            "Pil kısıtlaması: AÇIK — Android arka plandaki bağlantıyı kesebilir. Aşağıdaki düğmeyle kaldırın."
    }

    @SuppressLint("BatteryLife")
    private fun askBatteryExemption() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    // ---- bildirimler ----

    private fun buildNotifications() {
        header("Saate bildirim iletimi")
        fun toggle(label: String, get: () -> Boolean, set: (Boolean) -> Unit) = switch(label, get()) { on ->
            set(on)
            if (on && !NotifyForwarder.hasAccess(this)) askNotificationAccess()
            client?.takeIf { it.isReady }?.send(YcProtocol.notifySetting(notify.calls, notify.sms, notify.apps), "Bildirim ayarı")
        }
        toggle("SMS'leri saate ilet", { notify.sms }, { notify.sms = it })
        toggle("Uygulama bildirimlerini (push) saate ilet", { notify.apps }, { notify.apps = it })
        toggle("Gelen arama uyarısını saate ilet", { notify.calls }, { notify.calls = it })
        buttons(
            button("Test bildirimi") { sendTestMessages() },
            button("Bluetooth sesli görüşme") { openBluetoothCallSettings() },
        )
    }

    /** Saatin hangi türleri gösterdiğini görmek için: 3 sn arayla tür 3, 10 (WhatsApp), 20 (diğer). */
    private fun sendTestMessages() {
        listOf(YcProtocol.MSG_OTHER, 10, YcProtocol.MSG_GENERIC).forEachIndexed { i, t ->
            root.postDelayed({
                client?.takeIf { it.isReady }?.send(YcProtocol.message(t, "Test tür $t", "WatchLink deneme mesajı"), "Test tür $t")
            }, i * 3000L)
        }
    }

    private fun askNotificationAccess() {
        AlertDialog.Builder(this)
            .setTitle("Bildirim erişimi")
            .setMessage("SMS ve uygulama bildirimlerini saate iletebilmek için WatchLink'e bildirim erişimi verin. " +
                "Bildirimler yalnızca Bluetooth ile saate gider; internet izni yoktur.")
            .setPositiveButton("Ayarları aç") { _, _ -> startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun openBluetoothCallSettings() {
        AlertDialog.Builder(this)
            .setTitle("Bluetooth sesli görüşme")
            .setMessage("Saatle konuşma (hoparlör/mikrofon) klasik Bluetooth \"Telefon aramaları\" profiliyle çalışır. " +
                "Android bunu sıradan uygulamaların açıp kapatmasına izin vermiyor.\n\n" +
                "Kapatmak/açmak için: Bluetooth ayarları → saatin sesli görüşme adı → ⚙ → \"Telefon aramaları\" anahtarı.")
            .setPositiveButton("Bluetooth ayarlarını aç") { _, _ -> startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
            .setNegativeButton("Kapat", null)
            .show()
    }

    // ---- alarmlar ----

    private fun buildAlarms() {
        header("Alarmlar (saatte)")
        alarmInfo = note("Saatten okunuyor…")
        alarmBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(alarmBox)
        buttons(button("Alarm ekle") { addAlarm() }, button("Yenile") { requestAlarms() })
    }

    private fun requestAlarms() {
        val c = client
        if (c == null || !c.isReady) { alarmInfo.text = "Saat bağlı değil"; return }
        if (c.features?.alarmCount == 0) return
        c.send(YcProtocol.alarmList(), "Alarm listesi")
    }

    private fun showAlarms() {
        alarmBox.removeAllViews()
        alarmInfo.text = if (alarms.isEmpty()) "Alarm yok (saat en çok $maxAlarms alarm destekliyor)"
        else "${alarms.size}/$maxAlarms alarm"
        alarms.sortedBy { it.hour * 60 + it.minute }.forEach { a ->
            alarmBox.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(Switch(this@SettingsActivity).apply {
                    text = "%02d:%02d  %s".format(a.hour, a.minute, daysText(a.mask and 0x7F))
                    textSize = 18f
                    isChecked = a.enabled
                    tint(this)
                    setOnCheckedChangeListener { _, on ->
                        val mask = (a.mask and 0x7F) or (if (on) 0x80 else 0)
                        send(YcProtocol.alarmModify(a.hour, a.minute, a.hour, a.minute, mask), "Alarm ${if (on) "aç" else "kapat"}")
                    }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(button("Sil") {
                    AlertDialog.Builder(this@SettingsActivity)
                        .setMessage("%02d:%02d alarmı silinsin mi?".format(a.hour, a.minute))
                        .setPositiveButton("Sil") { _, _ -> send(YcProtocol.alarmDelete(a.hour, a.minute), "Alarm sil") }
                        .setNegativeButton("Vazgeç", null)
                        .show()
                })
            })
        }
    }

    private fun addAlarm() {
        if (maxAlarms in 1..alarms.size) { toast("Saat en çok $maxAlarms alarm alıyor"); return }
        pickTime("Alarm saati", 7 * 60) { t ->
            if (alarms.any { it.hour * 60 + it.minute == t }) { toast("Bu saatte zaten alarm var"); return@pickTime }
            pickDays(BooleanArray(7) { it < 5 }) { days ->
                send(YcProtocol.alarmAdd(t / 60, t % 60, YcProtocol.dayMask(days, true)), "Alarm ekle")
            }
        }
    }

    // ---- hareketsizlik ----

    private lateinit var sedText: TextView

    private fun buildSedentary() {
        header("Hareketsizlik hatırlatıcısı")
        switch("Uzun süre hareketsiz kalınca titret", prefs.getBoolean("sed_on", false)) { on ->
            prefs.edit().putBoolean("sed_on", on).apply(); sendSedentary()
        }
        sedText = note("")
        buttons(
            button("Sıklık") {
                val opts = intArrayOf(30, 45, 60, 90, 120)
                AlertDialog.Builder(this).setTitle("Hatırlatma sıklığı")
                    .setItems(opts.map { "$it dakika" }.toTypedArray()) { _, i ->
                        prefs.edit().putInt("sed_interval", opts[i]).apply(); sendSedentary()
                    }.show()
            },
            button("Saatler") {
                val p = sedTimes()
                pickTime("Sabah başlangıç", p[0]) { a0 -> pickTime("Sabah bitiş", p[1]) { a1 ->
                    pickTime("Öğleden sonra başlangıç", p[2]) { p0 -> pickTime("Öğleden sonra bitiş", p[3]) { p1 ->
                        prefs.edit().putInt("sed_am0", a0).putInt("sed_am1", a1).putInt("sed_pm0", p0).putInt("sed_pm1", p1).apply()
                        sendSedentary()
                    } } } }
            },
            button("Günler") {
                pickDays(sedDays()) { d ->
                    prefs.edit().putInt("sed_days", YcProtocol.dayMask(d, false)).apply(); sendSedentary()
                }
            },
        )
        updateSedText()
    }

    private fun sedTimes() = intArrayOf(
        prefs.getInt("sed_am0", 9 * 60), prefs.getInt("sed_am1", 12 * 60),
        prefs.getInt("sed_pm0", 13 * 60 + 30), prefs.getInt("sed_pm1", 18 * 60),
    )

    private fun sedDays() = BooleanArray(7) { prefs.getInt("sed_days", 0x1F) and (1 shl it) != 0 }

    private fun updateSedText() {
        val t = sedTimes()
        sedText.text = "Her ${prefs.getInt("sed_interval", 60)} dk, ${hhmm(t[0])}–${hhmm(t[1])} ve ${hhmm(t[2])}–${hhmm(t[3])}, " +
            daysText(prefs.getInt("sed_days", 0x1F))
    }

    private fun sendSedentary() {
        updateSedText()
        val t = sedTimes()
        val mask = YcProtocol.dayMask(sedDays(), prefs.getBoolean("sed_on", false))
        send(YcProtocol.sedentary(t[0], t[1], t[2], t[3], prefs.getInt("sed_interval", 60), mask), "Hareketsizlik ayarı")
    }

    // ---- rahatsız etmeyin ----

    private lateinit var dndText: TextView

    private fun buildDnd() {
        header("Rahatsız etmeyin")
        switch("Bu saatlerde saat titremesin", prefs.getBoolean("dnd_on", false)) { on ->
            prefs.edit().putBoolean("dnd_on", on).apply(); sendDnd()
        }
        dndText = note("")
        buttons(button("Saatleri değiştir") {
            pickTime("Başlangıç", prefs.getInt("dnd_start", 22 * 60)) { s ->
                pickTime("Bitiş", prefs.getInt("dnd_end", 7 * 60)) { e ->
                    prefs.edit().putInt("dnd_start", s).putInt("dnd_end", e).apply(); sendDnd()
                }
            }
        })
        updateDndText()
    }

    private fun updateDndText() {
        dndText.text = "${hhmm(prefs.getInt("dnd_start", 22 * 60))} – ${hhmm(prefs.getInt("dnd_end", 7 * 60))}"
    }

    private fun sendDnd() {
        updateDndText()
        send(YcProtocol.doNotDisturb(prefs.getBoolean("dnd_on", false), prefs.getInt("dnd_start", 22 * 60), prefs.getInt("dnd_end", 7 * 60)), "Rahatsız etmeyin")
    }

    // ---- ekran ----

    private fun buildScreen() {
        header("Ekran")
        switch("Bileği kaldırınca ekranı aç", prefs.getBoolean("raise", true)) { on ->
            prefs.edit().putBoolean("raise", on).apply()
            send(YcProtocol.raiseScreen(on), "Bileği kaldırınca ekran")
        }
    }

    // ---- saat ----

    private fun buildClock() {
        header("Saat")
        buttons(
            button("Saati telefona göre ayarla") { send(YcProtocol.setTime(), "Saat ayarı") },
            button("Cihaz bilgisi") { send(YcProtocol.deviceInfo(), "Cihaz bilgisi") },
        )
        note("Saat her bağlanışta otomatik ayarlanır.")
    }

    // ---- saatten gelen yanıtlar ----

    private val settingTypes = mapOf(
        YcProtocol.TYPE_SEDENTARY to "Hareketsizlik",
        YcProtocol.TYPE_DND to "Rahatsız etmeyin",
        YcProtocol.TYPE_RAISE_SCREEN to "Ekran",
        YcProtocol.TYPE_SET_TIME to "Saat",
    )

    override fun onPacket(packet: YcProtocol.Packet) {
        when (packet) {
            is YcProtocol.Packet.SupportFunction -> { applyFeatures(); requestAlarms() }
            is YcProtocol.Packet.AlarmList -> {
                maxAlarms = packet.supported; alarms = packet.alarms; showAlarms()
            }
            is YcProtocol.Packet.AlarmResult -> {
                if (packet.code == 0) toast("Saat alarmı kaydetti") else toast("Saat alarmı kabul etmedi (kod ${packet.code})")
                requestAlarms()
            }
            is YcProtocol.Packet.Ack -> settingTypes[packet.dataType]?.let { name ->
                val ok = packet.payload.isEmpty() || packet.payload[0].toInt() == 0
                toast(if (ok) "$name: saat kaydetti" else "$name: saat yanıtı ${YcProtocol.hex(packet.payload)}")
            }
            is YcProtocol.Packet.Error -> {
                val name = settingTypes[packet.dataType] ?: if (packet.dataType == YcProtocol.TYPE_ALARM) "Alarm" else null
                name?.let { toast("$name: saat desteklemiyor (${packet.meaning})") }
            }
            else -> Unit
        }
    }

    override fun onReady() = requestAlarms()
    override fun onStatus(text: String) = Unit
    override fun onLog(text: String) = Unit
    override fun onHeartRate(bpm: Int) = Unit
    override fun onSyncDone(results: Map<YcProtocol.History, List<YcProtocol.Sample>>) = Unit
}
