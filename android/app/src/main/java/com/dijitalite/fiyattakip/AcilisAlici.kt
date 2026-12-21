package com.dijitalite.fiyattakip

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Telefon yeniden başlayınca ya da uygulama güncellenince, takip açıksa servisi kendiliğinden başlatır. */
class AcilisAlici : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if ((intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED)
            && Ayarlar(ctx).calissin) {
            try { TakipServisi.baslat(ctx) } catch (e: Exception) {}
        }
    }
}
