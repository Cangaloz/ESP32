# HealthWear (com.yucheng.HealthWear) — İlk Analiz Raporu

- **Sürüm:** 1.1.96 (versionCode 2026112114), APKPure XAPK
- **XAPK SHA-256:** `89154f0a1ca3928276afc5926f0bca5f01468ac5d6a75705663bd6e5ad36fab8`
- **Araç:** jadx 1.5.3 (23.157 sınıf, 145 sınıf hatalı dekompile — analiz için sorun değil)
- **Durum:** Statik analiz. Gerçek saatle henüz test edilmedi.

## 1. Bloatware / spamware bulguları

### Reklam SDK'ları
| SDK | Kanıt |
|---|---|
| Google Mobile Ads (AdMob) | `com.google.android.gms.ads` (523 sınıf); AppOpen, Interstitial, Rewarded, Native, Banner |
| DeepAdx (Çin reklam ağı) | `com.deepadx` (96 sınıf), `sdk.deepadx.com`, `oss.deepadx.com` |
| Açılış reklamı | `SplashAdActivity`, `SplashAdapter`, `InterstitialAdapter` |
| Android Privacy Sandbox | `ACCESS_ADSERVICES_AD_ID / ATTRIBUTION / CUSTOM_AUDIENCE / TOPICS`, `AD_ID` |

### Analitik / takip
| SDK | Kanıt |
|---|---|
| Umeng (Alibaba) analitik + push | `com.umeng` (318), `com.efs` (362, Umeng APM); `ulogs.umeng.com`, `errnewlog.umeng.com`, `utoken.umeng.com` ... |
| Firebase Analytics / Measurement | `com.google.firebase.analytics`, `gms.measurement` (407) |
| Facebook SDK (App Events) | `com.facebook.appevents` (109) |
| Baidu Location | `com.baidu.location` |
| JPush | `com.zqh.permission.JPUSH_MESSAGE` |
| Tencent / WeChat / QQ / Weibo paylaşım | `com.tencent.*`, `com.sina.weibo` |
| Install Referrer | `BIND_GET_INSTALL_REFERRER_SERVICE` |

### Bağlandığı sunucular (kodda geçen)
- Üretici: `web-api.ycaviation.com`, `staticpage.ycaviation.com`, `weather-api.ycaviation.com`, `app.storage.ycaviation.com`
- Diğer: `api.aitis.co`, `www.kangyuanai.com`
- Umeng, DeepAdx, Facebook ve Google sunucuları (yukarıda)

### Hassas izinler
`ACCESS_BACKGROUND_LOCATION`, `READ_SMS`, `RECEIVE_SMS`, `READ_CALL_LOG`, `READ_CONTACTS`, `READ_PHONE_STATE`, `ANSWER_PHONE_CALLS`, `CALL_PHONE`, `CAMERA`, `READ/WRITE_EXTERNAL_STORAGE`

SMS, arama ve rehber izinlerinin bir kısmı, gelen arama ve SMS'i saate bildirim olarak iletmek için kullanılıyor gibi görünüyor (`MSmsReceiver`, `NotificationMonitor`). Bu verilerin sunucuya da gidip gitmediği henüz incelenmedi.

**Özet:** Bir saat yardımcı uygulaması için reklam ve takip yükü ağır. "Bloatware/spamware" izleniminiz kodla destekleniyor. 3+ reklam/izleme ağı, açılış ve geçiş reklamları var.

## 2. BLE protokolü (YCBT SDK, `com.yucheng.ycbtsdk`)

### GATT
| Rol | UUID |
|---|---|
| Ana servis | `be940000-7333-be46-b7ae-689e71722bd5` |
| Yazma (komut) | `be940001-...` |
| Yazma 2 (bazı tipler: 0x0A01, 0x0901) | `be940002-...` |
| Yanıt (INDICATION) | `be940003-...` |
| Alternatif: Nordic UART | `6e400001/2/3-b5a3-f393-e0a9-e50e24dcca9e` |
| Alternatif: JieLi çipi | `0000ae00` / `ae01` (yazma) / `ae02` (notify) |
| OTA | Nordic DFU `fe59`, Realtek `5265616C-...` |

