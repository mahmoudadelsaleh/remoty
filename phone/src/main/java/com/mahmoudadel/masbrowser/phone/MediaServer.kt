package com.mahmoudadel.masbrowser.phone

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Locale

/**
 * Serves the file the phone is sharing so a screen that only speaks DLNA can pull it. It is a
 * plain read-only HTTP endpoint on the phone, with the byte ranges a TV needs to seek.
 */
object MediaServer {

    private const val TAG = "MasPhone/Media"

    @Volatile
    private var port = 0

    @Volatile
    private var running = false

    private var server: ServerSocket? = null

    @Volatile
    private var shared: Shared? = null

    private data class Shared(val context: Context, val uri: Uri, val size: Long, val mime: String)

    fun offer(context: Context, uri: Uri, size: Long, mime: String, name: String): String? {
        val p = ensure()
        if (p <= 0) return null
        shared = Shared(context.applicationContext, uri, size, mime)
        val safe = name.replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(60).ifBlank { "media" }
        return "http://" + localAddress() + ":" + p + "/media/" + safe
    }

    fun ensure(): Int {
        if (port > 0 && running) return port
        synchronized(this) {
            if (port > 0 && running) return port
            try {
                val socket = ServerSocket(0)
                server = socket
                port = socket.localPort
                running = true
                val worker = Thread {
                    while (running) {
                        val client = try {
                            socket.accept()
                        } catch (t: Throwable) {
                            break
                        }
                        val handler = Thread { serve(client) }
                        handler.isDaemon = true
                        handler.start()
                    }
                }
                worker.isDaemon = true
                worker.start()
                Log.i(TAG, "serving on " + port)
            } catch (t: Throwable) {
                Log.w(TAG, "cannot serve", t)
                port = 0
            }
        }
        return port
    }

    fun localAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val network = interfaces.nextElement()
                if (!network.isUp || network.isLoopback) continue
                val addresses = network.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (address is Inet4Address && address.isSiteLocalAddress) return address.hostAddress ?: ""
                }
            }
        } catch (t: Throwable) {
        }
        return ""
    }

    private fun serve(socket: Socket) {
        try {
            socket.soTimeout = 10_000
            val input = socket.getInputStream()
            val head = StringBuilder()
            var last = -1
            while (head.length < 4096) {
                val b = input.read()
                if (b < 0) break
                if (b == '\n'.code && last == '\r'.code) break
                head.append(b.toChar())
                last = b
            }
            val lines = head.toString().replace("\r", "").split("\n")
            val request = lines.firstOrNull() ?: return
            val method = request.substringBefore(' ').uppercase(Locale.US)
            var start = 0L
            var end = -1L
            for (line in lines.drop(1)) {
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                if (line.substring(0, colon).trim().lowercase(Locale.US) != "range") continue
                val value = line.substring(colon + 1).trim()
                val match = Regex("bytes=(\\d*)-(\\d*)").find(value) ?: continue
                start = match.groupValues[1].toLongOrNull() ?: 0L
                end = match.groupValues[2].toLongOrNull() ?: -1L
            }
            val item = shared
            if (item == null) {
                reply(socket, "404 Not Found", "text/plain", "لا يوجد ملف".toByteArray(), emptyMap())
                return
            }
            val total = item.size
            val partial = start > 0 || end >= 0
            val lastByte = when {
                total <= 0 -> -1L
                end in 0 until total -> end
                else -> total - 1
            }
            val headers = HashMap<String, String>()
            headers["Accept-Ranges"] = "bytes"
            headers["Content-Type"] = item.mime.ifBlank { "application/octet-stream" }
            headers["Connection"] = "close"
            val length = if (total > 0) (lastByte - start + 1) else -1L
            if (length >= 0) headers["Content-Length"] = length.toString()
            if (partial && total > 0) headers["Content-Range"] = "bytes " + start + "-" + lastByte + "/" + total

            val status = if (partial && total > 0) "206 Partial Content" else "200 OK"
            writeHead(socket, status, headers)
            if (method == "HEAD") return

            val stream: InputStream? = item.context.contentResolver.openInputStream(item.uri)
            if (stream == null) return
            stream.use { source ->
                var skipped = 0L
                while (skipped < start) {
                    val moved = source.skip(start - skipped)
                    if (moved <= 0) break
                    skipped += moved
                }
                val out = socket.getOutputStream()
                val buffer = ByteArray(64 * 1024)
                var left = if (length >= 0) length else Long.MAX_VALUE
                while (left > 0) {
                    val want = minOf(buffer.size.toLong(), left).toInt()
                    val read = source.read(buffer, 0, want)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    left -= read
                }
                out.flush()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "serve failed", t)
        } finally {
            try { socket.close() } catch (t: Throwable) {}
        }
    }

    private fun reply(socket: Socket, status: String, type: String, body: ByteArray, extra: Map<String, String>) {
        val headers = HashMap<String, String>(extra)
        headers["Content-Type"] = type
        headers["Content-Length"] = body.size.toString()
        headers["Connection"] = "close"
        writeHead(socket, status, headers)
        try {
            val out: OutputStream = socket.getOutputStream()
            out.write(body)
            out.flush()
        } catch (t: Throwable) {
        }
    }

    private fun writeHead(socket: Socket, status: String, headers: Map<String, String>) {
        val text = StringBuilder("HTTP/1.1 " + status + "\r\n")
        for ((key, value) in headers) text.append(key).append(": ").append(value).append("\r\n")
        text.append("\r\n")
        val out = socket.getOutputStream()
        out.write(text.toString().toByteArray(Charsets.UTF_8))
        out.flush()
    }

    private fun decode(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (t: Throwable) {
        value
    }
}
