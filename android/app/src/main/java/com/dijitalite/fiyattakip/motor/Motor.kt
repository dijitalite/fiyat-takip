package com.dijitalite.fiyattakip.motor

import com.dijitalite.fiyattakip.motor.Metin.ara
import com.dijitalite.fiyattakip.motor.Metin.bastan
import com.dijitalite.fiyattakip.motor.Metin.bulur
import com.dijitalite.fiyattakip.motor.Metin.degistir
import com.dijitalite.fiyattakip.motor.Metin.hepsi
import com.dijitalite.fiyattakip.motor.Metin.rx
import java.io.File
import java.util.regex.Pattern

/**
 * Fiyat takip motoru — eskiden GitHub'daki sunucuda çalışan her şey artık telefonda (tracker/main.py'nin
 * telefon akışı). Veriler telefonun içinde, uygulamanın klasöründe durur:
 *   urunler.json  takip edilen ürünler
 *   state.json    mağaza sayfaları (ilanlar), güncel ve doğrulanmış fiyatlar
 *   history.csv   fiyat geçmişi (yalnızca fiyat/stok değişince ya da günde bir)
 *   ozet.json     ekranın gösterdiği özet
 * Biçimler eski sistemle aynıdır; eski verileri olduğu gibi içeri aktarmak mümkündür.
 *
 * Motor iş parçacığı güvenli DEĞİLDİR: çağıran taraf tek bir iş parçacığından kullanmalıdır.
 */
class Motor(private val klasor: File, private val getir: Getir? = null, private val uyar: (UyariBilgisi) -> Unit = {}) {

    class UyariBilgisi(val tur: String, val kod: String, val ad: String, val fiyat: Double, val once: Double?,
                       val hedef: Double?, val magaza: String, val satici: String, val url: String, val supheli: Boolean)

    companion object {
        /** Türkiye'ye satış yapmayan siteler (sınıf açılırken de kullanıldığı için burada) */
        val YASAK_SITELER = listOf("teknoblog.com", "urunai.com", "chrono24.", "ebay.", "etsy.", "amazon.com/", "amazon.de", "amazon.co.uk", "watchcharts.", "pricespy.", "idealo.")
        const val ARAMA_EVERY_H = 48
        const val ARAMA_KOD_H = 0       // pazaryerinde model koduyla arama: her taramada
        const val ARAMA_GENIS_H = 6     // bitişik kodla, ürün adıyla ve web araması
        const val MAX_PER_STORE = 4
        const val HISTORY_KEEPALIVE_H = 24
        const val STALE_HOURS = 8
        const val HOME_REREAD_H = 1      // her sayfa en geç saatte bir yeniden okunur
        const val URUN_EN_UCUZ = 6
        const val URUN_YENI = 10
        const val URUN_DONGU = 40
        /** Okuma kuralları her değiştiğinde artırılır: tüm sayfalar ilk taramada yeni kurallarla baştan okunur */
        const val KURAL_SURUMU = 6.0
        const val YON_EVERY_H = 24
        const val KAYNAK_EVERY_H = 1      // akakçe/cimri karşılaştırması: her turda (en çok saatte bir; elle yenilemede hemen)
        const val KAYNAK_SAYFA_EVERY_H = 24
        const val AKAKCE_FIND_EVERY_H = 48

        val VARSAYILAN_AYAR: Map<String, Any?> = mapOf("min_dusus_yuzde" to 3.0, "supheli_dusus_yuzde" to 30.0, "onay_okuma_sayisi" to 2.0)

        /** Pazaryerleri: arama sayfası ve ürün sayfası adres kalıbı. */
        val PAZARYERLERI: LinkedHashMap<String, Pair<String, Pattern>> = linkedMapOf(
            "hepsiburada" to ("https://www.hepsiburada.com/ara?q={q}" to rx("https://www\\.hepsiburada\\.com/[^\\s\"'?#]*-pm?-[A-Za-z0-9]+")),
            "trendyol" to ("https://www.trendyol.com/sr?q={q}" to rx("https://www\\.trendyol\\.com/[^\\s\"'?#]*-p-\\d+")),
            "amazon" to ("https://www.amazon.com.tr/s?k={q}" to rx("https://www\\.amazon\\.com\\.tr/(?:[^\\s\"'?#/]+/)?dp/[A-Z0-9]{10}")),
            "n11" to ("https://www.n11.com/arama?q={q}" to rx("https://www\\.n11\\.com/urun/[^\\s\"'?#]+")),
            "pttavm" to ("https://www.pttavm.com/arama?q={q}" to rx("https://www\\.pttavm\\.com/[^\\s\"'?#]*-p-\\d+")),
            "teknosa" to ("https://www.teknosa.com/arama/?s={q}" to rx("https://www\\.teknosa\\.com/[^\\s\"'?#]*-p-\\d+")),
            "mediamarkt" to ("https://www.mediamarkt.com.tr/tr/search.html?query={q}" to rx("https://www\\.mediamarkt\\.com\\.tr/tr/product/[^\\s\"'?#]+\\.html")),
            "vatan" to ("https://www.vatanbilgisayar.com/arama/{q}/" to rx("https://www\\.vatanbilgisayar\\.com/[^\\s\"'?#/]+\\.html")),
            "idefix" to ("https://www.idefix.com/arama?q={q}" to rx("https://www\\.idefix\\.com/[^\\s\"'?#]*-p-\\d+")),
            "beymen" to ("https://www.beymen.com/tr/search?q={q}" to rx("https://www\\.beymen\\.com/tr/p_[^\\s\"'?#]+")),
        )
        val KAYNAK_SITELERI: Map<String, Pair<String, Pattern>> = mapOf(
            "cimri" to ("https://html.duckduckgo.com/html/?q=site%3Acimri.com+{q}" to rx("cimri\\.com/[^/]+/en-ucuz-[^?#]*,\\d+$")),
        )
        val WEB_SKIP = listOf("teknoblog.com", "urunai.com", "chrono24.", "ebay.", "etsy.", "duckduckgo.", "bing.com", "microsoft.com", "msn.com", "akakce.com", "cimri.com", "epey.com", "google.", "youtube.com", "facebook.com",
            "instagram.com", "twitter.com", "x.com", "pinterest.", "wikipedia.", "sahibinden.com",
            "letgo.com", "dolap.com", "gittigidiyor.com", "eksisozluk.com", "reddit.com")
        val TR_WORDS = listOf("erkek", "kadın", "kadin", "kol saati", "fiyat", "fiyatı", "ürün", "urun", "satın", "indirim",
            "kargo", "taksit", "siyah", "beyaz", "çelik", "celik", "akıllı", "şarj", "kablosuz", "mağaza")
        val GENERIC_WORDS = setOf("erkek", "kadın", "kadin", "unisex", "kol", "saati", "saat", "siyah", "beyaz", "gri", "mavi",
            "yeni", "orijinal", "ve", "ile", "için", "icin", "model", "mm")
        val SELLER_PARAMS = mapOf("idefix.com" to "vendorId", "n11.com" to "magaza")

        fun listingId(url: String) = Metin.sha1(url).take(10)

        /** Ürünün sistemdeki kimliği: model kodu; numara/beden varsa "KOD@42" (aynı ayakkabının
         *  farklı numaraları ayrı ürün olarak izlenir). */
        fun anahtar(kod: String, numara: String?): String {
            val n = Numara.sade(numara ?: "")
            return if (n.isEmpty()) kod else "$kod@$n"
        }

        fun hoursSince(ts: String?): Double = Metin.saatOnce(ts)
    }

    // ------------------------------------------------------------------ veriler

    private val urunDosyasi = File(klasor, "urunler.json")
    private val durumDosyasi = File(klasor, "state.json")
    private val gecmisDosyasi = File(klasor, "history.csv")
    private val ozetDosyasi = File(klasor, "ozet.json")

    var st: Obj = obj()
        private set
    /** Ürünler (urunler.json sırasıyla), model koduna göre */
    var products: LinkedHashMap<String, Obj> = LinkedHashMap()
        private set
    var cfg: Map<String, Any?> = VARSAYILAN_AYAR
    private val yeniGecmis = ArrayList<Obj>()
    var hatalar: MutableList<String> = ArrayList()

    init { yukle() }

    fun yukle() {
        klasor.mkdirs()
        st = (if (durumDosyasi.exists()) try { degistirilebilir(Json.oku(durumDosyasi.readText())).asObj() } catch (e: Exception) { null } else null) ?: obj()
        st.alt("listings")
        if (st["tg_offset"] == null) st["tg_offset"] = 0
        urunleriYukle()
        syncProducts()
    }

    /** urunler.json'daki ham belge ({"urunler": [...]}) */
    fun urunBelgesi(): String = if (urunDosyasi.exists()) urunDosyasi.readText() else "{\"urunler\": []}"

    fun urunBelgesiniYaz(metin: String) {
        Json.oku(metin)                    // bozuk belge yazılmaz
        yazAtomik(urunDosyasi, metin)
        urunleriYukle()
        syncProducts()
        kaydet()
    }

    private fun urunleriYukle() {
        val liste = try { Json.oku(urunBelgesi()).asObj()?.l("urunler") } catch (e: Exception) { null } ?: emptyList()
        val p = LinkedHashMap<String, Obj>()
        for (x in liste) {
            val u = degistirilebilir(x).asObj() ?: continue
            u["model_kodu"] = Fiyat.pyStr(u["model_kodu"] ?: "").trim()
            if (u["hedef_fiyat"] == "" || (u["hedef_fiyat"] as? Number)?.toDouble() == 0.0) u["hedef_fiyat"] = null
            if (u.s("model_kodu").isEmpty()) continue
            if (dogru(u["barkod"])) u["barkod"] = Fiyat.pyStr(u["barkod"]).trim()
            u["numara"] = Numara.sade(u.s("numara"))
            if (u.s("numara").isEmpty()) u.remove("numara")
            val key = anahtar(u.s("model_kodu"), u.s("numara"))
            u["_anahtar"] = key
            p[key] = u
        }
        products = p
    }

