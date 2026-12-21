# Fiyat Takip

Kişisel fiyat takip uygulaması. **Tek bir APK dosyasıdır; her şey telefonda çalışır.** Sunucu, hesap,
GitHub ya da Telegram gerekmez. Telefona kuran herkes doğrudan kullanabilir.

## Kurulum

1. [En son sürümün](https://github.com/dijitalite/fiyat-takip/releases/latest) `FiyatTakip.apk` dosyasını
   telefona indirip aç. Telefon bir kez "bilinmeyen uygulama yükleme" izni ister.
2. Uygulamada sağ alttaki **+** düğmesiyle ürün ekle (ad ve varsa model kodu). Takip kendiliğinden başlar.
3. Ayarlar'da **Pil kısıtlamasını kaldır** ve **Turları zamanında başlat** düğmelerine bas; yoksa telefon,
   ekran kapalıyken taramaları geciktirebilir.

Yeni sürüm çıkınca uygulamanın üstünde "Yeni sürüm var" şeridi görünür.

## Nasıl çalışır?

- **Mağaza bulma:** Pazaryerlerinde (Hepsiburada, Trendyol, Amazon, n11, PttAVM, Teknosa, MediaMarkt, Vatan,
  idefix, Beymen) model koduyla ve ürün adıyla, ayrıca web'de (DuckDuckGo, Bing) arama yapılır. Karşılaştırma
  sitelerinin (akakçe, cimri) listelediği mağazalar bulunur. **Fiyat hiçbir zaman karşılaştırma sitesinden
  alınmaz;** her zaman mağazanın kendi sayfasından okunur.
- **Okuma:** Sayfalar telefonun kendi internetinden, tarayıcı motoruyla okunur (aynı anda 3 sayfa; aynı siteye
  hiçbir zaman aynı anda gidilmez). Bir turda ürün başına en fazla 12 sayfa okunur: en ucuz 6 mağaza, 3 yeni
  bulunan sayfa ve kalanlardan sırayla 3'ü.
- **Doğrulama:** Yeni fiyat iki ayrı okumada görülmeden geçerli sayılmaz; fiyatı değişen sayfa aynı turda
  yeniden okunur. Stokta olmayan ilan, farklı varyant ya da aksesuar uyarı üretmez. Diğer mağazalardan %30'dan
  fazla ucuz fiyat "şüpheli" etiketiyle gelir.
- **Uyarı (tam ekran, sesli):** ürünün hedef fiyatı varsa fiyat hedefe ya da altına indiğinde; hedef fiyat
  yoksa ürünün tüm mağazalardaki en düşük fiyatı düştüğünde.
- **Ekran:** Ürünler kare kutular halinde; basılı tutup sürükleyerek sıralanır. Ekranı aşağı çekince tarama
  hemen başlar. Ürün ayrıntısında en ucuz 3 mağaza ve fiyat geçmişi görünür.

## Kod

- `android/` — uygulama. Takip motoru `android/app/src/main/java/com/dijitalite/fiyattakip/motor/` altındadır.
- `tracker/`, `panel/` — eski sunucu sürümünün (Python) kodu. Telefondaki motor bu kodun birebir karşılığıdır;
  ikisi gerçek okumalarla karşılaştırmalı olarak sınanmıştır. Yeni sistem bu kodu çalıştırmaz.

## Sınırlar

- Telefon kapalıysa ya da internete bağlı değilse tarama yapılmaz.
- Web sitesi olmayan, yalnızca Instagram ya da sahibinden.com üzerinden satan mağazalar bulunamaz.
