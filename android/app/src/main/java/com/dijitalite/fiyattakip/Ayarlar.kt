package com.dijitalite.fiyattakip

import android.content.Context

/** Uygulama ayarları: GitHub bağlantısı ve kontrol aralığı. Telefonda saklanır. */
class Ayarlar(ctx: Context) {
    private val sp = ctx.getSharedPreferences("ayarlar", Context.MODE_PRIVATE)
    var kullanici: String
        get() = sp.getString("kullanici", "dijitalite") ?: "dijitalite"
        set(v) = sp.edit().putString("kullanici", v.trim()).apply()
    var depo: String
        get() = sp.getString("depo", "fiyat-takip") ?: "fiyat-takip"
        set(v) = sp.edit().putString("depo", v.trim()).apply()
    var anahtar: String
        get() = sp.getString("anahtar", "") ?: ""
        set(v) = sp.edit().putString("anahtar", v.trim()).apply()
    var aralikDk: Int
        get() = sp.getInt("aralik", 10)
        set(v) = sp.edit().putInt("aralik", v.coerceIn(5, 120)).apply()
    var calissin: Boolean
        get() = sp.getBoolean("calissin", false)
        set(v) = sp.edit().putBoolean("calissin", v).apply()

    val hazir: Boolean get() = kullanici.isNotBlank() && depo.isNotBlank() && anahtar.isNotBlank()
}
