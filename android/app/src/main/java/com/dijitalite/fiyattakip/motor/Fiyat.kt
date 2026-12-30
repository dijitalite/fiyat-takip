package com.dijitalite.fiyattakip.motor

import com.dijitalite.fiyattakip.motor.Metin.ara
import com.dijitalite.fiyattakip.motor.Metin.bastan
import com.dijitalite.fiyattakip.motor.Metin.degistir
import com.dijitalite.fiyattakip.motor.Metin.hepsi
import com.dijitalite.fiyattakip.motor.Metin.kacis
import com.dijitalite.fiyattakip.motor.Metin.rx
import com.dijitalite.fiyattakip.motor.Metin.bulur
import java.util.regex.Pattern

/**
 * Sayfadan fiyat, stok ve ürün kimliği okuma (Python'daki tracker/prices.py'nin birebir karşılığı).
 * Sıra: 1) schema.org JSON-LD  2) meta etiketleri  3) siteye özel okuyucular  4) sayfa metni.
 */
object Fiyat {

    class Offer(var price: Double, var seller: String = "", var inStock: Boolean = true, val urun: String = "", val beden: String = "")

    class PageReading {
        var ok = true
        val offers = ArrayList<Offer>()
        var title = ""
        val gtins = LinkedHashSet<String>()
        val mpns = LinkedHashSet<String>()
        var currencyOk = true
        var error = ""
        var outOfStockHint = false
    }

    private val TRACKING = Pattern.compile(
        "^(utm_.*|adj_.*|wt_.*|gclid|fbclid|yclid|mwebtoapp|v|magaza|merchantId|boutiqueId|ref|srsltid)$",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL)

    val OUT_OF_STOCK_WORDS = listOf("tükendi", "stokta yok", "stok yok", "gelince haber ver", "satışta değil",
        "ürün satışta değildir", "temin edilemiyor", "out of stock")

    // ------------------------------------------------------------------ yardımcılar

    /** Python str(): JSON'dan gelen değerin metin hali */
    fun pyStr(v: Any?): String = when (v) {
        null -> "None"
        is String -> v
        is Boolean -> if (v) "True" else "False"
        is Double -> if (!v.isNaN() && !v.isInfinite() && v == Math.floor(v) && Math.abs(v) < 1e16) "${v.toLong()}.0" else v.toString()
        is Number -> v.toString()
        else -> v.toString()
    }

    /** İzleme parametrelerini ve #parçasını atar. */
    fun cleanUrl(url: String): String {
        val p = Metin.urlsplit(url.trim())
        val q = Metin.parseQsl(p.query).filter { !TRACKING.matcher(it.first).matches() }
        return Metin.urlunsplit(Metin.Parca(p.scheme, Metin.kucuk(p.netloc), p.path, Metin.urlencode(q), ""))
    }

    fun domainOf(url: String): String {
        val d = Metin.kucuk(Metin.urlsplit(url).netloc)
        return if (d.startsWith("www.")) d.substring(4) else d
    }

    private val KOD_DISI = rx("[^A-Z0-9]")

    /** MLE.41910.LDV -> MLE41910LDV */
    fun normCode(s0: String): String {
        val s = Metin.buyuk(s0).replace("İ", "I").replace("ı", "I")
        return KOD_DISI.degistir(s, "")
    }

    private val SAYI_DISI = rx("[^\\d.,]")

    /** JSON-LD fiyatı: '8544.90', 8544.9, '8.544,90' */
    fun parseNumber(v: Any?): Double? {
        if (v == null) return null
        if (v is Boolean) return if (v) 1.0 else 0.0
        if (v is Number) return v.toDouble()
        var s = pyStr(v).trim().replace(" ", "").replace("\u00A0", "").replace("\u202F", "")
        s = SAYI_DISI.degistir(s, "")
        if (s.isEmpty()) return null
        if ("," in s && "." in s) {
            s = if (s.lastIndexOf(',') > s.lastIndexOf('.')) s.replace(".", "").replace(",", ".") else s.replace(",", "")
        } else if ("," in s) {
            s = if (s.split(",").last().length in 1..2) s.replace(",", ".") else s.replace(",", "")
        } else if (s.count { it == '.' } == 1 && s.split(".").last().length == 3) {
            s = s.replace(".", "")
        } else if (s.count { it == '.' } > 1) {
            s = s.replace(".", "")
        }
        return pyFloat(s)
    }

