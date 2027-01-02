package com.mahmoudadel.masbrowser.tv

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File

/**
 * The one place that knows how the phone reaches the TV. The receiving service owns the port;
 * the browser screen, when it is in front, answers the first-time question about a new phone
 * and shows what arrived.
 */
object CastHub {

    private const val TAG = "MasBrowserTv/CastHub"

    /** The browser screen while it is in front, so a first-time phone can be approved there. */
    @Volatile
    var screen: MainActivity? = null

    @Volatile
    var awake = false

    fun start(context: Context) {
        if (!Cast.enabled(context)) {
            stop(context)
            return
        }
        try {
            ContextCompat.startForegroundService(context, Intent(context, CastService::class.java))
        } catch (t: Throwable) {
            Log.w(TAG, "cannot start receiving", t)
        }
    }

    fun stop(context: Context) {
        try {
            context.stopService(Intent(context, CastService::class.java))
        } catch (t: Throwable) {
        }
    }

    fun handler(context: Context): CastServer.Handler {
        val app = context.applicationContext
        return object : CastServer.Handler {
            override fun ready(): Boolean = awake

            override fun approve(deviceId: String, deviceName: String): Boolean {
                if (deviceId.isBlank()) return false
                if (Cast.isTrusted(app, deviceId)) return true
                if (Cast.blocked(app).contains(deviceId)) return false
                val view = screen
                if (view == null || !awake) return false
                return view.askDeviceNow(deviceId, deviceName)
            }

            override fun receiveFile(file: File, kind: String, title: String): String {
                val shown = Cast.show(app, kind, file.absolutePath, "", title)
                if (shown != "screen") {
                    CastService.notifyWaiting(app, title, kind, file.absolutePath, "")
                }
                screen?.postStatus("وصل من الموبايل: " + title)
                return shown
            }

            override fun receiveLink(url: String, kind: String, title: String): String {
                val shown = Cast.show(app, kind, "", url, title)
                if (shown != "screen") {
                    CastService.notifyWaiting(app, title, kind, "", url)
                }
                screen?.postStatus("وصل لينك من الموبايل")
                return shown
            }

            override fun control(action: String, ms: Long) {
                val view = CastActivity.current ?: return
                when (action) {
                    "play" -> view.remotePlay()
                    "pause" -> view.remotePause()
                    "stop" -> view.remoteStop()
                    "seek" -> view.remoteSeekTo(ms)
                }
            }

            override fun state(): JSONObject {
                val view = CastActivity.current
                    ?: return JSONObject().put("ok", true).put("active", false)
                if (Looper.myLooper() == Looper.getMainLooper()) return view.snapshot()
                var out: JSONObject? = null
                val latch = java.util.concurrent.CountDownLatch(1)
                Handler(Looper.getMainLooper()).post {
                    out = view.snapshot()
                    latch.countDown()
                }
                try { latch.await(2, java.util.concurrent.TimeUnit.SECONDS) } catch (t: Throwable) {}
                return out ?: JSONObject().put("ok", true).put("active", false)
            }
        }
    }
}
