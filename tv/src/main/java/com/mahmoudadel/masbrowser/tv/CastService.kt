package com.mahmoudadel.masbrowser.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log

/**
 * Keeps the receiving port open with nothing on screen. The TV can be on its home screen, in
 * another app, or the browser closed: what the phone sends still arrives. The only trace is one
 * quiet line in the notifications list, which is what Android requires of a service that runs
 * in the background; there is no window, no bubble and no icon on the picture.
 */
class CastService : Service() {

    private var server: CastServer? = null

    override fun onCreate() {
        super.onCreate()
        val notification = quiet(this)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ID, notification)
        }
        server = CastServer(this, Wire.CAST_PORT, CastHub.handler(this)).also { it.start() }
        Log.i(TAG, "receiving in the background on " + Wire.CAST_PORT)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        server?.stop()
        server = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "MasBrowserTv/CastSvc"
        private const val ID = 4782
        private const val CHANNEL_QUIET = "cast_service"
        private const val CHANNEL_INCOMING = "cast_incoming"

        private fun manager(context: Context): NotificationManager? =
            context.getSystemService(NotificationManager::class.java)

        private fun channel(context: Context, id: String, name: String, importance: Int) {
            if (Build.VERSION.SDK_INT < 26) return
            val m = manager(context) ?: return
            if (m.getNotificationChannel(id) != null) return
            m.createNotificationChannel(NotificationChannel(id, name, importance))
        }

        /** The one line Android wants for a background service: as quiet as it can be. */
        fun quiet(context: Context): Notification {
            channel(context, CHANNEL_QUIET, "استقبال من الموبايل", NotificationManager.IMPORTANCE_MIN)
            val builder = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(context, CHANNEL_QUIET)
            } else {
                Notification.Builder(context).setPriority(Notification.PRIORITY_MIN)
            }
            return builder
                .setContentTitle("Mas Browser جاهز للاستقبال")
                .setContentText("بيستقبل من الموبايل في الخلفية")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setOngoing(true)
                .build()
        }

        /** Shown only when something arrived while the TV would not open the picture by itself. */
        fun notifyWaiting(context: Context, title: String, kind: String, path: String, url: String) {
            channel(context, CHANNEL_INCOMING, "وصل من الموبايل", NotificationManager.IMPORTANCE_DEFAULT)
            val intent = Intent(context, CastActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(CastActivity.EXTRA_KIND, kind)
                .putExtra(CastActivity.EXTRA_PATH, path)
                .putExtra(CastActivity.EXTRA_URL, url)
                .putExtra(CastActivity.EXTRA_TITLE, title)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
            val open = PendingIntent.getActivity(context, 1, intent, flags)
            val builder = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(context, CHANNEL_INCOMING)
            } else {
                Notification.Builder(context).setPriority(Notification.PRIORITY_DEFAULT)
            }
            val notification = builder
                .setContentTitle("وصل من الموبايل: " + title)
                .setContentText("اضغط لعرضه على الشاشة")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            try {
                manager(context)?.notify(4790, notification)
            } catch (t: Throwable) {
                Log.w(TAG, "cannot post", t)
            }
        }
    }
}

/** Android TV boxes restart; receiving comes back without anyone opening the app. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!Cast.enabled(context)) return
        CastHub.start(context)
    }
}