    /** Python float(): '.5', '5.' kabul; '' ve '.' hata */
    private fun pyFloat(s: String): Double? {
        if (s.isEmpty() || s == "." ) return null
        if (!s.all { it.isDigit() || it == '.' }) return null
        if (s.count { it == '.' } > 1) return null
        val asc = s.map { if (it.isDigit()) ('0' + Character.getNumericValue(it)) else it }.joinToString("")
        return asc.toDoubleOrNull()
    }

    private val TR_FIYAT = rx("(\\d{1,3}(?:\\.\\d{3})+(?:,\\d{1,2})?|\\d+(?:,\\d{1,2})?)")

    /** Ekrandaki Türkçe fiyat: '8.544,90 TL', '7.076 TL', '₺23.550' */
    fun parseTrPrice(text: String): Double? {
        val m = TR_FIYAT.ara(text.replace("\u00A0", " ")) ?: return null
        return pyFloat(m.group(1).replace(".", "").replace(",", "."))
    }

    private fun availability(v: Any?): Boolean {
        if (!dogru(v)) return true
        val s = Metin.kucuk(pyStr(v))
        return listOf("outofstock", "soldout", "discontinued", "preorder").none { it in s }
    }

    private fun walk(o: Any?, out: MutableList<Map<String, Any?>>) {
        when (o) {
            is Map<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                out.add(o as Map<String, Any?>)
                for (v in o.values) walk(v, out)
            }
            is List<*> -> for (v in o) walk(v, out)
        }
    }

    private fun types(node: Map<String, Any?>): Set<String> {
        val t = node["@type"]
        if (t is List<*>) return t.map { pyStr(it) }.toSet()
        return if (dogru(t)) setOf(pyStr(t)) else emptySet()
    }

    // ------------------------------------------------------------------ okuyucular

    private val YORUM = rx("^\\s*<!--|-->\\s*$")

    /** Bozuk yazılmış yapısal veriyi de okur. */
    fun looseJson(text: String): Any? {
        var t = text.trim()
        t = YORUM.degistir(t, "").trim()
        return Json.okuGevsek(t) ?: Json.okuGevsek(t.trimEnd(';').trim())
    }

    private val LD_RX = rx("<script[^>]+type=[\"']application/ld\\+json[\"'][^>]*>(.*?)</script>", Metin.S or Metin.I)
    private val RAKAM_DISI = rx("\\D")
    private val GTIN_ANAHTAR = listOf("gtin13", "gtin", "gtin12", "gtin14", "gtin8", "ean")

    fun readJsonld(html: String, r: PageReading) {
        for (block in LD_RX.hepsi(html)) {
            val data = looseJson(Metin.unescape(block.trim())) ?: continue
            val nodes = ArrayList<Map<String, Any?>>()
            walk(data, nodes)
            for (node in nodes) {
                if ("Product" !in types(node)) continue
                val offers = node["offers"]
                for (key in GTIN_ANAHTAR) if (dogru(node[key])) r.gtins.add(RAKAM_DISI.degistir(pyStr(node[key]), ""))
                if (dogru(node["mpn"])) r.mpns.add(normCode(pyStr(node["mpn"])))
                if (dogru(node["name"]) && r.title.isEmpty()) r.title = pyStr(node["name"])
                if (!dogru(offers)) continue
                val liste = if (offers is List<*>) offers else listOf(offers)
                for (off0 in liste) {
                    if (off0 !is Map<*, *>) continue
                    @Suppress("UNCHECKED_CAST") val off = off0 as Map<String, Any?>
                    val cur = Metin.buyuk(if (off.containsKey("priceCurrency")) pyStr(off["priceCurrency"]) else "TRY")
                    if (cur !in setOf("TRY", "TL", "")) { r.currencyOk = false; continue }
                    var p: Double?
                    if ("AggregateOffer" in types(off)) {
                        p = parseNumber(off["lowPrice"])
                    } else {
                        p = parseNumber(off["price"])
                        val ps = off["priceSpecification"]
                        if (p == null && ps is Map<*, *>) p = parseNumber(ps["price"])
                    }
                    if ((p == null || p == 0.0) && !availability(off["availability"])) r.outOfStockHint = true
                    if (p != null && p != 0.0 && p > 0) {
                        var seller = ""
                        val sl = off["seller"]
                        if (sl is Map<*, *>) seller = if (sl.containsKey("name")) pyStr(sl["name"]) else ""
                        r.offers.add(Offer(p, seller, availability(off["availability"]), if (dogru(node["name"])) pyStr(node["name"]) else "",
                            Numara.dugumNumarasi(node)))
                    }
                }
            }
        }
    }

    private val META_RX = listOf(
        "<meta[^>]+(?:property|name)=[\"'](?:product:price:amount|og:price:amount)[\"'][^>]+content=[\"']([^\"']+)",
        "<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+(?:property|name)=[\"'](?:product:price:amount|og:price:amount)",
        "itemprop=[\"']price[\"'][^>]+content=[\"']([^\"']+)",
        "content=[\"']([^\"']+)[\"'][^>]+itemprop=[\"']price[\"']",
    ).map { rx(it, Metin.I) }

    fun readMeta(html: String, r: PageReading) {
        if (r.offers.isNotEmpty()) return
        for (pat in META_RX) {
            val m = pat.ara(html) ?: continue
            val p = parseNumber(m.group(1))
            if (p != null && p != 0.0 && p > 0) { r.offers.add(Offer(p)); return }
        }
    }

    private val HB_AD = rx("data-test-id=\"merchant-name\"[^>]*>(.*?)<", Metin.S)
    private val HB_FIYAT = rx("data-test-id=\"price-current-price\"[^>]*>(.*?)</", Metin.S)
    private val ETIKET = rx("<[^>]+>")

    fun readHepsiburada(html: String, r: PageReading) {
        for (o in r.offers) o.seller = "öne çıkan satıcı"
        val names = HB_AD.hepsi(html)
        val prices = HB_FIYAT.hepsi(html)
        for (k in 0 until minOf(names.size, prices.size)) {
            val p = parseTrPrice(ETIKET.degistir(prices[k], ""))
            if (p != null && p != 0.0) r.offers.add(Offer(p, Metin.unescape(names[k].trim())))
        }
    }

    private val AMZ_KARSI = rx("karşılaştır\\s*\\((\\d+)\\)\\s*:\\s*([\\d.]+,\\d{2})\\s*TL")
    private val AMZ_CIFT = rx("(\\d{1,3}(?:\\.\\d{3})*),(\\d{2})\\s*TL\\s*\\1\\s*,\\s*\\2\\s*TL")

    private val AMZ_AOD = rx("data-amz-aod=\"1\"")
    private val AMZ_TEKLIF = rx("data-amz-teklif=\"([^\"]*)\" data-durum=\"([^\"]*)\" data-satici=\"([^\"]*)\"")

    private val AMZ_KUTU = rx("data-amz-kutu=\"([^\"]*)\" data-satici=\"([^\"]*)\" data-sepet=\"([01])\" data-baslik=\"([^\"]*)\"")

    /** Telefon Amazon sayfasının satın al kutusunu ya da teklif listesini okuduysa fiyat yalnızca oradan gelir. */
    fun amazonKesin(html: String) = AMZ_KUTU.bulur(html) || AMZ_AOD.bulur(html)

    fun readAmazon(html: String, r: PageReading) {
        val kutu = AMZ_KUTU.matcher(html)
        val kutuVar = kutu.find()
        if (kutuVar) Metin.unescape(kutu.group(4)).takeIf { it.isNotBlank() }?.let { r.title = it }
        // 1) Tüm satıcı teklifleri (öne çıkan teklif dahil): yalnızca yeni ürün, en düşüğü
        if (AMZ_AOD.bulur(html)) {
            val m = AMZ_TEKLIF.matcher(html)
            val yeni = ArrayList<Offer>()
            while (m.find()) {
                val durum = Metin.kucuk(Metin.unescape(m.group(2)))
                if (durum.isNotEmpty() && !durum.contains("yeni") && !durum.contains("new")) continue
                val p = parseTrPrice(Metin.unescape(m.group(1)).replace("TL", "").replace("₺", "").trim()) ?: continue
                if (p > 0) yeni.add(Offer(p, Metin.unescape(m.group(3))))
            }
            // Diğer tekliflerin çeyreğinden ucuz "fiyat" okuma hatasıdır (ör. 4,61 = puan), atılır
            val enCok = yeni.maxOfOrNull { it.price } ?: 0.0
            yeni.filter { yeni.size < 2 || it.price >= enCok * 0.25 }.minByOrNull { it.price }?.let { r.offers.clear(); r.offers.add(it); return }
        }
        // 2) Satın al kutusundaki fiyat (öneri / "kaldığın yerden devam et" şeritleri başka ürünlerin fiyatıdır: okunmaz)
        if (kutuVar) {
            val p = parseTrPrice(Metin.unescape(kutu.group(1)).replace("TL", "").replace("₺", "").trim())
            if (p != null && p > 0) { r.offers.clear(); r.offers.add(Offer(p, Metin.unescape(kutu.group(2)), kutu.group(3) == "1")); return }
        }
        // 3) İkisi de yoksa satışta değil; sayfa metninden fiyat tahmini yapılmaz
        if (kutuVar || AMZ_AOD.bulur(html)) { r.offers.clear(); r.outOfStockHint = true }
    }

    private val GIZLI = rx("<(script|style|noscript)[^>]*>.*?</\\1>", Metin.S or Metin.I)
    private val BOSLUK = rx("\\s+")

    fun visibleText(html: String): String {
        val a = GIZLI.degistir(html, " ")
        return Metin.unescape(BOSLUK.degistir(ETIKET.degistir(a, " "), " "))
    }

    private val TITLE_RX = rx("<title[^>]*>(.*?)</title>", Metin.S or Metin.I)

    fun titleGroup(html: String): String? = TITLE_RX.ara(html)?.group(1)

    fun readPage(html: String, url: String): PageReading {
        val r = PageReading()
        readJsonld(html, r)
        readMeta(html, r)
        when (domainOf(url)) {
            "hepsiburada.com" -> readHepsiburada(html, r)
            "amazon.com.tr" -> readAmazon(html, r)
        }
        if (r.title.isEmpty()) r.title = titleGroup(html)?.let { Metin.unescape(it.trim()) } ?: ""
        if (r.offers.isNotEmpty() && r.offers.all { it.inStock } && r.offers.size == 1) {
            val txt = Metin.kucuk(visibleText(html))
            if (OUT_OF_STOCK_WORDS.any { it in txt } && "sepete ekle" !in txt) r.offers[0].inStock = false
        }
        // Amazon'da sayfa metninden fiyat tahmini yapılmaz (öneri/geçmiş şeritleri başka ürünlerin fiyatlarıdır)
        if (r.offers.isEmpty() && !domainOf(url).contains("amazon.")) readTextPrice(html, r)
        if (r.offers.isEmpty()) {
            r.ok = false
            r.error = if (r.outOfStockHint) "stokta yok (fiyat gösterilmiyor)" else "fiyat bulunamadı"
        }
        return r
    }

    private val TEXT_PRICE = rx("(?:₺\\s?([\\d.]+(?:,\\d{1,2})?))|(?:([\\d.]+,\\d{2})\\s?(?:TL|₺))")
    private val BASLIK_AYRAC = rx("\\s[|\\-–]\\s")

    fun readTextPrice(html: String, r: PageReading) {
        val txt = visibleText(html)
        val title = BASLIK_AYRAC.split(r.title, -1)[0].trim()
        val start = if (title.isNotEmpty()) txt.indexOf(title.take(40)) else -1
        if (start < 0) return
        val m = TEXT_PRICE.ara(txt, start, start + title.length + 1500) ?: return
        val p = parseTrPrice(m.group(1) ?: m.group(2))
        if (p != null && p > 1) r.offers.add(Offer(p, "sayfa metni"))
    }

    // ------------------------------------------------------------------ eşleştirme

    private val SPEC_KOD = rx("(?:model(?:\\s*(?:numarası|numarasi|no|kodu|adı))?|ürün kodu|üretici kodu|üretici parça numarası|stok kodu|mpn|parça numarası|referans(?: no)?)[\\s:：\u200e\u200f]*([A-Za-z0-9][A-Za-z0-9.\\-_/]{3,30}(?: [A-Za-z0-9.\\-_/]{1,12}){0,2})", Metin.I)

    fun matchProduct(html: String, reading: PageReading, modelCode: String, gtin: String?,
                     excludeCodes: List<String>?, url: String = ""): Pair<Boolean, String> {
        if (!gtin.isNullOrEmpty() && reading.gtins.isNotEmpty() && gtin in reading.gtins) return true to "barkod eşleşti"
        val barkodFarkli = !gtin.isNullOrEmpty() && reading.gtins.isNotEmpty()
        // Kod YALNIZCA sayfanın kendi ürününü tanıtan yerlerde aranır: başlık, ürün adı, üretici kodu (mpn) ve
        // "Model / Ürün kodu: ..." satırları. Sayfanın geri kalanında (öneriler, son bakılanlar, menüler) geçen kod sayılmaz.
        val vt = visibleText(html)
        val ozellik = SPEC_KOD.hepsi(vt, 1).take(12).joinToString(" ")
        var text = if (isCodeless(modelCode)) {
            reading.title + " " + (titleGroup(html) ?: "")
        } else {
            // Sayfa adresindeki ürün adı da sayfanın kendi kimliğidir (ör. n11.com/urun/casio-a700w-1adf-...)
            val yol = try { java.net.URI(url).path ?: "" } catch (e: Exception) { "" }
            reading.title + " " + (titleGroup(html) ?: "") + " " + reading.mpns.joinToString(" ") + " " + ozellik + " " +
                (try { java.net.URLDecoder.decode(yol, "UTF-8") } catch (e: Exception) { yol }).replace('/', ' ')
        }
        text = Metin.buyuk(text).replace("İ", "I").replace("ı", "I")
        val found = codeRegex(modelCode).bulur(text)
        for (ex in excludeCodes ?: emptyList()) {
            if (codeRegex(ex).bulur(text) && !found) return false to "farklı varyant ($ex)"
        }
        if (found && isCodeless(modelCode)) return true to "ürün adı sözcükleri başlıkta eşleşti"
        if (found) return true to if (barkodFarkli) "model kodu eşleşti (barkod farklı)" else "model kodu eşleşti"
        if (barkodFarkli) return false to "barkod farklı (${reading.gtins.sorted().joinToString(", ")}), model kodu yok"
        return false to "model kodu sayfada yok"
    }

    fun isCodeless(code: String) = code.startsWith("~")


    // Kodsuz ürün: kullanıcının yazdığı adın HER kelimesi ve HER sayısı sayfada geçmeli (yalnızca bağlaçlar ve renkler hariç;
    // renk ayrıca Ozellik'te eş anlamlılarıyla denetlenir). Ölçü birimleri tek biçime çevrilir: santim/santimetre -> CM.
    private val KODSUZ_ATLA = setOf("THE", "A", "AN", "AND", "WITH", "FOR", "VE", "ILE", "İLE", "ICIN", "İÇİN", "IÇIN",
        "BLACK", "SIYAH", "SİYAH", "WHITE", "BEYAZ", "SILVER", "GUMUS", "GÜMÜŞ", "GOLD", "ALTIN")
    private val BIRIM = mapOf("CM" to "CM", "SANTIM" to "CM", "SANTİM" to "CM", "SANTIMETRE" to "CM", "SANTİMETRE" to "CM",
        "MM" to "MM", "MILIMETRE" to "MM", "MİLİMETRE" to "MM", "LT" to "LT", "LITRE" to "LT", "LİTRE" to "LT", "L" to "LT",
        "ML" to "ML", "GR" to "GR", "GRAM" to "GR", "G" to "GR", "KG" to "KG", "KILO" to "KG", "KİLO" to "KG",
        "INC" to "INC", "İNÇ" to "INC", "INÇ" to "INC", "INCH" to "INC", "W" to "W", "WATT" to "W", "GB" to "GB", "TB" to "TB",
        "PARCA" to "PARCA", "PARÇA" to "PARCA", "PRC" to "PARCA", "ADET" to "ADET", "KISILIK" to "KISILIK", "KİŞİLİK" to "KISILIK")
    private val BIRIM_DESEN = mapOf("CM" to "(?:CM|SANT[İI]M(?:ETRE)?)", "MM" to "(?:MM|M[İI]L[İI]METRE)", "LT" to "(?:LT|L[İI]TRE|L)",
        "ML" to "ML", "GR" to "(?:GR|GRAM|G)", "KG" to "(?:KG|K[İI]LO)", "INC" to "(?:[İI]NÇ|INC|INCH|\"|'')", "W" to "(?:W|WATT)",
        "GB" to "GB", "TB" to "TB", "PARCA" to "(?:PAR[ÇC]A|PRC|PCS)", "ADET" to "(?:ADET|AD)", "KISILIK" to "K[İI][ŞS][İI]L[İI]K")

    /** Ad kelimelere ayrılır; sayı + birim tek parça olur ("24 cm" -> "24CM"). */
    fun codelessWords(code: String): List<String> {
        val raw = Metin.buyuk(code.trimStart('~')).replace(Regex("(\\d),(\\d)"), "$1.$2")
        val words = rx("[A-Z0-9ÇĞÖŞÜİ]+(?:\\.\\d+)?").hepsi(raw, 0)
        val out = ArrayList<String>()
        var i = 0
        while (i < words.size) {
            val w = words[i]
            val sonraki = words.getOrNull(i + 1)
            val bitisik = Regex("^(\\d+(?:\\.\\d+)?)([A-ZÇĞÖŞÜİ]+)$").find(w)
            when {
                w.first().isDigit() && sonraki != null && BIRIM.containsKey(sonraki) -> { out.add(w + BIRIM[sonraki]); i += 2; continue }
                bitisik != null && BIRIM.containsKey(bitisik.groupValues[2]) -> out.add(bitisik.groupValues[1] + BIRIM[bitisik.groupValues[2]])
                w in KODSUZ_ATLA -> {}
                w.length >= 2 || w.all { it.isDigit() } -> out.add(w)
            }
            i++
        }
        return out.ifEmpty { words }
    }

    /** Tek bir kelimenin sayfadaki karşılığı: sayı+birim ("24CM" -> 24 cm / 24cm / 24 santim), sayı tam, kelime ek alabilir (TAVA -> TAVASI). */
    private fun kodsuzDesen(w: String): String {
        val ib = { s: String -> s.map { c -> when (c) { 'I', 'İ' -> "[Iİ]"; else -> kacis(c.toString()) } }.joinToString("") }
        val sb = Regex("^(\\d+(?:\\.\\d+)?)([A-Z]+)$").find(w)
        if (sb != null && BIRIM_DESEN.containsKey(sb.groupValues[2])) {
            val sayi = sb.groupValues[1].replace(".", "[.,]")
            return "(?<![0-9.,])(?:Ø\\s*)?$sayi\\s*${BIRIM_DESEN[sb.groupValues[2]]}(?![A-ZÇĞÖŞÜİ])"
        }
        if (w.all { it.isDigit() || it == '.' }) return "(?<![0-9.,])${w.replace(".", "[.,]")}(?![0-9]|[.,]\\d)"
        return if (w.length >= 3) "(?<![A-Z0-9ÇĞÖŞÜİ])${ib(w)}" else "(?<![A-Z0-9ÇĞÖŞÜİ])${ib(w)}(?![A-Z0-9ÇĞÖŞÜİ])"
    }

    private val KOD_PARCA = rx("[A-Z0-9]+")
    private val rxOnbellek = HashMap<String, Pattern>()

    /** MLE.41910.LDV -> 'MLE41910LDV', 'MLE.41910.LDV', 'MLE 41910 LDV'; daha uzun bir kodun parçasını yakalamaz. */
    fun codeRegex(code: String): Pattern = synchronized(rxOnbellek) {
        rxOnbellek.getOrPut(code) {
            if (isCodeless(code)) {
                val words = codelessWords(code)
                rx("\\A" + words.joinToString("") { "(?=[\\s\\S]*${kodsuzDesen(it)})" })
            } else {
                val parts = KOD_PARCA.hepsi(Metin.buyuk(code), 0)
                val sep = "[\\s.\\-_/]*"
                val body = parts.joinToString(sep) { p ->
                    if (p.length >= 6) p.map { kacis(it.toString()) }.joinToString("[\\s.\\-_/]?") else kacis(p)
                }
                rx("(?<![A-Z0-9])$body(?![A-Z0-9])")
            }
        }
    }

    // ------------------------------------------------------------------ görünür fiyat denetimi

    private val PRICE_RX = rx("(?<![\\d.,])(\\d{1,3}(?:\\.\\d{3})+|\\d{1,3}(?:,\\d{3})+(?!,?\\d)|\\d+)(?:,(\\d{2}))?\\s*(?:TL|₺)(?!\\s*\\d{1,3}(?:\\.\\d{3})*,\\d{2}(?!\\s*(?:TL|₺)))" +
            "|₺\\s*(\\d{1,3}(?:\\.\\d{3})+|\\d+)(?:,(\\d{2}))?")
    private val CART_RX = rx("sepete ekle|hemen al|satın al|add to cart|buy now|sepete at", Metin.I)
    private val TAKSIT_ONCE = rx("\\d\\s*x\\s*$")
    private val TAKSIT_SONRA = rx("\\s*[*x×]\\s*\\d")

    class GorunenFiyat(val fiyat: Double, val bas: Int, val son: Int)

    /** Fiyatın hemen önündeki bu sözler fiyatın kazanç/kargo/taksit tutarı olduğunu gösterir */
    private val KAZANC_SONRA = rx("^\\W{0,3}(kargo|teslimat|gönderim|ücret|indirim|kazanç|tasarruf)", Metin.I)
    private val KAZANC = rx("kazan|tasarruf|indirim tutar|kargo|teslimat|gönderim|ücret|taksit|ay\\b|puan|bonus|limit|üzeri", Metin.I)

    fun visiblePrices(text: String): List<GorunenFiyat> {
        val out = ArrayList<GorunenFiyat>()
        val m = PRICE_RX.matcher(text)
        while (m.find()) {
            var whole = m.group(1) ?: m.group(3) ?: continue
            val dec = m.group(2) ?: m.group(4) ?: "00"
            if ("," in whole) whole = whole.replace(",", "")
            val before = Metin.kucuk(text.substring(maxOf(0, m.start() - 8), m.start()))
            val after = Metin.kucuk(text.substring(m.end(), minOf(text.length, m.end() + 14)))
            if (TAKSIT_ONCE.bulur(before) || "taksit" in after || TAKSIT_SONRA.bastan(after) != null) continue
            val f = pyFloat(whole.replace(".", "") + "." + dec) ?: continue
            out.add(GorunenFiyat(f, m.start(), m.end()))
        }
        return out
    }

    fun priceIsVisible(price: Double, prices: List<GorunenFiyat>): Boolean {
        val yuvar = Math.rint(price)   // Python round(): yarımda çifte yuvarlar
        return prices.any { Math.abs(it.fiyat - price) < 0.011 || (Math.abs(it.fiyat - yuvar) < 0.011 && Math.abs(price - yuvar) < 0.011) }
    }

    /** 'Sepete Ekle' düğmesinin hemen önündeki fiyat */
    fun cartPrice(text: String, prices: List<GorunenFiyat>): Double? {
        var best: Pair<Int, Double>? = null
        val m = CART_RX.matcher(text)
        while (m.find()) {
            val cands = prices.filter { m.start() - it.son in 0..160 && it.fiyat > 20 && !KAZANC.bulur(text.substring(maxOf(0, it.bas - 28), it.bas)) &&
                !KAZANC_SONRA.bulur(text.substring(it.son, minOf(text.length, it.son + 18))) }
                .map { (m.start() - it.son) to it.fiyat }
            if (cands.isNotEmpty()) {
                val en = cands.minWith(compareBy<Pair<Int, Double>> { it.first }.thenBy { it.second })
                if (best == null || en.first < best.first) best = en
            }
        }
        return best?.second
    }
}
