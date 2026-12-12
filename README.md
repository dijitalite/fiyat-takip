# Fiyat Takip

Kişisel fiyat takip sistemi. İki parçadan oluşur:

- **Takip motoru (GitHub'da, 7/24):** Ürünleri tam model kodu ve barkodla izler, yeni mağazaları kendisi bulup
  takibe alır, fiyat gerçekten düştüğünde Telegram'dan anında haber verir. Bilgisayarın kapalıyken de çalışır.
- **Masaüstü panel (FiyatTakip.exe):** Açıldığı anda son verileri çeker, her ürün için mağaza karşılaştırmasını ve
  fiyat grafiğini gösterir. Ürün ekleme, silme, hedef fiyat ve mağaza hariç tutma buradan yapılır.

## Nasıl çalışır?

- **Her 15 dakikada bir** GitHub sunucusunda gerçek bir tarayıcı açılır, izlenen mağaza sayfalarındaki fiyat ve stok okunur.
- **Doğrulama:** Bir düşüş görülürse sayfa 60 saniye sonra yeniden okunur. Fiyat iki okumada da aynıysa uyarı gider.
  Stokta olmayan ilan, farklı varyant (ör. MLE.41910.LBV) ya da farklı barkod uyarı üretmez.
  Diğer mağazalardan %30'dan fazla ucuz bir fiyat "şüpheli" etiketiyle gelir.
- **48 saatte bir** model kodu ve barkodla Türkiye'de web araması yapılır. Ürünle gerçekten eşleşen (barkod ya da
  tam model kodu) yeni mağazalar onay beklemeden takibe girer. Fiyatı o anki en düşükten ucuzsa, ikinci okumada
  doğrulandıktan sonra 🆕 uyarısı gelir. Güvenmediğin mağazayı panelden hariç tutarsın.
- **Hepsiburada'da** "Diğer satıcılar" listesindeki her satıcının fiyatı ayrıca okunur.
- Fiyat geçmişi `data/history.csv` dosyasında birikir.
- Her sabah 09:00'dan sonra "sistem çalışıyor" özeti gelir. Özet gelmiyorsa bir sorun var demektir.
  Çalıştırma hata verirse ayrıca Telegram'a haber gelir.

## Kurulum (bir kez, yaklaşık 20 dakika)

### 1. Telegram botu
1. Telegram'da **@BotFather**'a `/newbot` yaz, bota bir ad ver. Verdiği **anahtarı (token)** bir kenara not et. Kimseyle paylaşma.
2. Yeni botuna herhangi bir mesaj gönder (ör. "merhaba").
3. Tarayıcıda şu adresi aç (TOKEN yerine kendi anahtarını yaz):
   `https://api.telegram.org/botTOKEN/getUpdates`
   Çıkan metinde `"chat":{"id":123456789` kısmındaki sayı senin **sohbet numaran (chat id)**.

### 2. Brave Search anahtarı (yeni mağaza bulma için)
1. https://api-dashboard.search.brave.com adresinde hesap aç, **Search** planını seç.
2. Her ay 5 dolarlık ücretsiz kredi veriliyor (yaklaşık 1.000 arama). Kayıt kredi kartı istiyor.
   Sistem ayda en fazla 800 arama yapacak şekilde ayarlı (`products.yaml` → `aylik_arama_siniri`).
3. Oluşturduğun **API anahtarını** not et.

Bu adımı atlarsan sistem yine çalışır. Yalnızca yeni mağaza araması yapmaz, `products.yaml`'daki bağlantıları izler.

### 3. GitHub deposu
1. GitHub'da **yeni, herkese açık (Public)** bir depo aç, ör. `fiyat-takip`.
   (Herkese açık depolarda GitHub Actions ücretsiz. Takip ettiğin ürünler ve fiyat geçmişi görünür olur, anahtarlar görünmez.)
2. "uploading an existing file" bağlantısıyla bu klasördeki **tüm dosyaları** yükle (`.github` klasörü dahil).
3. **Settings → Secrets and variables → Actions → New repository secret** ile üç gizli değer ekle:
   - `TELEGRAM_TOKEN` → botun anahtarı
   - `TELEGRAM_CHAT_ID` → sohbet numaran
   - `BRAVE_API_KEY` → Brave anahtarı
4. **Actions** sekmesine gir, iş akışlarını etkinleştir.

### 4. Masaüstü panel
1. Dosyalar yüklendikten birkaç dakika sonra GitHub, paneli Windows için kendisi derler
   (`exe-derle` iş akışı). Deponun sağ tarafındaki **Releases** bölümünden **FiyatTakip.exe**'yi indir.
   Derleme başlamadıysa Actions → `exe-derle` → **Run workflow**.
2. Panelin (ve ev ajanının) depoya yazabilmesi için bir erişim anahtarı gerekiyor:
   GitHub → sağ üstte profil → **Settings → Developer settings → Personal access tokens → Fine-grained tokens → Generate new token**
   - Repository access: **Only select repositories** → `fiyat-takip`
   - Permissions: **Contents: Read and write**, **Actions: Read and write**
   - Süre: istediğin kadar (süresi dolunca panel uyarır, yenisini oluşturursun)