Cihazda (ELECTR…2, 07:36:00:01:6C:BF) görülen servisler: `be940000`, Nordic UART `6e400001`, `0xAE00` (JieLi), `0xFEE7`, standart **Heart Rate `0x180D`**. `be940000` var olduğu için SDK komutları `be940001`'e yazar ve `be940003`'ten indication bekler (`BleHelper` servis keşfi). Standart Heart Rate servisi sayesinde nabız, özel protokol gerekmeden okunabilir.

### Paket formatı (`YCBTClientImpl.sendData2Device`)
```
[0] grup (dataType >> 8)
[1] anahtar (dataType & 0xFF)
[2] toplam uzunluk LSB   (= payload + 6)
[3] toplam uzunluk MSB
[4..n-3] payload
[n-2] CRC16 LSB
[n-1] CRC16 MSB
```
CRC16: Nordic `crc16_compute` (CCITT, başlangıç 0xFFFF), başlık + payload üzerinden.

### Komut grupları (`CMD.java`)
`1=Setting, 2=Get, 3=AppControl, 4=DevControl, 5=Health, 6=Real, 7=Collect, 8=Factory, 9=Dial, 10=OtaDevice`

### Örnek komutlar (hesaplanmış; cihazda doğrulanmadı)
| Komut | dataType | Payload | Çerçeve |
|---|---|---|---|
| Cihaz bilgisi | 0x0200 | `47 43` ("GC") | `02 00 08 00 47 43 6f ec` |
| Saati bul | 0x0300 | `01 05 02` | `03 00 09 00 01 05 02 b7 69` |
| Saat ayarla | 0x0100 | yıl(LE16) ay gün sa dk sn haftagünü(Pzt=0) | 2026-12-06 15:40:00 Paz → `01 00 0e 00 ea 07 0c 06 0f 28 00 06 50 1b` |

Diğer anahtarların tam listesi: `com/yucheng/ycbtsdk/core/CMD.java`. Gelen veriyi çözme: `core/DataUnpack.java`.

## 3. Sonraki adımlar
1. Saati bir BLE tarayıcıyla (nRF Connect) tarayıp hangi servisin açık olduğunu görmek.
2. Python + `bleak` ile küçük bir test istemcisi: bağlan → `getDeviceInfo` → `settingTime` → `findDevice`. Bu adım CRC ve formatı doğrular.
3. Adım, nabız, uyku ve SpO2 geçmiş verisinin (`Health` grubu, `DataUnpack`) çözülmesi.
4. Kotlin ile, internet izni olmayan sade Android uygulaması.

## 4. Cihaz üzerinde doğrulama (2026-12-06)

**Sonuç:** `findDevice` çerçevesi `03 00 09 00 01 05 02 B7 69` saati titretti ve ekranında saat simgesi çıktı. Paket formatı ve CRC16 doğrulandı.

### Çalışan bağlantı sırası (nRF Connect ile)
1. HealthWear'ı durdur (aksi halde saat ona bağlanır ve reklam yayınını keser).
2. Saat taramada görünmezse nRF → **BONDED** sekmesinden bağlan.
3. **MTU 185** iste. Bu adım atlanınca indication açılırken saat bağlantıyı kopardı.
4. `be940003` → indication aç.
5. `be940001` → indication aç (bu karakteristik hem yazma hem yanıt kanalı).
6. `be940001`'e komut yaz.

### Cihaz bilgisi yanıtı (dataType 0x0200), `DataUnpack.unpackDeviceInfoData`
Payload (başlık ve CRC hariç):
| Bayt | Alan |
|---|---|
| 0-1 | Cihaz ID (LE16) |
| 2 | Firmware alt sürüm |
| 3 | Firmware ana sürüm |
| 4 | Pil durumu |
| 5 | Pil yüzdesi |
| 6 | Eşleşme durumu |
| 7 | Senkron durumu |
| 8-18 | (≥24 bayt ise) BLE protokol, tansiyon algoritması, dokunmatik, kan şekeri, UI sürümleri, donanım tipi |

