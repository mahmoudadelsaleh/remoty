package com.mahmoudadel.masbrowser.phone

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import android.os.Build
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Sends to the TV over the LAN: the file itself, or a link the TV plays by itself. There is no
 * code and no account; the TV asks once about this phone and remembers the answer.
 */
object CastSender {

    data class Reply(val code: Int, val json: JSONObject?) {
        val ok: Boolean get() = code in 200..299
        val trust: Boolean get() = json?.optString("error") == "trust"
        val shown: String get() = json?.optString("shown") ?: ""
    }

    fun deviceId(context: Context): String = try {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
    } catch (t: Throwable) {
        ""
    }

    fun deviceName(): String {
        val maker = Build.MANUFACTURER?.trim() ?: ""
        val model = Build.MODEL?.trim() ?: ""
        val name = if (model.lowercase(Locale.US).startsWith(maker.lowercase(Locale.US))) model else (maker + " " + model).trim()
        return if (name.isBlank()) "موبايل" else name
    }

    fun info(context: Context, host: String): JSONObject? = read(context, host, "/info", 2500)

    fun state(context: Context, host: String): JSONObject? = read(context, host, "/cast/state", 2500)

    fun control(context: Context, host: String, action: String): Reply = call(context, host, "/cast/" + action, 3000)

    fun sendLink(context: Context, host: String, url: String, title: String): Reply =
        call(context, host, "/cast/link?u=" + encode(url) + "&t=" + encode(title), 65_000)

    /** Streams the file so a big video never sits in memory, and reports how far it got. */
    fun sendFile(
        context: Context,
        host: String,
        uri: Uri,
        name: String,
        kind: String,
        onProgress: (Int) -> Unit
    ): Reply {
        val size = sizeOf(context, uri)
        val connection = try {
            val target = "http://" + host + ":" + Wire.CAST_PORT + "/cast/file?n=" + encode(name) + "&k=" + encode(kind)
            URL(target).openConnection() as HttpURLConnection
        } catch (t: Throwable) {
            return Reply(0, null)
        }
        return try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = 5000
            connection.readTimeout = 300_000
            stamp(connection, context)
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            val input = context.contentResolver.openInputStream(uri) ?: return Reply(0, null)
            input.use { source ->
                if (size > 0) {
                    connection.setFixedLengthStreamingMode(size)
                    connection.outputStream.use { out ->
                        val chunk = ByteArray(128 * 1024)
                        var sent = 0L
                        var lastTick = 0L
                        while (true) {
                            val read = source.read(chunk)
                            if (read <= 0) break
                            out.write(chunk, 0, read)
                            sent += read
                            val percent = ((sent * 100) / size).toInt().coerceIn(0, 100)
                            val now = System.currentTimeMillis()
                            if (now - lastTick > 400 || percent == 100) {
                                lastTick = now
                                onProgress(percent)
                            }
                        }
                        out.flush()
                    }
                } else {
                    val bytes = source.readBytes()
                    connection.setFixedLengthStreamingMode(bytes.size)
                    connection.outputStream.use { it.write(bytes) }
                    onProgress(100)
                }
            }
            val code = connection.responseCode
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            Reply(code, try { JSONObject(if (text.isBlank()) "{}" else text) } catch (t: Throwable) { null })
        } catch (t: Throwable) {
            Reply(0, null)
        } finally {
            try { connection.disconnect() } catch (t: Throwable) {}
        }
    }

    private fun read(context: Context, host: String, path: String, timeout: Int): JSONObject? {
        val reply = call(context, host, path, timeout)
        return reply.json
    }

    private fun call(context: Context, host: String, path: String, timeout: Int): Reply {
        val connection = try {
            URL("http://" + host + ":" + Wire.CAST_PORT + path).openConnection() as HttpURLConnection
        } catch (t: Throwable) {
            return Reply(0, null)
        }
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 4000
            connection.readTimeout = timeout
            stamp(connection, context)
            val code = connection.responseCode
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            Reply(code, try { JSONObject(if (text.isBlank()) "{}" else text) } catch (t: Throwable) { null })
        } catch (t: Throwable) {
            Reply(0, null)
        } finally {
            try { connection.disconnect() } catch (t: Throwable) {}
        }
    }

    /** Tells the TV which phone this is, so it asks once and then remembers. */
    private fun stamp(connection: HttpURLConnection, context: Context) {
        val id = deviceId(context)
        if (id.isNotBlank()) connection.setRequestProperty("X-Mas-Device", encode(id))
        connection.setRequestProperty("X-Mas-Name", encode(deviceName()))
    }

    fun sizeOf(context: Context, uri: Uri): Long {
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                    return cursor.getLong(index)
                }
            }
        } catch (t: Throwable) {
        }
        return -1L
    }

    fun nameOf(context: Context, uri: Uri): String {
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) {
                    val name = cursor.getString(index) ?: ""
                    if (name.isNotBlank()) return name
                }
            }
        } catch (t: Throwable) {
        }
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
        return "media-" + stamp
    }

    fun kindOf(name: String, mime: String): String {
        val m = mime.lowercase(Locale.US)
        if (m.startsWith("image/")) return "image"
        if (m.startsWith("audio/")) return "audio"
        if (m.startsWith("video/")) return "video"
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif" -> "image"
            "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "amr" -> "audio"
            else -> "video"
        }
    }

    private fun encode(value: String): String = try {
        URLEncoder.encode(value, "UTF-8")
    } catch (t: Throwable) {
        value
    }
}
