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
        val baslik = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        baslik.addView(etiket("● Fiyat Takip", 22f, TEXT, true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val surum = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        baslik.addView(etiket("sürüm $surum", 12f))
        dis.addView(baslik)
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
                val gh = GitHub(ayar)
                val metin = gh.oku("data/ozet.json")
                val ur = gh.oku("urunler.json")
                urunDoc = if (ur == null) JSONObject().put("urunler", JSONArray()) else JSONObject(ur)
                runOnUiThread { fiyatlariCiz(if (metin == null) null else JSONObject(metin)) }
            } catch (e: Exception) {
                runOnUiThread { fiyatDurum.text = "Yüklenemedi: ${e.message}" }
            }
        }
    }

    private val acik = HashSet<String>()   // ayrıntısı açık ürünler
    private var urunDoc: JSONObject = JSONObject().put("urunler", JSONArray())

    private fun fiyatlariCiz(o: JSONObject?) {
        fiyatListe.removeAllViews()
        fiyatListe.ekle(Button(this).apply {
            text = "+  Ürün ekle"; isAllCaps = false; textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(BG); background = yuvarlak(ORANGE, null, 10)
            setOnClickListener { urunDuzenle(null) }
        }, 4)
        fiyatDurum.text = if (o == null) "Henüz özet yok. İlk kontrolden sonra burada görünecek."
                          else "Son güncelleme " + o.optString("guncelleme").replace("T", " ").take(16)
        val ozet = HashMap<String, JSONObject>()
        o?.optJSONArray("urunler")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { ozet[it.optString("kod")] = it } }
        val liste = urunDoc.optJSONArray("urunler") ?: JSONArray()
        if (liste.length() == 0) {
            fiyatListe.ekle(etiket("Takip edilen ürün yok. Yukarıdan ürün ekle.", 13f), 12)
        }
        for (i in 0 until liste.length()) {
            val p = liste.getJSONObject(i)
            val kod = p.optString("model_kodu")
            val u = ozet[kod] ?: JSONObject().put("ad", p.optString("ad")).put("kod", kod)
                .put("hedef", if (p.isNull("hedef_fiyat") || !p.has("hedef_fiyat")) JSONObject.NULL else p.optDouble("hedef_fiyat"))
                .put("en_dusuk", JSONObject.NULL)
            val k = kart()
            // Başlık: ad, en ucuz fiyat ve mağaza. Üzerine dokununca ayrıntı açılır/kapanır.
            val hedef0 = if (u.isNull("hedef")) null else u.optDouble("hedef")
            val enDusuk0 = if (u.isNull("en_dusuk")) null else u.optDouble("en_dusuk")
            val hit0 = enDusuk0 != null && hedef0 != null && enDusuk0 <= hedef0
            val bas = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val basSol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            basSol.addView(etiket(p.optString("ad").ifBlank { kod }, 16f, TEXT, true))
            basSol.addView(etiket(if (enDusuk0 != null) u.optString("en_dusuk_magaza") else "mağazalar aranıyor", 12f))
            val g = u.optJSONObject("gecmis")
            if (g != null && enDusuk0 != null) basSol.addView(degisimEtiketi(g.optDouble("ilk"), enDusuk0, "eklendiğinde en düşük", 12f))
            bas.addView(basSol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            bas.addView(etiket(para(enDusuk0), 18f, if (hit0) Color.parseColor("#7CC96B") else ORANGE, true))
            k.addView(bas)
            val ayrinti = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (acik.contains(kod)) android.view.View.VISIBLE else android.view.View.GONE
            }
            k.setOnClickListener {
                if (acik.remove(kod)) ayrinti.visibility = android.view.View.GONE
                else { acik.add(kod); ayrinti.visibility = android.view.View.VISIBLE }
            }
            val ust = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            ust.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 1f))
            ust.addView(kucukDugme("Düzenle") { urunDuzenle(i) })
            ust.addView(kucukDugme("Kaldır") { urunKaldir(i) }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(6) })
            ayrinti.ekle(ust, 10)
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
                for (j in 0 until mg.length()) {
                    val m = mg.getJSONObject(j)
                    ayrinti.ekle(magazaSatiri(m), if (j == 0) 12 else 6)
                }
            }
            k.addView(ayrinti)
            fiyatListe.ekle(k, 12)
        }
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
                    kod = "~" + ad.uppercase(Locale("tr"))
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
        thread {
            try {
                val gh = GitHub(ayar)
                gh.yaz("urunler.json", metin, "Telefondan: $mesaj")
                try { gh.kontrolBaslat() } catch (e: Exception) {}
                runOnUiThread {
                    // Sunucu yeni görevleri yazınca (yaklaşık 1,5 dk) telefon hemen bir tur başlatsın;
                    // tur zaten sürüyorsa yeni ürünün aramaları sıradaki ara gönderimde öne alınır.
                    if (ayar.calissin) android.os.Handler(mainLooper).postDelayed({
                        try {
                            val i = Intent(this, TakipServisi::class.java).setAction(TakipServisi.TUR)
                            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                        } catch (e: Exception) {}
                    }, 90_000L)
                    Toast.makeText(this, "$mesaj. Arama 2 dakika içinde başlar, ilk fiyatlar birkaç dakikada gelir.", Toast.LENGTH_LONG).show()
                    fiyatlariYukle()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    fiyatDurum.text = "Kaydedilemedi: ${e.message}"
                    fiyatlariYukle()
                }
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
                if (fiyatGorunumu?.parent != null && ayar.hazir && !pencereAcik) fiyatlariYukle()
                h.postDelayed(this, 60_000)
            }
        })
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
