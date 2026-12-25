package com.dijitalite.fiyattakip.motor

import com.dijitalite.fiyattakip.motor.Metin.hepsi
import com.dijitalite.fiyattakip.motor.Metin.kacis
import com.dijitalite.fiyattakip.motor.Metin.rx
import com.dijitalite.fiyattakip.motor.Metin.ara
import com.dijitalite.fiyattakip.motor.Metin.bulur

/**
 * Bir sayfa okumasını ortak "geçiş" biçimine çevirir (tracker/okuma.py + main.raw_to_pass/image_of).
 * Geçiş: ok, error, title, offers[{satici, fiyat, stokta}], match_ok, match_why, currency_ok, (satista_degil), (image)
 */
object Okuma {

    private val HARF_RAKAM_PARCA = rx("[A-Z]+|\\d+")

    /** Başlıkta aynı ailenin başka bir modeli geçiyor ve bizim kod geçmiyorsa onu döndürür. */
    fun siblingInTitle(title: String, code: String): String? {
        val up = Metin.buyuk(title)
        if (Fiyat.codeRegex(code).bulur(up)) return null
        val parts = HARF_RAKAM_PARCA.hepsi(Metin.buyuk(code), 0)
        if (parts.size < 2 || parts.none { p -> p.all { it.isDigit() } } || parts.none { p -> p.all { it.isLetter() } }) return null
        val pat = parts.joinToString("[\\s.\\-_/]*") { p -> if (p.all { it.isDigit() }) "\\d+" else kacis(p) }
        return rx("(?<![A-Z0-9])$pat(?![A-Z0-9])").ara(up)?.group(0)
    }

    val NOT_FOR_SALE = listOf("ürün satışta değil", "bu ürün satışta değil", "satışta değildir", "satılmamaktadır",
        "ürün bulunamadı", "aradığınız ürün bulunamadı", "sayfa bulunamadı", "ürün yayından kaldırılmış",
        "bu ürün artık satılmıyor", "ürün artık mevcut değil", "şu anda mevcut değil",
        "tekrar stoklara girip girmeyeceğini bilmiyoruz", "öne çıkan teklif yok",
        "currently unavailable", "geçici olarak temin edilemiyor")
    val OUT_OF_STOCK_NEAR_TITLE = listOf("stokta yok", "tükendi", "stokta bulunmamaktadır", "stoklarımızda bulunmamaktadır",
        "gelince haber ver", "stoğa girince haber ver", "stoklara girince haber ver",
        "stok gelince haber ver", "temin edilemiyor", "satışa kapalı",
        "stoklarımızda kalmamıştır", "stokta kalmamıştır", "stokta kalmadı", "stoklarda kalmadı", "tükenmiştir",
        "stok dışı", "stokta mevcut değil", "ürün stokta değil", "gelince bildir", "gelince haberdar ol",
        "out of stock", "sold out")
    /** "stok(lar)ımızda / stokta … kalmamış / kalmadı / yok / bulunmuyor" kalıbı (ifade sitesine göre değişiyor) */
    private val STOK_YOK_RX = Metin.rx("sto(?:k|ğ)\\p{L}{0,12}\\s+(?:\\p{L}+\\s+){0,2}(?:kalmamış|kalmadı|yok\\b|bulunmuyor|bulunmamakta|tükendi)")

    fun outOfStock(text: String, title: String, code: String): String? {
        val low = Metin.kucuk(text)
        NOT_FOR_SALE.firstOrNull { it in low }?.let { return it }
        val anchors = listOf(Metin.kucuk(title.take(30)).trim(), Metin.kucuk(code))
            .filter { it.isNotEmpty() }.map { low.indexOf(it) }.filter { it >= 0 }
        if (anchors.isEmpty()) return null
        val start = anchors.min()
        val window = low.substring(start, minOf(low.length, start + 1200))
        OUT_OF_STOCK_NEAR_TITLE.firstOrNull { it in window }?.let { return it }
        return STOK_YOK_RX.matcher(window).let { if (it.find()) it.group(0) else null }
    }

