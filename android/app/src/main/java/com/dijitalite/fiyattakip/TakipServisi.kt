package com.dijitalite.fiyattakip

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.concurrent.thread

/**
 * Arka planda sürekli çalışan servis.
 *
 * Her turda:
 *  1. GitHub'dan okunacak sayfaların listesini alır (data/ev_gorevler.json).
 *  2. Her sayfayı telefonun kendi tarayıcı motoruyla (WebView) açar; sayfa yüklenince
 *     başlığı, ürün verisini (JSON-LD), satıcı listesini ve sayfa metnini okur.
 *  3. Okumaları GitHub'a yazar (data/ev_okumalar.json).
 *  4. GitHub'daki fiyat kontrolünü başlatır; uyarıyı Telegram'a oradan gelir.
 */
class TakipServisi : Service() {

    companion object {
        const val KANAL = "takip"
        const val TUR = "com.dijitalite.fiyattakip.TUR"
        const val BILDIRIM_NO = 7
        private val gunluk = ArrayDeque<String>()
        var sonTur: String = "henüz yok"

        fun kayit(msg: String) {
            val z = SimpleDateFormat("HH:mm:ss", Locale("tr")).format(Date())
            synchronized(gunluk) {
                gunluk.addFirst("$z  $msg")
                while (gunluk.size > 60) gunluk.removeLast()
            }
        }

        fun gunlukMetni(): String = synchronized(gunluk) { gunluk.joinToString("\n") }

        fun baslat(ctx: Context) {
            val i = Intent(ctx, TakipServisi::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun durdur(ctx: Context) {
            ctx.stopService(Intent(ctx, TakipServisi::class.java))
        }

        // Sayfa yüklendikten sonra çalışan okuma betiği: yalnızca sayfada zaten görünen bilgileri toplar.
        private const val OKUMA_JS = """
            (function(){
              function q(s){return Array.prototype.slice.call(document.querySelectorAll(s));}
              var ld=q('script[type="application/ld+json"]').map(function(s){return s.textContent;});
              var mn=q('[data-test-id="merchant-name"]').map(function(e){return e.textContent.trim();});
              var mp=q('[data-test-id="price-current-price"]').map(function(e){return e.textContent.trim();});
              var t=document.body?document.body.innerText:'';
              var seen={}, links=[];
              q('a[href]').forEach(function(a){
                var h=a.href; if(!h||seen[h]||links.length>=500) return; seen[h]=1;
                links.push([h,(a.innerText||a.title||'').replace(/\s+/g,' ').trim().slice(0,160)]);
              });
              return JSON.stringify({title:document.title, ld:ld, mn:mn, mp:mp, text:t.slice(0,30000), url:location.href, links:links});
            })()
        """
    }

    private val ana = Handler(Looper.getMainLooper())
    private lateinit var ayar: Ayarlar
    private lateinit var gh: GitHub
    private var web: WebView? = null
    private var kilit: PowerManager.WakeLock? = null
    private var calisiyor = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ayar = Ayarlar(this)
        gh = GitHub(ayar)
        kanalOlustur()
        val b = bildirim("Başlatılıyor…")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(BILDIRIM_NO, b, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(BILDIRIM_NO, b)
        }
        kayit("Servis başladı. Her ${ayar.aralikDk} dakikada bir kontrol edilecek.")
    }

    private var turSuruyor = false
    private var okumaBetigi: String? = null  // GitHub'daki android/okuma/okuma.js

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        calisiyor = true
        // İlk başlatma ya da alarmın tetiklediği tur
        if (!turSuruyor) ana.post { tur() }
        return START_STICKY
    }

    override fun onDestroy() {
        calisiyor = false
        alarmIptal()
        ana.removeCallbacksAndMessages(null)
        web?.destroy()
        web = null
        kilit?.let { if (it.isHeld) it.release() }
        kayit("Servis durduruldu.")
        super.onDestroy()
    }

    // ------------------------------------------------------------------ bildirim

