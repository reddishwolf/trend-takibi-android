# Trend Takibi — Android Uygulaması (Capacitor + GitHub Actions)

Bu proje, `trend-takibi.html` dosyanızın **birebir tüm arayüzünü ve hesaplama motorunu** koruyarak Android telefonlarda çalışan ve **uygulama tamamen kapalıyken bile** arka planda sinyal + alarm bildirimi gönderen yerel Android (Kotlin + Capacitor) projesidir.

## Neler Aktarıldı ve Eklendi?
1. **Birebir Arayüz & Özellikler (`www/index.html`):**
   - Canlı Binance Spot & Futures WebSocket/REST bağlantıları
   - Sentetik Gram/Ons Altın ve Gümüş (`GAUTRY`, `GAGTRY`, `XAUTRY`, `XAGTRY`) hesaplamaları
   - Heiken Ashi + EMA21 (`1h`, `2h`, `3h`, `4h`, `8h`, `1d`, `1w`, `1M`) trend sinyalleri
   - Portföy, Bakiye, Kâr/Zarar, Komisyon hesaplamaları, Likidasyon Isı Haritası, Korku Endeksi, CSV/JSON yedekleme ve 5 tema.
2. **Uygulama Kapalıyken Çalışan Arka Plan Servisi (`TrendMonitorService.kt`):**
   - Uygulamayı son uygulamalardan kaydırıp kapatsanız veya telefon yeniden başlasa (`BootReceiver`) bile arka planda çalışmaya devam eder.
   - Ayarladığınız **Trend Zaman Diliminde** (`1 saat`, `4 saat`, `Gün` vb.) `AL` veya `SAT` sinyal değişimi olduğunda anında **bildirim** gönderir.
   - Kurduğunuz **Fiyat Alarmları** tetiklendiğinde, telefon kilitli veya uygulama kapalı olsa dahi **Android Alarm Ses Kanalını** kullanarak gür zil çalar, titreşim verir ve bildirim üzerinden tek tuşla *"Alarmı Sustur"* seçeneği sunar.

---

## GitHub Actions ile Ücretsiz APK Nasıl Oluşturulur?

Bilgisayarınıza Android Studio kurmanıza gerek yoktur:

1. **GitHub'da Yeni Depo Açın:**
   - [github.com](https://github.com) adresine girip **New repository** (örneğin `trend-takibi-android`) oluşturun.
2. **Bu ZIP İçindeki Tüm Dosyaları Yükleyin:**
   - ZIP dosyasını klasöre çıkartın ve içindeki tüm dosya/klasörleri (`.github`, `android`, `www`, `package.json`, `capacitor.config.json`) GitHub deponuza yükleyin (**Upload files** → **Commit changes**).
   - *Not:* `.github` klasörünün de yüklendiğinden emin olun (gizli klasör olduğu için sürükle-bırak yaparken tüm klasörleri seçin).
3. **APK Derlemesini Başlatın:**
   - GitHub deponuzda üst menüden **Actions** sekmesine tıklayın.
   - Sol taraftan **Android APK Derle (Trend Takibi)** iş akışını seçip **Run workflow** butonuna basın (veya her dosya yüklemesinde otomatik başlar).
4. **APK Dosyasını İndirin:**
   - Yaklaşık 2-3 dakika içinde işlem yeşil tik (✅) ile tamamlanacaktır.
   - İşlemin içine girip en alttaki **Artifacts** bölümünden **`Trend-Takibi-Android-APK`** dosyasını indirin, ZIP içinden çıkan `app-debug.apk` dosyasını Android telefonunuza kurun.

## İlk Kurulumda Telefonda Yapılacak 2 İzin Onayı
- Uygulama ilk açıldığında soracağı **Bildirim İzni** ve **Pil Optimizasyonunu Yoksay (Arka Planda Çalışma)** izinlerini onaylayın. Böylece Android sistemi uygulama kapalıyken servisi durdurmaz.
