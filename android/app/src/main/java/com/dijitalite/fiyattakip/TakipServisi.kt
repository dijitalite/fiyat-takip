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
 *     Aynı anda 3 sayfa okunur (aynı siteye hiçbir zaman aynı anda gidilmez); fiyat sayfada
 *     belirdiği anda okunur; reklam/analiz istekleri engellenir.
 *  3. Okumaları GitHub'a yazar (data/ev_okumalar.json). Fiyatı değişen sayfa aynı turda
 *     yeniden okunur; böylece doğrulanmış uyarı bir tur beklemeden gelir.
 *  4. GitHub'daki fiyat kontrolünü başlatır; uyarıyı Telegram'a oradan gelir.
 */
class TakipServisi : Service() {

    companion object {
        const val KANAL = "takip"
        const val TUR = "com.dijitalite.fiyattakip.TUR"
        const val YENILE = "com.dijitalite.fiyattakip.YENILE"
        const val HEDEF_KANAL = "hedef_fiyat"
        const val BILDIRIM_NO = 7
        private val gunluk = ArrayDeque<String>()
        var sonTur: String = "henüz yok"
        /** Ekranda gösterilen tarama durumu */
        @Volatile var turSuruyorMu = false
        @Volatile var turDurumu: String = ""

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
        // Elle yenileme: bekleyen alarmı iptal edip turu hemen başlat; sonraki tur bu turdan
        // itibaren ayarlardaki aralık kadar sonra kurulur.
        if (intent?.action == YENILE && !turSuruyor) alarmIptal()
        // İlk başlatma, elle yenileme ya da alarmın tetiklediği tur
        if (!turSuruyor) ana.post { tur() }
        return START_STICKY
    }

    override fun onDestroy() {
        calisiyor = false
        turSuruyorMu = false
        alarmIptal()
        ana.removeCallbacksAndMessages(null)
        for (k in webler.indices) { webler[k]?.destroy(); webler[k] = null }
        kilit?.let { if (it.isHeld) it.release() }
        kayit("Servis durduruldu.")
        super.onDestroy()
    }

    // ------------------------------------------------------------------ bildirim