    private fun kanalOlustur() {
        if (Build.VERSION.SDK_INT >= 26) {
            val k = NotificationChannel(KANAL, "Fiyat takibi", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(k)
        }
    }

    private fun bildirim(metin: String): Notification {
        val ac = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, KANAL) else Notification.Builder(this)
        return b.setContentTitle("Fiyat Takip çalışıyor")
            .setContentText(metin)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentIntent(ac)
            .setOngoing(true)
            .build()
    }

    private fun bildirimGuncelle(metin: String) {
        getSystemService(NotificationManager::class.java).notify(BILDIRIM_NO, bildirim(metin))
    }

    // ------------------------------------------------------------------ tur

    private fun alarmNiyeti(): PendingIntent {
        val i = Intent(this, TakipServisi::class.java).setAction(TUR)
        // Servis zaten ön planda çalıştığı için alarm onu doğrudan uyandırır.
        return PendingIntent.getService(this, 1, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun alarmIptal() {
        (getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(alarmNiyeti())
    }

    /** Bir sonraki turu Android'in alarm servisiyle kurar: telefon derin uykudayken de çalışır. */
    private fun sonrakiTur() {
        turSuruyor = false
        if (!calisiyor) return
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val zaman = SystemClock.elapsedRealtime() + ayar.aralikDk * 60_000L
        // Tam zamanlı alarm izni varsa telefon uykudayken de tur zamanında başlar;
        // yoksa Android turu kendi uygun gördüğü ana (bazen bir saat sonraya) erteler.
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, zaman, alarmNiyeti())
        } else {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, zaman, alarmNiyeti())
        }
        kilit?.let { if (it.isHeld) it.release() }
    }