    private val TOKEN = rx("[0-9a-zçğıöşü]+")

    private fun tokens(t: String?): Set<String> = TOKEN.hepsi(Metin.kucuk(t ?: ""), 0).filter { it.length > 1 }.toSet()

    fun pageTitle(html: String): String = Fiyat.titleGroup(html)?.let { Metin.unescape(it.trim()) } ?: ""

    /** Yapısal veride birden çok ürün varsa yalnızca asıl ürünün tekliflerini bırakır. */
    private val BF_RX = Metin.rx("data-bf=\"([^\"]*)\" data-bf-fiyat=\"([\\d.]+)\" data-bf-yok=\"([01])\" data-bf-renk=\"([^\"]*)\"")
    /** Sayfada seçili numara etiketi: "Ayakkabı Numarası: 39", "Numara: 46", "Beden: 42" */
    private val SECILI_NUMARA = Metin.rx("(?:numaras[ıi]|numara|beden)\\s*:\\s*(\\d{2}(?:[.,]5)?)(?![\\d])", Metin.I)
    /** n11 başlığı: "... 39745201 46 Fiyatları ve Özellikleri" */
    private val N11_NUMARA = Metin.rx("\\s(\\d{2}(?:[.,]5)?)\\s+Fiyatlar[ıi]", Metin.I)
    private fun seciliNumara(html: String): String? = SECILI_NUMARA.matcher(Fiyat.visibleText(html).take(20000)).let { if (it.find()) it.group(1) else null }
    private val NUMARA_SECIM = Metin.rx("data-numara-secim=\"([a-z]+)\"")

    fun mainProductOffers(html: String, r: Fiyat.PageReading, code: String): Pair<List<Fiyat.Offer>, String> {
        val names = r.offers.filter { it.urun.isNotEmpty() }.map { it.urun }.toSet()
        if (names.size <= 1) return r.offers.toList() to ""
        val rxk = Fiyat.codeRegex(code)
        val keep = r.offers.filter { rxk.bulur(Metin.buyuk(it.urun).replace("İ", "I")) }
        if (keep.isNotEmpty()) return keep to ""
        val tt = tokens(pageTitle(html))
        if (tt.isNotEmpty()) {
            val k2 = r.offers.filter { o ->
                o.urun.isNotEmpty() && tokens(o.urun).intersect(tt).size >= 0.7 * maxOf(1, tokens(o.urun).size)
            }
            if (k2.isNotEmpty() && k2.map { it.urun }.toSet().size == 1) return k2 to ""
        }
        return emptyList<Fiyat.Offer>() to "sayfada ${names.size} farklı ürün var, asıl ürünün fiyatı ayırt edilemedi"
    }

    private fun gecis(ok: Boolean, error: String, title: String, offers: List<Any?>, matchOk: Boolean, why: String,
                      currencyOk: Boolean, satistaDegil: Boolean = false): Obj {
        val o = obj("ok" to ok, "error" to error, "title" to title, "offers" to ArrayList(offers),
            "match_ok" to matchOk, "match_why" to why, "currency_ok" to currencyOk)
        if (satistaDegil) o["satista_degil"] = true
        return o
    }

