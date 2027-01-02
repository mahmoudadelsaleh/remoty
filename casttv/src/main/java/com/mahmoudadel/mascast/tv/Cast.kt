package com.mahmoudadel.mascast.tv

import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File
import java.util.Locale

/**
 * Receiving on the TV: what arrived, where it is kept, and how it gets on screen. There is no
 * code and no pairing: the phone finds the TV on the same network and sends straight away. That
 * is why the app says plainly that anyone on the Wi-Fi can send, and why receiving can be
 * switched off from the TV.
 */
object Cast {

    private const val TAG = "MasCastTv/Cast"

    const val KIND_VIDEO = "video"
    const val KIND_AUDIO = "audio"
    const val KIND_IMAGE = "image"

    @Volatile
    var pending: Pending? = null

    data class Pending(val kind: String, val path: String, val url: String, val title: String)

    private fun prefs(context: Context) =
        context.getSharedPreferences("mascast", Context.MODE_PRIVATE)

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

    fun mimeOf(kind: String): String = when (kind) {
        KIND_IMAGE -> "image/*"
        KIND_AUDIO -> "audio/*"
        else -> "video/*"
    }

    /** Keeps letters and digits of every script, drops anything that could confuse a file path. */
    fun tidy(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\').trim()
        val clean = base.replace(Regex("[^\\p{L}\\p{N}._\\- ]"), "_").trim().take(80)
        return if (clean.isBlank()) "media" else clean
    }

    /** Brings the picture screen up and reports what really happened. */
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

    fun flushPending(context: Context): Boolean {
        val waiting = pending ?: return false
        pending = null
        show(context, waiting.kind, waiting.path, waiting.url, waiting.title)
        return true
    }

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

    // region trusted phones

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
}
