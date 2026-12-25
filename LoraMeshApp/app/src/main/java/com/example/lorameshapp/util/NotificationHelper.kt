package com.example.lorameshapp.util

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import com.example.lorameshapp.MainActivity
import com.example.lorameshapp.R

object NotificationHelper {
    private const val CHANNEL_ID = "mesh_messages_channel"
    private const val CHANNEL_NAME = "Mesajlar"
    const val EXTRA_PEER_USER_ID = "peerUserId"

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "LoRa Mesh ağından gelen mesaj bildirimleri"
            }
            val manager = context.getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    @SuppressLint("MissingPermission")
    fun showIncomingMessageNotification(
        context: Context,
        peerUserId: String,
        senderName: String,
        text: String
    ) {
        createNotificationChannel(context)

        val intent = Intent(context, MainActivity::class.java).apply {
            // SINGLE_TOP: uygulama açıksa yeniden yaratılmaz, onNewIntent ile sohbet açılır
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_PEER_USER_ID, peerUserId)
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            peerUserId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Aynı kişiden okunmamış önceki mesajlar bildirimde kalsın (eskiden her yeni mesaj
        // öncekini siliyordu): ekrandaki bildirimin mesaj listesine ekle
        val id = peerUserId.hashCode()
        val existing = runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.activeNotifications?.firstOrNull { it.id == id }?.notification
        }.getOrNull()
        val sender = Person.Builder().setName(senderName).build()
        val style = existing?.let { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it) }
            ?: NotificationCompat.MessagingStyle(Person.Builder().setName("Ben").build())
        style.addMessage(text, System.currentTimeMillis(), sender)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setStyle(style)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)

        val notificationManager = NotificationManagerCompat.from(context)
        try {
            notificationManager.notify(id, builder.build())
        } catch (_: SecurityException) {
            // Bildirim izni verilmeyen durumda yut
        }
    }
}