    fun makePass(html: String, url: String, product: Map<String, Any?>): Obj {
        val r = Fiyat.readPage(html, url)
        val code = product.s("model_kodu")
        val pt = pageTitle(html)
        val gone = outOfStock(Fiyat.visibleText(html).take(40000), pt.ifEmpty { r.title }, code)
        if (gone != null) {
            return gecis(true, "", pt.take(150).ifEmpty { r.title.take(150) }, emptyList(), true,
                "ürün satışta değil ('$gone')", true, satistaDegil = true)
        }
        if (!r.ok && r.outOfStockHint) {
            return gecis(true, "", pt.take(150).ifEmpty { r.title.take(150) }, emptyList(), true,
                "ürün satışta değil (fiyat gösterilmiyor)", true, satistaDegil = true)
        }
        // Numaralı ürün (ayakkabı/giyim): yapısal veride numaralar ayrı ayrı yazıyorsa yalnızca bu numaranın teklifleri
        val numara = product.s("numara")
        var numaraDogru = false
        var numaraYok = false
        if (r.ok && numara.isNotEmpty() && r.offers.any { it.beden.isNotEmpty() }) {
            val bu = r.offers.filter { Numara.esit(it.beden, numara) }
            if (bu.isEmpty()) numaraYok = true
            else { r.offers.clear(); r.offers.addAll(bu); numaraDogru = true }
        }
        // Telefon sayfada numarayı seçti (düğmeye bastı) ve fiyat ondan sonra okundu: numaranın kendi fiyatı
        // sepete ekle düğmesinin yanındaki fiyattır (yapısal veri çoğu sitede ilk açılıştaki numaranınkidir).
        val secim = NUMARA_SECIM.matcher(html).let { if (it.find()) it.group(1) else "" }
        // Sayfanın kendi varyant listesi (numara başına fiyat/stok): en güvenilir kaynak
        if (r.ok && numara.isNotEmpty() && !numaraDogru) {
            val bf = ArrayList<Triple<String, Double, Boolean>>()
            val mm = BF_RX.matcher(html)
            val urunRenk = product.s("_renk")
            while (mm.find()) {
                // Varyant listesinde başka renkler de varsa (Hepsiburada): yalnızca ürünün rengi
                val vr = Ozellik.renkler(Metin.unescape(mm.group(4)))
                if (urunRenk.isNotEmpty() && vr.isNotEmpty() && urunRenk !in vr) continue
                bf.add(Triple(Metin.unescape(mm.group(1)), mm.group(2).toDoubleOrNull() ?: 0.0, mm.group(3) == "1"))
            }
            if (bf.size >= 2) {
                val bu = bf.filter { Numara.esit(it.first, numara) }
                if (bu.isEmpty()) numaraYok = true
                else if (bu.all { it.third }) {
                    return gecis(true, "", r.title.take(150).ifEmpty { pt.take(150) }, emptyList(), true,
                        "bu numara tükenmiş ($numara)", r.currencyOk, satistaDegil = true)
                } else {
                    val f = bu.filter { !it.third && it.second > 0 }.minOf { it.second }
                    val satici = r.offers.firstOrNull()?.seller ?: ""
                    r.offers.clear(); r.offers.add(Fiyat.Offer(f, satici, true))
                    numaraDogru = true
                }
            }
        }
        // n11: numara adresle açılır, başlıkta seçili numara yazar ("... 46 Fiyatları"); başka numara yazıyorsa bu numara yok
        if (r.ok && numara.isNotEmpty() && !numaraDogru && !numaraYok && Fiyat.domainOf(url).contains("n11.com")) {
            val mm = N11_NUMARA.matcher(r.title.ifEmpty { pt })
            if (mm.find()) { if (Numara.esit(mm.group(1), numara)) numaraDogru = true else numaraYok = true }
        }
        // Amazon'da her numaranın ayrı sayfası var ve başlıkta numara yazar: başlıkta istenen numara yoksa bu sayfa başka numaranındır
        val amazon = Fiyat.domainOf(url).contains("amazon.")
        var amazonNumaraTamam = false
        if (r.ok && numara.isNotEmpty() && !numaraDogru && !numaraYok && amazon) {
            val k = numara.trim().replace(',', '.').replace(".", "[.,]")
            val baslik = r.title.ifEmpty { pt }
            if (!Regex("(?<![\\d.,])$k(?![\\d]|[.,]\\d)").containsMatchIn(baslik)) {
                return gecis(true, "", baslik.take(150), emptyList(), false, "numara doğrulanamadı ($numara): sayfa başka numaranın",
                    r.currencyOk)
            }
            amazonNumaraTamam = true
        }
        if (numara.isNotEmpty() && !numaraDogru && secim == "tukendi") {
            return gecis(true, "", r.title.take(150).ifEmpty { pt.take(150) }, emptyList(), true,
                "bu numara tükenmiş ($numara)", r.currencyOk, satistaDegil = true)
        }
        val numaraSayfasi = numara.isNotEmpty() && !numaraDogru && !numaraYok && secim == "sayfa"
        if (r.ok && numara.isNotEmpty() && !numaraDogru && !numaraYok && !amazon && secim == "tiklandi") {
            val vt = Fiyat.visibleText(html)
            val cp = Fiyat.cartPrice(vt, Fiyat.visiblePrices(vt))
            // Akıl sağlığı denetimi: numara seçilince fiyat sayfanın kendi fiyatının yarısından aşağı ya da 3 katından yukarı olamaz
            val taban = r.offers.map { it.price }.filter { it > 0 }.minOrNull()
            val etiket = seciliNumara(html)
            val makul = cp != null && cp > 0 && (taban == null || (cp >= taban * 0.5 && cp <= taban * 3)) &&
                (etiket == null || Numara.esit(etiket, numara))
            if (makul) {
                val satici = r.offers.firstOrNull()?.seller ?: ""
                r.offers.clear(); r.offers.add(Fiyat.Offer(cp!!, satici, true))
                numaraDogru = true
            }
        }
        val amazonKesin = amazon && Fiyat.amazonKesin(html)
        if (r.ok && !numaraDogru && !numaraYok && !amazonKesin) {
            val (offers, whyMulti) = mainProductOffers(html, r, code)
            val ilkSatici = offers.firstOrNull()?.seller ?: ""
            r.offers.clear(); r.offers.addAll(offers)
            val vt = Fiyat.visibleText(html)
            val vp = Fiyat.visiblePrices(vt)
            // Fiyat sayfada açıkça yazmasa da taksit satırından doğrulanabilir ("3 x 887,04 TL" = 2.661,12 TL)
            val taksitler = TAKSIT_RX.hepsiEslesme(vt).mapNotNull { m -> val n = m.first.toIntOrNull(); val p = Fiyat.parseTrPrice(m.second); if (n != null && p != null && n in 2..36) n * p else null }
            // Sayfanın kendi fiyat öğesinde aynı tutar yazıyorsa (ekranda çizilmemiş olsa da) yapısal verideki fiyat doğrudur
            val domFiyat = DOM_FIYAT.hepsiEslesme(html).mapNotNull { Fiyat.parseTrPrice(Metin.unescape(it.first)) }
            fun gorunur(f: Double) = Fiyat.priceIsVisible(f, vp) || taksitler.any { Math.abs(it - f) <= 1.0 } ||
                domFiyat.any { Math.abs(it - f) < 0.011 }
            var seen: List<Fiyat.Offer> = if (vp.isNotEmpty()) r.offers.filter { gorunur(it.price) } else r.offers.toList()
            if (vp.isNotEmpty() && (whyMulti.isNotEmpty() || seen.isEmpty())) {
                val cp = Fiyat.cartPrice(vt, vp)
                seen = if (cp != null && cp != 0.0) listOf(Fiyat.Offer(cp, ilkSatici, true)) else emptyList()
            }
            if (seen.isEmpty()) {
                return gecis(false, whyMulti.ifEmpty { "yapısal verideki fiyat sayfada görünmüyor" }, pt.take(150),
                    emptyList(), false, "", r.currencyOk)
            }
            r.offers.clear(); r.offers.addAll(seen)
        }
        if (!r.ok) return gecis(false, r.error, r.title.take(150), emptyList(), false, "", r.currencyOk)
        var (ok, why) = Fiyat.matchProduct(html, r, code, product.s("barkod").ifEmpty { null },
            product.l("haric_kodlar")?.map { Fiyat.pyStr(it) }, url)
        if (ok) {
            val hit = Akakce.accessoryHit(r.title + " " + pt, product.s("ad"))
            if (hit != null) { ok = false; why = "aksesuar ilanı (başlıkta '$hit')" }
        }
        if (ok) {
            val other = siblingInTitle(r.title, code)
            if (other != null) { ok = false; why = "başlıkta başka model var ($other)" }
        }
        if (ok && numaraSayfasi && !amazon) {
            // Numaranın kendi sayfasına gidildi: sayfada seçili numara yazıyorsa o numara olmalı
            val etiket = seciliNumara(html)
            if (etiket == null || Numara.esit(etiket, numara)) numaraDogru = true
        }
        if (ok && amazonNumaraTamam) numaraDogru = true
        if (ok && numara.isNotEmpty() && !numaraDogru) {
            val sec = Numara.secenekler(html)
            if (!numaraYok && sec.isNotEmpty()) {
                val bu = sec.firstOrNull { Numara.esit(it.first, numara) }
                if (bu == null) numaraYok = true
                else if (bu.second) { r.offers.forEach { it.inStock = false }; numaraDogru = true }
                // Düğme var ama numara seçilip fiyatı okunamadı: sayfadaki fiyat başka numaranın olabilir
                else numaraDogru = false
            } else if (!numaraYok && (Numara.metindeVar(r.title + " " + pt, numara) || Numara.adresteVar(url, numara))) {
                numaraDogru = true
            }
            if (numaraYok) {
                return gecis(true, "", r.title.take(150).ifEmpty { pt.take(150) }, emptyList(), true,
                    "bu numara satışta değil ($numara)", r.currencyOk, satistaDegil = true)
            }
            if (!numaraDogru) { ok = false; why = "numara doğrulanamadı ($numara)" }
        }
        return gecis(true, "", r.title.take(150),
            r.offers.map { obj("satici" to it.seller, "fiyat" to it.price, "stokta" to it.inStock) },
            ok, why, r.currencyOk)
    }

