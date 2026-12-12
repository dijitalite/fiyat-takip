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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ayar = Ayarlar(this)
        window.statusBarColor = BG
        window.navigationBarColor = BG

        val kok = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(16), dp(20), dp(16), dp(16))
        }
        kok.addView(etiket("● Fiyat Takip", 22f, TEXT, true).apply {
            text = "● Fiyat Takip"
        })
        kok.ekle(etiket("Hepsiburada, Trendyol gibi siteleri senin internetinden, telefonun tarayıcı motoruyla okur. " +
                "Uyarılar Telegram'dan gelir.", 13f), 4)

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

        setContentView(ScrollView(this).apply { setBackgroundColor(BG); addView(kok) })

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        durumYaz()
    }

    override fun onResume() {
        super.onResume()
        h.post(object : Runnable {
            override fun run() {
                gunluk.text = TakipServisi.gunlukMetni().ifEmpty { "Henüz işlem yok." }
                durumYaz()
                h.postDelayed(this, 2000)
            }
        })
    }

    override fun onPause() {
        h.removeCallbacksAndMessages(null)
        super.onPause()
    }

    private fun durumYaz() {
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
