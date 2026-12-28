package com.dijitalite.fiyattakip.motor

import com.dijitalite.fiyattakip.motor.Metin.ara
import com.dijitalite.fiyattakip.motor.Metin.hepsi
import com.dijitalite.fiyattakip.motor.Metin.kacis
import com.dijitalite.fiyattakip.motor.Metin.rx
import com.dijitalite.fiyattakip.motor.Metin.bulur
import java.util.regex.Pattern

/** İnternetten sayfa alma (telefonda HttpURLConnection; testte sahte). */
interface Getir {
    class Yanit(val durum: Int, val govde: String, val konum: String?)
    /** yonlendirme=false: 3xx yanıtı izlenmez, Location başlığı döner. */
    fun al(url: String, yonlendirme: Boolean = true): Yanit
}

/**
 * akakçe ve karşılaştırma siteleri (tracker/akakce.py + tracker/kaynak.py).
 * Fiyat bu sitelerden alınmaz: yalnızca hangi mağazanın ürünü sattığı öğrenilir,
 * fiyat her zaman mağazanın kendi sayfasından okunur.
 */
object Akakce {
    const val BASE = "https://www.akakce.com"

    val ACCESSORY_WORDS = listOf("aparat", "aparatı", "yedek", "uyumlu", "kordon kayış", "kayışı", "kılıf", "kılıfı",
        "koruyucu", "koruyucusu", "şarj kablosu", "yedek parça", "parçası", "kapak", "kapağı",
        "hazne", "haznesi", "kumanda", "kumandası", "askı aparatı", "duvar askısı",
        "ekran koruyucu", "adaptör", "adaptörü", "batarya", "bataryası")

    fun fold(t: String): String = Metin.kucuk(t.replace("İ", "i").replace("I", "i")).replace("ı", "i")
        .replace("i\u0307", "i").replace("-", " ")

    private val ACC_RX: List<Pair<String, Pattern>> = ACCESSORY_WORDS.map {
        it to rx("(?<![0-9a-zçğöşüâî])" + kacis(fold(it)) + "(?![0-9a-zçğöşüâî])")
    }

    /** Başlıkta aksesuar sözcüğü (tam kelime) varsa onu döndürür. Ürünün kendi adında geçen sözcük sayılmaz. */
    fun accessoryHit(title: String?, ownName: String? = ""): String? {
        val t = fold(title ?: ""); val own = fold(ownName ?: "")
        for ((w, r) in ACC_RX) if (r.bulur(t) && !r.bulur(own)) return w
        return null
    }

    const val STALE_HOURS = 24

    // ------------------------------------------------------------------ ürün sayfası

    private fun decode(x: Any?): Any? {
        if (x is List<*> && x.size == 2 && (x[0] is Long || x[0] is Int)) {
            val t = (x[0] as Number).toInt()
            val v = x[1]
            if (t == 1) return (v as? List<*>)?.map { decode(it) } ?: decode(v)
            return decode(v)
        }
        if (x is Map<*, *>) return LinkedHashMap<String, Any?>().also { m -> x.forEach { (k, v) -> m[k.toString()] = decode(v) } }
        return x
    }

    private val PROPS = rx("props=\"(\\{&quot;initialPgList.*?)\"")

    /** Döner: {name, offers[{magaza, satici, fiyat, kargo, stok, guncelleme, baslik, link}]} */
    fun parseProduct(page: String): Obj {
        val m = PROPS.ara(page) ?: return obj("name" to "", "offers" to ArrayList<Any?>())
        val data = decode(Json.oku(Metin.unescape(m.group(1)))).asObj() ?: obj()
        val meta = data.o("metadata") ?: obj()
        val offers = ArrayList<Any?>()
        for (o0 in data.l("initialPgList") ?: emptyList()) {
            val o = o0.asObj() ?: continue
            val f = o.o("params")?.s("f") ?: ""
            val link = if (f.isNotEmpty()) BASE + Metin.unquote(f) else BASE + meta.s("prUrl")
            offers.add(obj(
                "magaza" to o.s("vdName"), "satici" to o.s("pgNick"),
                "fiyat" to (o.d("price") ?: 0.0), "kargo" to (o.d("shipPrice") ?: 0.0),
                "stok" to o["stock"], "guncelleme" to o.s("lastUpdateTime"),
                "baslik" to o.s("pgName"), "link" to link))
        }
        return obj("name" to meta.s("name"), "offers" to offers)
    }

