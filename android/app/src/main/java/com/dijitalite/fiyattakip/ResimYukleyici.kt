package com.dijitalite.fiyattakip

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Ürün fotoğraflarını indirir, küçültür ve önbellekte tutar (bellek + telefon önbelleği). */
object ResimYukleyici {
    private val havuz = Executors.newFixedThreadPool(3)
    private val ana = Handler(Looper.getMainLooper())
    private val bellek = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private fun ad(url: String) = MessageDigest.getInstance("SHA-1").digest(url.toByteArray())
        .joinToString("") { "%02x".format(it) }

    fun yukle(ctx: Context, url: String, iv: ImageView, sonuc: (Boolean) -> Unit = {}) {
        iv.tag = url
        bellek.get(url)?.let { iv.setImageBitmap(it); sonuc(true); return }
        val dosya = File(File(ctx.cacheDir, "resim").apply { mkdirs() }, ad(url))
        havuz.execute {
            val bmp = try {
                if (!dosya.exists() || dosya.length() == 0L) {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 15000; c.readTimeout = 20000; c.instanceFollowRedirects = true
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36")
                    c.inputStream.use { inp -> dosya.outputStream().use { inp.copyTo(it) } }
                    c.disconnect()
                }
                coz(dosya, 480)
            } catch (e: Exception) { dosya.delete(); null }
            ana.post {
                if (bmp != null) bellek.put(url, bmp)
                if (iv.tag == url && bmp != null) { iv.setImageBitmap(bmp); sonuc(true) } else if (bmp == null) sonuc(false)
            }
        }
    }

    private fun coz(f: File, hedef: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var olcek = 1
        while (o.outWidth / (olcek * 2) >= hedef && o.outHeight / (olcek * 2) >= hedef) olcek *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = olcek })
    }
}
