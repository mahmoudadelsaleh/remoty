package com.mahmoudadel.masbrowser.mobile

import android.app.Activity
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Downloads through Android's own download manager so they survive the app being closed. */
object Downloader {

    fun enqueue(
        activity: Activity,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mime: String?,
        referer: String?
    ) {
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            toast(activity, "الرابط ده جوه الصفحة نفسها، مفيش ملف أحمله منه")
            return
        }
        if (url.lowercase().contains(".m3u8")) {
            HlsDownloader.start(activity, url, referer, userAgent)
            return
        }
        try {
            val name = URLUtil.guessFileName(url, contentDisposition, mime)
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(name)
                .setDescription("Mas Browser")
                .setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                .setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    "MasBrowser/$name"
                )
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(true)
            if (!userAgent.isNullOrBlank()) request.addRequestHeader("User-Agent", userAgent)
            val cookie = CookieManager.getInstance().getCookie(url)
            if (!cookie.isNullOrBlank()) request.addRequestHeader("Cookie", cookie)
            if (!referer.isNullOrBlank()) request.addRequestHeader("Referer", referer)
            if (!mime.isNullOrBlank() && mime != "application/octet-stream") {
                request.setMimeType(mime)
            }
            val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            toast(activity, "نزل في التنزيلات: $name")
        } catch (e: Exception) {
            toast(activity, "التحميل ما بدأش: ${e.message ?: "سبب غير معروف"}")
        }
    }

    fun toast(activity: Activity, message: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        }
    }
}

/**
 * HLS arrives as a playlist plus hundreds of small segments, which the system download manager
 * cannot join into one file. This fetches the playlist, walks the segments and writes one file.
 */
object HlsDownloader {

    fun start(activity: Activity, url: String, referer: String?, userAgent: String?) {
        Downloader.toast(activity, "بنجهز تحميل الفيديو…")
        val app = activity.applicationContext
        Thread {
            try {
                val media = resolvePlaylist(url, userAgent, referer)
                if (media == null) {
                    Downloader.toast(activity, "الفيديو ده محمي أو مش صالح للتحميل")
                    return@Thread
                }
                val (segments, isHls) = media
                val name = "MasBrowser-" + System.currentTimeMillis() + if (isHls) ".ts" else guessExt(url)
                if (!isHls) {
                    Downloader.toast(activity, "الملف مش بث مباشر، استخدم التحميل العادي")
                    return@Thread
                }
                val file = File(app.cacheDir, name)
                FileOutputStream(file).use { out ->
                    for (segment in segments) {
                        val bytes = fetch(segment, userAgent, referer)
                        if (bytes != null) out.write(bytes)
                    }
                }
                val saved = publish(app, file, name)
                Downloader.toast(
                    activity,
                    if (saved) "خلص التحميل: Download/MasBrowser/$name" else "التحميل خلص بس مش قادر أحفظه"
                )
            } catch (e: Exception) {
                Downloader.toast(activity, "التحميل وقف: ${e.message ?: "سبب غير معروف"}")
            }
        }.start()
    }

    private fun guessExt(url: String): String = when {
        url.lowercase().contains(".mp4") -> ".mp4"
        url.lowercase().contains(".webm") -> ".webm"
        else -> ".ts"
    }

    /** Returns the segment list, following a master playlist down to the variant it names. */
    private fun resolvePlaylist(
        url: String,
        userAgent: String?,
        referer: String?
    ): Pair<List<String>, Boolean>? {
        var playlistUrl = url
        var text = fetchText(playlistUrl, userAgent, referer) ?: return null
        var depth = 0
        while (text.contains("#EXT-X-STREAM-INF") && depth < 3) {
            val lines = text.lines()
            var best: String? = null
            var bestBandwidth = -1
            for (i in lines.indices) {
                val line = lines[i].trim()
                if (!line.startsWith("#EXT-X-STREAM-INF")) continue
                val bw = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                val next = lines.getOrNull(i + 1)?.trim() ?: continue
                if (next.startsWith("#") || next.isEmpty()) continue
                if (bw >= bestBandwidth) {
                    bestBandwidth = bw
                    best = next
                }
            }
            if (best == null) return null
            playlistUrl = URL(URL(playlistUrl), best).toString()
            text = fetchText(playlistUrl, userAgent, referer) ?: return null
            depth++
        }
        if (text.contains("#EXT-X-KEY")) return null
        val base = URL(playlistUrl)
        val out = ArrayList<String>()
        for (line in text.lines()) {
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) continue
            out.add(URL(base, t).toString())
        }
        if (out.isEmpty()) return null
        return Pair(out, true)
    }

    private fun fetchText(url: String, userAgent: String?, referer: String?): String? {
        val bytes = fetch(url, userAgent, referer) ?: return null
        return String(bytes)
    }

    private fun fetch(url: String, userAgent: String?, referer: String?): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 20000
            conn.readTimeout = 30000
            if (!userAgent.isNullOrBlank()) conn.setRequestProperty("User-Agent", userAgent)
            if (!referer.isNullOrBlank()) conn.setRequestProperty("Referer", referer)
            val cookie = CookieManager.getInstance().getCookie(url)
            if (!cookie.isNullOrBlank()) conn.setRequestProperty("Cookie", cookie)
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { it.readBytes() }
        } catch (e: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    fun publish(context: Context, file: File, name: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, if (name.endsWith(".webm")) "video/webm" else "video/mp2t")
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/MasBrowser"
                    )
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return false
                resolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { input -> input.copyTo(out) }
                }
                file.delete()
                true
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "MasBrowser"
                )
                if (!dir.exists()) dir.mkdirs()
                val target = File(dir, name)
                file.inputStream().use { input ->
                    FileOutputStream(target).use { out -> input.copyTo(out) }
                }
                file.delete()
                true
            }
        } catch (e: Exception) {
            false
        }
    }
}

/** Writes a recording the page made from its own player, chunk by chunk, then saves it. */
object Recorder {

    private val files = HashMap<String, File>()

    fun start(context: Context, id: String) {
        try {
            val file = File(context.cacheDir, "rec-" + id + ".webm")
            if (file.exists()) file.delete()
            file.createNewFile()
            synchronized(files) { files[id] = file }
        } catch (ignored: Exception) {
        }
    }

    fun append(context: Context, id: String, base64: String) {
        val file = synchronized(files) { files[id] } ?: return
        try {
            val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
            FileOutputStream(file, true).use { it.write(bytes) }
        } catch (ignored: Exception) {
        }
    }

    fun finish(context: Context, id: String): String? {
        val file = synchronized(files) { files.remove(id) } ?: return null
        val name = "MasBrowser-Rec-" + System.currentTimeMillis() + ".webm"
        val saved = HlsDownloader.publish(context, file, name)
        return if (saved) name else null
    }
}
