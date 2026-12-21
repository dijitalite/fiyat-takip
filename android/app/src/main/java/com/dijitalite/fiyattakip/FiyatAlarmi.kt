package com.dijitalite.fiyattakip

import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/** Fiyat düşünce: tam ekran uyarı + alarm ses seviyesinde çalan özel ses + titreşim. */
object FiyatAlarmi {
    fun cal(ctx: Context, kod: String, neden: String, ad: String, fiyat: Double, once: Double,
            hedef: Double?, magaza: String, url: String) {
        val i = Intent(ctx, AlarmEkrani::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("neden", neden); putExtra("ad", ad); putExtra("fiyat", fiyat); putExtra("once", once)
            putExtra("hedef", hedef ?: -1.0); putExtra("magaza", magaza); putExtra("url", url)
        }
        val pi = PendingIntent.getActivity(ctx, kod.hashCode(), i,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        hedefKanaliOlustur(ctx)
        // Ürün kutusunda "düştü" işareti: ürün ayrıntısı açılana kadar kalır
        try {
            ctx.getSharedPreferences("dusus", Context.MODE_PRIVATE).edit()
                .putString(kod, "$once|$fiyat|${System.currentTimeMillis()}").apply()
        } catch (e: Exception) {}
        val tl = String.format(Locale("tr"), "%,.2f TL", fiyat)
        val acik = MainActivity.onde
        if (acik != null) {
            // Uygulama açıkken tam ekran yerine: üstte kayan şerit + telefonun seçili bildirim sesi
            val n0 = Notification.Builder(ctx, TakipServisi.HEDEF_KANAL)
                .setContentTitle("🔔 $neden: $ad")
                .setContentText("$tl · $magaza")
                .setSmallIcon(android.R.drawable.star_big_on)
                .setColor(0xFFFF8A1F.toInt())
                .setContentIntent(PendingIntent.getActivity(ctx, kod.hashCode(), Intent(ctx, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .setAutoCancel(true)
                .setTimeoutAfter(15_000)
                .build()
            ctx.getSystemService(NotificationManager::class.java).notify(2000 + (kod.hashCode() and 0xFFFF), n0)
            acik.uygulamaIciUyari(kod, neden, ad, fiyat, once, hedef, magaza)
            return
        }
        val n = Notification.Builder(ctx, TakipServisi.HEDEF_KANAL)
            .setContentTitle("🔔 $neden: $ad")
            .setContentText("$tl · $magaza")
            .setSmallIcon(android.R.drawable.star_big_on)
            .setColor(0xFFFF8A1F.toInt())
            .setCategory(Notification.CATEGORY_ALARM)
            .setContentIntent(pi)
            .setFullScreenIntent(pi, true)      // ekran kilitliyken tam ekran açılır
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(2000 + (kod.hashCode() and 0xFFFF), n)
        // Ekran açıksa ve uygulama izinliyse tam ekranı doğrudan da açmayı dene
        try { ctx.startActivity(i) } catch (e: Exception) {}
    }

    fun tamEkranIzniVar(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 34 || ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
}

class AlarmEkrani : Activity() {
    private var calar: MediaPlayer? = null
    private val TURUNCU = Color.parseColor("#FF8A1F")

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true); setTurnScreenOn(true)
            (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.parseColor("#1C1D20")
        goster(intent)
        sesCal()
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); goster(intent) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun tl(v: Double) = String.format(Locale("tr"), "%,.2f TL", v)

    private fun goster(i: Intent) {
        val fiyat = i.getDoubleExtra("fiyat", 0.0); val once = i.getDoubleExtra("once", Double.NaN)
        val hedef = i.getDoubleExtra("hedef", -1.0); val url = i.getStringExtra("url") ?: ""
        val kok = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#1C1D20")); setPadding(dp(28), dp(40), dp(28), dp(40))
        }
        fun yazi(t: String, boy: Float, renk: Int, kalin: Boolean = false, ust: Int = 0) =
            kok.addView(TextView(this).apply {
                text = t; textSize = boy; setTextColor(renk); gravity = Gravity.CENTER
                if (kalin) typeface = Typeface.DEFAULT_BOLD
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(ust) })
        yazi("🔔", 64f, TURUNCU)
        yazi(i.getStringExtra("neden") ?: "FİYAT DÜŞTÜ", 26f, TURUNCU, true, 8)
        yazi(i.getStringExtra("ad") ?: "", 20f, Color.parseColor("#EDEDEF"), true, 24)
        yazi(tl(fiyat), 44f, Color.parseColor("#7CC96B"), true, 16)
        if (!once.isNaN() && once > fiyat) yazi("önce ${tl(once)}  ·  ▼ ${tl(once - fiyat)}", 15f, Color.parseColor("#9A9DA3"), false, 6)
        if (hedef > 0) yazi("hedef ${tl(hedef)}", 15f, Color.parseColor("#9A9DA3"), false, 4)
        yazi(i.getStringExtra("magaza") ?: "", 17f, Color.parseColor("#EDEDEF"), false, 14)
        fun dugme(t: String, dolu: Boolean, ust: Int, f: () -> Unit) = kok.addView(Button(this).apply {
            text = t; isAllCaps = false; textSize = 17f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (dolu) Color.parseColor("#1C1D20") else Color.parseColor("#EDEDEF"))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat(); setColor(if (dolu) TURUNCU else Color.parseColor("#2E3035"))
            }
            setOnClickListener { f() }
        }, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(ust) })
        if (url.isNotEmpty()) dugme("Mağazada aç", true, 36) {
            sesDurdur()
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) {}
            finish()
        }
        dugme("Uygulamada gör", false, 12) {
            sesDurdur(); startActivity(Intent(this, MainActivity::class.java)); finish()
        }
        dugme("Kapat", false, 12) { sesDurdur(); finish() }
        setContentView(kok)
    }

    /** Ses bildirimin kendisinden gelir (telefonda seçtiğin ses); bu ekran ayrıca ses çalmaz. */
    private fun sesCal() {}

    private fun sesDurdur() { try { calar?.stop(); calar?.release() } catch (e: Exception) {}; calar = null }
    override fun onDestroy() { sesDurdur(); super.onDestroy() }
}
