package com.dijitalite.fiyattakip

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView

/**
 * Ürün kutularının iki sütunlu ızgarası. Bir kutuya basılı tutulup sürüklenince kutu parmağı izler,
 * üzerinden geçtiği yere yerleşir, diğer kutular kayarak yer açar. Bırakınca yeni sıra bildirilir.
 * Kutu ekranın üst ya da alt kenarına yaklaştırılırsa liste kendiliğinden kayar.
 */
class Izgara(ctx: Context, private val bosluk: Int, private val siraDegisti: (List<String>) -> Unit) : ViewGroup(ctx) {

    companion object {
        /** Sürükleme sürerken sayfa değiştirme ve yenileme hareketleri devre dışı kalır. */
        @Volatile var surukleniyor = false
    }

    private val SUTUN = 2
    private val sira = ArrayList<View>()          // ekrandaki sıra
    private val satirUst = ArrayList<Int>()       // her satırın üst kenarı
    private var kutuW = 0
    private var animasyonlu = false

    private var tasinan: View? = null
    private var tutX = 0f; private var tutY = 0f   // parmağın kutu içindeki yeri
    private var sonRawX = 0f; private var sonRawY = 0f
    private var ilkSira: List<String> = emptyList()
    private val ana = Handler(Looper.getMainLooper())
    private val d = ctx.resources.displayMetrics.density

    fun ekle(v: View, kod: String) {
        v.tag = kod
        sira.add(v)
        addView(v)
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        kutuW = (w - bosluk * (SUTUN - 1)) / SUTUN
        val cw = MeasureSpec.makeMeasureSpec(kutuW, MeasureSpec.EXACTLY)
        val ch = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        sira.forEach { it.measure(cw, ch) }
        satirUst.clear()
        var y = 0
        var i = 0
        while (i < sira.size) {
            satirUst.add(y)
            val h = (i until minOf(i + SUTUN, sira.size)).maxOf { sira[it].measuredHeight }
            y += h + bosluk
            i += SUTUN
        }
        setMeasuredDimension(w, maxOf(0, y - bosluk))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        sira.forEachIndexed { i, v ->
            val eskiX = v.left + v.translationX
            val eskiY = v.top + v.translationY
            val x = (i % SUTUN) * (kutuW + bosluk)
            val y = satirUst.getOrElse(i / SUTUN) { 0 }
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
            if (v === tasinan) {
                parmagiIzle()
            } else if (animasyonlu && (eskiX != x.toFloat() || eskiY != y.toFloat())) {
                // Yer değiştiren kutu eski yerinden yenisine kayarak gelsin
                v.animate().cancel()
                v.translationX = eskiX - x; v.translationY = eskiY - y
                v.animate().translationX(0f).translationY(0f).setDuration(180).start()
            }
        }
        animasyonlu = false
    }

    // ------------------------------------------------------------------ sürükleme

    fun tasiyorMu(v: View) = tasinan === v

    fun baslat(v: View, rawX: Float, rawY: Float) {
        if (tasinan != null) return
        tasinan = v
        surukleniyor = true
        ilkSira = sira.map { it.tag as String }
        v.isPressed = false
        v.parent.requestDisallowInterceptTouchEvent(true)
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        v.animate().cancel()
        v.translationZ = 14 * d
        v.animate().scaleX(1.06f).scaleY(1.06f).alpha(0.94f).setDuration(120).start()
        val g = IntArray(2); getLocationOnScreen(g)
        tutX = rawX - g[0] - v.left
        tutY = rawY - g[1] - v.top
        sonRawX = rawX; sonRawY = rawY
        ana.post(kenarKaydir)
    }

    fun hareket(rawX: Float, rawY: Float) {
        if (tasinan == null) return
        sonRawX = rawX; sonRawY = rawY
        parmagiIzle()
        yerDegistir()
    }

    fun birak() {
        val v = tasinan ?: return
        tasinan = null
        surukleniyor = false
        ana.removeCallbacks(kenarKaydir)
        v.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).alpha(1f).setDuration(160)
            .withEndAction { v.translationZ = 0f }.start()
        val yeni = sira.map { it.tag as String }
        if (yeni != ilkSira) siraDegisti(yeni)
    }

    /** Taşınan kutuyu parmağın altında tutar. */
    private fun parmagiIzle() {
        val v = tasinan ?: return
        val g = IntArray(2); getLocationOnScreen(g)
        v.translationX = sonRawX - g[0] - tutX - v.left
        v.translationY = sonRawY - g[1] - tutY - v.top
    }

    /** Kutunun ortası hangi yuvadaysa kutu oraya taşınır. */
    private fun yerDegistir() {
        val v = tasinan ?: return
        if (sira.size < 2 || satirUst.isEmpty()) return
        val cx = v.left + v.translationX + v.width / 2f
        val cy = v.top + v.translationY + v.height / 2f
        val sutun = (cx / (kutuW + bosluk)).toInt().coerceIn(0, SUTUN - 1)
        var satir = 0
        for (k in satirUst.indices) if (cy >= satirUst[k]) satir = k
        val hedef = (satir * SUTUN + sutun).coerceIn(0, sira.size - 1)
        val simdi = sira.indexOf(v)
        if (hedef != simdi) {
            sira.removeAt(simdi)
            sira.add(hedef, v)
            animasyonlu = true
            requestLayout()
        }
    }

    /** Parmak listenin üst ya da alt kenarına yakınsa listeyi kaydırır. */
    private val kenarKaydir = object : Runnable {
        override fun run() {
            if (tasinan == null) return
            val sv = kaydirici()
            if (sv != null) {
                val g = IntArray(2); sv.getLocationOnScreen(g)
                val ust = g[1]; val alt = g[1] + sv.height
                val bolge = 90 * d
                val adim = when {
                    sonRawY < ust + bolge -> -((ust + bolge - sonRawY) / bolge * 22 * d).toInt().coerceAtLeast(2)
                    sonRawY > alt - bolge -> ((sonRawY - (alt - bolge)) / bolge * 22 * d).toInt().coerceAtLeast(2)
                    else -> 0
                }
                if (adim != 0 && sv.canScrollVertically(if (adim > 0) 1 else -1)) {
                    sv.scrollBy(0, adim)
                    parmagiIzle()
                    yerDegistir()
                }
            }
            ana.postDelayed(this, 16)
        }
    }

    private fun kaydirici(): ScrollView? {
        var p = parent
        while (p != null) {
            if (p is ScrollView) return p
            p = p.parent
        }
        return null
    }
}
