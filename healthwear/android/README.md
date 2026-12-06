# WatchLink

HealthWear yerine kullanılan, internet izni olmayan basit Android istemcisi (Yucheng/YCBT saatler).
Protokol notları: `../ANALIZ.md`.

## Özellikler (v0.3)
- Doğrulanmış bağlantı sırası: MTU 185 → `be940003` indication → `be940001` indication
- Saat ayarı, cihaz bilgisi (pil, firmware), saati bul
- Standart Heart Rate (0x180D) servisinden canlı nabız
- Tansiyon geçmişi (ölçüm saatin menüsünden başlatılır; telefondan başlatma bu saatte desteklenmiyor)
- Giden/gelen paketlerin hex kaydı

## Derleme
- GitHub Actions: `.github/workflows/healthwear-android.yml`, çıktı `WatchLink-debug-apk` artifact'i
- Yerel: `gradle testDebugUnitTest assembleDebug` (Gradle 8.14+, JDK 17+, Android SDK 35)

## Kullanım
HealthWear'ı durdurun (saat aynı anda tek uygulamaya bağlanır), WatchLink'i açın, eşleşmiş cihazlardan saati seçin.
