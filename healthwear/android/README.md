# WatchLink

HealthWear yerine kullanılan, internet izni olmayan basit Android istemcisi (Yucheng/YCBT saatler).
Protokol notları: `../ANALIZ.md`.

## Özellikler (v0.4)
- Doğrulanmış bağlantı sırası: MTU 185 → `be940003` indication → `be940001` indication
- Saat ayarı, cihaz bilgisi (pil, firmware), saati bul
- Standart Heart Rate (0x180D) servisinden canlı nabız
- Geçmiş senkronu: adım, uyku, nabız, tansiyon, SpO2, ateş; telefonda SQLite'ta saklanır, tekrarlar ayıklanır
- Tansiyon ölçümü saatin menüsünden başlatılır (telefondan başlatma bu saatte desteklenmiyor)
- Giden/gelen paketlerin hex kaydı

## Derleme
- GitHub Actions: `.github/workflows/healthwear-android.yml`, çıktı `WatchLink-debug-apk` artifact'i
- Yerel: `gradle testDebugUnitTest assembleDebug` (Gradle 8.14+, JDK 17+, Android SDK 35)

## Kullanım
HealthWear'ı durdurun (saat aynı anda tek uygulamaya bağlanır), WatchLink'i açın, eşleşmiş cihazlardan saati seçin.

## v0.7 — saate iletim anahtarları (hepsi varsayılan KAPALI)

- **SMS'leri saate ilet**: varsayılan SMS uygulamasının bildirimi kullanılır; SMS okuma izni istenmez.
- **Uygulama bildirimlerini (push) saate ilet**: WhatsApp vb. tüm uygulamalar (başlıkta uygulama adı).
- **Gelen arama uyarısını saate ilet**: arama bildirimi saate mesaj olarak gider.
- Her değişiklikte saate `0x010A` bildirim ayarı gönderilir (hepsi kapalıysa saatin bildirim anahtarı kapanır).
- **Bluetooth sesli görüşme**: klasik Bluetooth "Telefon aramaları" profilidir; Android bunu normal
  uygulamaların değiştirmesine izin vermez. Düğme, Bluetooth ayarlarını açar.
- İletim yalnızca WatchLink açıkken (arka planda listede dururken) ve saate bağlıyken çalışır.
- Komut biçimleri HealthWear kodundan çıkarıldı (`settingNotify`, `appSengMessageToDevice`); saatte henüz doğrulanmadı.

## v0.7.1
- SMS ve WhatsApp iletimi saatte doğrulandı (uygulama bildirimleri tür 3 ile).
- Saatin yazı tipinde ş ğ ı İ ö yok; tutarlılık için tüm Türkçe harfler (ç ğ ı İ ö ş ü) düz harf olarak gönderilir (v0.7.3).
- Bağlanınca özellik listesi (0x0201) okunup kayda yazılır; "Test bildirimi" düğmesi tür 3, 10, 20'yi dener.

## v0.7.4
- Saate yalnızca telefonda sesli/titreşimli uyarı veren bildirimler gider. Sistem ve şarj bildirimleri, sessiz bildirimler,
  "bir kez uyar" işaretli bildirimlerin güncellemeleri (ör. şarj yüzdesi) gönderilmez; kayıtta nedeni yazılır.

## v0.8 — uyku
- Yeni biçim (0xFFFF) uyku bloklarında derin/hafif/REM toplamları, HealthWear gibi dilimlerden hesaplanır.
- Uyku dilimleri (derin, hafif, REM, uyanık, şekerleme) ayrı saklanır ve Health Connect'e aşama olarak yazılır.
- Özet, HealthWear gibi önceki gün 20:00 – o gün 20:00 arasındaki tüm blokları toplar ve blok saatlerini gösterir.
- Veritabanı v2: eski uyku kayıtları silinir, bir sonraki senkronda saatten yeniden okunur.

## v0.9 — arka plan, grafikler, ayarlar
- **Arka plan servisi** (`WatchService`, ön plan servisi, tür `connectedDevice`): bağlantı uygulama kapalıyken de sürer;
  koparsa Android'in arka plan bağlanmasıyla saat menzile girince yeniden bağlanır; saatte bir senkron; telefon açılınca başlar.
  "Uygulama kapalıyken de saate bağlı kal" kapatılırsa servis yalnızca uygulama ekranları açıkken çalışır.
- **Grafikler** (kütüphanesiz): tansiyon, uyku (gece toplamı, derin/hafif/REM), günlük adım, son 24 saat nabız, SpO2; 7/30/90 gün.
- **Ayarlar**: bildirim iletimi, alarmlar (saatten okunur; ekle/sil/aç-kapa), hareketsizlik hatırlatıcısı,
  rahatsız etmeyin, bileği kaldırınca ekran, saat ayarı, pil kısıtlaması.
