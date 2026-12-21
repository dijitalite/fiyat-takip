package com.dijitalite.fiyattakip

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale
import kotlin.concurrent.thread

/** Tek ekranlı kontrol paneli: bağlantı ayarları, başlat/durdur, son işlemler. */
class MainActivity : Activity() {

    private val BG = Color.parseColor("#1C1D20")
    private val CARD = Color.parseColor("#26282C")
    private val CARD2 = Color.parseColor("#2F3237")
    private val LINE = Color.parseColor("#3A3D43")
    private val TEXT = Color.parseColor("#E9E9EA")
    private val MUTED = Color.parseColor("#9A9CA3")
    private val ORANGE = Color.parseColor("#FF8A1F")

    private lateinit var ayar: Ayarlar
    private lateinit var durum: TextView
    private lateinit var gunluk: TextView
    private lateinit var dugme: Button
    private val h = Handler(Looper.getMainLooper())

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun yuvarlak(renk: Int, kenar: Int? = null, r: Int = 14) = GradientDrawable().apply {
        setColor(renk)
        cornerRadius = dp(r).toFloat()
        kenar?.let { setStroke(dp(1), it) }
    }

    private fun etiket(t: String, boyut: Float = 13f, renk: Int = MUTED, kalin: Boolean = false) =
        TextView(this).apply {
            text = t; textSize = boyut; setTextColor(renk)
            if (kalin) typeface = Typeface.DEFAULT_BOLD
        }

    private fun kutu(deger: String, gizli: Boolean = false, sayi: Boolean = false) = EditText(this).apply {
        setText(deger); setTextColor(TEXT); textSize = 15f
        background = yuvarlak(CARD2, LINE, 10)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        inputType = when {
            gizli -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            sayi -> InputType.TYPE_CLASS_NUMBER
            else -> InputType.TYPE_CLASS_TEXT
        }
    }

    private fun kart(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = yuvarlak(CARD)
        setPadding(dp(16), dp(14), dp(16), dp(16))
    }

