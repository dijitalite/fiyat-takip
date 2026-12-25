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
import com.dijitalite.fiyattakip.motor.Json
import com.dijitalite.fiyattakip.motor.Metin
import com.dijitalite.fiyattakip.motor.Obj
import com.dijitalite.fiyattakip.motor.asObj
import com.dijitalite.fiyattakip.motor.b
import com.dijitalite.fiyattakip.motor.obj
import com.dijitalite.fiyattakip.motor.s
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Arka planda çalışan takip servisi. Her şey telefonun içinde olur, hiçbir sunucuya ihtiyaç yoktur.
 *
 * Her turda:
 *  1. Motor, okunacak sayfaların listesini önem sırasıyla çıkarır (ürün başına en fazla 12 fiyat sayfası,
 *     pazaryeri ve web aramaları, karşılaştırma sitesi yönlendirmeleri).
 *  2. Sayfalar telefonun tarayıcı motoruyla (WebView) aynı anda 3'er 3'er okunur; aynı siteye hiçbir zaman
 *     aynı anda gidilmez. Fiyat sayfada belirdiği anda okunur; reklam/analiz istekleri engellenir.
 *  3. Her okuma anında değerlendirilir: fiyat, ürün eşleşmesi, stok. Fiyatı değişen sayfa aynı turda
 *     bir kez daha okunur (yeni fiyat iki okumada görülmeden geçerli sayılmaz).
 *  4. Fiyat hedefe inerse ya da ürünün en düşük fiyatı düşerse tam ekran, sesli uyarı verir.
 *  5. Tur sonunda karşılaştırma sitelerinden (akakçe) yeni mağazalar aranır.
 */
class TakipServisi : Service() {