### Cihaz bilgisi — gerçek yanıt (2026-12-06)
Gönderilen: `02 00 08 00 47 43 6F EC`. Yanıt `be940001` indication ile geldi (`be940001`'de indication açık olmalı):
```
02 00 1E 00 | A3 00 08 01 00 54 00 01 00 03 49 09 00 00 01 00 00 00 00 00 00 00 00 00 | 71 C8
```
CRC16 hesaplanan 0xC871 = gelen `71 C8`. Doğrulandı.

| Alan | Değer |
|---|---|
| Cihaz ID | 163 (0x00A3) |
| Firmware | 1.08 |
| Pil | %84, durum 0 (şarjda değil) |
| Eşleşme / senkron | 0 / 1 |
| BLE protokol sürümü | 3.0 |
| Tansiyon algoritması | 9.73 |
| Kan şekeri algoritması | 0.1 |
| Dokunmatik / UI / donanım tipi | 0 / 0 / 0 |

## 5. Tansiyon (hava pompalı manşon)

**Cihaz testi (2026-12-06):** `0x032F` (StartMeasurement) → saat `FC` (desteklenmeyen anahtar) döndü.
HealthWear de pompalı ama "TestBlood" desteği olmayan saatlerde ölçüm düğmesini gizliyor (`BloodPressureActivity.java:549-559`).
Sonuç: bu saatte ölçüm yalnızca saatin menüsünden başlatılır.
HealthWear senkrondan sonra geçmişi saatten siler (`DataSyncUtils.java:277`, Health_DeleteBlood); WatchLink silmez.

**Geçmiş doğrulandı (2026-12-06):** Saatin menüsünden yapılan manşonlu ölçüm, WatchLink v0.3'te `0x0508` geçmiş isteğiyle listelendi (başlık → 0x0517 blok → 0x0580 bitiş + CRC).
Ürün: Spovan Electro Pro 2 (hava pompası + çıkarılabilir TPU hava yastığı).

| Adım | Yön | dataType | Payload |
|---|---|---|---|
| Ölçümü başlat / durdur | uygulama → saat | 0x032F | `[1/0, 1]` (tür 1 = tansiyon) |
| Ölçüm sonucu | saat → uygulama | 0x040E | `[tür, sonuç]` 1=başarılı 2=başarısız diğer=iptal |
| Sonuç onayı | uygulama → saat | 0x040E | `[0]` |
| Geçmiş isteği | uygulama → saat | 0x0508 | boş |
| Geçmiş başlığı | saat → uygulama | 0x0508 | payload > 9 bayt ise veri var: `[kayıt LE16][paket LE32][bayt LE32]` |
| Veri blokları | saat → uygulama | 0x0517 | ardışık eklenir |
| Bitiş | saat → uygulama | 0x0580 | `[paket LE16][bayt LE16][CRC16 LE16]` (CRC birleşik veri üzerinden) |
| Bitiş onayı | uygulama → saat | 0x0580 | `[0]` tamam, `[4]` CRC hatası |

Kayıt (8 bayt): `[zaman LE32: 2000-01-01'den yerel saniye][mod][sistolik][diastolik][nabız]`
Mod: `2` = manşonlu "hassas" ölçüm (HealthWear `blood_item_accurate` simgesi, `BloodPressureHisListAdapter.java:43`), diğer = "normal". Cihazda manşonlu ölçüm `2` olarak geldi.
Kaynak: `BloodPressureMeasureActivity`, `YCBTClientImpl.packetDevControlHandle / packetHealthHandle`, `DataUnpack.unpackHealthData` case 8.


## 6. Diğer geçmiş türleri (koddan; cihazda henüz doğrulanmadı)
Hepsi tansiyonla aynı akış: istek (boş payload) → aynı tiple başlık → veri blokları → `0x0580` bitiş + CRC → `0x0580 [0]` onay.
Zaman alanları 2000-01-01'den yerel saniye (LE32).

| Tür | İstek | Veri bloğu | Kayıt |
|---|---|---|---|
| Adım/spor | 0x0502 | 0x0511 | 14 B: başlangıç, bitiş, adım LE16, mesafe LE16, kalori LE16 |
| Uyku | 0x0504 | 0x0513 | Blok: `[2 B][blok uzunluğu LE16][başlangıç][bitiş][derinSayı LE16][hafifSayı LE16][derin LE16][hafif LE16]` + 8 B segmentler `[tür][zaman LE32][süre LE24 sn]` (tür 0xF4 = uyanık). derinSayı=0xFFFF ise yeni biçim: `[REM][derin][hafif]` saniye; değilse derin/hafif dakika |
| Nabız | 0x0506 | 0x0515 | 6 B: zaman, mod, nabız |
| Tansiyon | 0x0508 | 0x0517 | 8 B (yukarıda) |
| Tüm veriler | 0x0509 | 0x0518 | 20 B: zaman, adım LE16, nabız, sis, dia, SpO2, solunum, HRV, CVRR, ateş tam, ateş ondalık, yağ tam, yağ ondalık, kan şekeri, 2 B |
| ~~SpO2~~ | ~~0x051A~~ | | **Bu saatte yanıt yok** (cihaz testi). HealthWear de istemiyor; SpO2/ateş/solunum/HRV/şeker `0x0509` içinden alınır (`DataSyncUtils.syncData`) |

Kaynak: `DataUnpack.unpackHealthData` case 2/4/6/8/26/30, `CMD.KEY_Health`.

## 7. Bildirim iletimi (saatte doğrulandı)

- `0x010A` bildirim ayarı: `[açık, maske1, maske2, maske3, 0 x7]`; maske HealthWear'in 21 karakterlik dizisi (0 arama, 1 SMS, 2..20 uygulamalar), MSB önce.
- `0x0308` mesaj: `[tür, başlık UTF-8, 0, metin UTF-8, 0]`; saat `03 08 07 00 00 8D FF` (`{0}`) ile onaylar.
  SMS = tür 1, WhatsApp tür 3 ile göründü.
- Saatin yazı tipinde ş ğ ı İ ö yok; WatchLink tüm Türkçe harfleri düz harfe çevirir.
- Daha önce "bilinmeyen" sanılan `02 0B ... 08 01 B0 00 18 00 1A 00` (ekran bilgisi) ve `03 08 07 00 00 8D FF`
  paketleri, telefonda çalışan HealthWear'in bildirim iletiminin yanıtlarıymış (saatin yanıtları telefondaki tüm
  BLE istemcilerine gider). HealthWear kaldırılınca telefondaki şarj bildirimlerinin saate gitmesi durdu.

## 8. Uyku (saatte doğrulandı, 2026-12-07)

- Bir gece iki blok halinde geldi (00:12–02:11 ve 02:16–07:17). Blok: `AF FA [uzunluk][başlangıç][bitiş][FFFF][REM sn][derin sn][hafif sn]`
  + 8 baytlık dilimler `[F1 derin | F2 hafif | F3 REM | F4 uyanık | F5 şekerleme][başlangıç u32][süre u24]`.
- Başlık toplamları dilim toplamlarıyla aynı. Saatin gösterdiği toplam (6 sa 59 dk) = her aşamanın dakikaya aşağı
  yuvarlanmış toplamı (112 + 234 + 73 dk); tam toplam 25210 sn.

## 9. Ayarlar (saatte denendi, 2026-12-08)

- Alarm `0x0101` → `FC` (desteklenmeyen anahtar). Saatin kendi menüsünde de alarm yok; HealthWear alarm menüsünü
  özellik listesindeki alarm sayısı 0 iken göstermiyor.
- Hareketsizlik `0x0105`, rahatsız etmeyin `0x010F`, bileği kaldırınca ekran `0x0113`: saat `{0}` ile onayladı.
  Ayarın saatte gerçekten etkili olup olmadığı ayrıca gözlenmeli.