    private fun kanalOlustur() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            val k = NotificationChannel(KANAL, "Fiyat takibi", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(k)
            hedefKanaliOlustur(this)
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

    /** data/ozet.json'a bakar ve Telegram ile aynı kuralla uyarır (ses + tam ekran):
     *  - Hedef fiyatı olan ürün: en düşük fiyat hedefe ya da altına indiğinde; hedefin altında
     *    %1'den fazla daha düşerse yine. Hedefin üstüne çıkınca sıfırlanır.
     *  - Hedefi olmayan ürün: en düşük fiyat bir öncekinden %0,5'ten fazla düştüğünde. */
    @Synchronized
    private fun fiyatKontrol() {
        try {
            val metin = gh.oku("data/ozet.json") ?: return
            val urunler = JSONObject(metin).optJSONArray("urunler") ?: return
            val sp = getSharedPreferences("hedef_bildirim", Context.MODE_PRIVATE)
            val son = getSharedPreferences("son_en_dusuk", Context.MODE_PRIVATE)
            for (i in 0 until urunler.length()) {
                val u = urunler.getJSONObject(i)
                val kod = u.optString("kod")
                if (u.isNull("en_dusuk")) continue
                val fiyat = u.optDouble("en_dusuk")
                val eski = son.getFloat(kod, -1f).toDouble()
                son.edit().putFloat(kod, fiyat.toFloat()).apply()
                val hedef = if (u.isNull("hedef")) null else u.optDouble("hedef")
                var neden: String? = null
                if (hedef != null) {
                    val onceki = sp.getFloat(kod, -1f).toDouble()
                    if (fiyat > hedef) { if (onceki > 0) sp.edit().remove(kod).apply(); continue }
                    if (onceki > 0 && fiyat >= onceki * 0.99) continue
                    sp.edit().putFloat(kod, fiyat.toFloat()).apply()
                    neden = "HEDEF FİYATA İNDİ"
                } else {
                    if (eski <= 0 || fiyat >= eski * 0.995) continue
                    neden = "FİYAT DÜŞTÜ"
                }
                val mg = u.optJSONArray("magazalar")
                var url = ""
                if (mg != null) for (j in 0 until mg.length()) mg.getJSONObject(j).let { if (it.optBoolean("en_ucuz")) url = it.optString("url") }
                val onceFiyat = if (eski > 0) eski else (u.optJSONObject("gecmis")?.optDouble("ilk") ?: Double.NaN)
                FiyatAlarmi.cal(this, kod, neden!!, u.optString("ad"), fiyat, onceFiyat, hedef,
                    u.optString("en_dusuk_magaza"), url)
                kayit("$neden: ${u.optString("ad")} " + String.format(Locale("tr"), "%,.2f TL", fiyat))
            }
        } catch (e: Exception) {
            kayit("Fiyat kontrolü yapılamadı: ${e.message}")
        }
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
        turSuruyorMu = false
        if (!calisiyor) return
        if (!ayar.calissin) {
            // Takip kapalıyken elle başlatılan tek seferlik tarama: bitince servis durur
            kilit?.let { if (it.isHeld) it.release() }
            stopSelf()
            return
        }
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
        turSuruyorMu = true
        turDurumu = "görevler alınıyor"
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
                val gorevler = gorevleriAl()
                ana.post {
                    turNo++
                    kuyruk.clear(); kuyruk.addAll(gorevler)
                    yapilan.clear(); sayac.clear(); okumaSayisi.clear(); okumaZamani.clear()
                    okunanAlan.clear(); alanBos.clear()
                    turSonuc = JSONObject()
                    okunanSayfa = 0; gonderilen = 0; ekTurYapildi = false
                    toplam = gorevler.size
                    turDurumu = "0/$toplam sayfa"
                    kayit("Tur başladı: $toplam sayfa, aynı anda $ISCI sayfa okunacak.")
                    iscileriBaslat()
                }
            } catch (e: Exception) {
                kayit("GitHub'a ulaşılamadı: ${e.message}")
                ana.post { turSonu(turNo) }
            }
        }
    }

    // ------------------------------------------------------------------ paralel okuma

    private val ISCI = 3                 // aynı anda okunan sayfa sayısı
    private val PARCA = 10               // bu kadar okumada bir sonuçlar gönderilir
    private val TUR_SINIRI = 200         // bir turda en fazla okunacak farklı sayfa
    private val TEKRAR_ARASI = 45_000L   // değişen fiyatın yeniden okunması için en az bekleme
    private val webler = arrayOfNulls<WebView>(ISCI)

    private val sayac = LinkedHashMap<String, Int>()
    private val kuyruk = ArrayList<JSONObject>()
    private val yapilan = HashSet<String>()
    private val okumaSayisi = HashMap<String, Int>()
    private val okumaZamani = HashMap<String, Long>()
    private val okunanAlan = HashSet<String>()           // şu an okunmakta olan siteler
    private val alanBos = HashMap<String, Long>()         // site -> şu zamandan sonra yeniden gidilebilir
    private var turSonuc = JSONObject()
    private var toplam = 0
    private var okunanSayfa = 0
    private var gonderilen = 0
    private var gonderimSuruyor = false
    private var calisanIsci = 0
    private var turNo = 0
    private var ekTurYapildi = false

    private fun iscileriBaslat() {
        calisanIsci = ISCI
        val no = turNo
        for (s in 0 until ISCI) ana.postDelayed({ isle(s, no) }, s * 400L)
    }

    private fun alanAdi(url: String): String = try {
        val h = java.net.URI(url).host ?: url
        h.removePrefix("www.").removePrefix("m.")
    } catch (e: Exception) { url }

    /** Görev bu turda (yeniden) okunabilir mi? Değişen fiyat ("tekrar") bir kez daha okunur. */
    private fun okunabilir(g: JSONObject): Boolean {
        val id = g.optString("id")
        val n = okumaSayisi[id] ?: 0
        return n == 0 || (g.optBoolean("tekrar") && n == 1)
    }

    private fun isle(slot: Int, no: Int) {
        if (!calisiyor || no != turNo) return
        if (yapilan.size >= TUR_SINIRI) { isciBitti(no); return }
        val simdiMs = SystemClock.elapsedRealtime()
        var secilen: JSONObject? = null
        var enYakin = Long.MAX_VALUE
        val it = kuyruk.iterator()
        while (it.hasNext()) {
            val g = it.next()
            if (!okunabilir(g)) { it.remove(); continue }
            val id = g.optString("id")
            var hazir = simdiMs
            // Aynı turda ikinci okuma: sunucunun ilk okumayı işlemesine zaman tanı
            okumaZamani[id]?.let { hazir = maxOf(hazir, it + TEKRAR_ARASI) }
            val alan = alanAdi(g.optString("url"))
            hazir = maxOf(hazir, alanBos[alan] ?: 0L)
            if (alan !in okunanAlan && hazir <= simdiMs) { secilen = g; it.remove(); break }
            enYakin = minOf(enYakin, if (alan in okunanAlan) simdiMs + 300 else hazir)
        }
        val g = secilen
        if (g == null) {
            if (kuyruk.isEmpty()) { isciBitti(no); return }
            ana.postDelayed({ isle(slot, no) }, (enYakin - simdiMs).coerceIn(200L, 3000L))
            return
        }
        val id = g.getString("id")
        val url = g.getString("url")
        val alan = alanAdi(url)
        okunanAlan.add(alan)
        sayfaOku(slot, url, g.optJSONArray("aranan") ?: JSONArray()) { ham ->
            okunanAlan.remove(alan)
            // Aynı siteye arka arkaya gidilirken kısa ara (farklı sitelere geçerken beklenmez)
            alanBos[alan] = SystemClock.elapsedRealtime() + (900L..1800L).random()
            if (no != turNo) return@sayfaOku
            turSonuc.put(id, JSONObject().put("url", url).put("ts", simdi())
                .put("passes", JSONArray().put(JSONObject().put("raw", ham))))
            yapilan.add(id)
            okumaSayisi[id] = (okumaSayisi[id] ?: 0) + 1
            okumaZamani[id] = SystemClock.elapsedRealtime()
            okunanSayfa++
            if (ham.has("hata")) kayit("${g.optString("magaza")}: ${ham.getString("hata")}")
            val tur = when {
                okumaSayisi[id]!! > 1 -> "doğrulama"
                id.startsWith("ara|") || id.startsWith("kara|") || id.startsWith("web|") || id.startsWith("bing|") -> "arama"
                id.startsWith("yon|") || id.startsWith("kaysf|") -> "karşılaştırma sitesi"
                else -> "fiyat"
            }
            sayac[tur] = (sayac[tur] ?: 0) + 1
            toplam = maxOf(toplam, yapilan.size + kuyruk.size)
            turDurumu = "${yapilan.size}/$toplam sayfa"
            bildirimGuncelle("Okunuyor ${yapilan.size}/$toplam")
            if (okunanSayfa - gonderilen >= PARCA) araGonder(no)
            isle(slot, no)
        }
    }

    private fun isciBitti(no: Int) {
        if (no != turNo) return
        calisanIsci--
        if (calisanIsci <= 0) turSonu(no)
    }

    /** GitHub'daki güncel görev listesi (önem sırasıyla). */
    private fun gorevleriAl(): List<JSONObject> {
        val metin = gh.oku("data/ev_gorevler.json") ?: return emptyList()
        val a = JSONObject(metin).optJSONArray("gorevler") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }
    }

    /** Tur sürerken o ana kadarki sonuçları gönderir ve görev listesini yeniler. Okuma durmaz:
     *  diğer sayfalar okunmaya devam eder. Yeni liste, sunucunun işlediği önceki gönderimlere göre
     *  "tekrar" (fiyatı değişmiş, yeniden okunacak) sayfaları da içerir. */
    private fun araGonder(no: Int) {
        if (gonderimSuruyor) return
        gonderimSuruyor = true
        gonderilen = okunanSayfa
        val metin = belge(turSonuc)
        val adet = turSonuc.length()
        thread {
            try {
                gh.yaz("data/ev_okumalar.json", metin, "telefon: $adet okuma (tur sürüyor)")
                gh.kontrolBaslat()
                ozetBekleVeKontrolEt(JSONObject(metin).getJSONObject("ajan").getString("ts"))
                kayit("$adet sayfa okundu, sonuçlar gönderildi.")
                val yeni = gorevleriAl()
                ana.post {
                    gonderimSuruyor = false
                    if (no == turNo && calisanIsci > 0) {
                        kuyruk.clear()
                        kuyruk.addAll(yeni.filter { okunabilir(it) })
                        toplam = yapilan.size + kuyruk.size
                    }
                }
            } catch (e: Exception) {
                kayit("Ara sonuç gönderilemedi: ${e.message}")
                ana.post { gonderimSuruyor = false }
            }
        }
    }

    /** Arka planda: sunucu bu gönderimi işleyip özeti yazınca fiyatları kontrol eder (sabit bekleme yok). */
    private fun ozetBekleVeKontrolEt(ts: String) {
        thread { if (ozetiBekle(ts, 240_000L)) fiyatKontrol() }
    }

    /** data/ozet.json, verilen telefon gönderimini (ts) işlemiş olana kadar bekler. */
    private fun ozetiBekle(ts: String, enFazlaMs: Long): Boolean {
        val son = SystemClock.elapsedRealtime() + enFazlaMs
        Thread.sleep(20_000L)
        while (SystemClock.elapsedRealtime() < son) {
            try {
                val o = gh.oku("data/ozet.json")?.let { JSONObject(it) }
                val islenen = o?.optString("ev_ts") ?: ""
                if (islenen.isNotEmpty() && islenen >= ts) return true
            } catch (e: Exception) {}
            Thread.sleep(12_000L)
        }
        return false
    }

    private fun belge(sonuc: JSONObject): String = JSONObject()
        .put("ajan", JSONObject().put("ts", simdi()).put("cihaz", "android ${Build.MODEL}").put("okunan", sonuc.length()))
        .put("okumalar", sonuc).toString(1)

    /** Tüm sayfalar okununca: sonuçları gönderir, sunucunun işlemesini bekler; fiyatı değişen
     *  sayfa varsa onları bir kez daha okur (doğrulama aynı turda biter, uyarı bir tur erken gelir). */
    private fun turSonu(no: Int) {
        turDurumu = "okuma bitti, sunucu fiyatları işliyor"
        val metin = if (turSonuc.length() > 0) belge(turSonuc) else null
        val adet = turSonuc.length()
        thread {
            var ekOkuma: List<JSONObject> = emptyList()
            try {
                var bekle = 0
                while (gonderimSuruyor && bekle++ < 60) Thread.sleep(1000L)
                if (metin != null) gh.yaz("data/ev_okumalar.json", metin, "telefon: $adet okuma")
                gh.kontrolBaslat()
                if (metin != null && ozetiBekle(JSONObject(metin).getJSONObject("ajan").getString("ts"), 300_000L)) {
                    fiyatKontrol()
                    if (!ekTurYapildi) ekOkuma = gorevleriAl().filter { it.optBoolean("tekrar") && (okumaSayisi[it.optString("id")] ?: 0) == 1 }
                }
            } catch (e: Exception) {
                kayit("Sonuç gönderilemedi: ${e.message}")
                ana.post { bildirimGuncelle("Son turda hata: ${e.message?.take(60)}") }
            }
            ana.post {
                if (ekOkuma.isNotEmpty() && no == turNo && calisiyor) {
                    ekTurYapildi = true
                    kayit("${ekOkuma.size} sayfada fiyat değişti; doğrulamak için yeniden okunuyor.")
                    kuyruk.clear(); kuyruk.addAll(ekOkuma)
                    toplam = yapilan.size + kuyruk.size
                    turDurumu = "değişen fiyatlar doğrulanıyor"
                    iscileriBaslat()
                } else {
                    kayit("Tur bitti: " + sayac.entries.joinToString(", ") { "${it.value} ${it.key}" } + " sayfası okundu.")
                    sonTur = SimpleDateFormat("HH:mm", Locale("tr")).format(Date())
                    bildirimGuncelle("Son tur $sonTur · ${yapilan.size} sayfa okundu")
                    sonrakiTur()
                }
            }
        }
    }

    // ------------------------------------------------------------------ sayfa okuma (WebView)

    @SuppressLint("SetJavaScriptEnabled")
    private fun webHazirla(slot: Int): WebView {
        webler[slot]?.let { return it }
        val w = WebView(applicationContext)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.loadsImagesAutomatically = false
        w.settings.blockNetworkImage = true
        w.layout(0, 0, 1080, 2200)
        webler[slot] = w
        return w
    }

    private fun betik(aranan: JSONArray): String {
        val govde = okumaBetigi
        return if (govde != null) "($govde)(${aranan})" else OKUMA_JS
    }

    /** Fiyatın ya da arama sonuçlarının sayfada belirip belirmediği (1/0). */
    private val HAZIR_JS = """
        (function(){try{
          var ld=document.querySelectorAll('script[type="application/ld+json"]');
          for(var i=0;i<ld.length;i++){ if(/"price"\s*:/.test(ld[i].textContent)) return 1; }
          if(document.querySelector('[itemprop="price"],[data-test-id="price-current-price"],[data-test-id="default-price"],meta[property="product:price:amount"]')) return 1;
          var t=document.body?document.body.innerText:'';
          if(t.length>2000 && /\d[\d.]*,\d{2}\s*(TL|₺)/.test(t)) return 1;
          if(document.readyState=='complete' && document.querySelectorAll('a[href]').length>80) return 1;
          return 0;
        }catch(e){return 0;}})()
    """

    /** Reklam, analiz ve yazı tipi istekleri: sayfayı yavaşlatır, fiyat için gereksiz. */
    private val ENGELLI = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com",
        "googletagmanager.com", "adservice.google", "facebook.net", "facebook.com/tr", "connect.facebook",
        "hotjar.com", "criteo.com", "criteo.net", "taboola.com", "outbrain.com", "yandex.ru/metrika",
        "mc.yandex", "clarity.ms", "tiktok.com", "analytics.tiktok", "insider", "useinsider.com",
        "segmentify", "adform.net", "smartadserver", "rtbhouse", "onesignal.com", "newrelic.com", "nr-data.net",
    )
    private val BOS = { WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0))) }

    private fun engellensinMi(r: WebResourceRequest): Boolean {
        if (r.isForMainFrame) return false
        val u = r.url.toString().lowercase(Locale.ROOT)
        if (u.substringBefore('?').let { it.endsWith(".woff") || it.endsWith(".woff2") || it.endsWith(".ttf") || it.endsWith(".otf") }) return true
        val host = (r.url.host ?: "").lowercase(Locale.ROOT)
        return ENGELLI.any { host.contains(it) || u.contains(it) }
    }

    private fun sayfaOku(slot: Int, url: String, aranan: JSONArray, sonra: (JSONObject) -> Unit) {
        val w = webHazirla(slot)
        var bitti = false
        var basladi = false
        var httpHata: String? = null

        fun tamamla(sonuc: JSONObject) {
            if (bitti) return
            bitti = true
            w.stopLoading()
            sonra(sonuc)
        }

        val zamanAsimi = Runnable { tamamla(JSONObject().put("hata", "zaman aşımı")) }
        ana.postDelayed(zamanAsimi, 35_000L)

        fun oku() {
            if (bitti) return
            w.evaluateJavascript(betik(aranan)) { sonuc ->
                ana.removeCallbacks(zamanAsimi)
                val ham = try {
                    JSONObject(JSONTokener(sonuc).nextValue() as String)
                } catch (e: Exception) {
                    JSONObject().put("hata", "sayfa okunamadı")
                }
                httpHata?.let { ham.put("hata", it) }
                tamamla(ham)
            }
        }

        // Fiyat (ya da arama sonuçları) belirdiği anda oku; en fazla 4,5 sn bekle. Okumadan önce
        // sayfayı aşağı kaydır: "diğer satıcılar" gibi bölümler ancak kaydırınca yükleniyor.
        fun hazirMi(bas: Long) {
            if (bitti) return
            w.evaluateJavascript(HAZIR_JS) { r ->
                if (bitti) return@evaluateJavascript
                val gecen = SystemClock.elapsedRealtime() - bas
                if ((r?.contains("1") == true && gecen >= 700) || gecen >= 4500) {
                    w.evaluateJavascript("window.scrollTo(0, document.body.scrollHeight/2)", null)
                    ana.postDelayed({ if (!bitti) w.evaluateJavascript("window.scrollTo(0, document.body.scrollHeight)", null) }, 450L)
                    ana.postDelayed({ oku() }, 1100L)
                } else {
                    ana.postDelayed({ hazirMi(bas) }, 350L)
                }
            }
        }

        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                if (engellensinMi(r)) BOS() else null

            override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, resp: WebResourceResponse) {
                if (r.isForMainFrame) httpHata = "HTTP ${resp.statusCode}"
            }

            override fun onReceivedSslError(v: WebView, h: SslErrorHandler, e: SslError) {
                h.cancel() // güvenli olmayan bağlantıyı kabul etme
                httpHata = "SSL hatası"
            }

            override fun onPageFinished(v: WebView, u: String) {
                if (bitti || basladi) return
                basladi = true
                hazirMi(SystemClock.elapsedRealtime())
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
