package com.dijitalite.fiyattakip

import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** GitHub deposuyla konuşma: dosya okuma/yazma ve fiyat kontrolünü başlatma. */
class GitHub(private val a: Ayarlar) {
    private val base get() = "https://api.github.com/repos/${a.kullanici}/${a.depo}"

    private fun istek(yontem: String, yol: String, govde: String? = null,
                      kabul: String = "application/vnd.github+json"): Pair<Int, String> {
        try {
            return istekYap(yontem, yol, govde, kabul)
        } catch (e: Exception) {
            // Hata mesajlarında anahtar asla görünmesin
            val msg = (e.message ?: e.javaClass.simpleName).replace(a.anahtar, "***")
                .replace(Regex("github_pat_[A-Za-z0-9_]+"), "***")
            throw Exception(msg)
        }
    }

    private fun istekYap(yontem: String, yol: String, govde: String?, kabul: String): Pair<Int, String> {
        val c = URL(base + yol).openConnection() as HttpURLConnection
        c.requestMethod = yontem
        c.connectTimeout = 20000
        c.readTimeout = 30000
        c.setRequestProperty("Accept", kabul)
        c.setRequestProperty("Authorization", "Bearer ${a.anahtar}")
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        if (govde != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(govde.toByteArray(Charsets.UTF_8)) }
        }
        val kod = c.responseCode
        val metin = (if (kod < 400) c.inputStream else c.errorStream)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        c.disconnect()
        return kod to metin
    }

    fun oku(dosya: String): String? {
        val (kod, metin) = istek("GET", "/contents/$dosya?ref=main", kabul = "application/vnd.github.raw")
        if (kod == 404) return null
        if (kod >= 400) throw Exception("$dosya okunamadı (HTTP $kod)")
        return metin
    }

    fun yaz(dosya: String, icerik: String, mesaj: String) {
        val (kod0, meta) = istek("GET", "/contents/$dosya?ref=main")
        val sha = if (kod0 == 200) JSONObject(meta).optString("sha", "") else ""
        val g = JSONObject()
            .put("message", mesaj)
            .put("branch", "main")
            .put("content", Base64.encodeToString(icerik.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
        if (sha.isNotEmpty()) g.put("sha", sha)
        val (kod, metin) = istek("PUT", "/contents/$dosya", g.toString())
        if (kod >= 400) throw Exception("$dosya yazılamadı (HTTP $kod) ${metin.take(120)}")
    }

    /** Son çalıştırma sürüyor mu? */
    fun kontrolSuruyor(): Boolean {
        val (kod, metin) = istek("GET", "/actions/workflows/fiyat-takip.yml/runs?per_page=1")
        if (kod >= 400) return false
        val runs = JSONObject(metin).optJSONArray("workflow_runs") ?: return false
        if (runs.length() == 0) return false
        val s = runs.getJSONObject(0).optString("status")
        return s == "queued" || s == "in_progress"
    }

    fun kontrolBaslat() {
        val g = JSONObject().put("ref", "main").put("inputs", JSONObject().put("komut", "check"))
        val (kod, metin) = istek("POST", "/actions/workflows/fiyat-takip.yml/dispatches", g.toString())
        if (kod >= 400) throw Exception("Kontrol başlatılamadı (HTTP $kod) ${metin.take(120)}")
    }
}
