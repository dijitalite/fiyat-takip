package com.dijitalite.fiyattakip.motor

/**
 * Uyarı kararı (tracker/alerts.py):
 * - Stokta olmayan ilan uyarı üretmez.
 * - Yeni fiyat, art arda `onay_okuma_sayisi` okumada aynı görülmeden geçerli sayılmaz.
 * - Küçük düşüşler (< min_dusus_yuzde) bildirilmez; hedef fiyatın altına inmek her zaman bildirilir.
 * - Diğer mağazaların ortancasından çok ucuzsa "şüpheli" etiketi eklenir.
 */
object Uyari {
    class Olay(val kind: String, val old: Double?, val new: Double, val seller: String, val suspicious: Boolean = false)

    private const val SAME_TOL = 0.005

    private fun same(a: Double?, b: Double?) = a != null && b != null && Math.abs(a - b) <= maxOf(a, b) * SAME_TOL

    /** statistics.median: çift sayıda değerde ortadaki ikisinin ortalaması */
    fun marketMedian(prices: List<Double?>): Double? {
        val p = prices.filterNotNull().filter { it != 0.0 }.sorted()
        if (p.size < 2) return null
        val n = p.size
        return if (n % 2 == 1) p[n / 2] else (p[n / 2 - 1] + p[n / 2]) / 2
    }

    fun decide(lst: Obj, price: Double, seller: String, inStock: Boolean, cfg: Map<String, Any?>,
               target: Double?, othersMedian: Double?, othersMin: Double?): Olay? {
        val need = cfg.d("onay_okuma_sayisi")?.toInt() ?: 2
        val susp = cfg.d("supheli_dusus_yuzde") ?: 30.0
        val minDrop = cfg.d("min_dusus_yuzde") ?: 3.0

        val wasOut = lst["in_stock"] == false
        lst["in_stock"] = inStock
        if (!inStock) {
            lst["cand_price"] = null; lst["cand_count"] = 0
            return null
        }
        fun suspicious(p: Double) = othersMedian != null && othersMedian != 0.0 && p < othersMedian * (1 - susp / 100)

        val conf = lst.d("confirmed_price")
        if (same(conf, price)) {
            lst["cand_price"] = null; lst["cand_count"] = 0
            lst["confirmed_seller"] = seller
            lst["confirmed_price"] = price   // küçük farklar da kayda geçer (eski fiyat takılı kalmasın)
            if (wasOut && target != null && target != 0.0 && price <= target && !same(lst.d("last_alert_price"), price)) {
                lst["last_alert_price"] = price
                return Olay("stok", null, price, seller, suspicious(price))
            }
            return null
        }
        if (same(lst.d("cand_price"), price)) {
            lst["cand_count"] = lst.i("cand_count") + 1
        } else {
            lst["cand_price"] = price; lst["cand_count"] = 1
        }
        if (lst.i("cand_count") < need) return null

        lst["confirmed_price"] = price; lst["confirmed_seller"] = seller
        lst["cand_price"] = null; lst["cand_count"] = 0
        if (same(lst.d("last_alert_price"), price)) return null

        if (conf == null) {
            if (target != null && target != 0.0 && price <= target) {
                lst["last_alert_price"] = price
                return Olay("hedef", null, price, seller, suspicious(price))
            }
            if (othersMin != null && othersMin != 0.0 && price < othersMin && !same(price, othersMin)) {
                lst["last_alert_price"] = price
                return Olay("yeni", othersMin, price, seller, suspicious(price))
            }
            return null
        }
        if (price < conf) {
            val drop = (conf - price) / conf * 100
            val crossed = target != null && target != 0.0 && price <= target
            if (drop >= minDrop || crossed) {
                lst["last_alert_price"] = price
                return Olay(if (crossed) "hedef" else "dusus", conf, price, seller, suspicious(price))
            }
        }
        return null
    }

    fun needsRecheck(lst: Map<String, Any?>): Boolean {
        val conf = lst.d("confirmed_price"); val cand = lst.d("cand_price")
        return cand != null && (conf == null || cand < conf)
    }
}
