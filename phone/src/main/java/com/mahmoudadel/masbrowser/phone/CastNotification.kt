package com.mahmoudadel.masbrowser.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * While something is on the TV, one line stays at the top of the phone with a stop button, so
 * the TV can be cleared from the phone without opening the app again.
 */
object CastNotification {

    private const val ID = 4791
    private const val CHANNEL = "cast_now"

    fun show(context: Context, title: String, host: String, kind: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            if (manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL, "اللي بيتعرض على التلفزيون", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
        val stop = Intent(context, StopCastReceiver::class.java)
            .putExtra(StopCastReceiver.EXTRA_HOST, host)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        val stopIntent = PendingIntent.getBroadcast(context, 11, stop, flags)

        val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val openIntent = PendingIntent.getActivity(context, 12, open, flags)

        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(context, CHANNEL)
        } else {
            Notification.Builder(context).setPriority(Notification.PRIORITY_LOW)
        }
        val label = when (kind) {
            "image" -> "صورة على التلفزيون"
            "audio" -> "أغنية على التلفزيون"
            else -> "فيديو على التلفزيون"
        }
        val notification = builder
            .setContentTitle(label)
            .setContentText(title)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "اقفل على التلفزيون",
                    stopIntent
                ).build()
            )
            .build()
        try {
            manager.notify(ID, notification)
        } catch (t: Throwable) {
        }
    }

    fun clear(context: Context) {
        try {
            context.getSystemService(NotificationManager::class.java)?.cancel(ID)
        } catch (t: Throwable) {
        }
    }
}

/** The stop button in the notification: it asks the TV to close what it is showing. */
class StopCastReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val host = intent.getStringExtra(EXTRA_HOST) ?: ""
        CastNotification.clear(context)
        if (host.isBlank()) return
        val app = context.applicationContext
        Thread {
            CastSender.control(app, host, "stop")
        }.start()
    }

    companion object {
        const val EXTRA_HOST = "host"
    }
}