    private fun yazAtomik(f: File, metin: String) {
        val tmp = File(f.path + ".tmp")
        tmp.writeText(metin)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    /** Durumu, yeni geçmiş satırlarını ve ekran özetini kaydeder. */
    fun kaydet() {
        yazAtomik(durumDosyasi, Json.yaz(st, girinti = true, sirali = true))
        if (yeniGecmis.isNotEmpty()) {
            val yeni = !gecmisDosyasi.exists()
            val sb = StringBuilder()
            if (yeni) sb.append("zaman,urun,magaza,satici,fiyat,stokta,url\r\n")
            for (r in yeniGecmis) sb.append(listOf("zaman", "urun", "magaza", "satici", "fiyat", "stokta", "url")
                .joinToString(",") { csvAlan(r.s(it)) }).append("\r\n")
            gecmisDosyasi.appendText(sb.toString())
            yeniGecmis.clear()
        }
        try { yazAtomik(ozetDosyasi, Json.yaz(ozetHesapla(), girinti = true)) } catch (e: Exception) { hatalar.add("özet: ${e.message}") }
    }

    fun ozetMetni(): String = if (ozetDosyasi.exists()) ozetDosyasi.readText() else Json.yaz(ozetHesapla())

    private fun csvAlan(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    /** Eski sistemin dosyalarını olduğu gibi alır (urunler.json, state.json, history.csv). */
    fun iceriAktar(urunler: String?, durum: String?, gecmis: String?) {
        if (urunler != null) { Json.oku(urunler); yazAtomik(urunDosyasi, urunler) }
        if (durum != null) { Json.oku(durum); yazAtomik(durumDosyasi, durum) }
        if (gecmis != null) yazAtomik(gecmisDosyasi, gecmis)
        yukle()
        kaydet()
    }

    // ------------------------------------------------------------------ yardımcılar

    private fun listings(): Obj = st.alt("listings")
    private fun allListings(): List<Obj> = listings().values.mapNotNull { it.asObj() }

    private fun now() = Metin.dakika()

    /** Ürün kimliğinden (KOD@42) arama ve eşleştirmede kullanılan model kodu */
    fun kodOf(key: String): String = products[key]?.s("model_kodu") ?: key.substringBefore('@')

    /** Türkiye'ye satış yapmayan ya da ürün satmayan siteler: hiçbir üründe listelenmez. */

    fun yasakSite(url: String): Boolean { val u = Metin.kucuk(url); return YASAK_SITELER.any { u.contains(it) } }

    fun isExcluded(p: Map<String, Any?>, url: String): Boolean {
        if (yasakSite(url)) return true
        for (x0 in p.l("haric_magazalar") ?: emptyList()) {
            var x = Metin.kucuk(Fiyat.pyStr(x0).trim())
            if (x.isEmpty()) continue
            if (x.startsWith("http")) {
                if (Fiyat.cleanUrl(x) == url) return true
            } else {
                val d = Fiyat.domainOf(url)
                if (x.startsWith("www.")) x = x.substring(4)
                if (d == x || d.endsWith(".$x")) return true
            }
        }
        return false
    }

    /** urunler.json ile durumu eşitler: başlangıç bağlantıları ekler, hariç tutmaları uygular. */
    fun syncProducts() {
        val ls = listings()
        for ((code, p) in products) {
            for (u in p.l("baglantilar") ?: emptyList()) {
                val url = Fiyat.cleanUrl(Fiyat.pyStr(u))
                val lid = listingId(url)
                if (lid !in ls) ls[lid] = obj("id" to lid, "product" to code, "url" to url, "store" to Fiyat.domainOf(url),
                    "status" to "approved", "source" to "elle", "added" to now())
            }
        }
        for (l in allListings()) {
            val p = products[l.s("product")]
            if (p == null) { l["status"] = "pasif"; continue }
            when {
                isExcluded(p, l.s("url")) -> l["status"] = "excluded"
                l.s("source") == "akakce" -> l["status"] = "pasif"   // akakçe fiyatı kullanılmaz: fiyat mağazanın sayfasından
                l.s("status") in setOf("excluded", "rejected", "pending", "pasif") -> l["status"] = "approved"
            }
        }
    }

    fun productListings(code: String, status: String = "approved") =
        allListings().filter { it.s("product") == code && it.s("status") == status }

    fun isFresh(x: Map<String, Any?>): Boolean = !dogru(x["fail_count"]) && hoursSince(x.s("last_seen")) <= STALE_HOURS

    private fun storeCheapest(l: Map<String, Any?>, price: Double): Boolean {
        for (x in productListings(l.s("product"))) {
            if (x.s("id") == l.s("id") || x.s("store") != l.s("store") || x["in_stock"] == false || !isFresh(x)) continue
            val cp = x.d("confirmed_price")
            if (cp != null && cp != 0.0 && cp < price - 0.01) return false
        }
        return true
    }

    /** Uyarı yalnızca: hedef fiyat varsa fiyat hedefe ya da altına indiğinde; yoksa ürünün tüm mağazalardaki
     *  en düşük fiyatı düştüğünde. Döner: engellenme sebebi ya da null (uyar). */
    fun alertBlocked(l: Map<String, Any?>, p: Map<String, Any?>, ev: Uyari.Olay): String? {
        val price = ev.new
        if (price == 0.0) return "fiyat yok"
        val target = p.d("hedef_fiyat")
        if (target != null && target != 0.0) {
            if (price > target) return "hedef fiyatın üstünde"
        } else {
            if (ev.kind !in setOf("dusus", "yeni")) return "${ev.kind} uyarısı kapalı"
            val others = productListings(l.s("product")).filter {
                it.s("id") != l.s("id") && dogru(it["confirmed_price"]) && it["in_stock"] != false && !dogru(it["mismatch"]) && isFresh(it)
            }.mapNotNull { it.d("confirmed_price") }
            if (others.isNotEmpty() && price >= others.min() - 0.01) return "ürünün en düşük fiyatı düşmedi"
        }
        if (!storeCheapest(l, price)) return "${l.s("store")} içinde daha ucuz satıcı var"
        return null
    }

    private fun logHistory(l: Obj, p: Map<String, Any?>, offers: List<Any?>, stamp: String) {
        val last = l.alt("hist_last")
        for (o0 in offers) {
            val o = o0.asObj() ?: continue
            val key = o.s("satici").ifEmpty { "-" }
            val prev = last.o(key)
            val fiyat = o.d("fiyat") ?: continue
            val stokta = o.b("stokta")
            val changed = prev == null || Math.abs((prev.d("fiyat") ?: 0.0) - fiyat) > 0.009 || prev["stokta"] != stokta ||
                hoursSince(prev.s("zaman")) > HISTORY_KEEPALIVE_H
            if (changed) {
                yeniGecmis.add(obj("zaman" to stamp, "urun" to l.s("product"), "magaza" to l.s("store"), "satici" to o.s("satici"),
                    "fiyat" to String.format(java.util.Locale.US, "%.2f", fiyat), "stokta" to (if (stokta) "1" else "0"), "url" to l.s("url")))
                last[key] = obj("fiyat" to fiyat, "stokta" to stokta, "zaman" to stamp)
            }
        }
    }

    /** Bir okumayı ilana uygular; gerekirse uyarı olayı döndürür. */
    private fun applyPass(l: Obj, ps: Obj): Pair<Uyari.Olay, Double?>? {
        val p = products[l.s("product")] ?: return null
        l.remove("oncelik")
        if (!ps.b("ok")) {
            l["fail_count"] = l.i("fail_count") + 1
            l["last_error"] = ps.s("error")
            return null
        }
        if (!ps.b("match_ok") && ps.s("match_why") == "model kodu sayfada yok" &&
            (l.s("source").startsWith("kaynak") || l.s("source").startsWith("akakçe")) && baslikKodParcasi(ps.s("title"), l.s("product"))) {
            ps["match_ok"] = true; ps["match_why"] = "karşılaştırma sitesi eşleştirdi (başlıkta kod yok)"
        }
        l["match"] = ps.s("match_why")
        if (ps.b("match_ok") && ps.s("image").isNotEmpty()) {
            l["image"] = ps.s("image")
            st.alt("resimler").putIfAbsent(l.s("product"), ps.s("image"))
        }
        if (!ps.b("match_ok")) {
            l["mismatch_baslik"] = ps.s("title").take(160)
            // Daha önce eşleşmiş sayfa tek bir okumayla elenmez: hemen bir kez daha okunur, ikinci kez de tutmazsa elenir
            val eskidenTuttu = !dogru(l["mismatch"]) && dogru(l["confirmed_price"])
            val sayac = (l.d("uyumsuz_sayac") ?: 0.0) + 1
            l["uyumsuz_sayac"] = sayac
            if (eskidenTuttu && sayac < 2) { l["oncelik"] = true; l["match"] = "doğrulanıyor"; return null }
            l["mismatch"] = true; return null
        }
        l["uyumsuz_sayac"] = 0.0
        l["mismatch"] = false
        l["fail_count"] = 0
        l["last_error"] = ""
        val stamp = now()
        l["last_seen"] = stamp
        l["title"] = ps.s("title")
        l["offers"] = ps["offers"]
        val offers = ps.l("offers") ?: emptyList()
        if (ps.b("satista_degil") || offers.isEmpty()) {
            l["in_stock"] = false
            l["confirmed_price"] = null
            l["cand_price"] = null; l["cand_count"] = 0
            return null
        }
        logHistory(l, p, offers, stamp)
        val best = Okuma.bestOffer(offers) ?: return null
        val others = productListings(l.s("product")).filter {
            it.s("id") != l.s("id") && it["in_stock"] != false && dogru(it["confirmed_price"]) && isFresh(it)
        }.mapNotNull { it.d("confirmed_price") }
        val target = p.d("hedef_fiyat")?.takeIf { it != 0.0 }
        val med = Uyari.marketMedian(others)
        val ev = Uyari.decide(l, best.d("fiyat") ?: return null, best.s("satici"), best.b("stokta"), cfg, target, med,
            if (others.isNotEmpty()) others.min() else null) ?: return null
        return ev to med
    }

    // ------------------------------------------------------------------ telefonun okumalarını işleme

    /**
     * Telefonun bir sayfadan aldığı ham veriyi işler (arama sonucu, karşılaştırma sitesi, ürün sayfası).
     * Döner: bu sayfa aynı turda doğrulama için yeniden okunmalı mı.
     */
    fun okumaIsle(id: String, ts: String, raw: Obj?): Boolean {
        val r = obj("ts" to ts, "passes" to listOf(obj("raw" to raw)))
        val tek = mapOf(id to r)
        val onek = id.substringBefore('|')
        try {
            when (onek) {
                "ara", "aran", "arak", "web", "bing" -> { processSearches(tek); return false }
                "kara", "kaysf", "yon", "gorsel" -> { processSources(tek); return false }
            }
            processSellerLinks(tek)
            val l = listings().o(id) ?: return false
            listings()[id] = l
            if (l.s("status") != "approved" || l.s("product") !in products) return false
            val pr = HashMap(products[l.s("product")]!!); pr["_renk"] = urunRengi(l.s("product"))
            val ps = Okuma.rawToPass(raw, l.s("url"), pr)
            val ev = applyPass(l, ps)
            l["home_ts"] = ts
            urunEnDusukDenetle(l.s("product"))
            return Uyari.needsRecheck(l) && !dogru(l["mismatch"])
        } catch (e: Exception) {
            hatalar.add("okuma $id: ${e.javaClass.simpleName}: ${e.message}")
            return false
        }
    }

    /**
     * Uyarı ürünün TÜM mağazalardaki en düşük (onaylı, stokta, güncel) fiyatına göre verilir:
     * en düşük fiyat önceki en düşükten en az 1 TL aşağı inerse uyarır (hedef varsa yalnızca hedefe ya da altına inince).
     * Küçük düşüşler de bildirilir. Önceki en ucuz sayfa okunamadığı için en düşüğün geçici yükselmesi
     * taban fiyatı yükseltmez; böylece o sayfa yeniden okununca sahte "düştü" uyarısı çıkmaz.
     */
    private fun urunEnDusukDenetle(code: String) {
        val p = products[code] ?: return
        val ls = productListings(code).filter {
            it["in_stock"] != false && !dogru(it["mismatch"]) && isFresh(it) && (it.d("confirmed_price") ?: 0.0) > 0
        }
        val taban = st.alt("urun_taban")
        val onceki = taban.o(code)
        if (ls.isEmpty()) return
        val fiyatlar = ls.map { it.d("confirmed_price")!! }.sorted()
        val alt = if (fiyatlar.size >= 3) fiyatlar[fiyatlar.size / 2] * 0.4 else 0.0
        val enU = ls.filter { it.d("confirmed_price")!! >= alt }.minByOrNull { it.d("confirmed_price")!! } ?: return
        val low = enU.d("confirmed_price")!!
        val kayit = obj("fiyat" to low, "ilan" to enU.s("id"), "ts" to now(), "ilk" to (onceki?.s("ilk")?.ifEmpty { null } ?: now()))
        val oncekiFiyat = onceki?.d("fiyat")
        if (oncekiFiyat == null) { taban[code] = kayit; return }        // ilk fiyat: uyarı yok
        // Yeni eklenen ürünün ilk 2 saati: mağazalar bulunurken her yeni ucuz sayfa için uyarı verilmez
        if (hoursSince(kayit.s("ilk")) < 2) { taban[code] = kayit; return }
        if (low > oncekiFiyat) {
            // Yükseliş gerçek mi? Önceki en ucuz sayfa güncel okunduysa (fiyatı arttı ya da stok bitti) evet.
            val eski = listings().o(onceki.s("ilan"))
            val gercek = eski == null || eski.s("status") != "approved" || dogru(eski["mismatch"]) ||
                (!dogru(eski["fail_count"]) && hoursSince(eski.s("last_seen")) <= STALE_HOURS &&
                    (eski["in_stock"] == false || (eski.d("confirmed_price") ?: 0.0) > oncekiFiyat + 0.01))
            if (gercek) taban[code] = kayit
            return
        }
        if (low > oncekiFiyat - 0.99) { if (low < oncekiFiyat) taban[code] = kayit; return }
        // Yarıdan fazla düşüş: büyük olasılıkla okuma hatası. Taban değişmez; aynı fiyat 30 dk sonra yine
        // okunursa (ayrı bir turda) "şüpheli" etiketiyle uyarılır.
        if (low < oncekiFiyat * 0.85) {
            val bek = onceki!!.o("supheli")
            if (bek == null || Math.abs((bek.d("fiyat") ?: 0.0) - low) > 0.01) { onceki!!["supheli"] = obj("fiyat" to low, "ts" to now()); return }
            if (hoursSince(bek.s("ts")) < 0.33) return
        }
        taban[code] = kayit
        val target = p.d("hedef_fiyat")?.takeIf { it != 0.0 }
        if (target != null && low > target) return
        val med = Uyari.marketMedian(fiyatlar)
        val ad = p.s("ad").ifEmpty { p.s("model_kodu") } + (p.s("numara").let { if (it.isEmpty()) "" else " · $it numara" })
        uyar(UyariBilgisi(if (target != null) "hedef" else "dusus", p.s("_anahtar"), ad, low, oncekiFiyat, target,
            enU.s("store"), enU.s("confirmed_seller").ifEmpty { enU.s("satici_adi") }, enU.s("url"), med != null && low < med * 0.7))
    }

    private fun olayiIsle(l: Obj, ev: Uyari.Olay, med: Double?) {
        val p = products[l.s("product")] ?: return
        val why = alertBlocked(l, p, ev)
        if (why != null) return
        val ad = p.s("ad").ifEmpty { p.s("model_kodu") } + (p.s("numara").let { if (it.isEmpty()) "" else " · $it numara" })
        uyar(UyariBilgisi(ev.kind, p.s("_anahtar"), ad, ev.new, ev.old,
            p.d("hedef_fiyat")?.takeIf { it != 0.0 }, l.s("store"), ev.seller, l.s("url"), ev.suspicious && med != null))
    }

    private fun rawOf(r: Map<String, Any?>): Obj = (r.l("passes")?.firstOrNull().asObj())?.o("raw") ?: obj()

    private val SAYI_SON = rx("\\s*\\d+([.,]\\d)?$")

    fun sellerLinks(raw: Map<String, Any?>, l: Map<String, Any?>): List<Pair<String, String>> {
        val base = l.s("url").split("?")[0]
        val out = ArrayList<Pair<String, String>>()
        for (a in raw.l("links") ?: emptyList()) {
            val (href, text) = baglanti(a)
            if (href.isEmpty()) continue
            val q = Metin.parseQs(Metin.urlsplit(href).query)
            val same = href.split("?")[0].split("#")[0] == base
            if (l.s("store") == "n11.com" && same && (q["magaza"]?.firstOrNull() ?: "").isNotEmpty() && "#" !in href) {
                out.add("$base?magaza=${q["magaza"]!![0]}" to SAYI_SON.degistir(text, "").trim())
            } else if (l.s("store") == "amazon.com.tr" && "/gp/offer-listing/" in href) {
                val asin = href.split("/gp/offer-listing/")[1].split("/")[0].split("?")[0]
                out.add("https://www.amazon.com.tr/gp/offer-listing/$asin?condition=NEW" to "tüm satıcılar")
            }
        }
        val seen = HashSet<String>(); val uniq = ArrayList<Pair<String, String>>()
        for ((u, t) in out) if (u !in seen && u != l.s("url")) { seen.add(u); uniq.add(u to t) }
        return uniq.take(15)
    }

    private fun baglanti(a: Any?): Pair<String, String> = when (a) {
        is List<*> -> Fiyat.pyStr(a.getOrNull(0) ?: "") to Fiyat.pyStr(a.getOrNull(1) ?: "")
        is Map<*, *> -> ((a["h"] as? String) ?: "") to ((a["t"] as? String) ?: "")
        else -> "" to ""
    }

    fun processSellerLinks(readings: Map<String, Map<String, Any?>>): Int {
        var added = 0
        for ((lid, r) in readings) {
            val l = listings().o(lid) ?: continue
            if (l.s("status") != "approved" || l.s("product") !in products) continue
            for ((url, name) in sellerLinks(rawOf(r), l)) {
                val nid = listingId(url)
                if (nid in listings() || isExcluded(products[l.s("product")]!!, url)) continue
                listings()[nid] = obj("id" to nid, "product" to l.s("product"), "url" to url, "store" to l.s("store"),
                    "status" to "approved", "source" to "diğer satıcı", "ev" to true, "satici_adi" to name, "added" to now())
                added++
            }
        }
        return added
    }

    // ------------------------------------------------------------------ aramalar

    fun brandOf(p: Map<String, Any?>): String {
        val ad = p.s("ad").split(Regex("\\s+")).filter { it.isNotEmpty() }
        return if (ad.isNotEmpty() && Fiyat.normCode(ad[0]) != Fiyat.normCode(p.s("model_kodu"))) ad[0] else ""
    }

    private val TR_ADRES = rx("/tr(?:-tr)?(?:/|$)|[?&](?:lang|language)=tr")
    private val TR_HARF = rx("[çğışöü]")

    fun looksTurkishShop(url: String, text: String): Boolean {
        val host = Metin.kucuk(Metin.urlsplit(url).netloc)
        val known = PAZARYERLERI.values.map { Metin.urlsplit(it.first).netloc.replace("www.", "") }.toSet()
        if (known.any { host.endsWith(it) }) return true
        if (host.endsWith(".tr") || TR_ADRES.bulur(Metin.kucuk(url))) return true
        val hay = Metin.kucuk(text + " " + Metin.unquote(url))
        return TR_WORDS.any { it in hay } || TR_HARF.bulur(hay)
    }

    fun realResultUrl(href: String): String {
        val sp = Metin.urlsplit(href)
        val q = Metin.parseQs(sp.query)
        q["uddg"]?.let { return Metin.unquote(it[0]) }
        val u = q["u"]?.firstOrNull() ?: ""
        if (sp.netloc.endsWith("bing.com") && sp.path.startsWith("/ck/") && u.startsWith("a1")) {
            val b = u.substring(2)
            return try {
                val pad = b + "=".repeat((4 - b.length % 4) % 4)
                String(java.util.Base64.getUrlDecoder().decode(pad), Charsets.UTF_8).replace("\uFFFD", "")
            } catch (e: Exception) { href }
        }
        return href
    }

    fun linksFromWeb(raw: Map<String, Any?>, p: Map<String, Any?>, limit: Int = 8, foreignOk: Boolean = false): List<String> {
        val rxk = Fiyat.codeRegex(p.s("model_kodu"))
        val out = ArrayList<String>()
        for (a in raw.l("links") ?: emptyList()) {
            var (href, text) = baglanti(a)
            href = realResultUrl(href)
            if (!href.startsWith("http") || WEB_SKIP.any { it in href }) continue
            val hay = Metin.buyuk(text + " " + Metin.unquote(href).replace("-", " ").replace("_", " ")).replace("İ", "I")
            if (!rxk.bulur(hay) || isAccessory(text, p.s("ad")) || (!foreignOk && !looksTurkishShop(href, text))) continue
            val url = Fiyat.cleanUrl(href)
            if (Metin.urlsplit(url).path in setOf("", "/") || url in out) continue
            out.add(url)
            if (out.size >= limit) break
        }
        return out
    }

    fun nameTokens(ad: String): List<String> =
        Metin.kucuk(ad).split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.replace(Regex("[^a-z0-9]"), "") }
            .filter { it.length >= 3 && it !in GENERIC_WORDS }.toSortedSet().toList()

    fun nameQuery(p: Map<String, Any?>): String {
        val ad = p.s("ad").trim()
        if (ad.isEmpty() || Fiyat.normCode(ad) == Fiyat.normCode(p.s("model_kodu")) || nameTokens(ad).size < 2) return ""
        return ad
    }

    // Kodsuz üründe arama, kullanıcının yazdığı adın tamamıyla yapılır
    fun queryOf(code: String): String = if (code.startsWith("~")) Metin.kucuk(code.trimStart('~')).replace(Regex("\\s+"), " ").trim() else code

    fun searchTokens(code: String): List<String> {
        if (code.startsWith("~")) {
            val w = Fiyat.codelessWords(code)
            val a = w.filter { it.length >= 3 }.map { Metin.kucuk(it) }.toSortedSet()
            return (a.ifEmpty { w.map { Metin.kucuk(it) }.toSortedSet() }).toList()
        }
        val parts = rx("[A-Za-z0-9]+").hepsi(code, 0).map { Metin.kucuk(it) }
        val toks = sortedSetOf(parts.joinToString("")); toks.addAll(parts.filter { it.length >= 5 })
        return toks.toList()
    }

    fun isAccessory(text: String, own: String = "") = Akakce.accessoryHit(text, own) != null

    fun linksFromSearch(raw: Map<String, Any?>, store: String, code: String): List<String> {
        val pat = PAZARYERLERI[store]!!.second
        val rxk = Fiyat.codeRegex(code)
        val out = ArrayList<String>()
        for (a in raw.l("links") ?: emptyList()) {
            val (href, text) = baglanti(a)
            val m = pat.bastan(href) ?: continue
            val url = Fiyat.cleanUrl(m.group(0))
            val hay = Metin.buyuk(text + " " + url.replace("-", " ")).replace("İ", "I").replace("ı", "I")
            if (isAccessory("$text $url")) continue
            if (rxk.bulur(hay) && url !in out) out.add(url)
            if (out.size >= MAX_PER_STORE) break
        }
        return out
    }

    private val AILE_TOKEN = rx("[A-Z0-9](?:[A-Z0-9.\\-_/ ]*[A-Z0-9])?")

    fun otherVariant(text: String, code: String): String? {
        val up = Metin.buyuk(text).replace("İ", "I")
        if (Fiyat.codeRegex(code).bulur(up)) return null
        val flat = Fiyat.normCode(code)
        val shape = flat.replace(Regex("\\d"), "9")
        if (flat.length < 6 || !flat.any { it.isDigit() }) return null
        for (tok in AILE_TOKEN.hepsi(up, 0)) {
            val f = Fiyat.normCode(tok)
            for (i in 0 until maxOf(1, f.length - flat.length + 1)) {
                val part = f.substring(minOf(i, f.length), minOf(i + flat.length, f.length))
                if (part.length == flat.length && part.replace(Regex("\\d"), "9") == shape && part != flat && part.take(2) == flat.take(2)) return part
            }
        }
        return null
    }

    fun linksByName(raw: Map<String, Any?>, store: String, p: Map<String, Any?>, limit: Int = 3): List<String> {
        val pat = PAZARYERLERI[store]!!.second
        val toks = nameTokens(nameQuery(p))
        if (toks.size < 2) return emptyList()
        val out = ArrayList<String>()
        for (a in raw.l("links") ?: emptyList()) {
            val (href, text) = baglanti(a)
            val m = pat.bastan(href) ?: continue
            val url = Fiyat.cleanUrl(m.group(0))
            val hay = Metin.kucuk("$text $url").replace(Regex("[^a-z0-9]"), "")
            if (otherVariant("$text $url", p.s("model_kodu")) != null) continue
            val hit = toks.count { it in hay }
            if (hit >= maxOf(2, Math.rint(toks.size * 0.7).toInt()) && !isAccessory("$text $url", p.s("ad")) && url !in out) out.add(url)
            if (out.size >= limit) break
        }
        return out
    }

    fun processSearches(readings: Map<String, Map<String, Any?>>): Int {
        var added = 0
        val finished = LinkedHashSet<String>()
        val islenen = st.alt("ev_arama_islenen")
        for ((rid, r) in readings) {
            try {
                if (!(rid.startsWith("ara|") || rid.startsWith("aran|") || rid.startsWith("arak|") || rid.startsWith("web|") || rid.startsWith("bing|"))) continue
                if (r.s("ts") <= islenen.s(rid)) continue
                islenen[rid] = r.s("ts")
                val code: String; val store: String
                if (rid.startsWith("web|") || rid.startsWith("bing|")) { code = rid.split("|", limit = 2)[1]; store = "web" }
                else { val pr = rid.split("|", limit = 3); code = pr[1]; store = pr.getOrElse(2) { "" } }
                if (code !in products || (store !in PAZARYERLERI && store != "web")) continue
                val raw = rawOf(r)
                if (dogru(raw["hata"]) || "links" !in raw) continue
                finished.add(code)
                val p = products[code]!!
                val found = when {
                    rid.startsWith("web|") || rid.startsWith("bing|") -> {
                        val f = linksFromWeb(raw, p)
                        if (!dogru(st.o("gorsel_aday")?.get(code))) {
                            val fa = linksFromWeb(raw, p, limit = 1, foreignOk = true)
                            if (fa.isNotEmpty()) st.alt("gorsel_aday")[code] = fa[0]
                        }
                        f
                    }
                    rid.startsWith("ara|") || rid.startsWith("arak|") -> linksFromSearch(raw, store, kodOf(code))
                    else -> linksByName(raw, store, p)
                }
                for (url in found) {
                    if (isExcluded(p, url)) continue
                    val lid = listingId(url)
                    if (lid in listings()) continue
                    val kaynak = when (rid.substringBefore('|')) { "aran" -> "ad ile arama"; "web", "bing" -> "web araması"; else -> "pazaryeri arama" }
                    listings()[lid] = obj("id" to lid, "product" to code, "url" to url, "store" to Fiyat.domainOf(url),
                        "status" to "approved", "ev" to true, "source" to kaynak, "added" to now(), "oncelik" to true)
                    added++
                }
            } catch (e: Exception) { hatalar.add("arama $rid: ${e.message}") }
        }
        for (code in finished) st.alt("ev_arama")[code] = now()
        return added
    }

    // ------------------------------------------------------------------ karşılaştırma siteleri

    private fun ddgTargets(raw: Map<String, Any?>): List<String> = (raw.l("links") ?: emptyList()).map { a ->
        val h = baglanti(a).first
        val q = Metin.parseQs(Metin.urlsplit(h).query)
        q["uddg"]?.let { Metin.unquote(it[0]) } ?: h
    }

    private val RENKLER = listOf("siyah", "beyaz", "lacivert", "gri", "kırmızı", "yeşil", "mavi", "bej", "kahverengi", "pembe", "mor", "turuncu", "sarı")

    /** Ürünün rengi: ürün adında yazıyorsa o; yoksa model kodu eşleşen mağaza başlıklarında en sık geçen renk. */
    fun urunRengi(code: String): String {
        val p = products[code] ?: return ""
        Ozellik.renkler(p.s("ad")).firstOrNull()?.let { return it }
        // Ürün adında renk yoksa: başlığında tam model kodu (renk kodu dahil) geçen sayfalarda en sık geçen tek renk
        val rxk = Fiyat.codeRegex(p.s("model_kodu").ifEmpty { code.substringBefore("@") })
        if (code.startsWith("~")) return ""
        val say = HashMap<String, Int>()
        for (l in productListings(code)) {
            val t = l.s("title"); if (t.isEmpty() || !rxk.bulur(Metin.buyuk(t).replace("İ", "I"))) continue
            val r = Ozellik.renkler(t); if (r.size == 1) say[r.first()] = (say[r.first()] ?: 0) + 1
        }
        val en = say.maxByOrNull { it.value } ?: return ""
        return if (en.value >= 2) en.key else ""
    }

    /** Karşılaştırma sitesinin eşleştirdiği sayfa için: başlıkta modelin ayırt edici bir parçası (ör. "A700W") geçmeli.
     *  Kategori/arama sayfaları ("Sayfa 2 – Erkek Kol Saatleri") böylece elenir. */
    fun baslikKodParcasi(baslik: String, code: String): Boolean {
        val kod = products[code]?.s("model_kodu") ?: code
        if (kod.startsWith("~")) return false
        val t = Metin.buyuk(baslik).replace("İ", "I").replace(Regex("[^A-Z0-9]"), "")
        return rx("[A-Za-z0-9]+").hepsi(kod, 0).map { Metin.buyuk(it) }.filter { it.length >= 4 && it.any { c -> c.isDigit() } }.any { it in t }
    }

    /** Kuralı değişmeyecek uyumsuzluklar (sayfa gerçekten başka ürün): bunlar günde bir yeniden okunur; diğerleri 6 saatte bir. */
    fun kaliciUyumsuz(m: String) = m.startsWith("başlıkta başka model") ||
        m.startsWith("aksesuar") || m.startsWith("farklı varyant") || m.startsWith("barkod farklı")

    /** Sayfanın son okunan (stoktaki) en düşük fiyatı; yoksa onaylı fiyat. */
    fun sonFiyat(l: Map<String, Any?>): Double? {
        val o = (l.l("offers") ?: emptyList()).mapNotNull { it.asObj() }.filter { it.b("stokta") }.mapNotNull { it.d("fiyat") }.filter { it > 0 }
        return o.minOrNull() ?: l.d("confirmed_price")
    }

    fun keepSeller(url: String): String {
        val base = Fiyat.cleanUrl(url)
        val key = SELLER_PARAMS[Fiyat.domainOf(url)]
        val v = if (key != null) Metin.parseQs(Metin.urlsplit(url).query)[key]?.firstOrNull() ?: "" else ""
        if (v.isEmpty() || "$key=" in Metin.urlsplit(base).query) return base
        return base + (if ("?" in base) "&" else "?") + Metin.urlencode(listOf(key!! to v))
    }

    fun processSources(readings: Map<String, Map<String, Any?>>): Int {
        var added = 0
        val done = st.alt("kaynak_islenen")
        for ((rid, r) in readings) {
            try {
                if (rid.startsWith("gorsel|")) {
                    if (r.s("ts") > done.s(rid)) {
                        done[rid] = r.s("ts")
                        val img = Okuma.imageOf(rawOf(r))
                        if (img.isNotEmpty()) st.alt("resimler")[rid.split("|", limit = 2)[1]] = img
                    }
                    continue
                }
                if (!(rid.startsWith("kara|") || rid.startsWith("kaysf|") || rid.startsWith("yon|")) || r.s("ts") <= done.s(rid)) continue
                val raw = rawOf(r)
                if (rid.startsWith("yon|")) st.alt("yon_deneme")[rid] = r.s("ts")
                if (dogru(raw["hata"])) continue
                done[rid] = r.s("ts")
                if (rid.startsWith("kara|")) {
                    val (_, code, site) = rid.split("|", limit = 3)
                    val rxs = KAYNAK_SITELERI[site]?.second ?: continue
                    val hits = ddgTargets(raw).map { it.split("?")[0] }.filter { u ->
                        rxs.bulur(u) && Fiyat.codeRegex(kodOf(code)).bulur(Metin.buyuk(u).replace("-", " "))
                    }
                    if (hits.isNotEmpty()) st.alt("kaynak_sayfa").alt(code)[site] = hits[0]
                    continue
                }
                if (rid.startsWith("kaysf|")) {
                    val (_, code, site) = rid.split("|", limit = 3)
                    st.alt("kaynak_sayfa_okundu")["$code|$site"] = r.s("ts")
                    for (g0 in raw.l("git") ?: emptyList()) {
                        val g = g0.asObj() ?: continue
                        val at = g.o("at") ?: obj()
                        val cand = listOf(g.s("a")) + at.filterKeys { it in setOf("href", "data-url", "data-href", "data-link") }.values.map { Fiyat.pyStr(it) }
                        for (c in cand) {
                            if (c.startsWith("http") && !c.startsWith("https://www.cimri.com/#") && !c.startsWith("https://www.epey.com/#")) {
                                val tid = "yon|" + listingId(c)
                                st.alt("yon_gorevleri").putIfAbsent(tid, obj("link" to c, "urun" to code, "magaza" to site, "satici" to g.s("kap").take(60)))
                                break
                            }
                        }
                    }
                    continue
                }
                // yon|: telefon yönlendirmeyi izledi; raw.url mağazanın sayfası
                val t = st.alt("yon_gorevleri").remove(rid).asObj()
                val final = raw.s("url")
                if (t == null || !final.startsWith("http") || Akakce.isAggregator(final)) continue
                val url = keepSeller(final)
                val code = t.s("urun")
                if (code !in products || isExcluded(products[code]!!, url)) continue
                val lid = listingId(url)
                st.alt("kaynak").alt(code).alt("cozulen")[t.s("link")] = url
                listings().o(lid)?.let { v -> val af = t.d("akakce_fiyat") ?: 0.0; val b = sonFiyat(v)
                    if (af > 0 && (b == null || af < b - 0.5)) { v["oncelik"] = true; v["akakce_fiyat"] = af } }
                if (lid in listings()) continue
                listings()[lid] = obj("id" to lid, "product" to code, "url" to url, "store" to Fiyat.domainOf(url),
                    "status" to "approved", "source" to "kaynak sitesi", "satici_adi" to t.s("satici"), "added" to now(),
                    "akakce_fiyat" to (t.d("akakce_fiyat") ?: 0.0), "oncelik" to true)
                added++
            } catch (e: Exception) { hatalar.add("kaynak $rid: ${e.message}") }
        }
        return added
    }

    // ------------------------------------------------------------------ akakçe'den mağaza bulma (ağ)

    /** Karşılaştırma sitelerinin listelediği mağazaların ürün sayfalarını bulur (günde bir, ürün başına).
     *  İnternet isteği yapar; ana iş parçacığında çağrılmamalıdır. */
    fun kaynakKesfi(force: Boolean = false) {
        val sonGenel = st.s("kaynak_son")
        if (!force && sonGenel.isNotEmpty() && hoursSince(sonGenel) < KAYNAK_EVERY_H) return
        st["kaynak_son"] = now()
        val g = getir ?: return
        val info = st.alt("kaynak")
        val pagesCache = st.alt("akakce_sayfalar")
        for ((code, p) in products.toList()) {
            try {
                val k = info.o(code) ?: obj()
                if (!force && k.s("ts").isNotEmpty() && hoursSince(k.s("ts")) < KAYNAK_EVERY_H) continue
                var pages = (p["akakce"] as? String)?.let { listOf(it) } ?: p.l("akakce")?.map { Fiyat.pyStr(it) }
                if (pages.isNullOrEmpty()) {
                    var c = pagesCache.o(code) ?: obj()
                    if ((c.l("pages") ?: emptyList()).isEmpty() || hoursSince(c.s("ts")) >= AKAKCE_FIND_EVERY_H) {
                        c = try { obj("ts" to now(), "pages" to Akakce.findPages(kodOf(code), g, p.s("ad"))) } catch (e: Exception) { obj() }
                        pagesCache[code] = c
                    }
                    pages = c.l("pages")?.map { Fiyat.pyStr(it) } ?: emptyList()
                }
                val offers = try { Akakce.akakceOffers(kodOf(code), p, g, pages) } catch (e: Exception) { continue }
                val known = allListings().map { it.s("url") }.toMutableSet()
                val resolved = k.o("cozulen") ?: obj()
                val rows = ArrayList<Any?>()
                for (o in offers) {
                    var url = resolved.s(o.s("link"))
                    if (url.isEmpty()) {
                        url = try { Akakce.storeUrl(o.s("link"), g) ?: "" } catch (e: Exception) { "" }
                        resolved[o.s("link")] = url
                        Thread.sleep(1000)
                    }
                    rows.add(LinkedHashMap(o).apply { put("url", url) })
                    val af = o.d("fiyat") ?: 0.0
                    if (url.isEmpty()) {
                        // Telefonun tarayıcısı bağlantıyı açıp mağazanın sayfasına varsın
                        val tid = "yon|" + listingId(o.s("link"))
                        st.alt("yon_gorevleri")[tid] = obj("link" to o.s("link"), "urun" to code, "magaza" to o.s("magaza"),
                            "satici" to o.s("satici"), "akakce_fiyat" to af)
                        continue
                    }
                    if (isExcluded(p, url)) continue
                    val lid = listingId(url)
                    val var0 = listings().o(lid)
                    if (var0 != null) {
                        // Karşılaştırma sitesi bu sayfada bizden ucuz fiyat görüyorsa sayfa bir sonraki okumada ilk sırada
                        var0["akakce_fiyat"] = af
                        val bizim = sonFiyat(var0)
                        if (af > 0 && (bizim == null || af < bizim - 0.5)) var0["oncelik"] = true
                        continue
                    }
                    if (url in known) continue
                    listings()[lid] = obj("id" to lid, "product" to code, "url" to url, "store" to Fiyat.domainOf(url),
                        "status" to "approved", "source" to "${o.s("kaynak")} kaynağı", "satici_adi" to o.s("satici"), "added" to now(),
                        "akakce_fiyat" to af, "oncelik" to true)
                    known.add(url)
                }
                info[code] = obj("ts" to now(), "ilanlar" to rows, "cozulen" to resolved)
                akakceGecmisiAl(code, pages, g)
            } catch (e: Exception) { hatalar.add("kaynak keşfi $code: ${e.message}") }
        }
    }

    /** Ürün eklenmeden önceki dönemi göstermek için akakçe'nin fiyat geçmişi: bir kez alınır, alınamazsa günde bir denenir.
     *  Yalnızca grafikte ve yorumda gösterilir; uyarı ve en düşük fiyat hesabına hiç girmez. */
    private fun akakceGecmisiAl(code: String, pages: List<String>, g: Getir) {
        val depo = st.alt("akakce_gecmis")
        val k = depo.o(code)
        if (k != null && (k.b("ok") || hoursSince(k.s("ts")) < 24)) return
        // Kodsuz üründe yalnızca kullanıcının verdiği akakçe sayfası kullanılır (adla bulunan sayfa başka ürün olabilir)
        val elle = products[code]?.let { it["akakce"] != null } ?: false
        val sayfa = if (kodOf(code).startsWith("~")) pages.firstOrNull()?.takeIf { elle }
                    else pages.firstOrNull { Akakce.pageIsExact(it, kodOf(code)) }
        val seri = sayfa?.let { try { Akakce.fiyatGecmisi(it, g) } catch (e: Exception) { null } }
        depo[code] = if (seri != null) obj("ts" to now(), "ok" to true, "sayfa" to sayfa, "seri" to seri.map { listOf(it.first, it.second) })
                     else obj("ts" to now(), "ok" to false)
    }

    // ------------------------------------------------------------------ telefonun okuyacağı sayfalar

    private fun vakti(rid: String, saat: Int): Boolean {
        val t = st.o("ev_arama_islenen")?.s(rid) ?: ""
        return t.isEmpty() || hoursSince(t) >= saat
    }

    fun searchTasks(): List<Obj> {
        val done = st.alt("ev_arama")
        val tasks = ArrayList<Obj>()
        for ((code, p) in products) {
            val kod = p.s("model_kodu")
            val q = queryOf(kod)
            val webQ = if (!kod.startsWith("~")) "\"$q\" fiyat" else "$q fiyat"
            val bingQ = (if (!kod.startsWith("~")) "$q ${brandOf(p)} fiyat" else "$q fiyat").replace("  ", " ")
            for ((eng, url) in listOf("web" to "https://html.duckduckgo.com/html/?q=" + Metin.quote(webQ),
                                      "bing" to "https://www.bing.com/search?q=" + Metin.quote(bingQ) + "&setlang=tr&cc=TR&mkt=tr-TR")) {
                if (vakti("$eng|$code", ARAMA_GENIS_H))
                    tasks.add(obj("id" to "$eng|$code", "url" to url, "urun" to code, "magaza" to eng, "aranan" to searchTokens(kod)))
            }
            // Pazaryerleri: model koduyla arama her taramada (yeni satıcı/yeni ürün sayfası kaçmasın);
            // kodun bitişik yazımı, ürün adıyla ve web araması 6 saatte bir. Her arama kendi zamanına bakar.
            for ((name, v) in PAZARYERLERI) {
                val tpl = v.first
                if (vakti("ara|$code|$name", ARAMA_KOD_H))
                    tasks.add(obj("id" to "ara|$code|$name", "url" to tpl.replace("{q}", Metin.quote(q)), "urun" to code, "magaza" to name, "aranan" to searchTokens(kod)))
                if (!kod.startsWith("~")) {
                    val flat = Fiyat.normCode(kod)
                    if (flat != Metin.buyuk(kod).replace(" ", "") && vakti("arak|$code|$name", ARAMA_GENIS_H))
                        tasks.add(obj("id" to "arak|$code|$name", "url" to tpl.replace("{q}", Metin.quote(flat)), "urun" to code, "magaza" to name, "aranan" to searchTokens(kod)))
                }
                val ad = nameQuery(p)
                if (ad.isNotEmpty() && vakti("aran|$code|$name", ARAMA_GENIS_H))
                    tasks.add(obj("id" to "aran|$code|$name", "url" to tpl.replace("{q}", Metin.quote(ad)), "urun" to code, "magaza" to name, "aranan" to nameTokens(ad)))
            }
        }
        return tasks
    }

    fun sourceTasks(): List<Obj> {
        val tasks = ArrayList<Obj>()
        val pages = st.alt("kaynak_sayfa")
        val read = st.alt("kaynak_sayfa_okundu")
        for ((code, p) in products) {
            for ((site, v) in KAYNAK_SITELERI) {
                val url = p.o("kaynak_sayfalari")?.s(site)?.ifEmpty { null } ?: pages.o(code)?.s(site)?.ifEmpty { null }
                if (url == null) {
                    if (hoursSince(st.o("kaynak_islenen")?.s("kara|$code|$site")) < ARAMA_EVERY_H) continue
                    tasks.add(obj("id" to "kara|$code|$site", "url" to v.first.replace("{q}", Metin.quote(kodOf(code))), "urun" to code,
                        "magaza" to site, "aranan" to searchTokens(kodOf(code))))
                    continue
                }
                val ts = read.s("$code|$site")
                if (ts.isNotEmpty() && hoursSince(ts) < KAYNAK_SAYFA_EVERY_H) continue
                tasks.add(obj("id" to "kaysf|$code|$site", "url" to url, "urun" to code, "magaza" to site))
            }
        }
        for (code in products.keys) {
            val cand = st.o("gorsel_aday")?.s(code) ?: ""
            if (cand.isNotEmpty() && (st.o("resimler")?.s(code) ?: "").isEmpty() && "gorsel|$code" !in (st.o("kaynak_islenen") ?: obj()))
                tasks.add(obj("id" to "gorsel|$code", "url" to cand, "urun" to code, "magaza" to "fotoğraf"))
        }
        for ((tid, t0) in st.alt("yon_gorevleri")) {
            val t = t0.asObj() ?: continue
            if (t.s("urun") in products) tasks.add(obj("id" to tid, "url" to t.s("link"), "urun" to t.s("urun"), "magaza" to t.s("magaza")))
        }
        return tasks
    }

    /**
     * Telefonun bir turda okuyacağı sayfalar, önem sırasıyla. Bir ürün için en fazla 6+3+3 = 12 fiyat sayfası:
     * doğrulama bekleyenler ("tekrar"), yeni ürün aramaları, en ucuz 6 mağaza, 3 yeni sayfa, 3 sırayla; sonra
     * kalan aramalar ve karşılaştırma sitesi yönlendirmeleri (günde bir).
     */
    fun gorevler(): List<Obj> {
        // Numara okuma yöntemi değişti (v2: sayfanın varyant listesi, Amazon numara sayfası, seçim doğrulama):
        // daha önce "numara doğrulanamadı" denen sayfalar ilk fırsatta yeniden okunur.
        if ((st.d("numara_motor") ?: 0.0) < 3.0) {
            for (l in listings().values) { val o = l.asObj() ?: continue
                if (dogru(o["mismatch"]) && o.s("match").startsWith("numara")) o["oncelik"] = true }
            st["numara_motor"] = 3.0
        }
        // v5: miktar/renk denetimi ve yasak siteler: fiyatı olan sayfalar ilk fırsatta yeni kurallarla yeniden okunur
        if ((st.d("ozellik_motor") ?: 0.0) < 1.0) {
            for (l in listings().values) { val o = l.asObj() ?: continue
                if (dogru(o["offers"]) && !dogru(o["mismatch"])) o["oncelik"] = true }
            st["ozellik_motor"] = 1.0
        }
        // v5.3: Amazon fiyatı yalnızca satın al kutusundan / teklif listesinden: Amazon sayfaları hemen yeniden okunur
        if ((st.d("kural_surumu") ?: 0.0) < KURAL_SURUMU) {
            for (l in listings().values) { val o = l.asObj() ?: continue; if (o.s("status") == "approved") o["oncelik"] = true }
            st["kural_surumu"] = KURAL_SURUMU
        }
        if ((st.d("eslesme_motor") ?: 0.0) < 3.0) {
            for (l in listings().values) { val o = l.asObj() ?: continue; if (o.s("status") == "approved") o["oncelik"] = true }
            st["eslesme_motor"] = 3.0
        }
        if ((st.d("amazon_motor") ?: 0.0) < 2.0) {
            for (l in listings().values) { val o = l.asObj() ?: continue
                if (Fiyat.domainOf(o.s("url")).contains("amazon.")) o["oncelik"] = true }
            st["amazon_motor"] = 2.0
        }
        syncProducts()
        val ls = allListings().filter { it.s("status") == "approved" && it.s("product") in products && it.s("source") != "akakce" }
        val priced = ls.filter { dogru(it["confirmed_price"]) && !dogru(it["mismatch"]) }.map { it.s("product") }.toSet()
        fun task(l: Map<String, Any?>, tekrar: Boolean = false) = obj("id" to l.s("id"), "url" to l.s("url"), "urun" to l.s("product"), "magaza" to l.s("store"))
            .apply { products[l.s("product")]?.s("numara")?.takeIf { it.isNotEmpty() }?.let { this["numara"] = it; this["renk"] = urunRengi(l.s("product")) } }
            .also { if (tekrar) it["tekrar"] = true }

        val recheck = ArrayList<Obj>(); val cheap = ArrayList<Obj>(); val fresh = ArrayList<Obj>(); val rotate = ArrayList<Obj>()
        val oncelikli = ArrayList<Obj>()
        val byProduct = LinkedHashMap<String, MutableList<Obj>>()
        for (l in ls) byProduct.getOrPut(l.s("product")) { ArrayList() }.add(l)
        for ((_, lst) in byProduct) {
            val picked = HashSet<String>()
            lst.filter { Uyari.needsRecheck(it) && !dogru(it["mismatch"]) }.sortedBy { it.d("cand_price") ?: 1e18 }.take(URUN_EN_UCUZ)
                .forEach { recheck.add(task(it, true)); picked.add(it.s("id")) }
            // Karşılaştırma sitesinin bizden ucuz gördüğü sayfalar: her turda, en başta
            lst.filter { dogru(it["oncelik"]) && it.s("id") !in picked }
                .sortedBy { it.d("akakce_fiyat")?.takeIf { f -> f > 0 } ?: 1e18 }.take(60)
                .forEach { oncelikli.add(task(it)); picked.add(it.s("id")) }
            // En ucuz sayfalar: aynı mağazanın farklı satıcıları dahil, en düşük fiyata %10 yakın her sayfa (en çok 10)
            // + en ucuz 6 mağazanın en ucuz sayfası. Pazaryerinde öne çıkan satıcı değişebildiği için tek sayfa yetmez.
            val fiyatli = lst.filter { !dogru(it["mismatch"]) && it["in_stock"] != false && sonFiyat(it) != null }
                .sortedBy { sonFiyat(it) }
            val enDusuk = fiyatli.firstOrNull()?.let { sonFiyat(it) }
            if (enDusuk != null) fiyatli.filter { sonFiyat(it)!! <= enDusuk * 1.10 }.take(10)
                .forEach { if (it.s("id") !in picked) { cheap.add(task(it)); picked.add(it.s("id")) } }
            val best = LinkedHashMap<String, Obj>()
            for (l in fiyatli) if (l.s("store") !in best) best[l.s("store")] = l
            for (l in best.values.take(URUN_EN_UCUZ))
                if (l.s("id") !in picked) { cheap.add(task(l)); picked.add(l.s("id")) }
            val new = lst.filter { it.s("id") !in picked && !dogru(it["offers"]) && !dogru(it["home_ts"]) }
                .sortedWith(compareBy<Obj>({ it.d("akakce_fiyat")?.takeIf { f -> f > 0 } ?: 1e18 }, { it.s("added") }))
            for (l in new.take(URUN_YENI)) { fresh.add(task(l)); picked.add(l.s("id")) }
            val rest = lst.filter { it.s("id") !in picked && (dogru(it["offers"]) || dogru(it["home_ts"])) &&
                hoursSince(it.s("home_ts")) >= (if (dogru(it["mismatch"]) && kaliciUyumsuz(it.s("match"))) 24 else HOME_REREAD_H) }.sortedBy { it.s("home_ts") }
            rest.take(URUN_DONGU).forEach { rotate.add(task(it)) }
        }
        val searches = searchTasks() + sourceTasks()
        val done = st.o("kaynak_islenen") ?: obj()
        val tried = st.o("yon_deneme") ?: obj()
        val newProd = searches.filter { it.s("urun") !in priced && !it.s("id").startsWith("yon|") }
        val yon = searches.filter { it.s("id").startsWith("yon|") && minOf(hoursSince(done.s(it.s("id"))), hoursSince(tried.s(it.s("id")))) >= YON_EVERY_H }
        val other = searches.filter { it.s("urun") in priced && !it.s("id").startsWith("yon|") }
        // Karşılaştırma sitesindeki, henüz adresi çözülmemiş satıcılar: ucuz olanlar öne
        val yonSirali = yon.sortedBy { st.o("yon_gorevleri")?.o(it.s("id"))?.d("akakce_fiyat")?.takeIf { f -> f > 0 } ?: 1e18 }
        return recheck + oncelikli + newProd + yonSirali.take(6) + cheap + fresh + rotate + other + yonSirali.drop(6)
    }

    // ------------------------------------------------------------------ ekran özeti (panel/model.py + write_summary)

    class Row(val listingId: String, val store: String, val seller: String, val price: Double?, val inStock: Boolean?,
              val lastSeen: String, var status: String, val url: String, var diffPct: Double? = null, var isBest: Boolean = false)

    fun listingStatus(l: Map<String, Any?>, p: Map<String, Any?>): String = when {
        l.s("status") == "excluded" || isExcluded(p, l.s("url")) -> "hariç"
        dogru(l["mismatch"]) -> if (l.s("match").startsWith("numara doğrulanamadı")) "${p.s("numara")} numaranın fiyatı okunamadı" else "farklı ürün"
        l["in_stock"] == false && l.s("match").startsWith("bu numara satışta değil") -> "bu mağazada ${p.s("numara")} numara yok"
        l["in_stock"] == false && l.s("match").startsWith("bu numara tükenmiş") -> "${p.s("numara")} numara tükenmiş"
        l["in_stock"] == false && l.s("match").startsWith("ürün satışta değil") -> "ürün tükenmiş"
        l.i("fail_count") >= 1 -> "okunamıyor"
        dogru(l["offers"]) && hoursSince(l.s("last_seen")) > STALE_HOURS -> "eski veri"
        !dogru(l["offers"]) -> if (dogru(l["ev"])) "henüz okunmadı" else "henüz okunmadı"
        else -> "izleniyor"
    }

    fun comparison(p: Map<String, Any?>, tekil: Boolean = true): List<Row> {
        var rows = ArrayList<Row>()
        for (l in allListings()) {
            if (l.s("product") != p.s("_anahtar") || l.s("status") == "pasif") continue
            val status = listingStatus(l, p)
            val seen = l.s("last_seen")
            val offers = l.l("offers")?.mapNotNull { it.asObj() } ?: emptyList()
            if (offers.isEmpty()) rows.add(Row(l.s("id"), l.s("store"), "", null, null, seen, status, l.s("url")))
            for (o in offers) rows.add(Row(l.s("id"), l.s("store"), o.s("satici"), o.d("fiyat"), o["stokta"] as? Boolean, seen, status, l.s("url")))
        }
        var valid = rows.filter { (it.price ?: 0.0) != 0.0 && it.inStock == true && it.status == "izleniyor" }.map { it.price!! }.sorted()
        if (valid.size >= 3) {
            val med = valid[valid.size / 2]
            for (r in rows) if (r.status == "izleniyor" && r.price != null && r.price != 0.0 && r.price < med * 0.4) r.status = "çok ucuz (aksesuar olabilir)"
            valid = valid.filter { it >= med * 0.4 }
        }
        val best = valid.minOrNull()
        for (r in rows) {
            if (best != null && best != 0.0 && r.price != null && r.price != 0.0) {
                r.diffPct = (r.price - best) / best * 100
                r.isBest = r.status == "izleniyor" && r.inStock == true && Math.abs(r.price - best) < 0.01
            }
        }
        val order = mapOf("izleniyor" to 0, "çok ucuz (aksesuar olabilir)" to 1, "eski veri" to 2, "bekliyor" to 1,
            "ev cihazı bekleniyor" to 1, "henüz okunmadı" to 1, "okunamıyor" to 2, "numara doğrulanamadı" to 3, "eşleşmiyor" to 3, "hariç" to 4)
        rows = ArrayList(rows.sortedWith(compareBy<Row>({ order[it.status] ?: 9 }, { it.inStock != true }, { if (it.price != null && it.price != 0.0) it.price else 1e18 })))
        if (tekil) {
            val seen = HashSet<Pair<String, Boolean>>(); val kept = ArrayList<Row>()
            for (r in rows) {
                val key = r.store to (r.status == "hariç")
                if (key in seen) continue
                seen.add(key); kept.add(r)
            }
            rows = kept
        }
        return rows
    }

    private fun csvOku(metin: String): List<Map<String, String>> {
        val satirlar = ArrayList<List<String>>()
        var alan = StringBuilder(); var satir = ArrayList<String>(); var tirnak = false; var i = 0
        while (i < metin.length) {
            val c = metin[i]
            if (tirnak) {
                if (c == '"') { if (i + 1 < metin.length && metin[i + 1] == '"') { alan.append('"'); i++ } else tirnak = false }
                else alan.append(c)
            } else when (c) {
                '"' -> tirnak = true
                ',' -> { satir.add(alan.toString()); alan = StringBuilder() }
                '\r' -> {}
                '\n' -> { satir.add(alan.toString()); alan = StringBuilder(); satirlar.add(satir); satir = ArrayList() }
                else -> alan.append(c)
            }
            i++
        }
        if (alan.isNotEmpty() || satir.isNotEmpty()) { satir.add(alan.toString()); satirlar.add(satir) }
        if (satirlar.isEmpty()) return emptyList()
        val bas = satirlar[0]
        return satirlar.drop(1).filter { it.isNotEmpty() && !(it.size == 1 && it[0].isEmpty()) }.map { r -> bas.indices.associate { bas[it] to r.getOrElse(it) { "" } } }
    }

    private var csvOnbellek: Pair<Long, List<Map<String, String>>>? = null

    /**
     * Günde bir kez temizlik: silinen ürünlerin sayfaları ve geçmişi atılır; 60 günden eski geçmiş
     * satırları sayfa başına günde tek satıra indirilir (grafik için yeterli). Böylece veri sınırsız büyümez.
     */
    fun temizlik(zorla: Boolean = false) {
        if (!zorla && st.s("temizlik_son").isNotEmpty() && hoursSince(st.s("temizlik_son")) < 24) return
        if (products.isEmpty()) return   // ürün listesi okunamadıysa hiçbir şey silinmez
        st["temizlik_son"] = now()
        val urunler = products.keys
        val ls = listings()
        val silinen = ls.entries.filter { (it.value.asObj()?.s("product") ?: "") !in urunler }.map { it.key }
        silinen.forEach { ls.remove(it) }
        for (ad in listOf("kaynak", "urun_taban", "arama", "akakce_gecmis", "akakce_sayfalar")) st.o(ad)?.let { m -> m.keys.filter { it !in urunler }.forEach { m.remove(it) } }
        st.o("yon_gorevleri")?.let { m -> m.entries.filter { (it.value.asObj()?.s("urun") ?: "") !in urunler }.map { it.key }.forEach { m.remove(it) } }
        if (!gecmisDosyasi.exists()) return
        val satirlar = csvOku(gecmisDosyasi.readText())
        val sinir = Metin.saniye().take(10).let { bugun ->
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).let { f ->
                f.format(java.util.Date((f.parse(bugun)?.time ?: 0L) - 60L * 86_400_000L)) } }
        val tut = ArrayList<Map<String, String>>()
        val gunSon = LinkedHashMap<String, Map<String, String>>()
        for (r in satirlar) {
            if ((r["urun"] ?: "") !in urunler) continue
            val z = r["zaman"] ?: ""
            if (z.take(10) >= sinir) tut.add(r)
            else gunSon[z.take(10) + "|" + (r["url"] ?: "") + "|" + (r["satici"] ?: "")] = r
        }
        val yeni = (gunSon.values + tut).sortedBy { it["zaman"] ?: "" }
        if (yeni.size == satirlar.size) return
        val sb = StringBuilder("zaman,urun,magaza,satici,fiyat,stokta,url\r\n")
        for (r in yeni) sb.append(listOf("zaman", "urun", "magaza", "satici", "fiyat", "stokta", "url")
            .joinToString(",") { csvAlan(r[it] ?: "") }).append("\r\n")
        yazAtomik(gecmisDosyasi, sb.toString())
        csvOnbellek = null
    }

