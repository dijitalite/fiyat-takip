package com.dijitalite.fiyattakip

import android.content.Context
import android.os.Build
import com.dijitalite.fiyattakip.motor.Json
import com.dijitalite.fiyattakip.motor.asObj
import com.dijitalite.fiyattakip.motor.l
import com.dijitalite.fiyattakip.motor.s
import java.net.HttpURLConnection
import java.net.URL

/**
 * Yeni sürüm denetimi: uygulamanın yayınlandığı herkese açık sayfadan (GitHub Releases) en son sürümün
 * numarasını okur. Hesap ya da anahtar gerekmez. Yeni sürüm varsa indirme adresini döndürür.
 */
object Guncelleme {
    const val YAYIN = "https://api.github.com/repos/dijitalite/fiyat-takip/releases/latest"

    class Surum(val numara: Long, val ad: String, val indir: String)

    fun buSurum(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    }

    /** Arka planda çağrılmalıdır. Yeni sürüm yoksa ya da denetlenemezse null. */
    fun denetle(ctx: Context): Surum? {
        val c = URL(YAYIN).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 20_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (c.responseCode != 200) return null
            val o = Json.oku(c.inputStream.bufferedReader().use { it.readText() }).asObj() ?: return null
            // Sürüm etiketi: surum-<versionCode>
            val numara = o.s("tag_name").removePrefix("surum-").toLongOrNull() ?: return null
            if (numara <= buSurum(ctx)) return null
            val apk = o.l("assets")?.mapNotNull { it.asObj() }?.firstOrNull { it.s("name").endsWith(".apk") } ?: return null
            return Surum(numara, o.s("name"), apk.s("browser_download_url"))
        } catch (e: Exception) {
            return null
        } finally { c.disconnect() }
    }
}