- Alarm/hatırlatıcı komutları HealthWear kodundan (`settingAddAlarm`, `settingLongsite`, `settingNotDisturb`,
  `settingRaiseScreen`); saatte henüz doğrulanmadı.

## v0.9.1
- Alarm komutu (0x0101) bu saatte "desteklenmeyen anahtar" (FC) döndü. HealthWear alarm menüsünü yalnızca özellik
  listesindeki alarm sayısı (0x0201 bayt 2) 0'dan büyükse gösteriyor. WatchLink artık bu listeye göre alarm,
  hareketsizlik (bayt 6 bit 7), rahatsız etmeyin (bayt 6 bit 1) ve bilek kaldırma (bayt 6 bit 0) bölümlerini gizler.

## v0.10 — ikon ve ayrıntılı grafikler
- Uygulama ikonu (uyarlanabilir ikon): uygulama listesinde "WatchLink" olarak görünür. Önceki sürümde sistemin
  Bluetooth durum simgesi kullanılmıştı, bu yüzden ikon görünmüyordu.
- Grafikler kartlara ayrıldı: her kartta başlık, birim/açıklama, renk açıklaması, grafik ve özet var.
- Grafiğe dokununca (veya parmağı kaydırınca) o noktanın değeri ve saati üstte gösterilir.
- Eksenler okunaklı adımlarla (1/2/2,5/5 × 10ⁿ) çizilir; kenardaki saat etiketleri kesilmez;
  veri olmayan uzun aralıklar çizgiyle birleştirilmez.
- Yeni grafikler: son gecenin uyku evreleri (hipnogram), günlük nabız aralığı (en düşük–en yüksek, ortalama),
  vücut ısısı, HRV, solunum. Tansiyonda 120/80 referans çizgileri.
- Gerçek cihazda henüz görülmedi.

## v0.11 — iHealth benzeri bilgi düzeni
- **Ölçümlerim** (pano): Son / Hafta / Ay / Yıl seçici; her kartta başlık, sağda büyük son değer ve birimi, son ölçüm
  zamanı, aralığın en düşük–en yüksek özeti ve küçük grafik. Karta dokununca ayrıntı açılır.
- Tansiyon grafiği: her ölçüm bir sütun; dolu nokta sistolik, içi boş nokta diyastolik, arası ölçümün sınıf renginde
  kesikli çizgi; günler açık/koyu şeritle ayrılır; altta saat ve tarih.
- **Ayrıntı ekranı**: büyük grafik (dokununca değer) ve günlere ayrılmış liste (solda sınıf renkli çubuk, saat, büyük değerler).
  Ay/Yıl görünümünde sürekli ölçümler günlük en düşük/ortalama/en yüksek olarak listelenir. Uykuda geceye dokununca evreleri gösterilir.
- **Tansiyon sonucu**: SİS/DİA/nabız büyük yazı, sınıf (ESH/ISH – WHO-ISH 1999 eşikleri) ve sınıf çizelgesinde ölçümün yeri.
- Ekranlar Robolectric ile örnek veriyle çizilip kontrol edildi; gerçek veriyle cihazda henüz görülmedi.

## v0.12 — yeni ana sayfa, alt menü, Karşılaştır
- Alt menü: Ana sayfa / Ölçümler / Karşılaştır / Saat / Ayarlar. Uygulama kenardan kenara çizilir (Android 15).
- **Ana sayfa**: saatin durumu (bağlı, pil, son senkron, Senkron düğmesi) ve her ölçüm için son değer kutuları;
  tansiyonda sınıf etiketi ve manşon/otomatik ayrımı, uykuda evre çubuğu. Kutuya dokununca ayrıntı açılır.
- **Saat**: bağlantı, pil, yazılım sürümü, son senkron, saati bulma, yeniden bağlanma, saat seçimi, Health Connect
  aktarımı ve bağlantı kaydı (eski ana ekrandaki düğmeler ve kayıt buraya taşındı).
- **Karşılaştır**: en çok 3 ölçüm aynı saat ekseninde (Gece 20–08, Gündüz 08–20, 24 saat; gün ileri/geri).
  Kaydırılan imleç o andaki tüm değerleri yazar. Uyku seçiliyse her evrede ortalama nabız/oksijen vb.;
  değilse her ölçümün en yüksek/en düşük anı ve o sırada diğerlerinin değeri. Saatin kayıt aralığı verinin
  kendisinden hesaplanıp yazılır.
- Saat tansiyonu manşon dışında otomatik olarak da kaydediyor (geçmişte nabızla aynı sayıda kayıt); ekranlarda ayrı gösterilir.
- Kan şekeri (ham) seçenek olarak eklendi; birimi doğrulanmadı.
- **Ayarlar** gruplu kartlar halinde.