    private fun gecmisSatirlari(): List<Map<String, String>> {
        if (!gecmisDosyasi.exists()) return emptyList()
        val boy = gecmisDosyasi.length()
        csvOnbellek?.let { if (it.first == boy) return it.second }
        val r = csvOku(gecmisDosyasi.readText())
        csvOnbellek = boy to r
        return r
    }

    class Gecmis(val seri: List<Pair<String, Double>>, val onceki: Map<Pair<String, String>, Pair<Double, String>>)

    fun priceHistory(rows0: List<Map<String, String>>, valid: List<Row>): Gecmis {
        if (rows0.isEmpty() || valid.isEmpty()) return Gecmis(emptyList(), emptyMap())
        val urls = valid.map { it.url }.toSet()
        val prices = valid.mapNotNull { it.price }.filter { it != 0.0 }.sorted()
        val floor = if (prices.isNotEmpty()) prices[prices.size / 2] * 0.4 else 0.0
        val rows = rows0.filter { (it["url"] ?: "") in urls }.sortedBy { it["zaman"] ?: "" }
        val current = LinkedHashMap<Pair<String, String>, Pair<Double, Boolean>>()
        val last = HashMap<Pair<String, String>, Pair<Double, String>>()
        val prev = HashMap<Pair<String, String>, Pair<Double, String>>()
        val series = ArrayList<Pair<String, Double>>()
        for (r in rows) {
            val price = r["fiyat"]?.toDoubleOrNull() ?: continue
            if (price < floor) continue
            val key = (r["url"] ?: "") to (r["satici"] ?: "")
            last[key]?.let { if (Math.abs(it.first - price) > 0.009) prev[key] = it }
            val z = r["zaman"] ?: ""
            last[key] = price to z
            current[key] = price to (r["stokta"] in setOf("1", "True", "true"))
            val stocked = current.values.filter { it.second }.map { it.first }
            if (stocked.isEmpty()) continue
            val m = stocked.min()
            val t = z.take(16)
            if (series.isNotEmpty() && series.last().first == t) series[series.size - 1] = t to m
            else if (series.isEmpty() || Math.abs(series.last().second - m) > 0.009) series.add(t to m)
        }
        return Gecmis(series, prev)
    }