3. Exe'yi çalıştır. Windows "bilinmeyen yayımcı" uyarısı verirse **Ek bilgi → Yine de çalıştır**
   (exe imzasız olduğu için bu uyarı normal). İlk açılışta kullanıcı adı, depo adı ve anahtarı gir.
4. **Yeni mağaza ara** düğmesiyle ilk taramayı başlat.

## Ev cihazı (Android telefon)

Hepsiburada, Trendyol, Amazon ve n11 gibi büyük siteler GitHub sunucularından gelen istekleri engelliyor.
Bu sayfaları telefonundaki **ev ajanı** senin internetinden, 10 dakikada bir okur ve sonucu GitHub'a bırakır.
Fiyat değişince 60 sn sonra yeniden okuyup doğrular ve GitHub'ı hemen uyandırır; uyarıyı yine Telegram gönderir.
GitHub, engellendiğini gördüğü başka bir siteyi de kendiliğinden ev cihazına devreder.

### Kurulum (bir kez, ~10 dakika)
1. Telefona **Termux** uygulamasını F-Droid'den kur (Google Play sürümü eski). İsteğe bağlı: aynı yerden **Termux:Boot**.
2. Termux'u aç ve sırayla yaz:
   ```
   pkg update -y && pkg install -y python git
   pip install requests pyyaml
   git clone https://github.com/dijitalite/fiyat-takip ~/fiyat-takip
   cd ~/fiyat-takip
   python ajan/ev_ajani.py kurulum
   ```
   Kurulum kullanıcı adı, depo adı ve panelde kullandığın **erişim anahtarını** sorar.
3. Dene: `python ajan/ev_ajani.py test`
4. Sürekli çalıştır:
   ```
   termux-wake-lock
   python ajan/ev_ajani.py calis
   ```
5. Pil ayarı: **Ayarlar → Uygulamalar → Termux → Pil → Kısıtlama yok**. Yoksa Android ajanı uyutur.
6. Telefon yeniden başlayınca kendiliğinden açılsın (Termux:Boot kuruluysa):
   ```
   mkdir -p ~/.termux/boot && cp ajan/termux-baslat.sh ~/.termux/boot/ && chmod +x ~/.termux/boot/termux-baslat.sh
   ```
Ev cihazı 45 dakikadan uzun süre veri göndermezse Telegram'a "📵 Ev cihazı veri göndermiyor" mesajı gelir.

## Panel

- **Açılışta** son veriler çekilir; ayarlarda açıksa GitHub'da yeni bir kontrol de başlatılır ve bitince tablo kendiliğinden yenilenir.
- **Karşılaştırma tablosu:** her mağaza ve satıcı, fiyat, en ucuza göre fark, stok, son okuma zamanı, durum.
  Yeşil satır en ucuz geçerli fiyattır. Gri satırlar stokta olmayan, eşleşmeyen ya da hariç tutulanlardır.
- **Çift tık** ürün sayfasını tarayıcıda açar. **Mağazayı hariç tut** ile o mağazanın tamamını ya da yalnızca o sayfayı çıkarırsın.
- **Grafik:** zaman içinde izlenen mağazalardaki en düşük stoklu fiyat ve hedef çizgisi.
- Değişiklikler `products.yaml` dosyasına yazılır ve bir sonraki kontrolde (en geç 15 dk) uygulanır.

## products.yaml'ı elle düzenleme (isteğe bağlı)

Panel yerine GitHub'da `products.yaml` dosyasını da düzenleyebilirsin:

```yaml
  - ad: Ürünün adı
    model_kodu: TAM-MODEL-KODU        # renk/varyant eki dahil
    barkod: "8690000000000"           # biliyorsan
    hedef_fiyat: 5000                 # bunun altına inince 🎯 uyarısı
    haric_kodlar: [BENZER-KOD-1]      # karışabilecek diğer varyantlar
    haric_magazalar: [ornek.com]      # izlenmeyecek mağazalar
    baglantilar:
      - https://...                   # bildiğin bir mağaza bağlantısı
```

Örnek dosyadaki hedef fiyatlar (6.500 TL ve 20.000 TL) yer tutucudur; panelden kendi hedeflerini gir.

## Telegram komutları

- `/durum` — her ürünün şu anki en düşük fiyatı
- `/tara` — yeni mağaza taramasını hemen başlat
- `/yardim` — komut listesi

Komutlar en geç 15 dakika içinde işlenir (sistem sürekli açık bir sunucu değil, 15 dakikada bir uyanıyor).

## Sınırlar

- GitHub zamanlanmış görevleri yoğun saatlerde birkaç dakika gecikebilir.
- Bazı mağazalar GitHub sunucularından gelen istekleri engelleyebilir. Bir sayfa art arda 3 kez okunamazsa Telegram'a haber gelir.
- Web sitesi olmayan yerel mağazalar, yalnızca Instagram ya da sahibinden.com üzerinden satış yapanlar bulunamaz.
- Herkese açık depolarda 60 gün hiçbir değişiklik olmazsa GitHub zamanlanmış görevleri kapatır.
  Sistem her çalıştırmada fiyat geçmişini kaydettiği için bu normalde olmaz.
