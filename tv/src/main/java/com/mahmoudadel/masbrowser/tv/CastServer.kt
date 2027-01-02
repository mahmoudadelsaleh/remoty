package com.mahmoudadel.masbrowser.tv

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Locale

/**
 * What the phone sends to: one port on the LAN. There is no code to type: the first time a
 * phone shows up the TV asks about it on screen, and a phone that was approved is remembered,
 * so every later send goes straight through. Receiving can be switched off from the TV menu.
 *
 *   GET  /info                                   name, version, whether the TV is awake
 *   POST /cast/file?n=<name>&k=<kind>            raw bytes, played as soon as they land
 *   GET  /cast/link?u=<url>&t=<title>            a link the TV plays itself
 *   GET  /cast/play | /cast/pause | /cast/stop
 *   GET  /cast/seek?ms=<milliseconds>
 *   GET  /cast/state                             what is playing and where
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
        /** Asks the TV about a phone it has not seen before; true means it may send now. */
        fun approve(deviceId: String, deviceName: String): Boolean
        fun receiveFile(file: File, kind: String, title: String): String
        fun receiveLink(url: String, kind: String, title: String): String
        fun control(action: String, ms: Long)
        fun state(): JSONObject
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
                Log.i(TAG, "cast server on " + port)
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
                Log.w(TAG, "cast server failed on " + port, t)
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
                json.put("app", "Mas Browser")
                json.put("version", Wire.APP_VERSION)
                json.put("ready", handler.ready())
                send(socket, 200, json.toString())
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
                    val shown = handler.receiveFile(file, kind, name)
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
                path == "/cast/play" -> {
                    handler.control("play", 0L)
                    send(socket, 200, JSONObject().put("ok", true).toString())
                }
                path == "/cast/pause" -> {
                    handler.control("pause", 0L)
                    send(socket, 200, JSONObject().put("ok", true).toString())
                }
                path == "/cast/stop" -> {
                    handler.control("stop", 0L)
                    send(socket, 200, JSONObject().put("ok", true).toString())
                }
                path == "/cast/seek" -> {
                    handler.control("seek", (params["ms"] ?: "0").toLongOrNull() ?: 0L)
                    send(socket, 200, JSONObject().put("ok", true).toString())
                }
                path == "/cast/state" -> send(socket, 200, handler.state().toString())
                else -> send(socket, 404, JSONObject().put("error", "not found").toString())
            }
            Log.i(TAG, method + " " + path + " from " + hostOf(socket))
        } catch (t: Throwable) {
            Log.w(TAG, "request failed: " + path, t)
        } finally {
            try { socket.close() } catch (t: Throwable) {}
        }
    }

    private fun hostOf(socket: Socket): String = try {
        socket.inetAddress?.hostAddress ?: ""
    } catch (t: Throwable) {
        ""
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
        const val TAG = "MasBrowserTv/CastSrv"
        const val MAX_BYTES = 1024L * 1024L * 1024L
    }
}