    fun productImage(p: Map<String, Any?>, best: Row?): String {
        val code = p.s("_anahtar")
        val owners = HashMap<String, MutableSet<String>>()
        for (x in allListings()) if (x.s("image").isNotEmpty()) owners.getOrPut(x.s("image")) { HashSet() }.add(x.s("product"))
        fun good(img: String) = img.isNotEmpty() && (owners[img]?.size ?: 1) <= 1
        val mine = allListings().filter { it.s("product") == code && it.s("image").isNotEmpty() && !dogru(it["mismatch"]) }
        if (best != null) mine.firstOrNull { it.s("url") == best.url && good(it.s("image")) }?.let { return it.s("image") }
        for (x in mine.sortedWith(compareBy({ it.d("confirmed_price") == null }, { it.d("confirmed_price") ?: 0.0 })))
            if (good(x.s("image"))) return x.s("image")
        val img = st.o("resimler")?.s(code) ?: ""
        return if (good(img)) img else ""
    }

    fun availability(p: Map<String, Any?>, best: Row?): Pair<String, String> {
        if (best != null) return "var" to ""
        val code = p.s("_anahtar")
        val done = st.o("ev_arama_islenen") ?: obj()
        val searched = code in (st.o("ev_arama") ?: obj()) && "web|$code" in done && "bing|$code" in done
        if (!searched) return "araniyor" to "Mağazalar aranıyor"
        val mine = allListings().filter { it.s("product") == code && it.s("status") == "approved" }
        val real = mine.filter { !dogru(it["mismatch"]) && (dogru(it["home_ts"]) || dogru(it["last_seen"])) }
        if (real.isNotEmpty() && real.any { m -> listOf("model kodu", "barkod", "ürün adı", "karşılaştırma", "ürün satışta").any { m.s("match").startsWith(it) } })
            return "stokta_yok" to "Türkiye'de şu an stokta yok"
        if (mine.any { !dogru(it["mismatch"]) && !(dogru(it["home_ts"]) || dogru(it["last_seen"])) }) return "araniyor" to "Bulunan sayfalar okunuyor"
        return "turkiyede_yok" to "Türkiye'de satışı bulunmuyor"
    }