    private fun LinearLayout.ekle(v: android.view.View, ust: Int = 8) {
        addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(ust) })
    }

    private lateinit var kok: android.widget.FrameLayout
    private lateinit var sayfaKap: android.widget.FrameLayout
    private lateinit var baslikYazi: TextView
    private lateinit var noktalar: TextView
    private lateinit var ekleDugme: TextView
    private var sayfa = 0                     // 0: Ürünler, 1: Ayarlar
    private var detay: android.view.View? = null
    private var fiyatGorunumu: android.view.View? = null
    private var ayarGorunumu: android.view.View? = null
    private lateinit var jest: android.view.GestureDetector

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ayar = Ayarlar(this)
        window.statusBarColor = BG
        window.navigationBarColor = BG

        kok = android.widget.FrameLayout(this).apply { setBackgroundColor(BG) }
        val sutun = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val baslik = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(6))
        }
        baslikYazi = etiket("Ürünler", 24f, TEXT, true)
        baslik.addView(baslikYazi, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        noktalar = etiket("", 18f, ORANGE).apply {
            setOnClickListener { sayfaGit(1 - sayfa) }
            setPadding(dp(8), dp(4), dp(4), dp(4))
        }
        baslik.addView(noktalar)
        sutun.addView(baslik)
        val surum = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        sutun.addView(etiket("sağa-sola kaydırarak Ürünler ↔ Ayarlar  ·  sürüm $surum", 11f).apply {
            setPadding(dp(18), 0, dp(18), dp(8))
        })
        guncellemeSerit = etiket("", 13f, BG, true).apply {
            background = yuvarlak(ORANGE, null, 10)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            visibility = android.view.View.GONE
        }
        sutun.addView(guncellemeSerit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(14), 0, dp(14), dp(8))
        })
        sayfaKap = android.widget.FrameLayout(this)
        sutun.addView(sayfaKap, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        kok.addView(sutun)

        // Yeni ürün: sağ altta yuvarlak turuncu + düğmesi
        ekleDugme = TextView(this).apply {
            text = "+"; textSize = 30f; setTextColor(BG); gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ORANGE) }
            elevation = dp(6).toFloat()
            setOnClickListener { urunDuzenle(null) }
        }
        kok.addView(ekleDugme, android.widget.FrameLayout.LayoutParams(dp(60), dp(60),
            Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(22), dp(26)) })
        setContentView(kok)

        jest = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, vx: Float, vy: Float): Boolean {
                val dx = e2.x - (e1?.x ?: e2.x); val dy = e2.y - (e1?.y ?: e2.y)
                if (Math.abs(dx) < dp(70) || Math.abs(dx) < Math.abs(dy) * 1.6f) return false
                if (detay != null) { if (dx > 0) detayKapat(); return true }
                if (dx < 0 && sayfa == 0) { sayfaGit(1); return true }
                if (dx > 0 && sayfa == 1) { sayfaGit(0); return true }
                return false
            }
        })

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        sayfaGit(0, animasyon = false)
        ilkAcilis()
    }

    private lateinit var guncellemeSerit: TextView

    /** Uygulama açılınca: eski sistemden veri aktarımı (bir kez), takibin çalıştığından emin olma,
     *  yeni sürüm denetimi (12 saatte bir). */
    private fun ilkAcilis() {
        if (ayar.eskiSistemVar && !ayar.aktarimYapildi && !MotorKap.veriVar(this)) {
            fiyatDurum.text = "Eski sistemdeki ürünlerin, mağazaların ve fiyat geçmişin bu telefona aktarılıyor…"
            thread {
                try {
                    val n = EskiSistem.aktar(this)
                    runOnUiThread {
                        Toast.makeText(this, "$n ürün, bütün mağazaları ve fiyat geçmişiyle aktarıldı.", Toast.LENGTH_LONG).show()
                        fiyatlariYukle()
                    }
                } catch (e: Exception) {
                    runOnUiThread { fiyatDurum.text = "Eski veriler aktarılamadı: ${e.message}. Ayarlar'dan yeniden deneyebilirsin." }
                }
            }
        }
        if (ayar.calissin && !TakipServisi.turSuruyorMu && !servisCalisiyor()) TakipServisi.baslat(this)
        if (System.currentTimeMillis() - ayar.sonGuncellemeDenetimi > 12 * 3_600_000L) guncellemeDenetle(sessiz = true)
    }

    @Suppress("DEPRECATION")
    private fun servisCalisiyor(): Boolean = try {
        (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).getRunningServices(50)
            .any { it.service.className == TakipServisi::class.java.name }
    } catch (e: Exception) { false }

    private fun guncellemeDenetle(sessiz: Boolean) {
        thread {
            val s = Guncelleme.denetle(this)
            ayar.sonGuncellemeDenetimi = System.currentTimeMillis()
            runOnUiThread {
                if (s != null) {
                    guncellemeSerit.text = "Yeni sürüm var (${s.ad}). İndirmek için dokun."
                    guncellemeSerit.visibility = android.view.View.VISIBLE
                    guncellemeSerit.setOnClickListener {
                        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.indir))) } catch (e: Exception) {}
                    }
                } else if (!sessiz) Toast.makeText(this, "Uygulama güncel.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (!pencereAcik && !Izgara.surukleniyor) jest.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            detay != null -> detayKapat()
            sayfa == 1 -> sayfaGit(0)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private fun kaydirma(icerikV: android.view.View) = ScrollView(this).apply {
        isFillViewport = true
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(100))
            addView(icerikV)
        })
    }

    private fun sayfaGit(n: Int, animasyon: Boolean = true) {
        val eski = sayfaKap.getChildAt(0)
        val yeni = if (n == 0) (fiyatGorunumu ?: CekYenile(this, kaydirma(fiyatlarKur()), ORANGE, CARD) { bitti -> yenile(bitti) }
                                   .also { fiyatGorunumu = it })
                   else (ayarGorunumu ?: kaydirma(ayarlarKur()).also { ayarGorunumu = it })
        val yon = if (n > sayfa) 1 else -1
        sayfa = n
        baslikYazi.text = if (n == 0) "Ürünler" else "Ayarlar"
        noktalar.text = if (n == 0) "●  ○" else "○  ●"
        ekleDugme.visibility = if (n == 0 && detay == null) android.view.View.VISIBLE else android.view.View.GONE
        if (eski === yeni) return
        (yeni.parent as? android.view.ViewGroup)?.removeView(yeni)
        sayfaKap.addView(yeni)
        if (animasyon && eski != null) {
            val w = sayfaKap.width.toFloat()
            yeni.translationX = w * yon
            yeni.animate().translationX(0f).setDuration(220).start()
            eski.animate().translationX(-w * yon).setDuration(220).withEndAction { sayfaKap.removeView(eski); eski.translationX = 0f }.start()
        } else if (eski != null) sayfaKap.removeView(eski)
        if (n == 0) fiyatlariYukle() else durumYaz()
    }

    private fun ayarlarKur(): LinearLayout {
        val kok = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        kok.addView(etiket("Mağazaları ve pazaryerlerini (Hepsiburada, Trendyol, Amazon…) senin internetinden, telefonun " +
                "tarayıcı motoruyla okur. Her şey bu telefonda çalışır; hesap, sunucu ya da başka bir uygulama gerekmez. " +
                "Fiyat düşünce telefon tam ekran ve sesli uyarır.", 13f))

        // Tarama sıklığı
        val k1 = kart()
        k1.addView(etiket("Tarama", 15f, TEXT, true))
        k1.ekle(etiket("Kaç dakikada bir taransın"), 10)
        val kAralik = kutu(ayar.aralikDk.toString(), sayi = true); k1.ekle(kAralik, 4)
        k1.ekle(etiket("Ürünler ekranını aşağı çekersen tarama hemen başlar; sonraki tarama bu süre kadar sonra yapılır.", 11f), 6)
        val kaydet = Button(this).apply {
            text = "Kaydet"; setTextColor(TEXT); isAllCaps = false
            background = yuvarlak(CARD2, LINE, 10)
            setOnClickListener {
                ayar.aralikDk = kAralik.text.toString().toIntOrNull() ?: 30
                kAralik.setText(ayar.aralikDk.toString())
                Toast.makeText(this@MainActivity, "Kaydedildi", Toast.LENGTH_SHORT).show()
                durumYaz()
            }
        }
        k1.ekle(kaydet, 12)
        kok.ekle(k1, 16)

        // Çalıştırma kartı
        val k2 = kart()
        durum = etiket("", 14f, TEXT)
        k2.addView(durum)
        dugme = Button(this).apply {
            isAllCaps = false; textSize = 16f; typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { degistir() }
        }
        k2.ekle(dugme, 12)
        val pil = Button(this).apply {
            text = "Pil kısıtlamasını kaldır"; setTextColor(TEXT); isAllCaps = false
            background = yuvarlak(CARD2, LINE, 10)
            setOnClickListener { pilIzni() }
        }
        k2.ekle(pil, 10)
        val sesDugme = Button(this).apply {
            text = "Fiyat düştü uyarısını dene"; setTextColor(TEXT); isAllCaps = false
            background = yuvarlak(CARD2, LINE, 10)
            setOnClickListener {
                FiyatAlarmi.cal(this@MainActivity, "deneme", "DENEME UYARISI", "Fiyat düştüğünde bu ekran açılır",
                    1234.5, 1500.0, null, "örnek mağaza", "")
            }
        }
        k2.ekle(sesDugme, 10)
        if (Build.VERSION.SDK_INT >= 26) {
            val sesSec = Button(this).apply {
                text = "Uyarı sesini değiştir"; setTextColor(TEXT); isAllCaps = false
                background = yuvarlak(CARD2, LINE, 10)
                setOnClickListener {
                    hedefKanaliOlustur(this@MainActivity)
                    startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, TakipServisi.HEDEF_KANAL))
                }
            }
            k2.ekle(sesSec, 10)
        }
        if (Build.VERSION.SDK_INT >= 34) {
            val tam = Button(this).apply {
                text = "Kilit ekranında tam ekran uyarıya izin ver"; setTextColor(TEXT); isAllCaps = false
                background = yuvarlak(CARD2, LINE, 10)
                setOnClickListener {
                    if (FiyatAlarmi.tamEkranIzniVar(this@MainActivity)) {
                        Toast.makeText(this@MainActivity, "İzin zaten verilmiş.", Toast.LENGTH_SHORT).show()
                    } else try {
                        startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
                    } catch (e: Exception) {}
                }
            }
            k2.ekle(tam, 10)
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val alarm = Button(this).apply {
                text = "Turları zamanında başlat (alarm izni)"; setTextColor(TEXT); isAllCaps = false
                background = yuvarlak(CARD2, LINE, 10)
                setOnClickListener { alarmIzni() }
            }
            k2.ekle(alarm, 10)
        }
        kok.ekle(k2, 12)

        // Uygulama: güncelleme, eski sistemden aktarım
        val k4 = kart()
        k4.addView(etiket("Uygulama", 15f, TEXT, true))
        k4.ekle(Button(this).apply {
            text = "Yeni sürüm var mı?"; setTextColor(TEXT); isAllCaps = false
            background = yuvarlak(CARD2, LINE, 10)
            setOnClickListener { guncellemeDenetle(sessiz = false) }
        }, 10)
        if (ayar.eskiSistemVar) {
            k4.ekle(Button(this).apply {
                text = "Eski sistemden verileri yeniden aktar"; setTextColor(TEXT); isAllCaps = false
                background = yuvarlak(CARD2, LINE, 10)
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("Eski sistemden aktar")
                        .setMessage("Bu telefondaki ürün listesi, mağazalar ve fiyat geçmişi silinip eski sistemdekilerle değiştirilecek. Devam edilsin mi?")
                        .setPositiveButton("Aktar") { _, _ ->
                            thread {
                                val m = try { "${EskiSistem.aktar(this@MainActivity)} ürün aktarıldı." } catch (e: Exception) { "Aktarılamadı: ${e.message}" }
                                runOnUiThread { Toast.makeText(this@MainActivity, m, Toast.LENGTH_LONG).show(); fiyatlariYukle() }
                            }
                        }
                        .setNegativeButton("Vazgeç", null).show()
                }
            }, 10)
        }
        kok.ekle(k4, 12)

        // Günlük
        val k3 = kart()
        k3.addView(etiket("Son işlemler", 15f, TEXT, true))
        gunluk = etiket("", 12f, MUTED).apply { typeface = Typeface.MONOSPACE }
        k3.ekle(gunluk, 8)
        kok.ekle(k3, 12)
        return kok
    }

    // ------------------------------------------------------------------ Fiyatlar ekranı

    private lateinit var fiyatListe: LinearLayout
    private lateinit var fiyatDurum: TextView
    private val tl: NumberFormat = NumberFormat.getNumberInstance(Locale("tr", "TR")).apply {
        minimumFractionDigits = 2; maximumFractionDigits = 2
    }

    private fun para(v: Double?) = if (v == null) "–" else tl.format(v) + " TL"

    private lateinit var taramaDurum: TextView

    private fun fiyatlarKur(): LinearLayout {
        val kok = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fiyatDurum = etiket("", 12f).apply { setOnClickListener { fiyatlariYukle() } }
        kok.addView(fiyatDurum)
        taramaDurum = etiket("", 12f, ORANGE, true).apply { visibility = android.view.View.GONE }
        kok.ekle(taramaDurum, 4)
        fiyatListe = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        kok.ekle(fiyatListe, 10)
        return kok
    }

    private fun fiyatlariYukle() {
        // Sürükleme sürerken ya da yeni sıra kaydedilirken liste yeniden kurulmaz
        if (Izgara.surukleniyor || siraKaydediliyor > 0) return
        thread {
            try {
                val metin = MotorKap.ozetMetni(this)
                ozetZamani = MotorKap.ozetDosyasi(this).lastModified()
                val gelen = JSONObject(MotorKap.urunMetni(this))
                runOnUiThread {
                    if (Izgara.surukleniyor || siraKaydediliyor > 0) return@runOnUiThread
                    urunDoc = yerelSirayiKoru(gelen)
                    fiyatlariCiz(if (metin == null) null else JSONObject(metin))
                }
            } catch (e: Exception) {
                runOnUiThread { fiyatDurum.text = "Yüklenemedi: ${e.message}  (yenilemek için dokun)" }
            }
        }
    }

    private var urunDoc: JSONObject = JSONObject().put("urunler", JSONArray())
    private val ozet = HashMap<String, JSONObject>()
    private val KIRMIZI2 = Color.parseColor("#E5695B")
    private val YESIL2 = Color.parseColor("#7CC96B")

    /** Ürün için özet satırı (henüz özet yoksa ürün listesinden kurulur). */
    private fun ozetOf(p: JSONObject): JSONObject {
        val kod = p.optString("model_kodu")
        return ozet[kod] ?: JSONObject().put("ad", p.optString("ad")).put("kod", kod)
            .put("hedef", if (p.isNull("hedef_fiyat") || !p.has("hedef_fiyat")) JSONObject.NULL else p.optDouble("hedef_fiyat"))
            .put("en_dusuk", JSONObject.NULL).put("durum", "araniyor").put("uyari", "Mağazalar aranıyor")
    }

    private var sonOzet: JSONObject? = null
    private var izgara: Izgara? = null

    private fun fiyatlariCiz(o: JSONObject?) {
        sonOzet = o
        fiyatListe.removeAllViews()
        fiyatDurum.text = if (o == null) "Henüz özet yok. İlk kontrolden sonra burada görünecek."
                          else "Güncellendi " + o.optString("guncelleme").replace("T", " ").take(16).drop(5).replace("-", ".") +
                               "  ·  taramak için aşağı çek  ·  sıralamak için basılı tutup sürükle"
        ozet.clear()
        o?.optJSONArray("urunler")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { ozet[it.optString("kod")] = it } }
        val liste = urunDoc.optJSONArray("urunler") ?: JSONArray()
        if (liste.length() == 0) {
            fiyatListe.ekle(etiket("Henüz ürün yok. Sağ alttaki + düğmesiyle ürün ekle.", 14f), 24)
            return
        }
        // İki sütunlu kare kutular; basılı tutup sürükleyerek sıralanır
        val ekranW = resources.displayMetrics.widthPixels
        val bosluk = dp(12)
        val kutuW = (ekranW - dp(28) - bosluk) / 2
        val g = Izgara(this, bosluk) { yeniSira -> siralamaKaydet(yeniSira) }
        for (i in 0 until liste.length()) {
            val p = liste.getJSONObject(i)
            g.ekle(urunKutusu(g, p, ozetOf(p), kutuW), p.optString("model_kodu"))
        }
        izgara = g
        fiyatListe.addView(g, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    /** Ürünün listedeki güncel yeri (sıralama değişse de doğru ürün açılsın diye koda göre bulunur). */
    private fun siraBul(kod: String): Int? {
        val liste = urunDoc.optJSONArray("urunler") ?: return null
        for (i in 0 until liste.length()) if (liste.getJSONObject(i).optString("model_kodu") == kod) return i
        return null
    }

    // ------------------------------------------------------------------ Sıralama

    private var siraKaydediliyor = 0
    private var yerelSira: List<String>? = null
    private var yerelSiraZamani = 0L
    private val kaydedici = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Sürükleyip bırakınca: yeni sırayı hemen uygular ve urunler.json'a yazar. */
    private fun siralamaKaydet(kodlar: List<String>) {
        val liste = urunDoc.optJSONArray("urunler") ?: return
        val harita = HashMap<String, JSONObject>()
        for (i in 0 until liste.length()) liste.getJSONObject(i).let { harita[it.optString("model_kodu")] = it }
        val yeni = JSONArray()
        kodlar.forEach { k -> harita.remove(k)?.let { yeni.put(it) } }
        harita.values.forEach { yeni.put(it) }               // listede olup ızgarada olmayan (olmamalı)
        urunDoc.put("urunler", yeni)
        yerelSira = kodlar; yerelSiraZamani = System.currentTimeMillis()
        siraKaydediliyor++
        val doc = urunDoc
        kaydedici.execute {
            var hata: String? = null
            val bitti = java.util.concurrent.CountDownLatch(1)
            MotorKap.calistir(this) { m ->
                try { m.urunBelgesiniYaz(doc.toString(1)) } catch (e: Exception) { hata = e.message } finally { bitti.countDown() }
            }
            bitti.await()
            runOnUiThread {
                siraKaydediliyor--
                if (hata != null) Toast.makeText(this, "Sıra kaydedilemedi: $hata", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Yeni sıra motorun kuyruğunda yazılırken okunan liste eski sırada olabilir; birkaç dakika
     *  boyunca telefondaki sıra korunur. */
    private fun yerelSirayiKoru(gelen: JSONObject): JSONObject {
        val kodlar = yerelSira ?: return gelen
        if (System.currentTimeMillis() - yerelSiraZamani > 5 * 60_000L) { yerelSira = null; return gelen }
        val liste = gelen.optJSONArray("urunler") ?: return gelen
        val harita = LinkedHashMap<String, JSONObject>()
        for (i in 0 until liste.length()) liste.getJSONObject(i).let { harita[it.optString("model_kodu")] = it }
        val yeni = JSONArray()
        kodlar.forEach { k -> harita.remove(k)?.let { yeni.put(it) } }
        harita.values.forEach { yeni.put(it) }               // telefonda sonradan eklenenler sona
        return gelen.put("urunler", yeni)
    }

    // ------------------------------------------------------------------ Aşağı çekip yenileme

    /** Fiyatları hemen yeniden tarar: telefonun turunu beklemeden başlatır. Tur bitince bir sonraki
     *  tur, ayarlardaki aralık kadar sonra başlar (aralık yenilemeden itibaren yeniden sayılır). */
    private fun yenile(bitti: () -> Unit) {
        if (TakipServisi.turSuruyorMu) {
            Toast.makeText(this, "Tarama zaten sürüyor: ${TakipServisi.turDurumu}", Toast.LENGTH_SHORT).show()
            fiyatlariYukle()
            h.postDelayed({ bitti() }, 700)
            return
        }
        try {
            TakipServisi.yenile(this)
            TakipServisi.kayit("Elle yenileme: tarama hemen başlatıldı.")
            Toast.makeText(this, "Tarama başladı. Fiyatlar okundukça güncellenir.", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Tarama başlatılamadı: ${e.message}", Toast.LENGTH_LONG).show()
        }
        fiyatlariYukle()
        h.postDelayed({ bitti() }, 1200)
    }

    private var oncekiTurSuruyor = false
    private var ozetZamani = 0L

    /** Ürünler ekranının üstündeki "tarama sürüyor" satırı. */
    private fun taramaDurumuYaz() {
        if (!::taramaDurum.isInitialized) return
        val suruyor = TakipServisi.turSuruyorMu
        taramaDurum.visibility = if (suruyor) android.view.View.VISIBLE else android.view.View.GONE
        if (suruyor) taramaDurum.text = "● Tarama sürüyor · ${TakipServisi.turDurumu}"
        // Tur bitince ya da tarama sürerken özet her güncellendiğinde ekran yenilensin
        val degisti = MotorKap.ozetDosyasi(this).lastModified() != ozetZamani
        if (((oncekiTurSuruyor && !suruyor) || degisti) && sayfa == 0 && detay == null && !pencereAcik) fiyatlariYukle()
        oncekiTurSuruyor = suruyor
    }

    /** Fotoğraf alanı: ürün fotoğrafı ya da (yoksa) adın ilk harfi. */
    private fun fotograf(u: JSONObject, ad: String, yukseklik: Int, kose: Int): android.view.View {
        val kap = android.widget.FrameLayout(this).apply {
            background = yuvarlak(Color.WHITE, null, kose)
            clipToOutline = true
        }
        val harf = etiket(ad.trim().take(1).uppercase(Locale("tr")), 40f, Color.parseColor("#B8BAC0"), true).apply { gravity = Gravity.CENTER }
        kap.addView(harf, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val url = u.optString("resim")
        if (url.startsWith("http")) {
            val iv = android.widget.ImageView(this).apply {
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                setPadding(dp(6), dp(6), dp(6), dp(6))
            }
            kap.addView(iv, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            ResimYukleyici.yukle(this, url, iv) { tamam -> if (tamam) harf.visibility = android.view.View.GONE }
        }
        kap.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, yukseklik)
        return kap
    }

    private fun durumEtiketi(u: JSONObject, boy: Float): TextView? {
        val uyari = u.optString("uyari")
        if (uyari.isEmpty() || !u.isNull("en_dusuk")) return null
        val renk = when (u.optString("durum")) { "turkiyede_yok" -> KIRMIZI2; "stokta_yok" -> ORANGE; else -> MUTED }
        return etiket(if (u.optString("durum") == "turkiyede_yok") "⚠ $uyari" else uyari, boy, renk, true)
    }

    private fun urunKutusu(g: Izgara, p: JSONObject, u: JSONObject, kutuW: Int): LinearLayout {
        val kod = p.optString("model_kodu")
        var rawX = 0f; var rawY = 0f
        val k = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = yuvarlak(CARD, null, 16)
            setPadding(dp(8), dp(8), dp(8), dp(12))
            isClickable = true
            setOnClickListener { siraBul(kod)?.let { detayAc(it) } }
            // Basılı tutunca sürükleme başlar; bırakınca yeni sıra kaydedilir
            setOnLongClickListener { v -> g.baslat(v, rawX, rawY); true }
            setOnTouchListener { v, e ->
                rawX = e.rawX; rawY = e.rawY
                if (!g.tasiyorMu(v)) return@setOnTouchListener false
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_MOVE -> g.hareket(e.rawX, e.rawY)
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> g.birak()
                }
                true
            }
        }
        val ad = p.optString("ad").ifBlank { p.optString("model_kodu") }
        k.addView(fotograf(u, ad, kutuW - dp(16), 12))
        k.ekle(etiket(ad, 13f, TEXT, true).apply {
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(4), 0, dp(4), 0)
        }, 8)
        val fiyat = if (u.isNull("en_dusuk")) null else u.optDouble("en_dusuk")
        val hedef = if (u.isNull("hedef")) null else u.optDouble("hedef")
        val alt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), 0, dp(4), 0) }
        if (fiyat != null) {
            alt.addView(etiket(para(fiyat), 17f, if (hedef != null && fiyat <= hedef) YESIL2 else ORANGE, true))
            alt.addView(etiket(u.optString("en_dusuk_magaza"), 11f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            val g = u.optJSONObject("gecmis")
            if (g != null) alt.addView(degisimEtiketi(g.optDouble("ilk"), fiyat, "ilk", 11f, kisa = true).apply { maxLines = 1 })
        } else {
            durumEtiketi(u, 12f)?.let { alt.addView(it) }
        }
        k.ekle(alt, 4)
        return k
    }

    // ------------------------------------------------------------------ Ürün ayrıntısı

    private fun detayAc(i: Int) {
        val liste = urunDoc.optJSONArray("urunler") ?: return
        if (i >= liste.length()) return
        val p = liste.getJSONObject(i)
        val u = ozetOf(p)
        val ad = p.optString("ad").ifBlank { p.optString("model_kodu") }
        val ic = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(40))
        }
        val ust = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        ust.addView(etiket("‹  Geri", 16f, ORANGE, true).apply {
            setPadding(dp(4), dp(10), dp(16), dp(10)); setOnClickListener { detayKapat() }
        })
        ust.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 1f))
        ust.addView(kucukDugme("Düzenle") { urunDuzenle(i) })
        ust.addView(kucukDugme("Kaldır") { urunKaldir(i) }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(6) })
        ic.addView(ust)
        ic.ekle(fotograf(u, ad, dp(230), 16), 8)
        ic.ekle(etiket(ad, 20f, TEXT, true), 14)
        val enDusuk0 = if (u.isNull("en_dusuk")) null else u.optDouble("en_dusuk")
        val hedef0 = if (u.isNull("hedef")) null else u.optDouble("hedef")
        if (enDusuk0 != null) {
            ic.ekle(etiket(para(enDusuk0), 30f, if (hedef0 != null && enDusuk0 <= hedef0) YESIL2 else ORANGE, true), 6)
            ic.ekle(etiket("en ucuz: " + u.optString("en_dusuk_magaza"), 13f), 2)
        } else {
            durumEtiketi(u, 16f)?.let { ic.ekle(it, 8) }
            if (u.optString("durum") == "turkiyede_yok") ic.ekle(etiket(
                "Pazaryerlerinde, akakçe'de ve web aramasında Türkiye'ye TL ile satan bir mağaza bulunamadı. " +
                "Arama 2 günde bir yenilenir; satışa çıkarsa burada görünür.", 12f), 6)
        }
        val ayrinti = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val g = u.optJSONObject("gecmis")
        val hedef = if (u.isNull("hedef")) null else u.optDouble("hedef")
        ayrinti.ekle(etiket((if (u.optString("kod").startsWith("~")) "Kodsuz ürün · başlıkta aranan: ${u.optString("kod").drop(1).lowercase(Locale("tr"))}" else "Model ${u.optString("kod")}") + (if (hedef != null) "   ·   Hedef ${para(hedef)}" else ""), 12f), 8)
        if (g != null) {
            val seri = g.optJSONArray("seri") ?: JSONArray()
            ayrinti.addView(FiyatGrafigi(this, seri, hedef, enDusuk0 ?: g.optDouble("simdi")),
                LinearLayout.LayoutParams(MATCH_PARENT, dp(110)).apply { topMargin = dp(12) })
            val simdi = enDusuk0 ?: g.optDouble("simdi")
            val bilgi = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            bilgi.addView(etiket("EN DÜŞÜK FİYATIN SEYRİ", 11f, MUTED, true))
            bilgi.addView(etiket("Eklendiğinde (${gun(g.optString("ilk_ts"))}): ${para(g.optDouble("ilk"))}", 13f, TEXT))
            bilgi.addView(etiket("Şimdi: ${para(simdi)}", 13f, TEXT, true))
            bilgi.addView(degisimEtiketi(g.optDouble("ilk"), simdi, "eklendiğine göre", 13f))
            val n = seri.length()
            if (n >= 2) {
                val a2 = seri.getJSONArray(n - 2); val b2 = seri.getJSONArray(n - 1)
                bilgi.addView(etiket("Son değişim ${gun(b2.getString(0))}: ${para(a2.getDouble(1))} → ${para(b2.getDouble(1))}", 12f))
                bilgi.addView(etiket("Takip boyunca en düşük fiyat ${n - 1} kez değişti; en az ${para(g.optDouble("en_dusuk"))}, en çok ${para(g.optDouble("en_yuksek"))}.", 12f))
            } else {
                bilgi.addView(etiket("Eklendiğinden beri en düşük fiyat hiç değişmedi.", 12f))
            }
            ayrinti.ekle(bilgi, 8)
        }
        val mg = u.optJSONArray("magazalar")
        if (mg == null || mg.length() == 0) {
            ayrinti.ekle(etiket("Mağazalar aranıyor. Telefon her turda pazaryerlerinde ve karşılaştırma sitelerinde arar; " +
                    "bulunan sayfaların fiyatı bir sonraki turda okunur.", 12f), 10)
        } else {
            // En ucuz 3 geçerli mağaza (stokta, izlenen) her zaman görünür; diğerleri istenirse açılır
            val tum = (0 until mg.length()).map { mg.getJSONObject(it) }
            fun gecerli(m: JSONObject) = m.optString("durum") == "izleniyor" && m.optBoolean("stokta", false) && !m.isNull("fiyat")
            val sirali = tum.filter { gecerli(it) }.sortedBy { it.optDouble("fiyat") } + tum.filter { !gecerli(it) }
            val ilk = sirali.take(3)
            val kalan = sirali.drop(3)
            ayrinti.ekle(etiket("EN UCUZ ${ilk.size} MAĞAZA", 11f, MUTED, true), 14)
            ilk.forEachIndexed { j, m -> ayrinti.ekle(magazaSatiri(m), if (j == 0) 6 else 6) }
            if (kalan.isNotEmpty()) {
                val digerleri = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = android.view.View.GONE }
                kalan.forEach { digerleri.ekle(magazaSatiri(it), 6) }
                val ac = etiket("Diğer ${kalan.size} mağazayı göster  ▾", 13f, ORANGE, true).apply {
                    setPadding(dp(4), dp(12), dp(4), dp(8))
                }
                ac.setOnClickListener {
                    val acik = digerleri.visibility == android.view.View.VISIBLE
                    digerleri.visibility = if (acik) android.view.View.GONE else android.view.View.VISIBLE
                    ac.text = if (acik) "Diğer ${kalan.size} mağazayı göster  ▾" else "Diğer mağazaları gizle  ▴"
                }
                ayrinti.ekle(ac, 4)
                ayrinti.ekle(digerleri, 0)
            }
        }
        ic.ekle(ayrinti, 6)
        val sv = ScrollView(this).apply { setBackgroundColor(BG); addView(ic); isClickable = true }
        detayKapat(animasyon = false)
        detay = sv
        kok.addView(sv, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        sv.translationX = resources.displayMetrics.widthPixels.toFloat()
        sv.animate().translationX(0f).setDuration(200).start()
        ekleDugme.visibility = android.view.View.GONE
    }

    private fun detayKapat(animasyon: Boolean = true) {
        val d = detay ?: return
        detay = null
        if (animasyon) d.animate().translationX(resources.displayMetrics.widthPixels.toFloat()).setDuration(180)
            .withEndAction { kok.removeView(d) }.start()
        else kok.removeView(d)
        if (sayfa == 0) ekleDugme.visibility = android.view.View.VISIBLE
    }

    private fun kucukDugme(t: String, f: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 12f; setTextColor(TEXT)
        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = yuvarlak(CARD2, LINE, 10)
        setOnClickListener { f() }
    }

    // ------------------------------------------------------------------ Ürün ekle / düzenle / kaldır

    private fun alan(kok: LinearLayout, baslik: String, deger: String, ipucu: String = "", sayi: Boolean = false): EditText {
        kok.ekle(etiket(baslik, 12f), 10)
        val e = kutu(deger, sayi = sayi).apply { hint = ipucu; setHintTextColor(Color.parseColor("#6B6E75")) }
        kok.ekle(e, 4)
        return e
    }

    /** sira == null: yeni ürün. */
    private fun urunDuzenle(sira: Int?) {
        // Pencere açıkken arka planda yenileme urunDoc'u değiştirebilir; bu yüzden
        // düzenlenen belge burada sabitlenir ve kaydederken bu belge yazılır.
        val doc = urunDoc
        val liste = doc.optJSONArray("urunler") ?: JSONArray().also { doc.put("urunler", it) }
        pencereAcik = true
        val p = if (sira == null) JSONObject() else liste.getJSONObject(sira)
        val kok = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val eAd = alan(kok, "Ürün adı", p.optString("ad"), "ör. Bosch Serie 6 El Blenderı")
        val eKod = alan(kok, "Model kodu (varsa — üreticinin tam kodu)", p.optString("model_kodu").let { if (it.startsWith("~")) "" else it }, "ör. MSM6M974 · kodu yoksa boş bırak")
        if (sira != null) { eKod.isEnabled = false; eKod.alpha = 0.6f }
        val hedef = if (p.has("hedef_fiyat") && !p.isNull("hedef_fiyat")) p.optDouble("hedef_fiyat").toLong().toString() else ""
        val eHedef = alan(kok, "Hedef fiyat (TL, isteğe bağlı)", hedef, "ör. 6500", sayi = true)
        val eBarkod = alan(kok, "Barkod (isteğe bağlı)", p.optString("barkod"), "kutunun üzerindeki 13 haneli sayı", sayi = true)
        val ilk = p.optJSONArray("baglantilar")?.optString(0) ?: ""
        val eLink = alan(kok, "Bildiğin bir ürün bağlantısı (isteğe bağlı)", ilk, "https://…")
        kok.ekle(etiket("Mağazaları sistem kendisi arar. Bağlantı vermek zorunlu değil.\n" +
            "Kodu olmayan üründe ürün adına yalnızca marka ve modeli yaz (ör. \"Leaf Two\"): " +
            "bu sözcüklerin hepsi ilan başlığında geçmelidir.", 11f), 10)

        val d = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(if (sira == null) "Ürün ekle" else "Ürünü düzenle")
            .setView(ScrollView(this).apply { addView(kok) })
            .setPositiveButton("Kaydet", null)
            .setNegativeButton("Vazgeç", null)
            .create()
        d.setOnDismissListener { pencereAcik = false }
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                var kod = eKod.text.toString().trim().uppercase(Locale.ROOT)
                if (sira != null) kod = p.optString("model_kodu")
                if (kod.isEmpty()) {
                    // Kodsuz ürün: anahtar ürün adındaki sözcüklerden oluşur
                    val ad = eAd.text.toString().trim()
                    if (ad.split(Regex("\\s+")).filter { it.length >= 2 }.size < 2) {
                        eAd.error = "Kodu olmayan ürün için en az iki sözcük yaz (marka ve model)"; return@setOnClickListener
                    }
                    kod = "~" + ad.uppercase(Locale.ROOT)
                } else if (kod.length < 3) { eKod.error = "Model kodu çok kısa"; return@setOnClickListener }
                if (sira == null) {
                    for (i in 0 until liste.length()) if (liste.getJSONObject(i).optString("model_kodu").equals(kod, true)) {
                        eKod.error = "Bu ürün zaten listede"; return@setOnClickListener
                    }
                    p.put("model_kodu", kod)
                }
                p.put("ad", eAd.text.toString().trim().ifBlank { kod })
                val h = eHedef.text.toString().trim().toDoubleOrNull()
                if (h != null && h > 0) p.put("hedef_fiyat", h) else p.remove("hedef_fiyat")
                val b = eBarkod.text.toString().trim()
                if (b.isNotEmpty()) p.put("barkod", b) else p.remove("barkod")
                val l = eLink.text.toString().trim()
                val eski = p.optJSONArray("baglantilar") ?: JSONArray()
                if (l.startsWith("http")) {
                    val yeni = JSONArray().put(l)
                    for (i in 0 until eski.length()) if (eski.optString(i) != l) yeni.put(eski.optString(i))
                    p.put("baglantilar", yeni)
                }
                if (sira == null) liste.put(p)
                d.dismiss()
                kaydetVeKontrol(doc, if (sira == null) "Ürün eklendi: $kod" else "Ürün güncellendi: ${p.optString("model_kodu")}")
            }
        }
        d.show()
    }

    private fun urunKaldir(sira: Int) {
        val doc = urunDoc
        val liste = doc.optJSONArray("urunler") ?: return
        val p = liste.getJSONObject(sira)
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Ürünü kaldır")
            .setMessage("${p.optString("ad")} (${p.optString("model_kodu")}) takipten çıkarılsın mı?")
            .setPositiveButton("Kaldır") { _, _ ->
                liste.remove(sira)
                kaydetVeKontrol(doc, "Ürün kaldırıldı: ${p.optString("model_kodu")}")
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private var pencereAcik = false

    private fun kaydetVeKontrol(doc: JSONObject, mesaj: String) {
        fiyatDurum.text = "Kaydediliyor…"
        urunDoc = doc
        val metin = doc.toString(1)
        MotorKap.calistir(this) { m ->
            var hata: String? = null
            try { m.urunBelgesiniYaz(metin) } catch (e: Exception) { hata = e.message }
            runOnUiThread {
                if (hata != null) {
                    fiyatDurum.text = "Kaydedilemedi: $hata"
                    fiyatlariYukle()
                    return@runOnUiThread
                }
                detayKapat()
                val kaldirma = mesaj.startsWith("Ürün kaldırıldı")
                if (!kaldirma) {
                    // Yeni ya da değişen ürün için arama hemen başlasın. Takip kapalıysa açılır.
                    if (!ayar.calissin) { ayar.calissin = true; TakipServisi.baslat(this) }
                    else if (!TakipServisi.turSuruyorMu) TakipServisi.yenile(this)
                }
                Toast.makeText(this, if (kaldirma) mesaj else "$mesaj. Mağazalar şimdi aranıyor; ilk fiyatlar birkaç dakikada gelir.", Toast.LENGTH_LONG).show()
                fiyatlariYukle()
            }
        }
    }

    private val YESIL = Color.parseColor("#7CC96B")
    private val KIRMIZI = Color.parseColor("#E5695B")

    /** "▼ 45,90 TL (%0,5) eklendiğinde 8.544,90 TL'den" gibi renkli değişim satırı. */
    private fun degisimEtiketi(once: Double, simdi: Double, neye: String, boy: Float, kisa: Boolean = false): TextView {
        val fark = simdi - once
        val yuzde = if (once > 0) Math.abs(fark) / once * 100 else 0.0
        if (Math.abs(fark) < 0.01) return etiket(if (kisa) "" else "= değişmedi ($neye ${para(once)})", boy)
        val ok = if (fark < 0) "▼" else "▲"
        val tl = String.format(Locale("tr"), "%,.2f TL", Math.abs(fark))
        val yz = String.format(Locale("tr"), "%%%.1f", yuzde)
        val metin = if (kisa) "$ok $tl · $neye" else "$ok $tl ($yz) · $neye ${para(once)}"
        return etiket(metin, boy, if (fark < 0) YESIL else KIRMIZI, true)
    }

    private fun gun(ts: String): String = try {
        val ay = arrayOf("Oca", "Şub", "Mar", "Nis", "May", "Haz", "Tem", "Ağu", "Eyl", "Eki", "Kas", "Ara")
        "${ts.substring(8, 10).toInt()} ${ay[ts.substring(5, 7).toInt() - 1]}"
    } catch (e: Exception) { "" }

    private fun magazaSatiri(m: JSONObject): LinearLayout {
        val gecerli = m.optString("durum") == "izleniyor" && m.optBoolean("stokta", false)
        val enUcuz = m.optBoolean("en_ucuz")
        val satir = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = yuvarlak(if (enUcuz) Color.parseColor("#3A2A1C") else CARD2, null, 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            alpha = if (gecerli || enUcuz) 1f else 0.55f
            setOnClickListener {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(m.optString("url")))) } catch (e: Exception) {}
            }
        }
        val sol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sol.addView(etiket(m.optString("magaza"), 14f, TEXT, true))
        val alt = listOf(m.optString("satici"),
            if (m.isNull("stokta")) "" else if (m.optBoolean("stokta")) "stokta" else "stok yok",
            if (m.optString("durum") != "izleniyor") m.optString("durum") else "",
            m.optString("son").replace("T", " ").drop(11).take(5)).filter { it.isNotBlank() }.joinToString(" · ")
        sol.addView(etiket(alt, 11f))
        satir.addView(sol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val sag = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        val fiyat = if (m.isNull("fiyat")) null else m.optDouble("fiyat")
        sag.addView(etiket(para(fiyat), 15f, if (enUcuz) ORANGE else TEXT, true).apply { gravity = Gravity.END })
        val fark = if (m.isNull("fark")) null else m.optDouble("fark")
        val farkMetin = when {
            enUcuz -> "en ucuz"
            gecerli && fark != null -> "+%" + String.format(Locale("tr"), "%.1f", fark)
            else -> ""
        }
        if (farkMetin.isNotEmpty()) sag.addView(etiket(farkMetin, 11f).apply { gravity = Gravity.END })

        satir.addView(sag)
        return satir
    }

    override fun onResume() {
        super.onResume()
        // Uygulama öne geldiğinde ve açık kaldığı sürece dakikada bir fiyatları yenile
        h.post(object : Runnable {
            override fun run() {
                if (fiyatGorunumu?.parent != null && !pencereAcik && detay == null) fiyatlariYukle()
                h.postDelayed(this, 60_000)
            }
        })
        h.post(object : Runnable {
            override fun run() {
                if (ayarGorunumu != null) {
                    gunluk.text = TakipServisi.gunlukMetni().ifEmpty { "Henüz işlem yok." }
                    durumYaz()
                }
                if (fiyatGorunumu != null) taramaDurumuYaz()
                h.postDelayed(this, 2000)
            }
        })
    }

    override fun onPause() {
        h.removeCallbacksAndMessages(null)
        super.onPause()
    }

    private fun durumYaz() {
        if (ayarGorunumu == null) return
        val acik = ayar.calissin
        durum.text = when {
            acik -> "Takip AÇIK · her ${ayar.aralikDk} dk · son tur ${TakipServisi.sonTur}"
            else -> "Takip kapalı."
        }
        dugme.text = if (acik) "Takibi durdur" else "Takibi başlat"
        dugme.setTextColor(if (acik) TEXT else BG)
        dugme.background = if (acik) yuvarlak(CARD2, LINE, 10) else yuvarlak(ORANGE, null, 10)
    }

    private fun degistir() {
        if (ayar.calissin) {
            ayar.calissin = false
            TakipServisi.durdur(this)
        } else {
            ayar.calissin = true
            TakipServisi.baslat(this)
        }
        durumYaz()
    }

    private fun alarmIzni() {
        val am = getSystemService(ALARM_SERVICE) as android.app.AlarmManager
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            Toast.makeText(this, "İzin zaten verilmiş.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            Toast.makeText(this, "Ayarlar açılamadı.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun pilIzni() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "Pil kısıtlaması zaten kaldırılmış.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}