    companion object {
        const val KANAL = "takip"
        const val TUR = "com.dijitalite.fiyattakip.TUR"
        const val YENILE = "com.dijitalite.fiyattakip.YENILE"
        const val HEDEF_KANAL = "hedef_fiyat_2"   // v4.2: uygulamanın kendi sesi kaldırıldı, telefonun seçtiğin sesi çalar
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
                while (gunluk.size > 80) gunluk.removeLast()
            }
        }

        fun gunlukMetni(): String = synchronized(gunluk) { gunluk.joinToString("\n") }

        fun baslat(ctx: Context) {
            val i = Intent(ctx, TakipServisi::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun yenile(ctx: Context) {
            val i = Intent(ctx, TakipServisi::class.java).setAction(YENILE)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun durdur(ctx: Context) {
            ctx.stopService(Intent(ctx, TakipServisi::class.java))
        }
    }

    private val ana = Handler(Looper.getMainLooper())
    private lateinit var ayar: Ayarlar
    private var kilit: PowerManager.WakeLock? = null
    private var calisiyor = false
    private var turSuruyor = false
    private var okumaBetigi: String? = null
    private var numaraBetigi: String? = null
    private var amazonBetigi: String? = null
    private var zorlaKesif = false
    private var varsayilanUA: String? = null
    private val MASAUSTU_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ayar = Ayarlar(this)
        kanalOlustur()
        val b = bildirim("Başlatılıyor…")
        if (Build.VERSION.SDK_INT >= 29) startForeground(BILDIRIM_NO, b, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(BILDIRIM_NO, b)
        amazonBetigi = try { assets.open("amazon.js").bufferedReader().use { it.readText() }.trim() } catch (e: Exception) { null }
        numaraBetigi = try { assets.open("numara.js").bufferedReader().use { it.readText() }.trim() } catch (e: Exception) { null }
        okumaBetigi = try { assets.open("okuma.js").bufferedReader().use { it.readText() }.trim() } catch (e: Exception) { null }
        kayit(if (ayar.calissin) "Servis başladı. Her ${ayar.aralikDk} dakikada bir tarama yapılacak." else "Tek seferlik tarama başladı.")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        calisiyor = true
        // Elle yenileme: bekleyen alarmı iptal edip turu hemen başlat; sonraki tur bu turdan
        // itibaren ayarlardaki aralık kadar sonra kurulur.
        if (intent?.action == YENILE && !turSuruyor) { alarmIptal(); zorlaKesif = true }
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
        MotorKap.calistir(this) { it.kaydet() }
        kayit("Servis durduruldu.")
        super.onDestroy()
    }

    // ------------------------------------------------------------------ bildirim

    private fun kanalOlustur() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(KANAL, "Fiyat takibi", NotificationManager.IMPORTANCE_LOW))
            hedefKanaliOlustur(this)
        }
    }

    private fun bildirim(metin: String): Notification {
        val ac = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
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

    // ------------------------------------------------------------------ zamanlama

    private fun alarmNiyeti(): PendingIntent {
        val i = Intent(this, TakipServisi::class.java).setAction(TUR)
        return PendingIntent.getService(this, 1, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun alarmIptal() {
        (getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(alarmNiyeti())
    }

    /** Bir sonraki turu Android'in alarm servisiyle kurar: telefon derin uykudayken de çalışır. */
    private fun sonrakiTur() {
        turSuruyor = false
        turSuruyorMu = false
        kilit?.let { if (it.isHeld) it.release() }
        if (!calisiyor) return
        if (!ayar.calissin) {
            // Takip kapalıyken elle başlatılan tek seferlik tarama: bitince servis durur
            stopSelf()
            return
        }
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val zaman = SystemClock.elapsedRealtime() + ayar.aralikDk * 60_000L
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, zaman, alarmNiyeti())
        } else {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, zaman, alarmNiyeti())
        }
    }

    // ------------------------------------------------------------------ tur

    private fun tur() {
        if (!calisiyor || turSuruyor) return
        turSuruyor = true
        turSuruyorMu = true
        turDurumu = "okunacak sayfalar hazırlanıyor"
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        kilit = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fiyattakip:tur").apply { acquire(90 * 60_000L) }
        bildirimGuncelle("Fiyatlar okunuyor…")
        val zorla = zorlaKesif; zorlaKesif = false
        MotorKap.calistir(this) { m ->
            // Önce karşılaştırma siteleri: bizden ucuz görünen sayfalar bu turda ilk okunur
            ana.post { turDurumu = "karşılaştırma siteleri denetleniyor" }
            try { m.kaynakKesfi(zorla) } catch (e: Exception) { kayit("Karşılaştırma siteleri okunamadı: ${e.message}") }
            val gorevler = try { m.gorevler() } catch (e: Exception) {
                kayit("Okunacak sayfalar hazırlanamadı: ${e.message}"); emptyList()
            }
            ana.post {
                turNo++
                kuyruk.clear(); kuyruk.addAll(gorevler)
                yapilan.clear(); sayac.clear(); okumaSayisi.clear(); okumaZamani.clear()
                okunanAlan.clear(); alanBos.clear(); isleniyor = 0
                toplam = gorevler.size
                turDurumu = "0/$toplam sayfa"
                if (gorevler.isEmpty()) kayit("Okunacak sayfa yok. Ürün eklemek için Ürünler ekranındaki + düğmesine bas.")
                else kayit("Tarama başladı: $toplam sayfa, aynı anda $ISCI sayfa okunuyor.")
                iscileriBaslat()
            }
        }
    }

    private val ISCI = 3                 // aynı anda okunan sayfa sayısı
    private val TUR_SINIRI = 3000        // bir turda en fazla okunacak farklı sayfa (telefon yükü önemsiz: tüm sayfalar okunur)
    private val TEKRAR_ARASI = 45_000L   // değişen fiyatın yeniden okunması için en az bekleme
    private val webler = arrayOfNulls<WebView>(ISCI)

    private val sayac = LinkedHashMap<String, Int>()
    private val kuyruk = ArrayList<Obj>()
    private val yapilan = HashSet<String>()
    private val okumaSayisi = HashMap<String, Int>()
    private val okumaZamani = HashMap<String, Long>()
    private val okunanAlan = HashSet<String>()           // şu an okunmakta olan siteler
    private val alanBos = HashMap<String, Long>()         // site -> şu zamandan sonra yeniden gidilebilir
    private var toplam = 0
    private var calisanIsci = 0
    private var isleniyor = 0                            // motorda değerlendirilmeyi bekleyen okuma
    private var turNo = 0

    private fun iscileriBaslat() {
        calisanIsci = ISCI
        val no = turNo
        for (s in 0 until ISCI) ana.postDelayed({ isle(s, no) }, s * 400L)
    }

    /** Sitenin kök alan adı (alt alan adları aynı site sayılır): urun.n11.com -> n11.com, www.x.com.tr -> x.com.tr */
    private fun alanKok(url: String): String {
        val h = alanAdi(url).lowercase().split('.')
        val n = if (h.size >= 3 && h[h.size - 1] == "tr" && h[h.size - 2] in setOf("com", "net", "org", "gen", "web", "biz", "info", "av", "bel")) 3 else 2
        return h.takeLast(n).joinToString(".")
    }

    private fun alanAdi(url: String): String = try {
        val h = java.net.URI(url).host ?: url
        h.removePrefix("www.").removePrefix("m.")
    } catch (e: Exception) { url }

    /** Görev bu turda (yeniden) okunabilir mi? Değişen fiyat ("tekrar") bir kez daha okunur. */
    private fun okunabilir(g: Obj): Boolean {
        val n = okumaSayisi[g.s("id")] ?: 0
        return n == 0 || (g.b("tekrar") && n == 1)
    }

    private fun isle(slot: Int, no: Int) {
        if (!calisiyor || no != turNo) return
        if (yapilan.size >= TUR_SINIRI) { isciBitti(no); return }
        val simdiMs = SystemClock.elapsedRealtime()
        var secilen: Obj? = null
        var enYakin = Long.MAX_VALUE
        val it = kuyruk.iterator()
        while (it.hasNext()) {
            val g = it.next()
            if (!okunabilir(g)) { it.remove(); continue }
            var hazir = simdiMs
            okumaZamani[g.s("id")]?.let { hazir = maxOf(hazir, it + TEKRAR_ARASI) }
            val alan = alanAdi(g.s("url"))
            hazir = maxOf(hazir, alanBos[alan] ?: 0L)
            if (alan !in okunanAlan && hazir <= simdiMs) { secilen = g; it.remove(); break }
            enYakin = minOf(enYakin, if (alan in okunanAlan) simdiMs + 300 else hazir)
        }
        val g = secilen
        if (g == null) {
            // Kuyruk boş ama değerlendirilmeyi bekleyen okuma var: doğrulama için yeniden okuma gelebilir
            if (kuyruk.isEmpty() && isleniyor == 0) { isciBitti(no); return }
            val bekle = if (kuyruk.isEmpty()) 500L else (enYakin - simdiMs).coerceIn(200L, 3000L)
            ana.postDelayed({ isle(slot, no) }, bekle)
            return
        }
        val id = g.s("id")
        val url = g.s("url")
        val alan = alanAdi(url)
        okunanAlan.add(alan)
        val aranan = (g["aranan"] as? List<*>)?.map { it.toString() } ?: emptyList()
        sayfaOku(slot, url, aranan, g.s("numara"), g.s("renk")) { ham ->
            okunanAlan.remove(alan)
            alanBos[alan] = SystemClock.elapsedRealtime() + (900L..1800L).random()
            if (no != turNo) return@sayfaOku
            yapilan.add(id)
            okumaSayisi[id] = (okumaSayisi[id] ?: 0) + 1
            okumaZamani[id] = SystemClock.elapsedRealtime()
            if (ham.s("hata").isNotEmpty()) kayit("${g.s("magaza")}: ${ham.s("hata")}")
            val tur = when {
                okumaSayisi[id]!! > 1 -> "doğrulama"
                id.startsWith("ara|") || id.startsWith("aran|") || id.startsWith("arak|") || id.startsWith("kara|") ||
                    id.startsWith("web|") || id.startsWith("bing|") -> "arama"
                id.startsWith("yon|") || id.startsWith("kaysf|") -> "karşılaştırma sitesi"
                else -> "fiyat"
            }
            sayac[tur] = (sayac[tur] ?: 0) + 1
            Tanilama.ekle(id, url, ham)
            toplam = maxOf(toplam, yapilan.size + kuyruk.size)
            turDurumu = "${yapilan.size}/$toplam sayfa"
            bildirimGuncelle("Okunuyor ${yapilan.size}/$toplam")
            degerlendir(no, g, ham)
            isle(slot, no)
        }
    }

    /** Okumayı motora verir; fiyatı değişmişse sayfa aynı turda doğrulama için yeniden sıraya girer. */
    private fun degerlendir(no: Int, g: Obj, ham: Obj) {
        isleniyor++
        val ts = Metin.saniye()
        val kaydetSirasi = yapilan.size % 10 == 0
        MotorKap.calistir(this) { m ->
            var tekrar = false
            try {
                tekrar = m.okumaIsle(g.s("id"), ts, ham)
                if (kaydetSirasi) m.kaydet()
            } catch (e: Exception) {
                kayit("Okuma değerlendirilemedi: ${e.message}")
            }
            ana.post {
                isleniyor--
                if (no == turNo && tekrar && (okumaSayisi[g.s("id")] ?: 0) == 1) {
                    kuyruk.add(0, LinkedHashMap(g).apply { put("tekrar", true) })
                    toplam = maxOf(toplam, yapilan.size + kuyruk.size)
                }
            }
        }
    }

    private fun isciBitti(no: Int) {
        if (no != turNo) return
        calisanIsci--
        if (calisanIsci <= 0) turSonu(no)
    }

    /** Tüm sayfalar okununca: sonuçları kaydeder, karşılaştırma sitelerinden yeni mağaza arar. */
    private fun turSonu(no: Int) {
        turDurumu = "sonuçlar kaydediliyor"
        val ozet = sayac.entries.joinToString(", ") { "${it.value} ${it.key}" }
        val adet = yapilan.size
        MotorKap.calistir(this) { m ->
            try { m.kaydet() } catch (e: Exception) { kayit("Kaydedilemedi: ${e.message}") }
            ana.post { turDurumu = "karşılaştırma sitelerinden mağaza aranıyor" }
            try { m.kaynakKesfi() } catch (e: Exception) { kayit("Mağaza keşfi yapılamadı: ${e.message}") }
            try { m.temizlik() } catch (e: Exception) { kayit("Temizlik yapılamadı: ${e.message}") }
            try { MotorKap.onbellekTemizle(this) } catch (e: Exception) { }
            try { m.kaydet() } catch (e: Exception) { kayit("Kaydedilemedi: ${e.message}") }
            if (m.hatalar.isNotEmpty()) {
                m.hatalar.takeLast(3).forEach { kayit("Atlanan hata: $it") }
                m.hatalar.clear()
            }
            Tanilama.turBitti(this)
            // Günde bir yeni sürüm denetimi: varsa indirilir, kurulum onayı bildirimle gelir
            if (System.currentTimeMillis() - ayar.sonGuncellemeDenetimi > 24 * 3_600_000L) {
                ayar.sonGuncellemeDenetimi = System.currentTimeMillis()
                try { Guncelleme.denetleVeKur(this) } catch (e: Exception) {}
            }
            ana.post {
                if (no != turNo) return@post
                kayit(if (adet > 0) "Tur bitti: $ozet sayfası okundu." else "Tur bitti.")
                sonTur = SimpleDateFormat("HH:mm", Locale("tr")).format(Date())
                bildirimGuncelle("Son tur $sonTur · $adet sayfa okundu")
                sonrakiTur()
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

    private fun betik(aranan: List<String>): String {
        val govde = okumaBetigi ?: return YEDEK_BETIK
        return "($govde)(${Json.yaz(aranan)})"
    }

    /** okuma.js yüklenemezse kullanılan sade betik */
    private val YEDEK_BETIK = """
        (function(){
          function q(s){return Array.prototype.slice.call(document.querySelectorAll(s));}
          var ld=q('script[type="application/ld+json"]').map(function(s){return s.textContent;});
          var mn=q('[data-test-id="merchant-name"]').map(function(e){return e.textContent.trim();});
          var mp=q('[data-test-id="price-current-price"]').map(function(e){return e.textContent.trim();});
          var t=document.body?document.body.innerText:'';
          var seen={}, links=[];
          q('a[href]').forEach(function(a){ var h=a.href; if(!h||seen[h]||links.length>=500) return; seen[h]=1;
            links.push([h,(a.innerText||a.title||'').replace(/\s+/g,' ').trim().slice(0,160)]); });
          return JSON.stringify({title:document.title, ld:ld, mn:mn, mp:mp, text:t.slice(0,30000), url:location.href, links:links});
        })()
    """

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
        "mc.yandex", "clarity.ms", "analytics.tiktok", "useinsider.com",
        "segmentify", "adform.net", "smartadserver", "rtbhouse", "onesignal.com", "newrelic.com", "nr-data.net",
    )

    private fun engellensinMi(r: WebResourceRequest): Boolean {
        if (r.isForMainFrame) return false
        val u = r.url.toString().lowercase(Locale.ROOT)
        val yol = u.substringBefore('?')
        if (yol.endsWith(".woff") || yol.endsWith(".woff2") || yol.endsWith(".ttf") || yol.endsWith(".otf")) return true
        val host = (r.url.host ?: "").lowercase(Locale.ROOT)
        return ENGELLI.any { host.contains(it) || u.contains(it) }
    }

    /** Numara/beden seçimi (assets/numara.js). */
    private fun numaraSecJs(numara: String, renk: String): String =
        "(${numaraBetigi ?: "(function(){return 'yok';})"})(${Json.yaz(numara)},${Json.yaz(renk)})"

    /** Numara seçildikten sonra: düğme seçili mi (1/0) */
    private fun numaraDogrulaJs(numara: String): String = """
        (function(N){try{
          function sade(x){return (x||'').replace(/\s+/g,'').replace(',','.').replace(/^(eu|tr)/i,'').toUpperCase();}
          var hedef=sade(N);
          function esit(t){ return sade(t).replace(/(EU|TR|NUMARA|NO|BEDEN)/g,'')===hedef; }
          var sel=document.querySelectorAll('select');
          for(var i=0;i<sel.length;i++){ var o=sel[i].options[sel[i].selectedIndex]; if(o&&esit(o.text)) return 1; }
          var lb=(document.body.innerText||'').replace(/\s+/g,' ').match(/(?:numaras[ıi]|numara|beden)\s*:\s*(\d{2}(?:[.,]5)?)(?!\d)/i);
          if(lb&&esit(lb[1])) return 1;
          var SECILI=/(^|[^a-z])(selected|active|checked|current|is-selected|isselected|chosen)([^a-z]|$)/i;
          var el=document.querySelectorAll('button,li,label,a,span,div,input,[role="radio"],[role="option"]');
          for(var k=0;k<el.length;k++){ var e=el[k]; if(e.children.length>2) continue;
            var t=(e.innerText||e.textContent||e.value||'').replace(/\s+/g,' ').trim(); if(!t||t.length>8||!esit(t)) continue;
            var n=e; for(var up=0;up<3&&n;up++,n=n.parentElement){
              if(n.getAttribute('aria-checked')==='true'||n.getAttribute('aria-selected')==='true'||n.getAttribute('aria-pressed')==='true'||n.checked) return 1;
              var c=String((n.className&&n.className.baseVal!==undefined)?n.className.baseVal:(n.className||''));
              if(SECILI.test(c)) return 1;
              var inp=n.querySelector&&n.querySelector('input:checked'); if(inp) return 1; } }
          return 0;
        }catch(x){return 0;}})(${Json.yaz(numara)})
    """

    private fun sayfaOku(slot: Int, url0: String, aranan: List<String>, numara: String = "", renk: String = "", sonra: (Obj) -> Unit) {
        // n11: her numaranın fiyatı adresteki numara= ile açılır
        val url = if (numara.isNotEmpty() && alanAdi(url0).contains("n11.com")) {
            val u = android.net.Uri.parse(url0)
            val b = u.buildUpon().clearQuery()
            for (k in u.queryParameterNames) if (k != "numara") for (v in u.getQueryParameters(k)) b.appendQueryParameter(k, v)
            b.appendQueryParameter("numara", numara).build().toString()
        } else url0
        val w = webHazirla(slot)
        var bitti = false
        var basladi = false
        var httpHata: String? = null

        fun tamamla(sonuc: Obj) {
            if (bitti) return
            bitti = true
            w.stopLoading()
            // Okunan belge istenen siteden değilse (önceki sayfa kalmış ya da başka siteye gidilmiş) okuma geçersizdir
            val okunan = sonuc.s("url")
            if (sonuc.s("hata").isEmpty() && okunan.startsWith("http") && alanKok(okunan) != alanKok(url)) {
                sonra(obj("hata" to "sayfa yüklenemedi (başka siteye gitti: ${alanAdi(okunan)})")); return
            }
            if (sonuc.s("hata").isEmpty() && okunan.isNotEmpty() && !okunan.startsWith("http")) {
                sonra(obj("hata" to "sayfa yüklenemedi")); return
            }
            sonra(sonuc)
        }

        val zamanAsimi = Runnable { tamamla(obj("hata" to "zaman aşımı")) }
        ana.postDelayed(zamanAsimi, 35_000L)

        var numaraSecim = ""
        var amazonHazir = false
        var numaraGidildi = false

        fun oku() {
            if (bitti) return
            // Amazon: satın al kutusunda fiyat yoksa önce tüm satıcı teklifleri yüklensin
            if (!amazonHazir && alanAdi(url).contains("amazon.")) {
                amazonHazir = true
                w.evaluateJavascript("(${amazonBetigi ?: "(function(){return 'tamam';})"})()") { r ->
                    if ((r ?: "").trim('"') == "aod") {
                        ana.removeCallbacks(zamanAsimi); ana.postDelayed(zamanAsimi, 25_000L)
                        ana.postDelayed({ oku() }, 4500L)
                    } else oku()
                }
                return
            }
            w.evaluateJavascript(betik(aranan)) { sonuc ->
                ana.removeCallbacks(zamanAsimi)
                val ham: Obj = try {
                    // evaluateJavascript sonucu JSON biçiminde bir metindir; içindeki metin de JSON'dur
                    (Json.oku(Json.oku(sonuc) as String)).asObj() ?: obj("hata" to "sayfa okunamadı")
                } catch (e: Exception) {
                    obj("hata" to "sayfa okunamadı")
                }
                httpHata?.let { ham["hata"] = it }
                if (numaraSecim.isNotEmpty()) ham["numara_secim"] = numaraSecim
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
                    ana.postDelayed({
                        if (numara.isEmpty() || bitti) { oku(); return@postDelayed }
                        // Numaralı ürün: önce numarayı seç (ya da numaranın sayfasına git), sonra oku
                        w.evaluateJavascript(numaraSecJs(numara, renk)) { r ->
                            val sonuc = (r ?: "").trim('"')
                            when {
                                sonuc == "gidildi" && !numaraGidildi -> {
                                    // Numaranın kendi sayfası açılıyor: yüklenince bu adım bir kez daha çalışır
                                    numaraGidildi = true; basladi = false
                                    ana.removeCallbacks(zamanAsimi); ana.postDelayed(zamanAsimi, 35_000L)
                                }
                                sonuc == "aod" -> {
                                    numaraSecim = if (numaraGidildi) "sayfa" else "sayfa"
                                    ana.removeCallbacks(zamanAsimi); ana.postDelayed(zamanAsimi, 25_000L)
                                    ana.postDelayed({ oku() }, 4000L)
                                }
                                sonuc == "tiklandi" -> {
                                    numaraSecim = "tiklandi"
                                    ana.removeCallbacks(zamanAsimi); ana.postDelayed(zamanAsimi, 20_000L)
                                    ana.postDelayed({
                                        w.evaluateJavascript(numaraDogrulaJs(numara)) { v ->
                                            if ((v ?: "").trim('"') != "1") numaraSecim = "secilemedi"
                                            oku()
                                        }
                                    }, 3000L)
                                }
                                else -> {
                                    numaraSecim = when {
                                        numaraGidildi && (sonuc == "sayfa" || sonuc == "yok" || sonuc == "gidildi") -> "sayfa"
                                        else -> sonuc
                                    }
                                    oku()
                                }
                            }
                        }
                    }, 1100L)
                } else {
                    ana.postDelayed({ hazirMi(bas) }, 350L)
                }
            }
        }

        // Amazon: masaüstü sayfası (numara listesi ve numara sayfaları masaüstünde belgelenmiş, kararlı yapıda)
        val amazon = alanAdi(url).contains("amazon.")
        if (varsayilanUA == null) varsayilanUA = w.settings.userAgentString
        w.settings.userAgentString = if (amazon) MASAUSTU_UA else varsayilanUA
        w.settings.useWideViewPort = amazon
        w.settings.loadWithOverviewMode = amazon
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                if (engellensinMi(r)) WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0))) else null

            override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, resp: WebResourceResponse) {
                if (r.isForMainFrame) httpHata = "HTTP ${resp.statusCode}"
            }

            override fun onReceivedSslError(v: WebView, h: SslErrorHandler, e: SslError) {
                h.cancel() // güvenli olmayan bağlantıyı kabul etme
                httpHata = "SSL hatası"
            }

            override fun onPageFinished(v: WebView, u: String) {
                if (bitti || basladi) return
                // Önceki sayfanın geç gelen olayları ve boş sayfa sayılmaz: okuma yalnızca istenen sitenin sayfası yüklenince başlar
                if (!u.startsWith("http") || alanKok(u) != alanKok(url)) return
                basladi = true
                hazirMi(SystemClock.elapsedRealtime())
            }
        }
        // Önce belgeyi boşalt: bir önceki sayfanın içeriği bu okumaya karışamaz
        w.stopLoading()
        w.loadUrl("about:blank")
        w.loadUrl(url)
    }
}