    private fun tur() {
        if (!calisiyor || turSuruyor) return
        turSuruyor = true
        if (!ayar.hazir) {
            kayit("Ayarlar eksik: erişim anahtarını gir.")
            sonrakiTur()
            return
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        kilit = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fiyattakip:tur").apply { acquire(40 * 60_000L) }
        bildirimGuncelle("Fiyatlar okunuyor…")
        thread {
            try {
                try { gh.oku("android/okuma/okuma.js")?.let { if (it.contains("ARANAN")) okumaBetigi = it.trim() } }
                catch (e: Exception) { kayit("Okuma betiği alınamadı, yerleşik betik kullanılacak") }
                val metin = gh.oku("data/ev_gorevler.json")
                val gorevler = if (metin == null) JSONArray()
                               else JSONObject(metin).optJSONArray("gorevler") ?: JSONArray()
                ana.post { sayfalariOku(gorevler, 0, JSONObject()) }
            } catch (e: Exception) {
                kayit("GitHub'a ulaşılamadı: ${e.message}")
                ana.post { bitir(JSONObject()) }
            }
        }
    }

    private val sayac = LinkedHashMap<String, Int>()

    private fun sayfalariOku(gorevler: JSONArray, i: Int, sonuc: JSONObject) {
        if (!calisiyor) return
        if (i == 0) {
            sayac.clear()
            kayit("Tur başladı: ${gorevler.length()} sayfa okunacak.")
        }
        if (i >= gorevler.length()) {
            bitir(sonuc)
            return
        }
        val g = gorevler.getJSONObject(i)
        val url = g.getString("url")
        val aranan = g.optJSONArray("aranan") ?: JSONArray()
        sayfaOku(url, aranan) { ham ->
            val okuma = JSONObject()
                .put("url", url)
                .put("ts", simdi())
                .put("passes", JSONArray().put(JSONObject().put("raw", ham)))
            sonuc.put(g.getString("id"), okuma)
            if (ham.has("hata")) kayit("${g.optString("magaza")}: ${ham.getString("hata")}")
            val id = g.getString("id")
            val tur = when {
                id.startsWith("ara|") || id.startsWith("kara|") -> "arama"
                id.startsWith("yon|") || id.startsWith("kaysf|") -> "karşılaştırma sitesi"
                else -> "fiyat"
            }
            sayac[tur] = (sayac[tur] ?: 0) + 1
            // Siteyi yormamak için sayfalar arasında birkaç saniye bekle
            ana.postDelayed({ sayfalariOku(gorevler, i + 1, sonuc) }, 4000L + (0..4000).random())
        }
    }

    private fun bitir(sonuc: JSONObject) {
        thread {
            try {
                if (sonuc.length() > 0) {
                    val doc = JSONObject()
                        .put("ajan", JSONObject().put("ts", simdi()).put("cihaz", "android ${Build.MODEL}")
                            .put("okunan", sonuc.length()))
                        .put("okumalar", sonuc)
                    gh.yaz("data/ev_okumalar.json", doc.toString(1), "telefon: ${sonuc.length()} okuma")
                }
                if (gh.kontrolSuruyor()) {
                    kayit("GitHub'da kontrol zaten sürüyor.")
                } else {
                    gh.kontrolBaslat()
                    kayit("GitHub'da fiyat kontrolü başlatıldı.")
                }
                kayit("Tur bitti: " + sayac.entries.joinToString(", ") { "${it.value} ${it.key}" } + " sayfası okundu.")
                sonTur = SimpleDateFormat("HH:mm", Locale("tr")).format(Date())
                ana.post { bildirimGuncelle("Son tur $sonTur · ${sonuc.length()} sayfa okundu") }
            } catch (e: Exception) {
                kayit("Sonuç gönderilemedi: ${e.message}")
                ana.post { bildirimGuncelle("Son turda hata: ${e.message?.take(60)}") }
            }
            ana.post { sonrakiTur() }
        }
    }

    // ------------------------------------------------------------------ sayfa okuma (WebView)

    @SuppressLint("SetJavaScriptEnabled")
    private fun webHazirla(): WebView {
        web?.let { return it }
        val w = WebView(applicationContext)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.loadsImagesAutomatically = false
        w.layout(0, 0, 1080, 2200)
        web = w
        return w
    }

    private fun betik(aranan: JSONArray): String {
        val govde = okumaBetigi
        return if (govde != null) "($govde)(${aranan})" else OKUMA_JS
    }

    private fun sayfaOku(url: String, aranan: JSONArray, sonra: (JSONObject) -> Unit) {
        val w = webHazirla()
        var bitti = false
        var httpHata: String? = null

        fun tamamla(sonuc: JSONObject) {
            if (bitti) return
            bitti = true
            w.stopLoading()
            sonra(sonuc)
        }

        val zamanAsimi = Runnable { tamamla(JSONObject().put("hata", "zaman aşımı")) }
        ana.postDelayed(zamanAsimi, 60_000L)

        w.webViewClient = object : WebViewClient() {
            override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, resp: WebResourceResponse) {
                if (r.isForMainFrame) httpHata = "HTTP ${resp.statusCode}"
            }

            override fun onReceivedSslError(v: WebView, h: SslErrorHandler, e: SslError) {
                h.cancel() // güvenli olmayan bağlantıyı kabul etme
                httpHata = "SSL hatası"
            }

            override fun onPageFinished(v: WebView, u: String) {
                if (bitti) return
                // Sayfa yüklensin, sonra aşağı kaydır (alttaki "diğer satıcılar" gibi bölümler
                // ancak kaydırınca yükleniyor), biraz daha bekle ve oku.
                ana.postDelayed({
                    if (bitti) return@postDelayed
                    v.evaluateJavascript("window.scrollTo(0, document.body.scrollHeight/2)", null)
                }, 3000L)
                ana.postDelayed({
                    if (bitti) return@postDelayed
                    v.evaluateJavascript("window.scrollTo(0, document.body.scrollHeight)", null)
                }, 5500L)
                ana.postDelayed({
                    if (bitti) return@postDelayed
                    v.evaluateJavascript(betik(aranan)) { sonuc ->
                        ana.removeCallbacks(zamanAsimi)
                        val ham = try {
                            JSONObject(JSONTokener(sonuc).nextValue() as String)
                        } catch (e: Exception) {
                            JSONObject().put("hata", "sayfa okunamadı")
                        }
                        httpHata?.let { ham.put("hata", it) }
                        tamamla(ham)
                    }
                }, 9000L)
            }
        }
        w.loadUrl(url)
    }

    private fun simdi(): String {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        f.timeZone = TimeZone.getTimeZone("Europe/Istanbul")
        return f.format(Date())
    }
}