    fun errorPass(error: String): Obj = gecis(false, error, "", emptyList(), false, "", true)

    fun bestOffer(offers: List<Any?>): Obj? {
        val all = offers.mapNotNull { it.asObj() }
        val stocked = all.filter { it.b("stokta") }
        val pool = stocked.ifEmpty { all }
        return pool.minByOrNull { it.d("fiyat") ?: Double.MAX_VALUE }
    }

    /** Telefonun tarayıcıdan aldığı ham veriyi (başlık, JSON-LD, satıcı listesi, metin) okumaya çevirir. */
    private val YONLENDIR = listOf("mağazaya git", "satıcıya git", "siteye git", "mağazada gör", "fiyatları karşılaştır", "en ucuz fiyatlar", "satın almak için tıklayın")
    private val SATAR = listOf("sepete ekle", "sepete at", "sepete git", "hemen al", "satın al", "add to cart", "sepetim")
    private val TAKSIT_RX = Metin.rx("(\\d{1,2})\\s*[x×]\\s*(\\d{1,3}(?:\\.\\d{3})*,\\d{2})\\s*TL", Metin.I)
    private val DOM_FIYAT = Metin.rx("data-dom-fiyat=\"([^\"]*)\"()", 0)
    private fun java.util.regex.Pattern.hepsiEslesme(t: String): List<Pair<String, String>> {
        val m = matcher(t); val out = ArrayList<Pair<String, String>>()
        while (m.find() && out.size < 80) out.add(m.group(1) to m.group(2))
        return out
    }
    private val SP_IDEFIX = Metin.rx("sepette\\s*(?:ind[iı]rim|indirimli fiyat)?\\s*[:]?\\s*(\\d{1,3}(?:\\.\\d{3})*,\\d{2})\\s*TL\\s*(\\d{1,3}(?:\\.\\d{3})*,\\d{2})\\s*TL", Metin.I)
    private val SP_N11 = Metin.rx("TL\\s*SEPETTE\\s*(\\d{1,3}(?:\\.\\d{3})*(?:,\\d{1,2})?)\\s*TL", Metin.I)
    private val SP_GENEL = Metin.rx("sepette\\s*(?:ind[iı]rim)?\\s*[:]?\\s*(\\d{1,3}(?:\\.\\d{3})*(?:,\\d{2})?)\\s*TL", Metin.I)
    private val SEPET_DUGME = Metin.rx("(?:sepete ekle|sepete at|hemen al)(?![a-zçğıöşü])", Metin.I)

