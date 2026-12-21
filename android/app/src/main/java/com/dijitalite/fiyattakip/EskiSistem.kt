package com.dijitalite.fiyattakip

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

/**
 * Eski sistemden (GitHub deposundaki sunucu) yeni, tamamen telefonda çalışan sisteme bir kerelik
 * veri aktarımı: ürünler, mağaza sayfaları ve doğrulanmış fiyatlar, fiyat geçmişi.
 * Yalnızca eski sürümü kullanmış telefonda (kayıtlı GitHub bağlantısı varsa) çalışır.
 */
object EskiSistem {

    private fun oku(a: Ayarlar, yol: String): String? {
        val c = URL("https://api.github.com/repos/${a.eskiKullanici}/${a.eskiDepo}/contents/$yol?ref=main").openConnection() as HttpURLConnection
        c.connectTimeout = 20_000; c.readTimeout = 60_000
        c.setRequestProperty("Accept", "application/vnd.github.raw")
        c.setRequestProperty("Authorization", "Bearer ${a.eskiAnahtar}")
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        try {
            val kod = c.responseCode
            if (kod == 404) return null
            if (kod >= 400) throw Exception("$yol alınamadı (HTTP $kod)")
            return c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally { c.disconnect() }
    }

    /** Arka planda çalıştırılmalıdır. Döner: aktarılan ürün sayısı. */
    fun aktar(ctx: Context): Int {
        val a = Ayarlar(ctx)
        val urunler = oku(a, "urunler.json") ?: throw Exception("eski sistemde ürün listesi bulunamadı")
        val durum = oku(a, "data/state.json")
        val gecmis = oku(a, "data/history.csv")
        var adet = 0
        val bitti = java.util.concurrent.CountDownLatch(1)
        var hata: Exception? = null
        MotorKap.calistir(ctx) { m ->
            try {
                m.iceriAktar(urunler, durum, gecmis)
                adet = m.products.size
            } catch (e: Exception) { hata = e } finally { bitti.countDown() }
        }
        bitti.await()
        hata?.let { throw it }
        a.aktarimYapildi = true
        return adet
    }
}
