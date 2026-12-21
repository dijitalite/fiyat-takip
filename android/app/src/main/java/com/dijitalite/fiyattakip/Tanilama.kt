package com.dijitalite.fiyattakip

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.content.Context
import com.dijitalite.fiyattakip.motor.Json
import com.dijitalite.fiyattakip.motor.Obj
import com.dijitalite.fiyattakip.motor.Metin
import com.dijitalite.fiyattakip.motor.obj
import java.io.File

/**
 * Tanılama: son taramada okunan sayfaların ham verisi (başlık, yapısal veri, numara düğmeleri, sayfa metninin başı).
 * Bir sorunu ya da yeni bir siteyi incelemek için kullanıcı bu dosyayı paylaş menüsüyle gönderebilir.
 * Dosya yalnızca telefonda durur; kullanıcı göndermedikçe hiçbir yere gitmez.
 */
object Tanilama {
    private val okumalar = ArrayList<Obj>()
    private const val EN_FAZLA = 250

    @Synchronized
    fun ekle(id: String, url: String, raw: Obj) {
        val kisa = LinkedHashMap(raw)
        (kisa["text"] as? String)?.let { kisa["text"] = it.take(8000) }
        (kisa["links"] as? List<*>)?.let { kisa["links"] = it.take(150) }
        okumalar.add(obj("id" to id, "url" to url, "ts" to Metin.saniye(), "raw" to kisa))
        while (okumalar.size > EN_FAZLA) okumalar.removeAt(0)
    }

    /** Tur sonunda son okumaları dosyaya yazar (sonraki tur başlarken liste sıfırlanır). */
    @Synchronized
    fun turBitti(ctx: Context) {
        try {
            val f = File(MotorKap.klasor(ctx), "tanilama.json")
            f.parentFile?.mkdirs()
            f.writeText(Json.yaz(okumalar))
        } catch (e: Exception) { }
        okumalar.clear()
    }

    /** Paylaşılacak dosyayı hazırlar: son tur okumaları + ürünler + durum. Veri yoksa null. */
    fun dosyaHazirla(ctx: Context): File? {
        val k = MotorKap.klasor(ctx)
        val oku = File(k, "tanilama.json").takeIf { it.exists() }?.readText()
        val anlik = synchronized(this) { if (okumalar.isNotEmpty()) Json.yaz(okumalar) else null }
        if (oku == null && anlik == null) return null
        val surum = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (e: Exception) { "" }
        val sb = StringBuilder()
        sb.append("{\"surum\":").append(Json.yaz(surum)).append(",\"zaman\":").append(Json.yaz(Metin.saniye()))
        sb.append(",\"son_tur\":").append(oku ?: "[]")
        sb.append(",\"suren_tur\":").append(anlik ?: "[]")
        for (ad in listOf("urunler.json", "state.json")) {
            val f = File(k, ad)
            sb.append(",\"").append(ad.removeSuffix(".json")).append("\":").append(if (f.exists()) f.readText() else "null")
        }
        sb.append(",\"gunluk\":").append(Json.yaz(TakipServisi.gunlukMetni())).append("}")
        val d = File(ctx.cacheDir, "paylas").apply { mkdirs() }
        val f = File(d, "FiyatTakip-tanilama.json")
        f.writeText(sb.toString())
        return f
    }
}

/** Uygulamanın paylaştığı dosyaları (tanılama) diğer uygulamalara salt okunur verir. */
class Dosyalar : ContentProvider() {
    private fun dosya(uri: Uri): File {
        val d = File(context!!.cacheDir, "paylas")
        val f = File(d, uri.lastPathSegment ?: "")
        if (f.parentFile?.canonicalPath != d.canonicalPath) throw SecurityException("geçersiz dosya")
        return f
    }
    override fun onCreate() = true
    override fun getType(uri: Uri) = "application/json"
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(dosya(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val f = dosya(uri)
        return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf<Any>(f.name, f.length())) }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