    fun sepetIndirimi(text: String, title: String): Double? {
        val t = text.replace(Regex("\\s+"), " ")
        val ad = title.split(Regex("\\s(?:Fiyatları|Fiyatı|\\||-|–)\\s"), 2)[0].trim()
        if (ad.length < 12) return null
        val i = t.indexOf(ad.take(60)).takeIf { it >= 0 } ?: t.lowercase().indexOf(ad.take(60).lowercase()).takeIf { it >= 0 } ?: return null
        val dm = SEPET_DUGME.matcher(t); dm.region(i, t.length)
        val son = if (dm.find()) dm.start() else return null
        if (son - i > 1500) return null
        val alan = t.substring(i, son)
        return sepetFiyati(alan)
    }

    fun sepetFiyati(alan: String): Double? {
        // İki tutardan hangisinin eski fiyat olduğu sayfanın düzenine göre değişir: sepet fiyatı küçük olandır
        SP_IDEFIX.matcher(alan).let { if (it.find()) return listOfNotNull(Fiyat.parseTrPrice(it.group(1)), Fiyat.parseTrPrice(it.group(2))).minOrNull() }
        SP_N11.matcher(alan).let { if (it.find()) return Fiyat.parseTrPrice(it.group(1)) }
        SP_GENEL.matcher(alan).let { if (it.find()) return Fiyat.parseTrPrice(it.group(1)) }
        return null
    }

