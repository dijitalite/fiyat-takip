package com.dijitalite.fiyattakip

import android.content.Context

/** Uygulama ayarları. Telefonda saklanır. */
class Ayarlar(ctx: Context) {
    private val sp = ctx.getSharedPreferences("ayarlar", Context.MODE_PRIVATE)

    var aralikDk: Int
        get() = sp.getInt("aralik", 30)
        set(v) = sp.edit().putInt("aralik", v.coerceIn(5, 240)).apply()
    var calissin: Boolean
        get() = sp.getBoolean("calissin", false)
        set(v) = sp.edit().putBoolean("calissin", v).apply()

    // --- Eski sürümden kalan GitHub bağlantısı: yalnızca eski verileri bir kez içeri aktarmak için
    val eskiKullanici: String get() = sp.getString("kullanici", "") ?: ""
    val eskiDepo: String get() = sp.getString("depo", "") ?: ""
    val eskiAnahtar: String get() = sp.getString("anahtar", "") ?: ""
    val eskiSistemVar: Boolean get() = eskiKullanici.isNotBlank() && eskiDepo.isNotBlank() && eskiAnahtar.isNotBlank()
    var aktarimYapildi: Boolean
        get() = sp.getBoolean("aktarim_yapildi", false)
        set(v) = sp.edit().putBoolean("aktarim_yapildi", v).apply()

    var bildirimSoruldu: Boolean
        get() = sp.getBoolean("bildirim_soruldu", false)
        set(v) = sp.edit().putBoolean("bildirim_soruldu", v).apply()

    var sonGuncellemeDenetimi: Long
        get() = sp.getLong("son_guncelleme_denetimi", 0L)
        set(v) = sp.edit().putLong("son_guncelleme_denetimi", v).apply()
}
