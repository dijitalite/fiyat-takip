package com.dijitalite.fiyattakip

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Telefon yeniden başlayınca, takip açıksa servisi kendiliğinden başlatır. */
class AcilisAlici : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && Ayarlar(ctx).calissin) {
            TakipServisi.baslat(ctx)
        }
    }
}
