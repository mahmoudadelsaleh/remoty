package com.mahmoudadel.masbrowser.tv

import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File
import java.util.Locale

/**
 * Receiving from the phone: what kind of thing arrived, where it is kept, and how it gets on
 * screen. No code and no pairing: the phone finds the TV on the same network and sends straight
 * away, exactly like the browsing control. That is why the app says plainly that anyone on the
 * Wi-Fi can send to the screen, and why receiving can be switched off from the TV menu.
 */
object Cast {

    private const val TAG = "MasBrowserTv/Cast"
    const val PORT = 47823

    const val KIND_VIDEO = "video"
    const val KIND_AUDIO = "audio"
    const val KIND_IMAGE = "image"

    /** When the TV was in another app, the last thing that arrived waits here for the next open. */
    @Volatile
    var pending: Pending? = null

    data class Pending(val kind: String, val path: String, val url: String, val title: String)

    private fun prefs(context: Context) =
        context.getSharedPreferences("masbrowser_cast", Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean("enabled", true)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("enabled", on).apply()
    }

    fun folder(context: Context): File {
        val dir = File(context.cacheDir, "cast")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun kindOf(name: String, mime: String): String {
        val m = mime.lowercase(Locale.US)
        if (m.startsWith("image/")) return KIND_IMAGE
        if (m.startsWith("audio/")) return KIND_AUDIO
        if (m.startsWith("video/")) return KIND_VIDEO
        val ext = name.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif" -> KIND_IMAGE
            "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "mka", "amr" -> KIND_AUDIO
            else -> KIND_VIDEO
        }
    }

    /** Keeps letters and digits of every script, drops anything that could confuse a file path. */
    fun tidy(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\').trim()
        val clean = base.replace(Regex("[^\\p{L}\\p{N}._\\- ]"), "_").trim().take(80)
        return if (clean.isBlank()) "media" else clean
    }

    /**
     * Brings the cast screen up and reports what really happened: "screen" when it is on the TV
     * now, "background" when the system kept it from opening (the TV was in another app), and
     * "failed" when it could not be started at all. The phone repeats that honestly.
     */
    fun show(context: Context, kind: String, path: String, url: String, title: String): String {
        val intent = Intent(context, CastActivity::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        intent.putExtra(CastActivity.EXTRA_KIND, kind)
        intent.putExtra(CastActivity.EXTRA_PATH, path)
        intent.putExtra(CastActivity.EXTRA_URL, url)
        intent.putExtra(CastActivity.EXTRA_TITLE, title)
        return try {
            context.startActivity(intent)
            val deadline = System.currentTimeMillis() + 1500
            var shown = false
            while (System.currentTimeMillis() < deadline) {
                val screen = CastActivity.current
                if (screen != null && !screen.isFinishing) {
                    shown = true
                    break
                }
                Thread.sleep(60)
            }
            if (shown) "screen" else {
                pending = Pending(kind, path, url, title)
                "background"
            }
        } catch (t: Throwable) {
            Log.w(TAG, "cannot show", t)
            pending = Pending(kind, path, url, title)
            "failed"
        }
    }

    /** Called when the browser comes back to the front: whatever could not show earlier shows now. */
    fun flushPending(context: Context): Boolean {
        val waiting = pending ?: return false
        pending = null
        show(context, waiting.kind, waiting.path, waiting.url, waiting.title)
        return true
    }


    // region trusted phones

    /** A phone is remembered by a stable id the phone keeps, with the name it showed the first time. */
    fun trusted(context: Context): List<Pair<String, String>> {
        val raw = prefs(context).getStringSet("trusted", emptySet()) ?: emptySet()
        return raw.mapNotNull { entry ->
            val parts = entry.split("\t")
            if (parts.isEmpty() || parts[0].isBlank()) null else parts[0] to (parts.getOrNull(1) ?: "موبايل")
        }.sortedBy { it.second }
    }

    fun isTrusted(context: Context, id: String): Boolean {
        if (id.isBlank()) return false
        return trusted(context).any { it.first == id }
    }

    fun trust(context: Context, id: String, name: String) {
        if (id.isBlank()) return
        val all = trusted(context).filter { it.first != id } + (id to (name.ifBlank { "موبايل" }))
        prefs(context).edit().putStringSet("trusted", all.map { it.first + "\t" + it.second }.toSet()).apply()
        unblock(context, id)
    }

    fun untrust(context: Context, id: String) {
        val all = trusted(context).filter { it.first != id }
        prefs(context).edit().putStringSet("trusted", all.map { it.first + "\t" + it.second }.toSet()).apply()
    }

    fun blocked(context: Context): Set<String> = prefs(context).getStringSet("blocked", emptySet()) ?: emptySet()

    fun block(context: Context, id: String) {
        if (id.isBlank()) return
        prefs(context).edit().putStringSet("blocked", blocked(context) + id).apply()
    }

    fun unblock(context: Context, id: String) {
        prefs(context).edit().putStringSet("blocked", blocked(context) - id).apply()
    }

    // endregion

    /** Old arrivals are dropped so the TV does not fill up; the file on screen is never touched. */
    fun prune(context: Context, keep: String) {
        try {
            val files = folder(context).listFiles() ?: return
            for (file in files) {
                if (file.absolutePath == keep) continue
                if (System.currentTimeMillis() - file.lastModified() < 60_000L) continue
                file.delete()
            }
        } catch (t: Throwable) {
        }
    }
}
