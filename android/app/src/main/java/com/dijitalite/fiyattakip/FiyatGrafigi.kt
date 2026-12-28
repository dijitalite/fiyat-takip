package com.dijitalite.fiyattakip

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * En düşük fiyatın zaman içindeki değişimi.
 * Aralık: GUN (son 7 gün, her gün bir dikey çizgi: Pzt, Sal…), HAFTA (son 8 hafta), AY (son 12 ay), YIL (tüm yıllar).
 * Sağda fiyat ölçeği, altta tarihler, hedef fiyat kesikli yeşil çizgi. Parmakla dokunup kaydırınca o anki tarih ve fiyat yazılır.
 */
class FiyatGrafigi(ctx: Context, seri: JSONArray, private val hedef: Double?, simdi: Double, onceki: JSONArray? = null) : View(ctx) {
    enum class Aralik { GUN, HAFTA, AY, YIL }

    private val zaman = ArrayList<Long>()
    private val fiyat = ArrayList<Double>()
    // Ürün eklenmeden önceki dönem (akakçe'nin gün gün geçmişi): ayrı renkte çizilir
    private val oZaman = ArrayList<Long>()
    private val oFiyat = ArrayList<Double>()
    private val d = resources.displayMetrics.density
    private val tr = Locale("tr")

    var aralik: Aralik = Aralik.GUN
        set(v) { field = v; imlecX = null; invalidate() }

