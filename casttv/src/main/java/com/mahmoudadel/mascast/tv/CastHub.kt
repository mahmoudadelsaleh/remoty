package com.mahmoudadel.mascast.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * The one place that knows how the phone reaches the TV. MasCast keeps no player of its own:
 * pictures show on a plain screen, and video or sound is handed to the player already on the TV
 * (VLC first), which is what keeps this app small.
 */
object CastHub {

    private const val TAG = "MasCastTv/Hub"
    const val VLC = "org.videolan.vlc"

    @Volatile
    var screen: MainActivity? = null

    @Volatile
    var awake = false

    fun start(context: Context) {
        if (!Cast.enabled(context)) {
            stop(context)
            return
        }
        val intent = Intent(context, CastService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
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

            override fun receiveFile(file: File, kind: String, title: String, mime: String): String {
                if (kind == Cast.KIND_IMAGE) {
                    val shown = Cast.show(app, kind, file.absolutePath, "", title)
                    if (shown != "screen") {
                        CastService.notifyWaiting(app, title, kind, file.absolutePath, "")
                    }
                    screen?.postStatus("وصل من الموبايل: " + title)
                    return shown
                }
                val url = "http://127.0.0.1:" + Wire.CAST_PORT + "/media/" + Uri.encode(file.name) +
                    "?t=" + Uri.encode(mime.ifBlank { Cast.mimeOf(kind) })
                val handed = handOff(app, url, mime.ifBlank { Cast.mimeOf(kind) })
                screen?.postStatus("وصل من الموبايل: " + title)
                if (!handed) {
                    Cast.show(app, kind, "", "", title)
                    CastService.notifyWaiting(app, title, kind, "", "")
                    return "none"
                }
                return "player"
            }

            override fun receiveLink(url: String, kind: String, title: String): String {
                val mime = Cast.mimeOf(kind)
                val handed = handOff(app, url, mime)
                screen?.postStatus("وصل لينك من الموبايل")
                if (!handed) {
                    CastService.notifyWaiting(app, title, kind, "", url)
                    return "none"
                }
                return "player"
            }

            override fun stop() {
                CastActivity.current?.finish()
            }
        }
    }

    /** Hands the media to VLC when it is there, otherwise to whatever player the TV has. */
    fun handOff(context: Context, url: String, mime: String): Boolean {
        val base = Intent(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .setDataAndType(Uri.parse(url), mime)
        val vlc = Intent(base).setPackage(VLC)
        val target = when {
            resolves(context, vlc) -> vlc
            resolves(context, base) -> base
            else -> null
        } ?: return false
        return try {
            context.startActivity(target)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "cannot hand off", t)
            false
        }
    }

    private fun resolves(context: Context, intent: Intent): Boolean = try {
        intent.resolveActivity(context.packageManager) != null
    } catch (t: Throwable) {
        false
    }

    fun state(): JSONObject = JSONObject().put("ok", true).put("active", CastActivity.current != null)
}
