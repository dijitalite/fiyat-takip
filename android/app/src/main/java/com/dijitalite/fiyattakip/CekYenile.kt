package com.dijitalite.fiyattakip

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Aşağı çekip yenileme: liste en üstteyken ekran aşağı çekilince yukarıdan turuncu bir yenileme
 * göstergesi iner. Yeterince çekilip bırakılırsa [yenile] çağrılır; gösterge, [yenile]'ye verilen
 * "bitti" çağrılana kadar döner.
 */
class CekYenile(
    ctx: Context,
    private val icerik: ScrollView,
    turuncu: Int,
    zemin: Int,
    private val yenile: (bitti: () -> Unit) -> Unit,
) : FrameLayout(ctx) {

    private val d = ctx.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val esik = 85 * d          // bu kadar çekilip bırakılırsa yenilenir
    private val azami = 140 * d
    private val gizliY = -56 * d
    private val bekleY = 18 * d

    private val gosterge = TextView(ctx).apply {
        text = "↻"; textSize = 22f; gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(turuncu)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(zemin); setStroke((2 * d).toInt(), turuncu) }
        elevation = 6 * d
        translationY = gizliY
        alpha = 0f
    }
    private val dolu = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(turuncu) }
    private val bos = gosterge.background
    private val turuncuRenk = turuncu
    private val zeminRenk = zemin

    private var baslaX = 0f; private var baslaY = 0f
    private var cekiyor = false
    private var yenileniyor = false
    private var cekme = 0f
    private var esikGecti = false
    private var donme: ObjectAnimator? = null

    init {
        addView(icerik, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(gosterge, LayoutParams((44 * d).toInt(), (44 * d).toInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (yenileniyor || Izgara.surukleniyor) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { baslaX = e.x; baslaY = e.y; cekiyor = false }
            MotionEvent.ACTION_MOVE -> {
                val dy = e.y - baslaY; val dx = e.x - baslaX
                if (!icerik.canScrollVertically(-1) && dy > slop && dy > Math.abs(dx) * 1.5f) {
                    cekiyor = true; baslaY = e.y; esikGecti = false
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!cekiyor) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                cekme = ((e.y - baslaY) * 0.55f).coerceIn(0f, azami)
                ciz()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cekiyor = false
                if (cekme >= esik && e.actionMasked == MotionEvent.ACTION_UP) basla() else geriCek()
            }
        }
        return true
    }

    private fun ciz() {
        val oran = (cekme / esik).coerceAtMost(1f)
        gosterge.translationY = gizliY + cekme
        gosterge.alpha = oran
        gosterge.rotation = cekme * 2.2f
        icerik.translationY = cekme * 0.45f
        val gecti = cekme >= esik
        if (gecti != esikGecti) {
            esikGecti = gecti
            if (gecti) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            gosterge.background = if (gecti) dolu else bos
            gosterge.setTextColor(if (gecti) zeminRenk else turuncuRenk)
        }
    }

    private fun geriCek() {
        icerik.animate().translationY(0f).setDuration(180).start()
        gosterge.animate().translationY(gizliY).alpha(0f).setDuration(180).start()
        cekme = 0f
    }

    private fun basla() {
        yenileniyor = true
        icerik.animate().translationY(0f).setDuration(200).start()
        gosterge.animate().translationY(bekleY).alpha(1f).setDuration(200).start()
        donme = ObjectAnimator.ofFloat(gosterge, "rotation", gosterge.rotation, gosterge.rotation + 360f).apply {
            duration = 800; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator(); start()
        }
        yenile { post { bitir() } }
    }

    private fun bitir() {
        donme?.cancel(); donme = null
        yenileniyor = false
        cekme = 0f; esikGecti = false
        gosterge.animate().translationY(gizliY).alpha(0f).setDuration(220)
            .withEndAction { gosterge.background = bos; gosterge.setTextColor(turuncuRenk) }.start()
    }
}