    private fun flat(t: String) = Metin.kucuk(t).replace(Regex("[^a-z0-9]"), "")

    fun pageIsExact(url: String, code: String): Boolean = flat(code) in flat(url.split(",")[0])

    fun usableOffers(offers: List<Any?>, code: String, exclude: List<String>?, requireCode: Boolean, ownName: String): List<Obj> {
        val rxk = Fiyat.codeRegex(code)
        val ex = (exclude ?: emptyList()).map { Fiyat.codeRegex(it) }
        val out = ArrayList<Obj>()
        for (o0 in offers) {
            val o = o0.asObj() ?: continue
            val title = Metin.buyuk(o.s("baslik")).replace("İ", "I").replace("ı", "I")
            if ((o.d("fiyat") ?: 0.0) == 0.0 || (requireCode && !rxk.bulur(title))) continue
            if (ex.any { it.bulur(title) }) continue
            if (accessoryHit(o.s("baslik"), ownName) != null) continue
            val t = Metin.zaman(o.s("guncelleme"))
            val eski = t != null && Metin.saatOnce(o.s("guncelleme")) > STALE_HOURS
            val k = LinkedHashMap(o)
            k["eski"] = eski
            val stok = o["stok"]
            k["stokta"] = !(stok is Number && stok.toDouble() == 0.0) && !eski
            out.add(k)
        }
        return out
    }

    // ------------------------------------------------------------------ ürün sayfasını bulma

    private val SLUG = rx("[A-Za-z0-9]+")
    private val SONUC = rx("(?:https://www\\.akakce\\.com)?(/[a-z0-9\\-]+/en-ucuz-[^\"'\\s<>\\\\]*?fiyati,\\d+\\.html)")

    fun findPages(code: String, g: Getir, name: String = ""): List<String> {
        val toks = SLUG.hepsi(code, 0).map { Metin.kucuk(it) }
        val found = ArrayList<String>()
        val sorgular = listOf(code, if (toks.size > 1) toks.dropLast(1).joinToString(" ") else null, name.ifEmpty { null })
        for (q in sorgular) {
            if (q.isNullOrEmpty()) continue
            val y = try { g.al("$BASE/arama/?q=${Metin.quote(q)}") } catch (e: Exception) { continue }
            if (y.durum != 200) continue
            val flatPage = Metin.unescape(y.govde).replace("\\/", "/")
            val links = LinkedHashSet<String>()
            for (l in SONUC.hepsi(flatPage)) links.add(BASE + l)
            val exact = links.filter { pageIsExact(it, code) }
            if (exact.isNotEmpty()) return exact.take(2)
            if (toks.size > 1 && q != name) {
                val base = toks.dropLast(1).joinToString("-")
                val ek = rx(kacis(base) + "-[a-z0-9]{1,3}-")
                val generic = links.filter { base in Metin.kucuk(it) && !ek.bulur(Metin.kucuk(it)) }
                found.addAll(generic.take(2))
            }
            if (found.isNotEmpty()) break
        }
        return found.distinct()
    }

    // ------------------------------------------------------------------ kaynak keşfi (kaynak.py)

    val AGGREGATORS = listOf("akakce.com", "cimri.com", "epey.com")

    fun isAggregator(url: String): Boolean {
        val d = Fiyat.domainOf(url)
        return AGGREGATORS.any { d == it || d.endsWith(".$it") }
    }

    private val YON_RX = listOf(
        rx("http-equiv=[\"']?refresh[\"']?[^>]*url=([^\"'>]+)", Metin.I),
        rx("(?:window\\.)?location(?:\\.href)?\\s*=\\s*[\"']([^\"']+)[\"']"),
        rx("location\\.replace\\(\\s*[\"']([^\"']+)[\"']"),
    )

