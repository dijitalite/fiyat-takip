package com.dijitalite.fiyattakip

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.dijitalite.fiyattakip.motor.Getir
import com.dijitalite.fiyattakip.motor.Motor
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Uygulamanın tek fiyat motoru. Motor tek bir iş parçacığında çalışır: ekrandaki değişiklikler
 * (ürün ekleme, sıralama) ve arka plandaki tarama aynı sıradan geçer, birbirinin verisini bozmaz.
 * Ekran yalnızca motorun yazdığı dosyaları okur (urunler.json, ozet.json).
 */
object MotorKap {
    private val is_ = Executors.newSingleThreadExecutor { r -> Thread(r, "fiyat-motoru").apply { priority = Thread.NORM_PRIORITY - 1 } }
    private var motor: Motor? = null
    private lateinit var uyg: Context
    private val ana = Handler(Looper.getMainLooper())

    /** Ürün fotoğrafı önbelleği: 30 günden eski ya da toplamı 30 MB'ı aşan dosyalar silinir. */
    fun onbellekTemizle(ctx: Context) {
        val d = File(ctx.cacheDir, "resim"); val dosyalar = d.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        val sinir = System.currentTimeMillis() - 30L * 86_400_000L
        var toplam = 0L
        for (f in dosyalar) { toplam += f.length(); if (f.lastModified() < sinir || toplam > 30L * 1024 * 1024) f.delete() }
    }

    fun klasor(ctx: Context): File = File(ctx.applicationContext.filesDir, "veri")

    private fun hazirla(ctx: Context): Motor {
        motor?.let { return it }
        uyg = ctx.applicationContext
        val m = Motor(klasor(uyg), TelefonGetir) { u -> ana.post { uyar(u) } }
        motor = m
        return m
    }

    /** Motor üzerinde iş yapar (sıralı, arka planda). */
    fun calistir(ctx: Context, isle: (Motor) -> Unit) {
        val c = ctx.applicationContext
        is_.execute {
            try { isle(hazirla(c)) } catch (e: Throwable) {
                val neden = generateSequence(e.cause) { it.cause }.lastOrNull()
                TakipServisi.kayit("Motor hatası: ${e.javaClass.simpleName}: ${e.message}" +
                    (neden?.let { " · neden: ${it.javaClass.simpleName}: ${it.message}" } ?: ""))
                // Sessizce durmasın: hata bildirim olarak da görünsün (en çok 6 saatte bir)
                try {
                    val sp = c.getSharedPreferences("hata", Context.MODE_PRIVATE)
                    if (System.currentTimeMillis() - sp.getLong("son", 0L) > 6 * 3600_000L) {
                        sp.edit().putLong("son", System.currentTimeMillis()).apply()
                        val nm = c.getSystemService(android.app.NotificationManager::class.java)
                        hedefKanaliOlustur(c)
                        val n = android.app.Notification.Builder(c, TakipServisi.HEDEF_KANAL)
                            .setContentTitle("⚠ Fiyat takibi tarama yapamıyor")
                            .setContentText("${e.javaClass.simpleName}: ${e.message ?: ""}".take(120))
                            .setSmallIcon(android.R.drawable.stat_notify_error).setAutoCancel(true).build()
                        nm.notify(7777, n)
                    }
                } catch (x: Exception) {}
            }
        }
    }

    /** Ekranın okuduğu ürün listesi (dosyadan; motoru beklemez). */
    fun urunMetni(ctx: Context): String {
        val f = File(klasor(ctx), "urunler.json")
        return if (f.exists()) f.readText() else "{\"urunler\": []}"
    }

    fun ozetDosyasi(ctx: Context) = File(klasor(ctx), "ozet.json")

    fun ozetMetni(ctx: Context): String? = ozetDosyasi(ctx).let { if (it.exists()) it.readText() else null }

    fun veriVar(ctx: Context): Boolean = File(klasor(ctx), "urunler.json").exists() || File(klasor(ctx), "state.json").exists()

    private fun uyar(u: Motor.UyariBilgisi) {
        val neden = when (u.tur) {
            "hedef" -> "HEDEF FİYATA İNDİ"
            "stok" -> "TEKRAR STOKTA, HEDEFİN ALTINDA"
            "yeni" -> "YENİ MAĞAZADA DAHA UCUZ"
            else -> "FİYAT DÜŞTÜ"
        }
        val magaza = u.magaza + if (u.satici.isNotBlank()) " (${u.satici})" else ""
        FiyatAlarmi.cal(uyg, u.kod, neden + if (u.supheli) " · ŞÜPHELİ" else "", u.ad, u.fiyat, u.once ?: Double.NaN, u.hedef, magaza, u.url)
        TakipServisi.kayit("$neden: ${u.ad} " + String.format(Locale("tr"), "%,.2f TL", u.fiyat) + " · $magaza")
    }
}

/** Telefonun kendi internetinden sayfa alma (akakçe'den mağaza bulma ve yönlendirme çözme için). */
object TelefonGetir : Getir {
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    override fun al(url: String, yonlendirme: Boolean): Getir.Yanit {
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = yonlendirme
        c.connectTimeout = 20_000
        c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept-Language", "tr-TR,tr;q=0.9")
        c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        try {
            val kod = c.responseCode
            val akis = if (kod < 400) c.inputStream else c.errorStream
            val govde = akis?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return Getir.Yanit(kod, govde, c.getHeaderField("Location"))
        } finally {
            c.disconnect()
        }
    }
}
