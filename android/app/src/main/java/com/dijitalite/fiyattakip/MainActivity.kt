package com.dijitalite.fiyattakip

import android.Manifest
import android.app.Activity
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

    private lateinit var icerik: LinearLayout
    private lateinit var sekmeFiyat: Button
    private lateinit var sekmeAyar: Button
    private var fiyatGorunumu: LinearLayout? = null
    private var ayarGorunumu: LinearLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ayar = Ayarlar(this)
        window.statusBarColor = BG
        window.navigationBarColor = BG

        val dis = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(16), dp(20), dp(16), dp(16))
        }
        dis.addView(etiket("● Fiyat Takip", 22f, TEXT, true))
        val sekmeler = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sekmeFiyat = Button(this).apply { text = "Fiyatlar"; isAllCaps = false; setOnClickListener { sekmeSec(true) } }
        sekmeAyar = Button(this).apply { text = "Ayarlar"; isAllCaps = false; setOnClickListener { sekmeSec(false) } }
        sekmeler.addView(sekmeFiyat, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        sekmeler.addView(sekmeAyar, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(6) })
        dis.ekle(sekmeler, 12)
        icerik = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dis.ekle(icerik, 12)
        setContentView(ScrollView(this).apply { setBackgroundColor(BG); addView(dis) })

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        sekmeSec(ayar.hazir)
    }

    private fun sekmeSec(fiyat: Boolean) {
        icerik.removeAllViews()
        sekmeFiyat.background = yuvarlak(if (fiyat) ORANGE else CARD2, if (fiyat) null else LINE, 10)
        sekmeFiyat.setTextColor(if (fiyat) BG else TEXT)
        sekmeAyar.background = yuvarlak(if (!fiyat) ORANGE else CARD2, if (!fiyat) null else LINE, 10)
        sekmeAyar.setTextColor(if (!fiyat) BG else TEXT)
        if (fiyat) {
            val v = fiyatGorunumu ?: fiyatlarKur().also { fiyatGorunumu = it }
            icerik.addView(v)
            fiyatlariYukle()
        } else {
            val v = ayarGorunumu ?: ayarlarKur().also { ayarGorunumu = it }
            icerik.addView(v)
            durumYaz()
        }
    }

    private fun ayarlarKur(): LinearLayout {
        val kok = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        kok.addView(etiket("Hepsiburada, Trendyol gibi siteleri senin internetinden, telefonun tarayıcı motoruyla okur. " +
                "Uyarılar Telegram'dan gelir.", 13f))

        // Bağlantı kartı
        val k1 = kart()
        k1.addView(etiket("GitHub bağlantısı", 15f, TEXT, true))
        k1.ekle(etiket("Kullanıcı adı"), 10)
        val kKul = kutu(ayar.kullanici); k1.ekle(kKul, 4)
        k1.ekle(etiket("Depo adı"), 10)
        val kDepo = kutu(ayar.depo); k1.ekle(kDepo, 4)
        k1.ekle(etiket("Erişim anahtarı (github_pat_…)"), 10)
        val kAnahtar = kutu(ayar.anahtar, gizli = true); k1.ekle(kAnahtar, 4)
        k1.ekle(etiket("Kaç dakikada bir kontrol etsin"), 10)
        val kAralik = kutu(ayar.aralikDk.toString(), sayi = true); k1.ekle(kAralik, 4)
        val kaydet = Button(this).apply {
            text = "Kaydet"; setTextColor(TEXT); isAllCaps = false
            background = yuvarlak(CARD2, LINE, 10)
            setOnClickListener {
                ayar.kullanici = kKul.text.toString()
                ayar.depo = kDepo.text.toString()
                ayar.anahtar = kAnahtar.text.toString()
                ayar.aralikDk = kAralik.text.toString().toIntOrNull() ?: 10
                Toast.makeText(this@MainActivity, "Kaydedildi", Toast.LENGTH_SHORT).show()
                durumYaz()
            }
        }
        k1.ekle(kaydet, 14)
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
        kok.ekle(k2, 12)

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

    private fun fiyatlarKur(): LinearLayout {
        val kok = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val ust = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fiyatDurum = etiket("", 12f)
        ust.addView(fiyatDurum, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        ust.addView(Button(this).apply {
            text = "Yenile"; isAllCaps = false; setTextColor(TEXT)
            background = yuvarlak(CARD2, LINE, 10)
            setOnClickListener { fiyatlariYukle() }
        })
        kok.addView(ust)
        fiyatListe = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        kok.ekle(fiyatListe, 8)
        return kok
    }

    private fun fiyatlariYukle() {
        if (!ayar.hazir) {
            fiyatDurum.text = "Önce Ayarlar'dan erişim anahtarını gir."
            return
        }
        fiyatDurum.text = "Yükleniyor…"
        thread {
            try {
                val metin = GitHub(ayar).oku("data/ozet.json")
                runOnUiThread { fiyatlariCiz(if (metin == null) null else JSONObject(metin)) }
            } catch (e: Exception) {
                runOnUiThread { fiyatDurum.text = "Yüklenemedi: ${e.message}" }
            }
        }
    }

    private fun fiyatlariCiz(o: JSONObject?) {
        fiyatListe.removeAllViews()
        if (o == null) {
            fiyatDurum.text = "Henüz özet yok. İlk kontrolden sonra burada görünecek."
            return
        }
        fiyatDurum.text = "Son güncelleme " + o.optString("guncelleme").replace("T", " ").take(16)
        val urunler = o.optJSONArray("urunler") ?: return
        for (i in 0 until urunler.length()) {
            val u = urunler.getJSONObject(i)
            val k = kart()
            k.addView(etiket(u.optString("ad"), 16f, TEXT, true))
            val hedef = if (u.isNull("hedef")) null else u.optDouble("hedef")
            val enDusuk = if (u.isNull("en_dusuk")) null else u.optDouble("en_dusuk")
            k.ekle(etiket("Model ${u.optString("kod")}" + (if (hedef != null) "   ·   Hedef ${para(hedef)}" else ""), 12f), 2)
            val hit = enDusuk != null && hedef != null && enDusuk <= hedef
            k.ekle(etiket(para(enDusuk), 24f, if (hit) Color.parseColor("#7CC96B") else ORANGE, true), 8)
            if (enDusuk != null) k.ekle(etiket("en düşük · " + u.optString("en_dusuk_magaza"), 12f), 0)
            val mg = u.optJSONArray("magazalar")
            if (mg == null || mg.length() == 0) {
                k.ekle(etiket("Henüz mağaza bulunmadı. Telefon aramaları sürüyor.", 12f), 10)
            } else {
                for (j in 0 until mg.length()) {
                    val m = mg.getJSONObject(j)
                    k.ekle(magazaSatiri(m), if (j == 0) 12 else 6)
                }
            }
            fiyatListe.ekle(k, 12)
        }
    }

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
        h.post(object : Runnable {
            override fun run() {
                if (ayarGorunumu != null) {
                    gunluk.text = TakipServisi.gunlukMetni().ifEmpty { "Henüz işlem yok." }
                    durumYaz()
                }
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
            !ayar.hazir -> "Önce erişim anahtarını girip Kaydet'e bas."
            acik -> "Takip AÇIK · her ${ayar.aralikDk} dk · son tur ${TakipServisi.sonTur}"
            else -> "Takip kapalı."
        }
        dugme.text = if (acik) "Takibi durdur" else "Takibi başlat"
        dugme.setTextColor(if (acik) TEXT else BG)
        dugme.background = if (acik) yuvarlak(CARD2, LINE, 10) else yuvarlak(ORANGE, null, 10)
    }

    private fun degistir() {
        if (!ayar.hazir) {
            Toast.makeText(this, "Önce erişim anahtarını gir ve kaydet.", Toast.LENGTH_LONG).show()
            return
        }
        if (ayar.calissin) {
            ayar.calissin = false
            TakipServisi.durdur(this)
        } else {
            ayar.calissin = true
            TakipServisi.baslat(this)
        }
        durumYaz()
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
