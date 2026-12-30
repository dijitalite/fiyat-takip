package com.dijitalite.fiyattakip.motor

/**
 * Ürün adında yazan özelliklerin (gramaj/hacim/adet ve renk) mağaza sayfasıyla birebir tutması.
 * Kullanıcı "2300 gram" yazdıysa 900 gramlık sayfa farklı üründür; "siyah" yazdıysa beyaz sayfa farklı üründür.
 */
object Ozellik {
    /** (miktar, birim türü) — g'ye, ml'ye ya da adede çevrilmiş */
    data class Miktar(val deger: Double, val tur: String)

    private val MIKTAR_RX = Metin.rx(
        "(?<![\\d.,])(\\d+(?:[.,]\\d+)?)\\s*(kg|kilogram|kilo|gr|gram|g|mg|ml|mililitre|cl|lt|litre|l|adet|kapsül|kapsul|tablet|servis|şase|sase|pcs|caps|cm|santim|santimetre|mm)(?![a-zçğıöşü])",
        Metin.I)

    fun miktarlar(metin: String): List<Miktar> {
        val out = ArrayList<Miktar>()
        val m = MIKTAR_RX.matcher(Metin.kucuk(metin))
        while (m.find()) {
            val v = m.group(1).replace(',', '.').toDoubleOrNull() ?: continue
            when (m.group(2)) {
                "kg", "kilogram", "kilo" -> out.add(Miktar(v * 1000, "g"))
                "gr", "gram", "g" -> out.add(Miktar(v, "g"))
                "mg" -> out.add(Miktar(v / 1000, "g"))
                "ml", "mililitre" -> out.add(Miktar(v, "ml"))
                "cl" -> out.add(Miktar(v * 10, "ml"))
                "cm", "santim", "santimetre" -> out.add(Miktar(v, "cm"))
                "mm" -> out.add(Miktar(v / 10, "cm"))
                "lt", "litre", "l" -> out.add(Miktar(v * 1000, "ml"))
                else -> out.add(Miktar(v, "adet:" + m.group(2).replace("caps", "kapsül").replace("kapsul", "kapsül").replace("sase", "şase")))
            }
        }
        return out
    }

    private fun ayni(a: Miktar, b: Miktar) = a.tur == b.tur && Math.abs(a.deger - b.deger) <= maxOf(0.5, a.deger * 0.01)

    val RENKLER = linkedMapOf(
        "siyah" to listOf("siyah", "black"), "beyaz" to listOf("beyaz", "white", "ekru"), "lacivert" to listOf("lacivert", "navy"),
        "gri" to listOf("gri", "gray", "grey", "antrasit", "füme"), "kırmızı" to listOf("kırmızı", "red", "bordo"),
        "yeşil" to listOf("yeşil", "green", "haki"), "mavi" to listOf("mavi", "blue"), "bej" to listOf("bej", "beige", "krem"),
        "kahverengi" to listOf("kahverengi", "kahve", "brown", "taba"), "pembe" to listOf("pembe", "pink"), "mor" to listOf("mor", "purple", "lila"),
        "turuncu" to listOf("turuncu", "orange"), "sarı" to listOf("sarı", "yellow"), "altın" to listOf("altın", "gold"), "gümüş" to listOf("gümüş", "silver"))

    private fun kelimeVar(metin: String, k: String) = Regex("(?<![a-zçğıöşü])" + Regex.escape(k) + "(?![a-zçğıöşü])").containsMatchIn(metin)

    fun renkler(metin: String): Set<String> {
        val t = Metin.kucuk(metin)
        return RENKLER.filter { (_, es) -> es.any { kelimeVar(t, it) } }.keys
    }

    /**
     * Sayfa ürüne uymuyorsa sebebini döndürür, uyuyorsa null.
     * baslik: sayfa başlığı / ürün adı; govde: sayfanın görünen metninin başı (başlıkta yoksa bakılır).
     * renk: ürünün rengi (ürün adında yazan ya da kesin bilinen); boşsa renge bakılmaz.
     */
    fun uyumsuz(urunAdi: String, renk: String, baslik: String, govde: String, kod: String = ""): String? {
        // Miktar: ürün adında yazan her miktar türü için sayfa başlığında (yoksa sayfanın başında) aynı miktar olmalı
        val istenen = miktarlar(urunAdi)
        if (istenen.isNotEmpty()) {
            val bm = miktarlar(baslik)
            val gm = if (bm.isEmpty()) miktarlar(govde.take(3000)) else emptyList()
            for (tur in istenen.map { it.tur }.toSet()) {
                val iste = istenen.filter { it.tur == tur }
                val sayfa = (bm.ifEmpty { gm }).filter { it.tur == tur }
                if (sayfa.isEmpty()) {
                    if (tur == "g" || tur == "ml") return "miktar doğrulanamadı (${iste.first().yazi()})"
                    continue
                }
                if (sayfa.none { s -> iste.any { ayni(it, s) } }) return "farklı miktar: ${sayfa.first().yazi()} (istenen ${iste.first().yazi()})"
            }
        }
        // Renk: başlıkta istenen renk yok ama başka renk(ler) yazıyorsa farklı renk
        // Başlıkta tam model kodu geçiyorsa (renk kodu dahil) renk kelimesine bakılmaz: satıcılar rengi farklı adlandırabilir
        val kodVar = kod.isNotEmpty() && !kod.startsWith("~") && Fiyat.codeRegex(kod).matcher(Metin.buyuk(baslik).replace("İ", "I")).find()
        if (renk.isNotEmpty() && !kodVar) {
            val br = renkler(baslik)
            if (br.isNotEmpty() && renk !in br) return "farklı renk: ${br.joinToString("/")} (istenen $renk)"
        }
        return null
    }

    private fun Miktar.yazi(): String = when {
        tur == "g" && deger >= 1000 -> String.format(java.util.Locale.ROOT, "%.3g kg", deger / 1000).replace(".", ",")
        tur == "g" -> "${deger.toInt()} g"
        tur == "ml" && deger >= 1000 -> String.format(java.util.Locale.ROOT, "%.3g lt", deger / 1000).replace(".", ",")
        tur == "ml" -> "${deger.toInt()} ml"
        tur == "cm" -> (if (deger % 1.0 == 0.0) "${deger.toInt()}" else "$deger".replace(".", ",")) + " cm"
        else -> "${deger.toInt()} ${tur.removePrefix("adet:")}"
    }
}
