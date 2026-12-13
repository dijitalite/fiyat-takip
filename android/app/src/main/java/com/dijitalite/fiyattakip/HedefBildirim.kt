package com.dijitalite.fiyattakip

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build

/** Hedef fiyat bildirimi: kendine özel ses (res/raw/hedef_sesi.ogg) ile, ayrı bir bildirim kanalında.
 *  Sesi Android'in kanal ayarlarından istediğin sesle değiştirebilirsin. */
fun hedefKanaliOlustur(ctx: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val nm = ctx.getSystemService(NotificationManager::class.java)
    if (nm.getNotificationChannel(TakipServisi.HEDEF_KANAL) != null) return
    val ses = Uri.parse("android.resource://${ctx.packageName}/${R.raw.hedef_sesi}")
    val k = NotificationChannel(TakipServisi.HEDEF_KANAL, "Hedef fiyat uyarısı", NotificationManager.IMPORTANCE_HIGH).apply {
        description = "Bir ürün hedef fiyatına indiğinde çalar"
        setSound(ses, AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        enableVibration(true)
        vibrationPattern = longArrayOf(0, 180, 120, 180, 120, 400)
        enableLights(true)
        lightColor = 0xFFFF8A1F.toInt()
    }
    nm.createNotificationChannel(k)
}

fun hedefBildir(ctx: Context, no: Int, baslik: String, metin: String) {
    hedefKanaliOlustur(ctx)
    val ac = PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val n = Notification.Builder(ctx, TakipServisi.HEDEF_KANAL)   // minSdk 26: kanal her zaman var
        .setContentTitle(baslik)
        .setContentText(metin)
        .setStyle(Notification.BigTextStyle().bigText(metin))
        .setSmallIcon(android.R.drawable.star_big_on)
        .setColor(0xFFFF8A1F.toInt())
        .setContentIntent(ac)
        .setAutoCancel(true)
        .build()
    ctx.getSystemService(NotificationManager::class.java).notify(1000 + (no and 0xFFFF), n)
}
