package tr.cenk.watchlink

import android.app.Activity
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView

/** Health Connect'in izin ekranından açılan gizlilik açıklaması (zorunlu). */
class PrivacyActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        setContentView(ScrollView(this).apply {
            addView(TextView(this@PrivacyActivity).apply {
                setPadding(pad, pad, pad, pad)
                textSize = 16f
                text = """
                    WatchLink gizlilik açıklaması

                    • WatchLink'in internet izni yoktur; hiçbir veri telefondan dışarı gönderilmez.
                    • Saatten okunan adım, uyku, nabız, tansiyon, SpO2, ateş ve solunum verileri yalnızca bu telefonda saklanır.
                    • Health Connect'e yalnızca YAZMA izni istenir; WatchLink Health Connect'ten veri okumaz.
                    • İzinleri istediğiniz zaman Health Connect ayarlarından geri alabilirsiniz.
                """.trimIndent()
            })
        })
    }
}
