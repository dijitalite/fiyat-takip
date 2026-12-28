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
    companion object {
        /** Ekranda açık olan ana ekran (fiyat düşünce uygulama içi şerit göstermek için) */
        @Volatile var onde: MainActivity? = null
    }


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
        baslikSatiri = baslik
        ustBosluk = android.view.View(this)
        sutun.addView(ustBosluk, LinearLayout.LayoutParams(MATCH_PARENT, dp(14)))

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
        try { getSystemService(android.app.NotificationManager::class.java).cancel(77) } catch (e: Exception) {}
        ilkAcilis()
    }

    private lateinit var baslikSatiri: LinearLayout
    private lateinit var ustBosluk: android.view.View

    /** Uygulama açılınca: eski sistemden veri aktarımı (bir kez), takibin çalıştığından emin olma,
     *  yeni sürüm denetimi (12 saatte bir). */
    private fun ilkAcilis() {
        if (ayar.eskiSistemVar && !ayar.aktarimYapildi && !MotorKap.veriVar(this)) {
            fiyatDurum.visibility = android.view.View.VISIBLE
            fiyatDurum.text = "Eski sistemdeki ürünlerin, mağazaların ve fiyat geçmişin bu telefona aktarılıyor…"
            thread {
                try {
                    val n = EskiSistem.aktar(this)
                    runOnUiThread {
                        Toast.makeText(this, "$n ürün, bütün mağazaları ve fiyat geçmişiyle aktarıldı.", Toast.LENGTH_LONG).show()
                        fiyatlariYukle()
                    }
                } catch (e: Exception) {
                    runOnUiThread { fiyatDurum.text = "Eski veriler aktarılamadı: ${e.message}. Uygulama bir sonraki açılışta yeniden deneyecek." }
                }
            }
        }
        if (ayar.calissin && !TakipServisi.turSuruyorMu && !servisCalisiyor()) TakipServisi.baslat(this)
        if (System.currentTimeMillis() - ayar.sonGuncellemeDenetimi > 3 * 3_600_000L) {
            ayar.sonGuncellemeDenetimi = System.currentTimeMillis()
            // güncelleme denetimi onResume'da
        }
    }

    @Suppress("DEPRECATION")
    private fun servisCalisiyor(): Boolean = try {
        (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).getRunningServices(50)
            .any { it.service.className == TakipServisi::class.java.name }
    } catch (e: Exception) { false }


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
        baslikYazi.text = "Ayarlar"
        noktalar.text = "○  ●"
        baslikSatiri.visibility = if (n == 0) android.view.View.GONE else android.view.View.VISIBLE
        ustBosluk.visibility = if (n == 0) android.view.View.VISIBLE else android.view.View.GONE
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

    private val izinYenile = ArrayList<() -> Unit>()

    /** İzin satırı: solda ad, sağda ✓ (verilmiş) ya da "İzin ver" düğmesi */
    private fun izinSatiri(kap: LinearLayout, ad: String, verilmis: () -> Boolean, iste: () -> Unit) {
        val satir = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        satir.addView(etiket(ad, 14f, TEXT), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val sag = etiket("", 13f, BG, true).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(6), dp(12), dp(6)) }
        satir.addView(sag)
        val guncelle = {
            if (verilmis()) {
                sag.text = "✓"; sag.setTextColor(YESIL2); sag.background = null; sag.setOnClickListener(null)
            } else {
                sag.text = "İzin ver"; sag.setTextColor(BG); sag.background = yuvarlak(ORANGE, null, 10)
                sag.setOnClickListener { iste() }
            }
        }
        guncelle()
        izinYenile.add(guncelle)
        kap.ekle(satir, 4)
    }

    private fun bildirimIzniVar(): Boolean = Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun ayarlarKur(): LinearLayout {
        val kok = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        izinYenile.clear()

        // Takip: durum, aralık, aç/kapa
        val k1 = kart()
        k1.addView(etiket("Takip", 15f, TEXT, true))
        durum = etiket("", 13f, MUTED)
        k1.ekle(durum, 4)
        val satir = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        satir.addView(etiket("Her", 14f, TEXT))
        val kAralik = kutu(ayar.aralikDk.toString(), sayi = true).apply { gravity = Gravity.CENTER }
        satir.addView(kAralik, LinearLayout.LayoutParams(dp(64), WRAP_CONTENT).apply { setMargins(dp(8), 0, dp(8), 0) })
        satir.addView(etiket("dakikada bir tara", 14f, TEXT), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        satir.addView(kucukDugme("Kaydet") {
            ayar.aralikDk = kAralik.text.toString().toIntOrNull() ?: 30
            kAralik.setText(ayar.aralikDk.toString())
            Toast.makeText(this, "Kaydedildi", Toast.LENGTH_SHORT).show()
            durumYaz()
        })
        k1.ekle(satir, 12)
        dugme = Button(this).apply {
            isAllCaps = false; textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { degistir() }
        }
        k1.ekle(dugme, 12)
        kok.ekle(k1, 4)

        // İzinler: her biri ✓ ya da "İzin ver"
        val k2 = kart()
        k2.addView(etiket("İzinler", 15f, TEXT, true))
        izinSatiri(k2, "Bildirimler", { bildirimIzniVar() }) {
            if (Build.VERSION.SDK_INT >= 33 && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) && ayar.bildirimSoruldu) {
                try { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) } catch (e: Exception) {}
            } else if (Build.VERSION.SDK_INT >= 33) {
                ayar.bildirimSoruldu = true
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            }
        }
        izinSatiri(k2, "Arka planda çalışma", { (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName) }) { pilIzni() }
        if (Build.VERSION.SDK_INT >= 31) izinSatiri(k2, "Taramaları zamanında başlatma",
            { (getSystemService(ALARM_SERVICE) as android.app.AlarmManager).canScheduleExactAlarms() }) { alarmIzni() }
        if (Build.VERSION.SDK_INT >= 34) izinSatiri(k2, "Kilit ekranında tam ekran uyarı", { FiyatAlarmi.tamEkranIzniVar(this) }) {
            try { startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName"))) } catch (e: Exception) {}
        }
        izinSatiri(k2, "Kendiliğinden güncelleme", { packageManager.canRequestPackageInstalls() }) {
            try { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) } catch (e: Exception) {}
        }
        kok.ekle(k2, 12)

        // Uyarı
        val k3 = kart()
        k3.addView(etiket("Uyarı", 15f, TEXT, true))
        val us = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        us.addView(kucukDugme("Uyarıyı dene") {
            FiyatAlarmi.cal(this, "deneme", "DENEME UYARISI", "Fiyat düştüğünde bu ekran açılır",
                1234.5, 1500.0, null, "örnek mağaza", "")
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        us.addView(kucukDugme("Sesi değiştir") {
            hedefKanaliOlustur(this)
            startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, TakipServisi.HEDEF_KANAL))
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(8) })
        k3.ekle(us, 10)
        kok.ekle(k3, 12)

        // Son işlemler: sabit yükseklikte, kendi içinde kayan kutu
        val k4 = kart()
        k4.addView(etiket("Son işlemler", 15f, TEXT, true))
        gunluk = etiket("", 11f, MUTED).apply { typeface = Typeface.MONOSPACE; setPadding(dp(10), dp(8), dp(10), dp(8)) }
        val gk = ScrollView(this).apply {
            background = yuvarlak(BG, null, 10)
            isVerticalScrollBarEnabled = true
            addView(gunluk)
            // Dıştaki sayfa değil, bu kutu kaysın
            setOnTouchListener { v, _ -> v.parent.requestDisallowInterceptTouchEvent(true); false }
        }
        k4.addView(gk, LinearLayout.LayoutParams(MATCH_PARENT, dp(190)).apply { topMargin = dp(8) })
        k4.ekle(kucukDugme("Tanılama dosyası gönder") { tanilamaGonder() }, 10)
        kok.ekle(k4, 12)

        val surum = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "" }
        kok.ekle(etiket("Fiyat Takip $surum", 11f).apply { gravity = Gravity.CENTER }, 16)
        return kok
    }

    /** Son taramada okunan sayfaları tek bir dosyada toplar ve telefonun paylaş menüsünü açar. */
    private fun tanilamaGonder() {
        thread {
            val f = try { Tanilama.dosyaHazirla(this) } catch (e: Exception) { null }
            runOnUiThread {
                if (f == null) { Toast.makeText(this, "Henüz tanılama verisi yok. Bir tarama bitince yeniden dene.", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                val uri = Uri.parse("content://$packageName.dosya/${f.name}")
                val i = Intent(Intent.ACTION_SEND).setType("application/json")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_SUBJECT, "Fiyat Takip tanılama dosyası")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(i, "Tanılama dosyasını gönder"))
            }
        }
    }

    // ------------------------------------------------------------------ Fiyatlar ekranı

    private lateinit var fiyatListe: LinearLayout
    private lateinit var fiyatDurum: TextView
    private val tl: NumberFormat = NumberFormat.getNumberInstance(Locale("tr", "TR")).apply {
        minimumFractionDigits = 2; maximumFractionDigits = 2
    }

    private fun para(v: Double?) = if (v == null) "–" else tl.format(v) + " TL"

    private lateinit var taramaDurum: android.widget.ProgressBar

    private fun fiyatlarKur(): LinearLayout {
        val kok = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fiyatDurum = etiket("", 12f).apply { setOnClickListener { fiyatlariYukle() } }
        kok.addView(fiyatDurum)
        taramaDurum = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(ORANGE)
            visibility = android.view.View.GONE
        }
        kok.addView(taramaDurum, LinearLayout.LayoutParams(MATCH_PARENT, dp(4)))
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
                runOnUiThread { fiyatDurum.visibility = android.view.View.VISIBLE; fiyatDurum.text = "Yüklenemedi: ${e.message}  (yenilemek için dokun)" }
            }
        }
    }

    private var urunDoc: JSONObject = JSONObject().put("urunler", JSONArray())
    private val ozet = HashMap<String, JSONObject>()
    private val KIRMIZI2 = Color.parseColor("#E5695B")
    private val YESIL2 = Color.parseColor("#7CC96B")

    /** Ürünün kimliği: model kodu; numara/beden varsa "KOD@42" */
    private fun anahtar(p: JSONObject) = com.dijitalite.fiyattakip.motor.Motor.anahtar(p.optString("model_kodu"), p.optString("numara"))

    /** Kartta ve ayrıntıda görünen ad: numaralı üründe numara da yazılır */
    private fun gorunenAd(p: JSONObject): String {
        val ad = p.optString("ad").ifBlank { p.optString("model_kodu") }
        val n = p.optString("numara")
        return if (n.isBlank()) ad else "$ad · $n numara"
    }

    /** Ürün için özet satırı (henüz özet yoksa ürün listesinden kurulur). */
    private fun ozetOf(p: JSONObject): JSONObject {
        val kod = anahtar(p)
        return ozet[kod] ?: JSONObject().put("ad", p.optString("ad")).put("kod", kod)
            .put("hedef", if (p.isNull("hedef_fiyat") || !p.has("hedef_fiyat")) JSONObject.NULL else p.optDouble("hedef_fiyat"))
            .put("en_dusuk", JSONObject.NULL).put("durum", "araniyor").put("uyari", "Mağazalar aranıyor")
    }

    private var sonOzet: JSONObject? = null
    private var izgara: Izgara? = null

    private fun fiyatlariCiz(o: JSONObject?) {
        sonOzet = o
        fiyatListe.removeAllViews()
        fiyatDurum.text = ""
        fiyatDurum.visibility = android.view.View.GONE
        ozet.clear()
        o?.optJSONArray("urunler")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { ozet[it.optString("kod")] = it } }
        val liste = urunDoc.optJSONArray("urunler") ?: JSONArray()
        if (liste.length() == 0) {
            fiyatListe.ekle(etiket("Ürün eklemek için + düğmesine dokun.", 16f, TEXT, true).apply { gravity = Gravity.CENTER }, 80)
            fiyatListe.ekle(etiket("Ayarlar için ekranı sola kaydır.", 13f).apply { gravity = Gravity.CENTER }, 8)
            return
        }
        // İki sütunlu kare kutular; basılı tutup sürükleyerek sıralanır
        val ekranW = resources.displayMetrics.widthPixels
        val bosluk = dp(12)
        val kutuW = (ekranW - dp(28) - bosluk) / 2
        val g = Izgara(this, bosluk) { yeniSira -> siralamaKaydet(yeniSira) }
        for (i in 0 until liste.length()) {
            val p = liste.getJSONObject(i)
            g.ekle(urunKutusu(g, p, ozetOf(p), kutuW), anahtar(p))
        }
        izgara = g
        fiyatListe.addView(g, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    /** Ürünün listedeki güncel yeri (sıralama değişse de doğru ürün açılsın diye koda göre bulunur). */
    private fun siraBul(kod: String): Int? {
        val liste = urunDoc.optJSONArray("urunler") ?: return null
        for (i in 0 until liste.length()) if (anahtar(liste.getJSONObject(i)) == kod) return i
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
        for (i in 0 until liste.length()) liste.getJSONObject(i).let { harita[anahtar(it)] = it }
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
        for (i in 0 until liste.length()) liste.getJSONObject(i).let { harita[anahtar(it)] = it }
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
        val kod = anahtar(p)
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
        val ad = gorunenAd(p)
        k.addView(fotograf(u, ad, kutuW - dp(16), 12))
        k.ekle(etiket(ad, 13f, TEXT, true).apply {
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(4), 0, dp(4), 0)
        }, 8)
        val fiyat = if (u.isNull("en_dusuk")) null else u.optDouble("en_dusuk")
        val hedef = if (u.isNull("hedef")) null else u.optDouble("hedef")
        val alt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), 0, dp(4), 0) }
        val dusus = dusenler().getString(kod, null)?.split("|")
        if (dusus != null && fiyat != null) {
            k.background = yuvarlak(CARD, ORANGE, 16)
            val once = dusus.getOrNull(0)?.toDoubleOrNull()
            alt.addView(etiket("▼ FİYAT DÜŞTÜ" + (if (once != null && !once.isNaN()) "  (${para(once)})" else ""), 10f, ORANGE, true)
                .apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        }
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
        val ad = gorunenAd(p)
        dusenler().edit().remove(anahtar(p)).apply()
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
        ayrinti.ekle(etiket((p.optString("model_kodu").let { k -> if (k.startsWith("~")) "Kodsuz ürün · başlıkta aranan: ${k.drop(1).lowercase(Locale("tr"))}" else "Model $k" }) + (if (hedef != null) "   ·   Hedef ${para(hedef)}" else ""), 12f), 8)
        val ao = u.optJSONObject("akakce_once")
        if (g != null || ao != null) {
            val seri = g?.optJSONArray("seri") ?: JSONArray()
            val grafik = FiyatGrafigi(this, seri, hedef, enDusuk0 ?: g?.optDouble("simdi") ?: ao!!.optDouble("son"), ao?.optJSONArray("seri"))
            // Grafiğin üstünde aralık düğmeleri: Gün (7 gün) · Hafta (8 hafta) · Ay (12 ay) · Yıl
            val secici = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val secenekler = listOf("Gün" to FiyatGrafigi.Aralik.GUN, "Hafta" to FiyatGrafigi.Aralik.HAFTA,
                "Ay" to FiyatGrafigi.Aralik.AY, "Yıl" to FiyatGrafigi.Aralik.YIL)
            val cipler = ArrayList<TextView>()
            fun boya() = cipler.forEachIndexed { k, t ->
                val sec = secenekler[k].second == grafik.aralik
                t.setTextColor(if (sec) BG else TEXT)
                t.background = if (sec) yuvarlak(ORANGE, null, 10) else yuvarlak(CARD2, LINE, 10)
            }
            secenekler.forEachIndexed { k, (ad, a) ->
                val t = etiket(ad, 12f, TEXT, true).apply {
                    gravity = Gravity.CENTER; setPadding(dp(14), dp(6), dp(14), dp(6))
                    setOnClickListener { grafik.aralik = a; boya() }
                }
                cipler.add(t)
                secici.addView(t, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { if (k > 0) leftMargin = dp(6) })
            }
            boya()
            ayrinti.ekle(secici, 12)
            ayrinti.addView(grafik, LinearLayout.LayoutParams(MATCH_PARENT, dp(200)).apply { topMargin = dp(8) })
            if (ao != null) ayrinti.ekle(etiket("", 11f, MUTED).apply {
                text = android.text.Html.fromHtml("<font color='#FF8A1F'>●</font> bu uygulamanın takibi &nbsp;&nbsp; " +
                    "<font color='#6FA8DC'>●</font> eklenmeden önce (akakçe)", android.text.Html.FROM_HTML_MODE_LEGACY)
            }, 4)
            if (ao != null) {
                // Eklenmeden önceki dönemin yorumu
                val ob = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                ob.addView(etiket("EKLENMEDEN ÖNCE (AKAKÇE)", 11f, MUTED, true))
                val bas = ao.optDouble("bas"); val son = ao.optDouble("son")
                ob.addView(etiket("${gunYil(ao.optString("bas_t"))}: ${para(bas)}  →  eklenmeden önce (${gunYil(ao.optString("son_t"))}): ${para(son)}", 13f, TEXT))
                ob.addView(degisimEtiketi(bas, son, "dönem başına göre", 13f))
                ob.addView(etiket("En düşük ${para(ao.optDouble("en_dusuk"))} (${gunYil(ao.optString("en_dusuk_t"))}), " +
                    "en yüksek ${para(ao.optDouble("en_yuksek"))} (${gunYil(ao.optString("en_yuksek_t"))}).", 12f))
                val simdiF = enDusuk0 ?: g?.optDouble("simdi")
                if (simdiF != null && !simdiF.isNaN()) {
                    val enAz = ao.optDouble("en_dusuk")
                    ob.addView(etiket(when {
                        simdiF <= enAz -> "Şimdiki fiyat bu dönemin en düşüğünden de düşük."
                        else -> "Şimdiki fiyat bu dönemin en düşüğünün %${String.format(Locale("tr"), "%.1f", (simdiF - enAz) / enAz * 100)} üzerinde."
                    }, 12f))
                }
                ob.addView(etiket("akakçe'nin tüm satıcılardaki en düşük fiyatıdır" +
                    (if (ao.optBoolean("numarali")) ", numara ayrımı yoktur" else "") + "; uyarılarda kullanılmaz.", 11f, MUTED))
                ayrinti.ekle(ob, 8)
            }
            if (g != null) {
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

    private fun dusenler() = getSharedPreferences("dusus", MODE_PRIVATE)

    private var serit: android.view.View? = null

    /** Uygulama açıkken fiyat düşerse: üstten kayan turuncu şerit (dokununca ürün açılır), liste yenilenir. */
    fun uygulamaIciUyari(kod: String, neden: String, ad: String, fiyat: Double, once: Double, hedef: Double?, magaza: String) {
        runOnUiThread {
            serit?.let { kok.removeView(it) }
            val s = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = yuvarlak(CARD2, ORANGE, 14)
                elevation = dp(10).toFloat()
                setPadding(dp(16), dp(12), dp(16), dp(12))
            }
            s.addView(etiket("🔔 $neden", 12f, ORANGE, true))
            s.addView(etiket(ad, 15f, TEXT, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
            val fark = if (!once.isNaN()) "${para(once)}  →  " else ""
            s.addView(etiket(fark + para(fiyat), 17f, if (hedef != null && fiyat <= hedef) YESIL2 else ORANGE, true))
            s.addView(etiket(magaza + "   ·   görmek için dokun", 12f))
            fun kapat() {
                if (serit !== s) return
                serit = null
                s.animate().translationY(-dp(200).toFloat()).alpha(0f).setDuration(220).withEndAction { kok.removeView(s) }.start()
            }
            s.setOnClickListener {
                kapat()
                if (detay != null) detayKapat(false)
                if (sayfa != 0) sayfaGit(0, false)
                siraBul(kod)?.let { detayAc(it) }
            }
            kok.addView(s, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).apply {
                setMargins(dp(12), dp(12), dp(12), 0)
            })
            serit = s
            s.translationY = -dp(200).toFloat()
            s.animate().translationY(0f).setDuration(260).start()
            try {
                getSystemService(android.os.Vibrator::class.java)?.vibrate(
                    android.os.VibrationEffect.createWaveform(longArrayOf(0, 120, 80, 120), -1))
            } catch (e: Exception) {}
            h.postDelayed({ kapat() }, 12_000)
            if (detay == null) fiyatlariYukle()
        }
    }

    private fun detayKapat(animasyon: Boolean = true) {
        val d = detay ?: return
        detay = null
        if (animasyon) d.animate().translationX(resources.displayMetrics.widthPixels.toFloat()).setDuration(180)
            .withEndAction { kok.removeView(d) }.start()
        else kok.removeView(d)
        if (sayfa == 0) ekleDugme.visibility = android.view.View.VISIBLE
        fiyatlariYukle()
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
        val eNumara = alan(kok, "Numara / beden (ayakkabı, giyim — isteğe bağlı)", p.optString("numara"), "ör. 42 · 42,5 · M")
        if (sira != null) { eKod.isEnabled = false; eKod.alpha = 0.6f; eNumara.isEnabled = false; eNumara.alpha = 0.6f }
        val hedef = if (p.has("hedef_fiyat") && !p.isNull("hedef_fiyat")) p.optDouble("hedef_fiyat").toLong().toString() else ""
        val eHedef = alan(kok, "Hedef fiyat (TL, isteğe bağlı)", hedef, "ör. 6500", sayi = true)
        val eBarkod = alan(kok, "Barkod (isteğe bağlı)", p.optString("barkod"), "kutunun üzerindeki 13 haneli sayı", sayi = true)
        val ilk = p.optJSONArray("baglantilar")?.optString(0) ?: ""
        val eLink = alan(kok, "Bildiğin bir ürün bağlantısı (isteğe bağlı)", ilk, "https://…")
        kok.ekle(etiket("Mağazaları sistem kendisi arar. Bağlantı vermek zorunlu değil.\n" +
            "Kodu olmayan üründe ürün adına yalnızca marka ve modeli yaz (ör. \"Leaf Two\"): " +
            "bu sözcüklerin hepsi ilan başlığında geçmelidir.\n" +
            "Ayakkabı ve giyimde numara/bedeni yaz: fiyat yalnızca o numaranın fiyatı okunabilen sayfalardan alınır. " +
            "İki numarayı izlemek için ürünü iki kez ekle.", 11f), 10)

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
                val numara = if (sira != null) p.optString("numara") else eNumara.text.toString().trim()
                if (numara.isNotEmpty() && (kod.isEmpty() || kod.startsWith("~"))) {
                    eKod.error = "Numaralı üründe model kodu gerekli: renkler karışmasın diye fiyat bu koda göre aranır"
                    return@setOnClickListener
                }
                if (kod.isEmpty()) {
                    // Kodsuz ürün: anahtar ürün adındaki sözcüklerden oluşur
                    val ad = eAd.text.toString().trim()
                    if (ad.split(Regex("\\s+")).filter { it.length >= 2 }.size < 2) {
                        eAd.error = "Kodu olmayan ürün için en az iki sözcük yaz (marka ve model)"; return@setOnClickListener
                    }
                    kod = "~" + ad.uppercase(Locale.ROOT)
                } else if (kod.length < 3) { eKod.error = "Model kodu çok kısa"; return@setOnClickListener }
                if (sira == null) {
                    val yeniAnahtar = com.dijitalite.fiyattakip.motor.Motor.anahtar(kod, numara)
                    for (i in 0 until liste.length()) if (anahtar(liste.getJSONObject(i)).equals(yeniAnahtar, true)) {
                        (if (numara.isNotEmpty()) eNumara else eKod).error = "Bu ürün zaten listede"; return@setOnClickListener
                    }
                    p.put("model_kodu", kod)
                    if (numara.isNotEmpty()) p.put("numara", numara)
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

    private fun gunYil(ts: String): String = gun(ts).let { if (it.isEmpty() || ts.length < 4) it else it + " " + ts.take(4) }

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
        onde = this
        thread { try { Guncelleme.denetleVeKur(this) } catch (e: Exception) {} }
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
        if (onde === this) onde = null
        h.removeCallbacksAndMessages(null)
        super.onPause()
    }

    private fun durumYaz() {
        if (ayarGorunumu == null) return
        val acik = ayar.calissin
        durum.text = when {
            TakipServisi.turSuruyorMu -> "Tarama sürüyor · ${TakipServisi.turDurumu}"
            acik -> "Takip açık · son tarama ${TakipServisi.sonTur}"
            else -> "Takip kapalı"
        }
        izinYenile.forEach { it() }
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
