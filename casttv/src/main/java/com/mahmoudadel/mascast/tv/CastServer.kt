package com.mahmoudadel.mascast.tv

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Locale

/**
 * What the phone sends to: one port on the LAN, no code and no pairing. The first time a phone
 * shows up the TV asks about it, and a phone that was approved is remembered.
 *
 *   GET  /info                                name, version, whether the TV is awake
 *   POST /cast/file?n=<name>&k=<kind>&m=<mime>  raw bytes, played as soon as they land
 *   GET  /cast/link?u=<url>&t=<title>          a link handed to the player
 *   GET  /cast/stop                            closes what this app put on screen
 *   GET  /media/<name>?t=<mime>                the file itself, for the player on the TV
 *
 * The body is read as bytes, never as text, and the declared length is checked against what
 * actually arrived so a dropped upload never becomes a broken file on the TV.
 */
class CastServer(
    private val context: Context,
    private val port: Int,
    private val handler: Handler
) {
    interface Handler {
        fun ready(): Boolean
        fun approve(deviceId: String, deviceName: String): Boolean
        fun receiveFile(file: File, kind: String, title: String, mime: String): String
        fun receiveLink(url: String, kind: String, title: String): String
        fun stop()
    }

    @Volatile
    private var running = false
    private var server: ServerSocket? = null

    fun start() {
        if (running) return
        running = true
        val worker = Thread {
            try {
                val socket = ServerSocket(port)
                socket.reuseAddress = true
                server = socket
                Log.i(TAG, "receiving on " + port)
                while (running) {
                    val client = try {
                        socket.accept()
                    } catch (t: Throwable) {
                        break
                    }
                    val t = Thread { serve(client) }
                    t.isDaemon = true
                    t.start()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "cannot listen on " + port, t)
            }
        }
        worker.isDaemon = true
        worker.start()
    }

    fun stop() {
        running = false
        try { server?.close() } catch (t: Throwable) {}
        server = null
    }

    private fun serve(socket: Socket) {
        var path = "?"
        try {
            socket.soTimeout = 30_000
            val input = socket.getInputStream()
            val head = readHead(input) ?: return
            val lines = head.split("\r\n")
            val requestLine = lines.firstOrNull() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.US)
            val target = parts[1]
            path = target.substringBefore('?')
            val params = parseQuery(target.substringAfter('?', ""))

            var length = 0L
            var mime = ""
            var device = ""
            var deviceName = ""
            for (line in lines.drop(1)) {
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                when (line.substring(0, colon).trim().lowercase(Locale.US)) {
                    "content-length" -> length = line.substring(colon + 1).trim().toLongOrNull() ?: 0L
                    "content-type" -> mime = line.substring(colon + 1).trim()
                    "x-mas-device" -> device = decode(line.substring(colon + 1).trim())
                    "x-mas-name" -> deviceName = decode(line.substring(colon + 1).trim())
                }
            }

            if (path == "/info") {
                val json = JSONObject()
                json.put("app", "MasCast")
                json.put("version", Wire.APP_VERSION)
                json.put("ready", handler.ready())
                send(socket, 200, json.toString())
                return
            }

            // The player on the TV reads the file from here, so this one route carries no phone check.
            if (path.startsWith("/media/")) {
                serveMedia(socket, path.removePrefix("/media/"), params["t"] ?: "", lines)
                return
            }

            if (!path.startsWith("/cast/")) {
                send(socket, 404, JSONObject().put("error", "not found").toString())
                return
            }

            if (!handler.approve(device, deviceName)) {
                val json = JSONObject()
                json.put("error", "trust")
                json.put("reason", if (handler.ready()) "refused" else "asleep")
                send(socket, 403, json.toString())
                return
            }

            when {
                method == "POST" && path == "/cast/file" -> {
                    if (length <= 0L) {
                        send(socket, 400, JSONObject().put("error", "empty").toString())
                        return
                    }
                    if (length > MAX_BYTES) {
                        send(socket, 413, JSONObject().put("error", "too big").toString())
                        return
                    }
                    val name = Cast.tidy(params["n"] ?: "media")
                    val kind = params["k"] ?: Cast.kindOf(name, mime)
                    val stamp = System.currentTimeMillis()
                    val file = File(Cast.folder(context), stamp.toString() + "-" + name)
                    val written = readTo(input, file, length)
                    if (written != length) {
                        file.delete()
                        send(socket, 400, JSONObject().put("error", "short").toString())
                        return
                    }
                    Cast.prune(context, file.absolutePath)
                    val shown = handler.receiveFile(file, kind, name, mime.ifBlank { Cast.mimeOf(kind) })
                    val json = JSONObject()
                    json.put("ok", true)
                    json.put("shown", shown)
                    json.put("kind", kind)
                    json.put("name", name)
                    json.put("bytes", written)
                    send(socket, 200, json.toString())
                }
                path == "/cast/link" -> {
                    val url = params["u"] ?: ""
                    if (url.isBlank()) {
                        send(socket, 400, JSONObject().put("error", "u").toString())
                        return
                    }
                    val title = params["t"]?.takeIf { it.isNotBlank() } ?: url.substringAfterLast('/')
                    val kind = params["k"] ?: Cast.kindOf(url, "")
                    val shown = handler.receiveLink(url, kind, title)
                    val json = JSONObject()
                    json.put("ok", true)
                    json.put("shown", shown)
                    json.put("kind", kind)
                    send(socket, 200, json.toString())
                }
                path == "/cast/stop" -> {
                    handler.stop()
                    send(socket, 200, JSONObject().put("ok", true).toString())
                }
                path == "/cast/state" -> {
                    val json = JSONObject()
                    json.put("ok", true)
                    json.put("active", CastActivity.current != null)
                    json.put("title", CastActivity.current?.titleText() ?: "")
                    send(socket, 200, json.toString())
                }
                else -> send(socket, 404, JSONObject().put("error", "not found").toString())
            }
        } catch (t: Throwable) {
            Log.w(TAG, "request failed: " + path, t)
        } finally {
            try { socket.close() } catch (t: Throwable) {}
        }
    }

    /** Serves the file to the player on the TV, with the byte ranges a player needs to seek. */
    private fun serveMedia(socket: Socket, rawName: String, mime: String, lines: List<String>) {
        val name = File(decode(rawName)).name
        val file = File(Cast.folder(context), name)
        if (!file.exists() || !file.isFile) {
            send(socket, 404, JSONObject().put("error", "no file").toString())
            return
        }
        var start = 0L
        var end = -1L
        for (line in lines) {
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            if (line.substring(0, colon).trim().lowercase(Locale.US) != "range") continue
            val match = Regex("bytes=(\\d*)-(\\d*)").find(line.substring(colon + 1).trim()) ?: continue
            start = match.groupValues[1].toLongOrNull() ?: 0L
            end = match.groupValues[2].toLongOrNull() ?: -1L
        }
        val total = file.length()
        val last = if (end in 0 until total) end else total - 1
        val partial = start > 0 || end >= 0
        val length = if (total > 0) last - start + 1 else 0L
        val head = StringBuilder()
        head.append(if (partial && total > 0) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
        head.append("Content-Type: ").append(mime.ifBlank { "application/octet-stream" }).append("\r\n")
        head.append("Content-Length: ").append(length).append("\r\n")
        head.append("Accept-Ranges: bytes\r\n")
        if (partial && total > 0) head.append("Content-Range: bytes ").append(start).append("-").append(last).append("/").append(total).append("\r\n")
        head.append("Connection: close\r\n\r\n")
        val out: OutputStream = socket.getOutputStream()
        out.write(head.toString().toByteArray(Charsets.UTF_8))
        if (lines.firstOrNull()?.startsWith("HEAD") == true) {
            out.flush()
            return
        }
        FileInputStream(file).use { source ->
            var skipped = 0L
            while (skipped < start) {
                val moved = source.skip(start - skipped)
                if (moved <= 0) break
                skipped += moved
            }
            val buffer = ByteArray(128 * 1024)
            var left = length
            while (left > 0) {
                val want = minOf(buffer.size.toLong(), left).toInt()
                val read = source.read(buffer, 0, want)
                if (read <= 0) break
                out.write(buffer, 0, read)
                left -= read
            }
        }
        out.flush()
    }

    private fun readHead(input: InputStream): String? {
        val buffer = StringBuilder()
        var last = -1
        while (buffer.length < 8192) {
            val b = input.read()
            if (b < 0) break
            if (b == '\n'.code && last == '\r'.code) break
            buffer.append(b.toChar())
            last = b
        }
        if (buffer.isEmpty()) return null
        return buffer.toString().replace("\r", "")
    }

    private fun readTo(input: InputStream, file: File, length: Long): Long {
        var total = 0L
        try {
            BufferedOutputStream(FileOutputStream(file)).use { out ->
                val chunk = ByteArray(64 * 1024)
                while (total < length) {
                    val want = minOf(chunk.size.toLong(), length - total).toInt()
                    val read = input.read(chunk, 0, want)
                    if (read <= 0) break
                    out.write(chunk, 0, read)
                    total += read
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "write failed", t)
        }
        return total
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isEmpty()) return emptyMap()
        val out = HashMap<String, String>()
        for (pair in query.split("&")) {
            if (pair.isEmpty()) continue
            val key = decode(pair.substringBefore('='))
            val value = if (pair.contains('=')) decode(pair.substringAfter('=')) else ""
            out[key] = value
        }
        return out
    }

    private fun decode(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (t: Throwable) {
        value
    }

    private fun send(socket: Socket, code: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 " + code + " " + (if (code == 200) "OK" else "ERR") + "\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: " + bytes.size + "\r\n" +
            "Connection: close\r\n\r\n"
        val out: OutputStream = socket.getOutputStream()
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private companion object {
        const val TAG = "MasCastTv/Server"
        const val MAX_BYTES = 1024L * 1024L * 1024L
    }
}
