# Fiyat Takip

Kişisel fiyat takip sistemi. İki parçadan oluşur:

- **Telefon uygulaması (FiyatTakipEv.apk):** Tek arayüz. Fiyatları ve mağaza karşılaştırmasını gösterir;
  ürün ekleme, düzenleme (ad, hedef fiyat, barkod, bağlantı) ve kaldırma buradan yapılır. Ayrıca Hepsiburada,
  Trendyol gibi sunuculardan okunamayan siteleri telefonun tarayıcı motoruyla, ev internetinden okur.
- **Takip motoru (GitHub Actions):** Telefonun okumalarını ve doğrudan okunabilen mağazaları işler, fiyat
  gerçekten düştüğünde Telegram'dan haber verir.

## Nasıl çalışır?

- **Mağaza bulma:**
  - Pazaryerlerinde (Hepsiburada, Trendyol, Amazon, n11, PttAVM, Teknosa, MediaMarkt, Vatan, idefix, Beymen)
    model koduyla arama yapılır.
  - Ürün sayfalarındaki "diğer satıcılar" ayrı ilan olarak izlenir.
  - Fiyat karşılaştırma sitelerinin (akakçe, cimri, epey) listelediği mağazalar bulunur: telefon bu sitelerin
    "mağazaya git" bağlantılarını açar, varılan mağaza sayfası takibe girer.
  - **Fiyat hiçbir zaman karşılaştırma sitesinden alınmaz;** her zaman mağazanın kendi sayfasından okunur.
- **Doğrulama:** Yeni fiyat iki ayrı okumada görülmeden uyarı gitmez. Stokta olmayan ilan, farklı varyant ya da
  aksesuar uyarı üretmez. Diğer mağazalardan %30'dan fazla ucuz fiyat "şüpheli" etiketiyle gelir.
- **Gösterim:** Her mağazadan (pazaryerinden) yalnızca en ucuz satıcı gösterilir; uyarı da yalnızca o mağazanın
  en ucuz fiyatı değiştiğinde gelir.
- **Telegram uyarıları yalnızca iki durumda gelir:** ürünün hedef fiyatı varsa fiyat hedefe ya da altına indiğinde;
  hedef fiyat yoksa ürünün tüm mağazalardaki en düşük fiyatı düştüğünde. Günlük özet, yeni mağaza, okunamayan sayfa
  ya da telefon bağlantısı mesajları gönderilmez.
- Fiyat geçmişi `data/history.csv` dosyasında birikir.

## Dosyalar

- `urunler.json` — takip edilen ürünler. Telefon uygulaması yazar.
- `products.yaml` — genel ayarlar (düşüş eşiği, özet saati…).
- `data/ozet.json` — telefonun gösterdiği karşılaştırma.
- `data/ev_gorevler.json` / `data/ev_okumalar.json` — telefonun okuyacağı sayfalar ve okuduğu sonuçlar.

## Kurulum

1. **Telegram:** @BotFather ile bot aç. Depo ayarlarında (Settings → Secrets and variables → Actions)
   `TELEGRAM_TOKEN` ve `TELEGRAM_CHAT_ID` gizli değerlerini ekle.
2. **Erişim anahtarı:** GitHub → Settings → Developer settings → Fine-grained tokens. Yalnızca bu depo için
   **Contents: Read and write** ve **Actions: Read and write** izni ver.
3. **Telefon:** Depodaki Releases bölümünden en yeni `telefon-…` sürümündeki `FiyatTakipEv.apk` dosyasını kur.
   Ayarlar sekmesinde kullanıcı adı, depo adı ve anahtarı girip Kaydet'e, sonra **Takibi başlat**'a bas.
   "Pil kısıtlamasını kaldır" düğmesine de bas; yoksa telefon ekran kapalıyken turları geciktirebilir.

## Telegram komutları

- `/durum` — her ürünün şu anki en düşük fiyatı
- `/tara` — yeni mağaza taramasını hemen başlat
- `/yardim` — komut listesi

## Sınırlar

- Telefon kapalıysa ya da internete bağlı değilse pazaryerleri okunamaz (bunun için Telegram mesajı gelmez).
- Web sitesi olmayan, yalnızca Instagram ya da sahibinden.com üzerinden satan mağazalar bulunamaz.
- cimri'nin "mağazaya git" bağlantıları sayfada hazır durmadığı için cimri'den mağaza bulma henüz sınırlı;
  epey telefonu da engelliyor.