    private val DAK = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

    fun ozetHesapla(): Obj {
        val csv = gecmisSatirlari()
        val out = ArrayList<Any?>()
        for (p in products.values) {
            val rows = comparison(p)
            val best = rows.firstOrNull { it.isBest }
            val valid = comparison(p, tekil = false).filter { it.status == "izleniyor" }
            val h = priceHistory(csv, valid)
            var seri = h.seri
            if (seri.isNotEmpty()) {
                val t0 = try { java.time.LocalDateTime.parse(seri[0].first.take(16), DAK) } catch (e: Exception) { null }
                if (t0 != null) {
                    val end = t0.plusHours(6).format(DAK)
                    val ilk = seri.filter { it.first <= end }
                    seri = listOf(seri[0].first to ilk.last().second) + seri.filter { it.first > end }
                }
            }
            var gecmis: Obj? = null
            if (seri.isNotEmpty()) {
                val nowP = best?.price ?: seri.last().second
                val low = seri.minBy { it.second }
                val dayAgo = Metin.simdi().minusHours(24).toLocalDateTime().format(DAK)
                val dun = seri.lastOrNull { it.first <= dayAgo }?.second
                gecmis = obj("ilk" to seri[0].second, "ilk_ts" to seri[0].first, "simdi" to nowP,
                    "en_dusuk" to low.second, "en_dusuk_ts" to low.first, "en_yuksek" to seri.maxOf { it.second },
                    "dun" to dun, "degisim_sayisi" to seri.size - 1,
                    "seri" to seri.takeLast(1500).map { listOf(it.first, it.second) })
            }
            // Eklenmeden önceki dönem: akakçe'nin geçmişi, takibin başladığı günden öncesi
            val akakceOnce: Obj? = st.o("akakce_gecmis")?.o(p.s("_anahtar"))?.takeIf { it.b("ok") }?.let { a ->
                val ilkGun = seri.firstOrNull()?.first?.take(10) ?: "9999"
                val once = (a.l("seri") ?: emptyList()).mapNotNull { r -> val l = r as? List<*> ?: return@mapNotNull null
                    val t = Fiyat.pyStr(l.getOrNull(0)); val f = (l.getOrNull(1) as? Number)?.toDouble() ?: return@mapNotNull null
                    if (t < ilkGun) t to f else null }
                if (once.size < 2) null else {
                    val lo = once.minBy { it.second }; val hi = once.maxBy { it.second }
                    obj("seri" to once.map { listOf(it.first, it.second) },
                        "en_dusuk" to lo.second, "en_dusuk_t" to lo.first, "en_yuksek" to hi.second, "en_yuksek_t" to hi.first,
                        "bas" to once.first().second, "bas_t" to once.first().first, "son" to once.last().second, "son_t" to once.last().first,
                        "numarali" to (p["numara"] != null && p.s("numara").isNotEmpty()))
                }
            }
            val (durum, uyari) = availability(p, best)
            out.add(obj("akakce_once" to akakceOnce,
                "kod" to p.s("_anahtar"), "ad" to p.s("ad"), "numara" to p["numara"],
                "hedef" to p.d("hedef_fiyat")?.takeIf { it != 0.0 },
                "en_dusuk" to best?.price, "en_dusuk_magaza" to (best?.store ?: ""),
                "resim" to productImage(p, best), "durum" to durum, "uyari" to uyari, "gecmis" to gecmis,
                "magazalar" to rows.map { r ->
                    val v = h.onceki[r.url to r.seller]
                    obj("magaza" to r.store, "satici" to r.seller, "fiyat" to r.price, "stokta" to r.inStock,
                        "son" to r.lastSeen, "url" to r.url, "durum" to r.status, "en_ucuz" to r.isBest,
                        "onceki" to v?.let { obj("fiyat" to it.first, "ts" to it.second.take(16)) },
                        "fark" to r.diffPct?.let { Math.rint(it * 10) / 10 })
                }))
        }
        return obj("guncelleme" to now(), "urunler" to out)
    }
}