    /** DOM'daki sepet kutusundan sepet fiyatı: kutu ürünün kendi fiyatını (enAz) da göstermeli, yoksa başka ürünün kutusudur */
    fun bloktanSepet(bloklar: List<String>, enAz: Double): Double? {
        for (b in bloklar) {
            val t = b.replace(Regex("\\s+"), " ")
            val fiyatlar = Fiyat.visiblePrices(t).map { it.fiyat }
            if (fiyatlar.none { Math.abs(it - enAz) < 0.011 }) continue
            val sp = sepetFiyati(t) ?: continue
            if (sp < enAz - 0.009 && sp >= enAz * 0.6) return sp
        }
        return null
    }

    private val KATEGORI_URL = Regex("-c-\\d+(?:[/?#]|$)|/sr\\?|/arama|/search|/kategori|/category|/c/\\d", RegexOption.IGNORE_CASE)
    private val LISTE_METNI = Regex("\\d[\\d.]*\\+?\\s*ürün (?:var|bulundu|listeleniyor)|filtrele.{0,60}sırala", RegexOption.IGNORE_CASE)

    private fun yol(u: String): String = try {
        java.net.URLDecoder.decode(java.net.URI(u).rawPath ?: "", "UTF-8").trimEnd('/').lowercase()
    } catch (e: Exception) { u.substringBefore('?').substringAfter("://").substringAfter('/').trimEnd('/').lowercase() }

