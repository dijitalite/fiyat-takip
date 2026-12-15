package com.dijitalite.fiyattakip

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Locale

/** En düşük fiyatın zaman içindeki değişimi: basamak çizgisi, hedef fiyat kesikli yeşil çizgi. */
class FiyatGrafigi(ctx: Context, seri: JSONArray, private val hedef: Double?, simdi: Double) : View(ctx) {
    private val zaman = ArrayList<Long>()
    private val fiyat = ArrayList<Double>()
    private val d = resources.displayMetrics.density

    init {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.ROOT)
        for (i in 0 until seri.length()) {
            val a = seri.optJSONArray(i) ?: continue
            try { zaman.add(f.parse(a.getString(0))!!.time); fiyat.add(a.getDouble(1)) } catch (e: Exception) {}
        }
        // Çizgi bugüne kadar uzasın
        if (fiyat.isNotEmpty()) { zaman.add(System.currentTimeMillis()); fiyat.add(simdi) }
    }

    private val cizgi = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF8A1F"); strokeWidth = 2.5f * d; style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val dolgu = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#33FF8A1F"); style = Paint.Style.FILL }
    private val hedefP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7CC96B"); strokeWidth = 1.5f * d; style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(6 * d, 5 * d), 0f)
    }
    private val yazi = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#9A9DA3"); textSize = 10 * d }
    private val zemin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1F2024") }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawRoundRect(0f, 0f, w, h, 10 * d, 10 * d, zemin)
        if (fiyat.size < 2) {
            c.drawText("Henüz yeterli fiyat geçmişi yok", 12 * d, h / 2, yazi); return
        }
        var lo = fiyat.min(); var hi = fiyat.max()
        hedef?.let { if (it > lo * 0.85) { lo = minOf(lo, it); hi = maxOf(hi, it) } }
        if (hi - lo < hi * 0.01) { lo -= hi * 0.01; hi += hi * 0.01 }
        val pad = 10 * d; val sol = pad; val sag = w - pad; val ust = pad + 6 * d; val alt = h - pad - 10 * d
        val t0 = zaman.first(); val t1 = maxOf(zaman.last(), t0 + 1)
        fun x(t: Long) = sol + (sag - sol) * ((t - t0).toFloat() / (t1 - t0))
        fun y(v: Double) = (alt - (alt - ust) * ((v - lo) / (hi - lo))).toFloat()
        val yol = Path(); yol.moveTo(x(zaman[0]), y(fiyat[0]))
        for (i in 1 until fiyat.size) { yol.lineTo(x(zaman[i]), y(fiyat[i - 1])); yol.lineTo(x(zaman[i]), y(fiyat[i])) }
        val alan = Path(yol); alan.lineTo(x(zaman.last()), alt); alan.lineTo(x(zaman[0]), alt); alan.close()
        c.drawPath(alan, dolgu)
        hedef?.let { if (it in lo..hi) c.drawLine(sol, y(it), sag, y(it), hedefP) }
        c.drawPath(yol, cizgi)
        val tl = { v: Double -> String.format(Locale("tr"), "%,.0f TL", v) }
        val ustYazi = "en yüksek " + tl(fiyat.max())
        val altYazi = "en düşük " + tl(fiyat.min())
        c.drawText(ustYazi, sol, ust - 2 * d, yazi)
        c.drawText(altYazi, sag - yazi.measureText(altYazi), ust - 2 * d, yazi)
        val bas = SimpleDateFormat("d MMM", Locale("tr")).format(java.util.Date(t0))
        c.drawText(bas, sol, h - 4 * d, yazi)
        c.drawText("bugün", sag - yazi.measureText("bugün"), h - 4 * d, yazi)
    }
}
