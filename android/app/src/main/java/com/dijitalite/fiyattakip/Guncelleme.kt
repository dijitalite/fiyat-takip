package com.dijitalite.fiyattakip

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.dijitalite.fiyattakip.motor.Json
import com.dijitalite.fiyattakip.motor.asObj
import com.dijitalite.fiyattakip.motor.l
import com.dijitalite.fiyattakip.motor.s
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Kendiliğinden güncelleme: uygulamanın yayınlandığı herkese açık sayfadan (GitHub Releases, hesap gerekmez)
 * en son sürümü denetler; yeni sürüm varsa indirir ve Android'in kurulum onayını açar. Android, Play Store
 * dışından gelen güncellemelerde kullanıcının bir kez "Güncelle"ye dokunmasını şart koşar; uygulama o sırada
 * açık değilse "Güncelleme hazır" bildirimi gelir.
 */
object Guncelleme {
    const val YAYIN = "https://api.github.com/repos/dijitalite/fiyat-takip/releases/latest"
    private const val KANAL = "guncelleme"

    class Surum(val numara: Long, val ad: String, val indir: String)

    fun buSurum(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    }

    /** Yeni sürüm yoksa ya da denetlenemezse null. Arka planda çağrılmalıdır. */
    fun denetle(ctx: Context): Surum? {
        val c = URL(YAYIN).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 20_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "FiyatTakip-Android")
        try {
            if (c.responseCode != 200) { TakipServisi.kayit("Güncelleme denetlenemedi: HTTP ${c.responseCode}"); return null }
            val o = Json.oku(c.inputStream.bufferedReader().use { it.readText() }).asObj() ?: return null
            val numara = o.s("tag_name").removePrefix("surum-").toLongOrNull() ?: return null
            if (numara <= buSurum(ctx)) return null
            TakipServisi.kayit("Yeni sürüm yayında: $numara (bu telefondaki ${buSurum(ctx)})")
            val apk = o.l("assets")?.mapNotNull { it.asObj() }?.firstOrNull { it.s("name").endsWith(".apk") } ?: return null
            return Surum(numara, o.s("name"), apk.s("browser_download_url"))
        } catch (e: Exception) {
            TakipServisi.kayit("Güncelleme denetlenemedi: ${e.javaClass.simpleName} ${e.message ?: ""}")
            return null
        } finally { c.disconnect() }
    }

    /** Yeni sürüm varsa indirir ve kurar. Arka planda çağrılmalıdır. */
    @Volatile private var calisiyor = false
    @Volatile private var sonDenetim = 0L

    fun denetleVeKur(ctx: Context) {
        if (calisiyor || System.currentTimeMillis() - sonDenetim < 60_000L) return
        calisiyor = true; sonDenetim = System.currentTimeMillis()
        try { denetleVeKur0(ctx) } finally { calisiyor = false }
    }

    private fun denetleVeKur0(ctx: Context) {
        val s = denetle(ctx) ?: return
        // Uygulamanın kendini güncelleme izni yoksa: izin ekranını açan bildirim + doğrudan indirme bağlantısı
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            TakipServisi.kayit("Güncelleme izni yok: izin bildirimi gösterildi.")
            izinBildirimi(ctx, s)
            return
        }
        try {
            TakipServisi.kayit("Yeni sürüm bulundu (${s.ad}), indiriliyor.")
            val f = File(ctx.cacheDir, "guncelleme.apk")
            indir(s.indir, f)
            kur(ctx, f)
        } catch (e: Exception) {
            TakipServisi.kayit("Güncelleme indirilemedi: ${e.message}")
        }
    }

    private fun indir(adres: String, hedef: File) {
        var url = adres
        repeat(6) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000; c.readTimeout = 60_000
            try {
                val kod = c.responseCode
                if (kod in 300..399) { url = URL(URL(url), c.getHeaderField("Location")).toString(); return@repeat }
                if (kod != 200) throw Exception("HTTP $kod")
                val gecici = File(hedef.path + ".tmp")
                c.inputStream.use { i -> gecici.outputStream().use { o -> i.copyTo(o) } }
                if (gecici.length() < 100_000) throw Exception("dosya eksik indi")
                if (hedef.exists()) hedef.delete()
                if (!gecici.renameTo(hedef)) { gecici.copyTo(hedef, overwrite = true); gecici.delete() }
                return
            } finally { c.disconnect() }
        }
        throw Exception("çok fazla yönlendirme")
    }

    private fun kur(ctx: Context, apk: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        val id = pi.createSession(params)
        pi.openSession(id).use { oturum ->
            oturum.openWrite("FiyatTakip.apk", 0, apk.length()).use { cikis ->
                apk.inputStream().use { it.copyTo(cikis) }
                oturum.fsync(cikis)
            }
            val niyet = Intent(ctx, KurulumAlici::class.java)
            val bayrak = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            oturum.commit(PendingIntent.getBroadcast(ctx, id, niyet, bayrak).intentSender)
        }
    }

    /** "Bilinmeyen uygulamaları yükleme" izni verilmemişse: dokununca izin ekranı açılır; izin verilince güncelleme kendiliğinden sürer. */
    fun izinBildirimi(ctx: Context, s: Surum) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(KANAL) == null) {
            nm.createNotificationChannel(android.app.NotificationChannel(KANAL, "Güncelleme", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val ayar = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + ctx.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val indir = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(s.indir)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val n = Notification.Builder(ctx, KANAL)
            .setContentTitle("Fiyat Takip: yeni sürüm (${s.ad})")
            .setContentText("Kendini güncelleyebilmesi için bir kez izin ver (dokun)")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentIntent(PendingIntent.getActivity(ctx, 78, ayar, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .addAction(Notification.Action.Builder(null, "Şimdi indir",
                PendingIntent.getActivity(ctx, 79, indir, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
            .setAutoCancel(true)
            .build()
        nm.notify(78, n)
    }

    /** Uygulama açık değilken kurulum onayı bildirimle sunulur. */
    fun onayBildirimi(ctx: Context, onay: Intent) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(KANAL) == null) {
            nm.createNotificationChannel(android.app.NotificationChannel(KANAL, "Güncelleme", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val pi = PendingIntent.getActivity(ctx, 77, onay.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(ctx, KANAL)
            .setContentTitle("Fiyat Takip güncellemesi hazır")
            .setContentText("Kurmak için dokun")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(77, n)
    }
}

/** Android'in kurulum oturumundan gelen sonuç: kullanıcı onayı gerekiyorsa onay ekranını açar. */
class KurulumAlici : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (val durum = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val onay = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                            else intent.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
                try {
                    ctx.startActivity(Intent(onay).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) { }
                Guncelleme.onayBildirimi(ctx, Intent(onay))
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> TakipServisi.kayit("Güncelleme kurulmadı (durum $durum): ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""}")
        }
    }
}