    /** İstenen ürün sayfası yerine başka bir yere (kategori, arama ya da ana sayfa) yönlendirildi mi? */
    fun kategoriyeYonlendi(istenen: String, son: String, metin: String): Boolean {
        if (son.isEmpty() || !son.startsWith("http")) return false
        if (Fiyat.domainOf(son).removePrefix("m.") != Fiyat.domainOf(istenen).removePrefix("m.")) return false   // başka site: bu bir okuma hatasıdır, ayrıca ele alınır
        val a = yol(istenen); val b = yol(son)
        if (a == b || a.isEmpty()) return false
        if (b.isEmpty()) return true                                  // ana sayfaya atıldı
        if (KATEGORI_URL.containsMatchIn(son) && !KATEGORI_URL.containsMatchIn(istenen)) return true
        return LISTE_METNI.containsMatchIn(metin.take(3000)) && !LISTE_METNI.containsMatchIn(istenen)
    }

    fun rawToPass(raw: Map<String, Any?>?, url: String, product: Map<String, Any?>): Obj {
        val hata = raw?.s("hata") ?: ""
        if (raw != null && (hata.startsWith("HTTP 404") || hata.startsWith("HTTP 410"))) {
            return gecis(true, "", raw.s("title"), emptyList(), true, "ürün satışta değil (sayfa kaldırılmış)", true, satistaDegil = true)
        }
        if (raw.isNullOrEmpty() || dogru(raw["hata"])) return errorPass(hata.ifEmpty { "boş okuma" })
        // Ürün kaldırılınca site kategori/arama sayfasına ya da ana sayfaya yönlendiriyor (Hepsiburada): bu, satışta değil demek
        if (kategoriyeYonlendi(url, raw.s("url"), raw.s("text"))) {
            return gecis(true, "", raw.s("title"), emptyList(), true, "ürün satışta değil (sayfa kaldırılmış)", true, satistaDegil = true)
        }
        val sb = StringBuilder()
        for (x in raw.l("domFiyat") ?: emptyList()) sb.append("<i data-dom-fiyat=\"").append(Metin.escape(Fiyat.pyStr(x))).append("\"></i>")
        sb.append("<title>").append(Metin.escape(raw.s("title"))).append("</title>")
        for (ld in raw.l("ld") ?: emptyList()) sb.append("<script type=\"application/ld+json\">").append(Fiyat.pyStr(ld)).append("</script>")
        val mn = raw.l("mn") ?: emptyList(); val mp = raw.l("mp") ?: emptyList()
        for (x in raw.l("beden") ?: emptyList()) {
            val b = x.asObj() ?: continue
            sb.append("<div data-beden=\"").append(Metin.escape(b.s("t"))).append("\" data-yok=\"").append(if (b.b("yok")) "1" else "0").append("\"></div>")
        }
        for (k in 0 until minOf(mn.size, mp.size)) {
            sb.append("<div data-test-id=\"merchant-name\">").append(Metin.escape(Fiyat.pyStr(mn[k]))).append("</div>")
            sb.append("<div data-test-id=\"price-current-price\">").append(Metin.escape(Fiyat.pyStr(mp[k]))).append("</div>")
        }
        for (x in raw.l("bedenFiyat") ?: emptyList()) {
            val b = x.asObj() ?: continue
            sb.append("<div data-bf=\"").append(Metin.escape(b.s("t"))).append("\" data-bf-fiyat=\"").append(b.d("fiyat") ?: 0.0)
                .append("\" data-bf-yok=\"").append(if (b.b("yok")) "1" else "0")
                .append("\" data-bf-renk=\"").append(Metin.escape(b.s("renk"))).append("\"></div>")
        }
        raw.o("amzKutu")?.let { k ->
            sb.append("<div data-amz-kutu=\"").append(Metin.escape(k.s("fiyat"))).append("\" data-satici=\"")
                .append(Metin.escape(k.s("satici"))).append("\" data-sepet=\"").append(if (k.b("sepet")) "1" else "0")
                .append("\" data-baslik=\"").append(Metin.escape(k.s("baslik"))).append("\"></div>")
        }
        raw.o("aod")?.let { a ->
            val tk = a.l("teklifler")
            if (tk != null) {
                sb.append("<div data-amz-aod=\"1\"></div>")
                for (x in tk) { val t = x.asObj() ?: continue
                    sb.append("<div data-amz-teklif=\"").append(Metin.escape(t.s("fiyat"))).append("\" data-durum=\"")
                        .append(Metin.escape(t.s("durum"))).append("\" data-satici=\"").append(Metin.escape(t.s("satici"))).append("\"></div>") }
            }
        }
        raw.s("numara_secim").takeIf { it.isNotEmpty() }?.let { sb.append("<div data-numara-secim=\"").append(Metin.escape(it)).append("\"></div>") }
        sb.append("<body>").append(Metin.escape(raw.s("text"))).append("</body>")
        val ps = makePass(sb.toString(), url, product)
        // Sepet indirimi: alıcının ödeyeceği fiyat. YALNIZCA ürünün kendi alanında aranır: sayfa başlığının
        // (ürün adının) geçtiği yerden ilk "Sepete Ekle" düğmesine kadar. Öneri/diğer satıcı bölümleri bunun dışında kalır.
        if (ps.b("ok") && ps.b("match_ok")) (sepetIndirimi(raw.s("text"), ps.s("title")) ?: run {
            val enAz = (ps.l("offers")?.mapNotNull { it.asObj() } ?: emptyList()).filter { it.b("stokta") }.mapNotNull { it.d("fiyat") }.minOrNull()
            if (enAz == null) null else bloktanSepet((raw.l("sepetBlok") ?: emptyList()).map { Fiyat.pyStr(it) }, enAz)
        })?.let { sp ->
            val offs = ps.l("offers")?.mapNotNull { it.asObj() } ?: emptyList()
            val enAz = offs.filter { it.b("stokta") }.mapNotNull { it.d("fiyat") }.minOrNull()
            if (enAz != null && sp < enAz - 0.009 && sp >= enAz * 0.6) offs.filter { it.b("stokta") && it.d("fiyat") == enAz }.forEach { it["fiyat"] = sp }
        }
        // Kendisi satmayıp başka mağazaya yönlendiren sayfalar (karşılaştırma/blog siteleri): mağaza sayılmaz
        if (ps.b("ok") && ps.b("match_ok")) {
            val t = Metin.kucuk(raw.s("text"))
            val yonlendirir = YONLENDIR.any { it in t }
            val satar = SATAR.any { it in t }
            if (yonlendirir && !satar) { ps["match_ok"] = false; ps["match_why"] = "kendisi satmıyor (başka mağazaya yönlendiren sayfa)" }
        }
        if (ps.b("ok") && ps.b("match_ok") && product != null) {
            val neden = Ozellik.uyumsuz(product.s("ad"), product.s("_renk"), ps.s("title"), raw.s("text"), product.s("model_kodu").ifEmpty { product.s("_anahtar") })
            if (neden != null) { ps["match_ok"] = false; ps["match_why"] = neden }
        }
        ps["image"] = imageOf(raw)
        return ps
    }

    /** Sayfanın ürün fotoğrafı: og:image ya da yapısal verideki image. */
    fun imageOf(raw: Map<String, Any?>?): String {
        var img = raw?.s("img") ?: ""
        if (img.isEmpty()) {
            dis@ for (block in raw?.l("ld") ?: emptyList()) {
                val d = Fiyat.looseJson(Fiyat.pyStr(block))
                for (node in (if (d is List<*>) d else listOf(d))) {
                    if (node is Map<*, *> && "Product" in (node["@type"]?.toString() ?: "")) {
                        var im = node["image"]
                        if (im is List<*>) im = im.firstOrNull() ?: ""
                        if (im is Map<*, *>) im = (im["url"] as? String)?.ifEmpty { null } ?: (im["contentUrl"] as? String) ?: ""
                        if (im is String && im.startsWith("http")) { img = im; break@dis }
                    }
                }
            }
        }
        return if (img.startsWith("http")) img else ""
    }
}