    /** Karşılaştırma sitesinin yönlendirmesini izler; mağazanın adresine varınca durur. */
    fun resolve(url: String, g: Getir, hops: Int = 6): String? {
        var cur = url
        repeat(hops) {
            if (!isAggregator(cur)) return cur
            val y = g.al(cur, yonlendirme = false)
            val nxt: String = if (y.durum in listOf(301, 302, 303, 307, 308)) {
                Metin.urljoin(cur, y.konum ?: "")
            } else {
                val m = YON_RX.firstNotNullOfOrNull { it.ara(y.govde) } ?: return null
                Metin.urljoin(cur, Metin.unescape(m.group(1)))
            }
            cur = nxt
        }
        return if (isAggregator(cur)) null else cur
    }

    fun storeUrl(link: String, g: Getir): String? = resolve(link, g)?.let { Fiyat.cleanUrl(it) }

    // ------------------------------------------------------------------ akakçe fiyat geçmişi
    // Sayfadaki <b id="priceTitle" data-u="https://akakce-g.akamaized.net/<no>:<fiyat>:<..>"> adresine ":s" eklenince
    // window._PRGJ='...' biçiminde sıkıştırılmış, gün gün en düşük fiyat listesi gelir (son değer bugün, kuruş cinsinden).
    private val GRAFIK_U = rx("data-u=\"(https://akakce-g\\.[^\"]+)\"")
    private val PRGJ = rx("_PRGJ\\s*=\\s*['\"]([^'\"]*)['\"]")

    /** akakçe'nin kendi çözme kuralı: "nK" = fiyat K gün daha sürdü, "vK" = K+1 gün veri yok, "." = bir gün daha aynı fiyat. */
    fun grafikCoz(veri: String, bugun: java.time.LocalDate): List<Pair<String, Double>> {
        var d = Regex("n(\\d+)?").replace(veri) { ".".repeat(it.groupValues[1].toIntOrNull() ?: 0) }
        d = Regex("v(\\d+)?").replace(d) { ",".repeat((it.groupValues[1].toIntOrNull() ?: 0) + 1) }
        d = d.replace("#", "")
        val tum = d.split(",").joinToString(",") { p -> val fiyat = p.replace(".", ""); p.replace(".", ",$fiyat").trim() }
            .split(",").reversed()
        val out = ArrayList<Pair<String, Double>>()
        tum.forEachIndexed { i, v ->
            val k = v.trim().toLongOrNull() ?: return@forEachIndexed
            if (k > 0) out.add(bugun.minusDays(i.toLong()).toString() to k / 100.0)
        }
        return out.reversed()   // eskiden yeniye
    }

    /** Bir akakçe ürün sayfasının fiyat geçmişi (eskiden yeniye [tarih, fiyat]); bulunamazsa null. */
    fun fiyatGecmisi(sayfa: String, g: Getir): List<Pair<String, Double>>? {
        val y = g.al(sayfa)
        if (y.durum != 200) return null
        val u = GRAFIK_U.ara(y.govde)?.group(1)?.let { Metin.unescape(it) } ?: return null
        val s = g.al("$u:s")
        if (s.durum != 200) return null
        val veri = PRGJ.ara(s.govde)?.group(1) ?: return null
        return grafikCoz(veri, Metin.simdi().toLocalDate()).takeIf { it.size >= 2 }
    }

    /** akakçe ürün sayfalarındaki bu ürüne ait (aksesuar/varyant/bayat olmayan) ilanlar. */
    fun akakceOffers(code: String, product: Map<String, Any?>, g: Getir, pages: List<String>): List<Obj> {
        val out = ArrayList<Obj>()
        for (url in pages) {
            val y = g.al(url)
            if (y.durum != 200) continue
            val parsed = parseProduct(y.govde)
            val offers = usableOffers(parsed.l("offers") ?: emptyList(), code,
                product.l("haric_kodlar")?.map { Fiyat.pyStr(it) }, !pageIsExact(url, code), product.s("ad"))
            for (o in offers) out.add(obj("kaynak" to "akakçe", "magaza" to o.s("magaza"), "satici" to o.s("satici"),
                "fiyat" to o.d("fiyat"), "link" to o.s("link"), "baslik" to o.s("baslik")))
        }
        return out
    }
}