    init {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.ROOT)
        for (i in 0 until seri.length()) {
            val a = seri.optJSONArray(i) ?: continue
            try { zaman.add(f.parse(a.getString(0))!!.time); fiyat.add(a.getDouble(1)) } catch (e: Exception) {}
        }
        if (fiyat.isNotEmpty()) { zaman.add(System.currentTimeMillis()); fiyat.add(simdi) }
        if (onceki != null) {
            val g = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
            for (i in 0 until onceki.length()) {
                val a = onceki.optJSONArray(i) ?: continue
                try { oZaman.add(g.parse(a.getString(0))!!.time); oFiyat.add(a.getDouble(1)) } catch (e: Exception) {}
            }
            // akakçe çizgisi takibin başladığı ana kadar sürer
            val bitis = zaman.firstOrNull() ?: System.currentTimeMillis()
            if (oFiyat.isNotEmpty() && oZaman.last() < bitis) { oZaman.add(bitis); oFiyat.add(oFiyat.last()) }
        }
        aralik = uygunAralik()
    }

    /** Takip süresine göre ilk açılışta gösterilecek aralık */
    fun uygunAralik(): Aralik {
        val ilk = listOfNotNull(zaman.firstOrNull(), oZaman.firstOrNull()).minOrNull() ?: return Aralik.GUN
        val gun = (System.currentTimeMillis() - ilk) / 86_400_000.0
        return when { gun <= 7 -> Aralik.GUN; gun <= 56 -> Aralik.HAFTA; else -> Aralik.AY }
    }

    private val cizgi = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF8A1F"); strokeWidth = 2.5f * d; style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val dolgu = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#26FF8A1F"); style = Paint.Style.FILL }
    private val nokta = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF8A1F"); style = Paint.Style.FILL }
    private val onceCizgi = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#6FA8DC"); strokeWidth = 2f * d; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND
    }
    private val onceDolgu = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1A6FA8DC"); style = Paint.Style.FILL }
    private val onceNokta = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#6FA8DC"); style = Paint.Style.FILL }
    private val hedefP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7CC96B"); strokeWidth = 1.5f * d; style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(6 * d, 5 * d), 0f)
    }
    private val izgara = Paint().apply { color = Color.parseColor("#33FFFFFF"); strokeWidth = 1f }
    private val izgaraYatay = Paint().apply {
        color = Color.parseColor("#22FFFFFF"); strokeWidth = 1f
        pathEffect = DashPathEffect(floatArrayOf(4 * d, 4 * d), 0f)
    }
    private val yazi = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#9A9DA3"); textSize = 10 * d }
    private val yaziAcik = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E9E9EA"); textSize = 11 * d; isFakeBoldText = true }
    private val zemin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1F2024") }
    private val balon = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2F3237") }
    private val imlecP = Paint().apply { color = Color.parseColor("#AAFF8A1F"); strokeWidth = 1.5f * d }

    private var imlecX: Float? = null

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                imlecX = e.x; invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                imlecX = null; invalidate()
            }
        }
        return true
    }

    private fun gunBasi(t: Long): Calendar = Calendar.getInstance(tr).apply {
        timeInMillis = t; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    /** Görünen aralığın başı ve dikey çizgilerin (zaman, etiket) listesi */
    private fun pencere(simdi: Long): Pair<Long, List<Pair<Long, String>>> {
        val cizgiler = ArrayList<Pair<Long, String>>()
        return when (aralik) {
            Aralik.GUN -> {
                val c = gunBasi(simdi); c.add(Calendar.DAY_OF_MONTH, -6)
                val bas = c.timeInMillis
                val f = SimpleDateFormat("EEE", tr)
                repeat(7) { cizgiler.add(c.timeInMillis to f.format(Date(c.timeInMillis)).take(3)); c.add(Calendar.DAY_OF_MONTH, 1) }
                return bas to cizgiler
            }
            Aralik.HAFTA -> {
                val c = gunBasi(simdi)
                c.firstDayOfWeek = Calendar.MONDAY
                while (c.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) c.add(Calendar.DAY_OF_MONTH, -1)
                c.add(Calendar.WEEK_OF_YEAR, -7)
                val bas = c.timeInMillis
                val f = SimpleDateFormat("d-M", tr)   // 9-11, 16-11: ay adı yazılmaz, sığar
                repeat(8) { cizgiler.add(c.timeInMillis to f.format(Date(c.timeInMillis))); c.add(Calendar.WEEK_OF_YEAR, 1) }
                return bas to cizgiler
            }
            Aralik.AY -> {
                val c = gunBasi(simdi); c.set(Calendar.DAY_OF_MONTH, 1); c.add(Calendar.MONTH, -11)
                val bas = c.timeInMillis
                val f = SimpleDateFormat("MMM", tr)
                repeat(12) {
                    val ad = f.format(Date(c.timeInMillis)).take(3)
                    cizgiler.add(c.timeInMillis to (if (c.get(Calendar.MONTH) == 0) c.get(Calendar.YEAR).toString() else ad))
                    c.add(Calendar.MONTH, 1)
                }
                return bas to cizgiler
            }
            Aralik.YIL -> {
                val ilkYil = Calendar.getInstance(tr).apply { timeInMillis = listOfNotNull(zaman.firstOrNull(), oZaman.firstOrNull()).minOrNull() ?: simdi }.get(Calendar.YEAR)
                val buYil = Calendar.getInstance(tr).apply { timeInMillis = simdi }.get(Calendar.YEAR)
                val c = gunBasi(simdi); c.set(Calendar.DAY_OF_YEAR, 1); c.set(Calendar.YEAR, minOf(ilkYil, buYil - 1))
                val bas = c.timeInMillis
                while (c.timeInMillis <= simdi) { cizgiler.add(c.timeInMillis to c.get(Calendar.YEAR).toString()); c.add(Calendar.YEAR, 1) }
                return bas to cizgiler
            }
        }
    }

    /** t anındaki en düşük fiyat (basamak çizgisi); takip başlamadan önceyse null */
    private fun fiyatAn(t: Long): Double? {
        var v: Double? = null
        for (i in zaman.indices) { if (zaman[i] <= t) v = fiyat[i] else break }
        return v
    }

    /** t anında akakçe'nin (eklenmeden önceki) fiyatı; takip başladıysa ya da veri yoksa null */
    private fun onceAn(t: Long): Double? {
        if (oZaman.isEmpty() || t < oZaman.first() || t > oZaman.last()) return null
        if (zaman.isNotEmpty() && t >= zaman.first()) return null
        var v: Double? = null
        for (i in oZaman.indices) { if (oZaman[i] <= t) v = oFiyat[i] else break }
        return v
    }

    private fun tl(v: Double) = String.format(tr, "%,.0f TL", v)
    private fun tlKisa(v: Double) = if (v >= 100_000) String.format(tr, "%,.0fB", v / 1000) else String.format(tr, "%,.0f", v)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawRoundRect(0f, 0f, w, h, 10 * d, 10 * d, zemin)
        if (fiyat.size < 2 && oFiyat.size < 2) {
            c.drawText("Henüz yeterli fiyat geçmişi yok", 12 * d, h / 2, yazi); return
        }
        val simdi = System.currentTimeMillis()
        val (bas, cizgiler) = pencere(simdi)
        val bit = simdi

        // Pencerede görünen noktalar (pencere başındaki fiyat dahil)
        val tx = ArrayList<Long>(); val ty = ArrayList<Double>()
        fiyatAn(bas)?.let { tx.add(bas); ty.add(it) }
        for (i in zaman.indices) if (zaman[i] in (bas + 1)..bit) { tx.add(zaman[i]); ty.add(fiyat[i]) }
        if (tx.isEmpty() || tx.last() < bit) { fiyatAn(bit)?.let { tx.add(bit); ty.add(it) } }
        // Eklenmeden önceki dönem (akakçe)
        val ox = ArrayList<Long>(); val oy = ArrayList<Double>()
        onceAn(bas)?.let { ox.add(bas); oy.add(it) }
        for (i in oZaman.indices) if (oZaman[i] in (bas + 1)..bit) { ox.add(oZaman[i]); oy.add(oFiyat[i]) }

        val pad = 10 * d
        val olcekW = yazi.measureText("000.000") + 8 * d
        val sol = pad; val sag = w - olcekW; val ust = pad + 16 * d; val alt = h - 20 * d
        fun x(t: Long) = sol + (sag - sol) * ((t - bas).toFloat() / maxOf(1L, bit - bas))

        // Dikey çizgiler ve tarih etiketleri
        val etiketAdim = if (cizgiler.size > 8) Math.ceil(cizgiler.size / 8.0).toInt() else 1
        cizgiler.forEachIndexed { i, (t, ad) ->
            val xx = x(t)
            c.drawLine(xx, ust, xx, alt, izgara)
            if (i % etiketAdim == 0) {
                val sonraki = cizgiler.getOrNull(i + 1)?.first ?: bit
                val orta = if (aralik == Aralik.GUN || aralik == Aralik.AY) (xx + x(sonraki)) / 2 - yazi.measureText(ad) / 2 else xx + 2 * d
                c.drawText(ad, orta.coerceIn(sol, sag - yazi.measureText(ad)), h - 6 * d, yazi)
            }
        }

        if (ty.isEmpty() && oy.size < 2) {
            c.drawText("Bu aralıkta veri yok", sol + 8 * d, (ust + alt) / 2, yazi); return
        }
        val hepsi = ty + (if (oy.size >= 2) oy else emptyList())
        var lo = hepsi.min(); var hi = hepsi.max()
        hedef?.let { if (it > lo * 0.85 && it < hi * 1.15) { lo = minOf(lo, it); hi = maxOf(hi, it) } }
        val pay = maxOf((hi - lo) * 0.12, hi * 0.01)
        lo -= pay; hi += pay
        fun y(v: Double) = (alt - (alt - ust) * ((v - lo) / (hi - lo))).toFloat()

        // Yatay ölçek: 3 çizgi
        for (k in 0..2) {
            val v = lo + pay + (hi - lo - 2 * pay) * k / 2.0
            val yy = y(v)
            c.drawLine(sol, yy, sag, yy, izgaraYatay)
            c.drawText(tlKisa(v), sag + 4 * d, yy + 3.5f * d, yazi)
        }
        hedef?.let { if (it in lo..hi) c.drawLine(sol, y(it), sag, y(it), hedefP) }

        // Eklenmeden önceki dönem: akakçe geçmişi, mavi
        if (oy.size >= 2) {
            val oyol = Path(); oyol.moveTo(x(ox[0]), y(oy[0]))
            for (i in 1 until ox.size) { oyol.lineTo(x(ox[i]), y(oy[i - 1])); oyol.lineTo(x(ox[i]), y(oy[i])) }
            val oalan = Path(oyol); oalan.lineTo(x(ox.last()), alt); oalan.lineTo(x(ox[0]), alt); oalan.close()
            c.drawPath(oalan, onceDolgu)
            c.drawPath(oyol, onceCizgi)
        }
        if (ty.isEmpty()) { c.drawText("en düşük ${tl(oy.min())}   ·   en yüksek ${tl(oy.max())}   (akakçe)", sol, pad + 6 * d, yazi) }
        else {
        // Basamak çizgisi
        val yol = Path(); yol.moveTo(x(tx[0]), y(ty[0]))
        for (i in 1 until tx.size) { yol.lineTo(x(tx[i]), y(ty[i - 1])); yol.lineTo(x(tx[i]), y(ty[i])) }
        val alan = Path(yol); alan.lineTo(x(tx.last()), alt); alan.lineTo(x(tx[0]), alt); alan.close()
        c.drawPath(alan, dolgu)
        c.drawPath(yol, cizgi)
        for (i in 1 until tx.size - 1) c.drawCircle(x(tx[i]), y(ty[i]), 2.5f * d, nokta)
        c.drawCircle(x(tx.last()), y(ty.last()), 3.5f * d, nokta)

        // Üstte: bu aralıktaki en düşük / en yüksek
        val ozet = "en düşük ${tl(ty.min())}   ·   en yüksek ${tl(ty.max())}"
        c.drawText(ozet, sol, pad + 6 * d, yazi)
        }

        // Dokunulan yer: tarih ve fiyat
        imlecX?.let { ix0 ->
            val ix = ix0.coerceIn(sol, sag)
            val t = bas + ((ix - sol) / (sag - sol) * (bit - bas)).toLong()
            val bizim = fiyatAn(t)
            val akakce = if (bizim == null) onceAn(t) else null
            val v = bizim ?: akakce ?: return@let
            c.drawLine(ix, ust, ix, alt, imlecP)
            c.drawCircle(ix, y(v), 4 * d, if (akakce != null) onceNokta else nokta)
            val ytarih = SimpleDateFormat(if (akakce != null || aralik == Aralik.YIL || aralik == Aralik.AY) "d MMM yyyy" else "d MMM EEE HH:mm", tr).format(Date(t))
            val metin = "$ytarih  ·  ${tl(v)}" + (if (akakce != null) "  (akakçe)" else "")
            val bw = yaziAcik.measureText(metin) + 12 * d
            val bx = (ix - bw / 2).coerceIn(2 * d, w - bw - 2 * d)
            c.drawRoundRect(bx, ust - 2 * d, bx + bw, ust + 18 * d, 6 * d, 6 * d, balon)
            c.drawText(metin, bx + 6 * d, ust + 12 * d, yaziAcik)
        }
    }
}
