package com.dijitalite.fiyattakip.motor

import com.dijitalite.fiyattakip.motor.Metin.bulur
import com.dijitalite.fiyattakip.motor.Metin.hepsi
import com.dijitalite.fiyattakip.motor.Metin.kacis
import com.dijitalite.fiyattakip.motor.Metin.rx

/**
 * Ayakkabı numarası / giyim bedeni. Numara girilmiş üründe bir sayfanın fiyatı ancak o numaranın
 * fiyatı ve stoğu doğrulanabiliyorsa geçerli sayılır:
 *  1) Yapısal veride numaralar ayrı ayrı yazıyorsa (ProductGroup / hasVariant / size): o numaranın kendi fiyatı ve stoğu.
 *  2) Sayfadaki numara düğmeleri: numara listede varsa sayfa fiyatı; düğme soluksa (tükenmiş) stokta yok.
 *  3) Numara başlıkta ya da adreste açıkça yazıyorsa ("42 Numara", "-42-numara").
 * Hiçbiri yoksa sayfa "numara doğrulanamadı" sayılır; fiyatı en düşük fiyata ve uyarılara girmez.
 */
object Numara {
    private val SOZ = rx("\\b(numara|numarası|no|beden|bedeni|eu|tr|size|ayak)\\b", Metin.I)

    /** "42", "42,5", "42 ½", "EU 42", "42 Numara", "m", "XL" -> "42", "42.5", "M", "XL" */
    fun sade(s0: String): String {
        var s = s0.trim().replace("½", ".5").replace(Regex("\\s+1/2"), ".5").replace(Regex("(\\d)\\s*1/2"), "$1.5")
        s = SOZ.matcher(s).replaceAll(" ").replace(":", " ").trim()
        s = s.replace(',', '.').replace(Regex("\\s+"), "")
        if (Regex("^\\d+\\.0$").matches(s)) s = s.substringBefore('.')
        return Metin.buyuk(s)
    }

    fun esit(a: String, b: String): Boolean {
        val x = sade(a); val y = sade(b)
        return x.isNotEmpty() && x == y
    }

    private fun sayiKalibi(n: String): String = kacis(n).replace("\\.", "[.,]")

    /** Numara metinde (başlıkta) açıkça yazıyor mu: "42 Numara", "Numara: 42", "EU 42", "Beden 42" */
    fun metindeVar(metin: String, numara: String): Boolean {
        val n = sade(numara); if (n.isEmpty()) return false
        val k = sayiKalibi(n)
        return rx("(?<![\\d.,])$k\\s*(numara|no\\b|beden|eu\\b)", Metin.I).bulur(metin) ||
            rx("(numara|beden|eu|size)\\s*[:.]?\\s*$k(?![\\d.,])", Metin.I).bulur(metin)
    }

    /** Numara adreste açıkça yazıyor mu: "-42-numara", "numara-42", "beden=42", "size=42" */
    fun adresteVar(url: String, numara: String): Boolean {
        val n = sade(numara); if (n.isEmpty()) return false
        val k = Metin.kucuk(sayiKalibi(n))
        val u = Metin.kucuk(Metin.unquote(url))
        return rx("(?<![\\d.,])$k[-_]?(numara|no|beden)(?![a-z])").bulur(u) ||
            rx("(numara|beden|size|no)[-_=:]$k(?![\\d.,])").bulur(u)
    }

    private val SECENEK = rx("<div data-beden=\"([^\"]*)\" data-yok=\"(\\d)\"")

    /** Telefonun sayfadan topladığı numara düğmeleri: (numara, tükenmiş mi) */
    fun secenekler(html: String): List<Pair<String, Boolean>> {
        val m = SECENEK.matcher(html)
        val out = ArrayList<Pair<String, Boolean>>()
        while (m.find()) out.add(Metin.unescape(m.group(1)) to (m.group(2) == "1"))
        return out
    }

    private val BEDEN_ADI = rx("beden|numara|size|ayakkabı", Metin.I)

    /** JSON-LD ürün düğümünün numarası/bedeni (size, additionalProperty) */
    fun dugumNumarasi(node: Map<String, Any?>): String {
        when (val sz = node["size"]) {
            is String -> if (sz.isNotBlank()) return sz
            is Number -> return Fiyat.pyStr(sz)
            is Map<*, *> -> (sz["name"] ?: sz["value"])?.let { return Fiyat.pyStr(it) }
            is List<*> -> sz.firstOrNull()?.let { return if (it is Map<*, *>) Fiyat.pyStr(it["name"] ?: it["value"]) else Fiyat.pyStr(it) }
        }
        val ap = node["additionalProperty"]
        val liste = if (ap is List<*>) ap else if (ap is Map<*, *>) listOf(ap) else emptyList()
        for (x in liste) {
            if (x !is Map<*, *>) continue
            if (BEDEN_ADI.bulur(Fiyat.pyStr(x["name"] ?: ""))) return Fiyat.pyStr(x["value"] ?: "")
        }
        return ""
    }

    @Suppress("unused")
    fun hepsi(metin: String): List<String> = rx("(?<![\\d.,])(\\d{2}(?:[.,]5)?)(?![\\d.,])").hepsi(metin)
}
