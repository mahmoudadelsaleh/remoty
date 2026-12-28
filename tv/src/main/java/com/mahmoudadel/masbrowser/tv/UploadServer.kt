package com.mahmoudadel.masbrowser.tv

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale

/**
 * The phone sends a file here (port 47821) and the TV installs it after a confirmation.
 *
 * The body is raw bytes, so this server reads the socket as bytes, never as text. The size
 * is the Content-Length the phone declares, and it is checked against the bytes actually
 * written: a short upload is refused instead of being installed as a broken file.
 *
 * Only this port asks for the transfer password. The browsing control port stays open.
 */
class UploadServer(
    private val context: Context,
    private val port: Int,
    private val onReceived: (File) -> Unit
) {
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
                Log.i(TAG, "upload server on " + port)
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
                Log.w(TAG, "upload server failed on " + port, t)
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
        try {
            socket.soTimeout = 20000
            val input = socket.getInputStream()
            val head = readHead(input) ?: return
            val lines = head.split("\r\n")
            val requestLine = lines.firstOrNull() ?: return
            val method = requestLine.substringBefore(' ').uppercase(Locale.US)
            val target = requestLine.split(" ").getOrNull(1) ?: "/"
            val path = target.substringBefore('?')

            var length = -1L
            var password = ""
            var fileName = "upload.apk"
            for (line in lines.drop(1)) {
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                val name = line.substring(0, colon).trim().lowercase(Locale.US)
                val value = line.substring(colon + 1).trim()
                when (name) {
                    "content-length" -> length = value.toLongOrNull() ?: -1L
                    "x-password" -> password = value
                    "x-file-name" -> fileName = value
                }
            }

            if (method != "POST" || path != "/install") {
                sendJson(socket, 404, JSONObject().put("error", "not found"))
                return
            }
            if (!Transfers.passwordMatches(password, Transfers.password(context))) {
                sendJson(socket, 403, JSONObject().put("error", "password"))
                return
            }
            if (length <= 0) {
                sendJson(socket, 411, JSONObject().put("error", "length"))
                return
            }
            if (length > MAX_BYTES) {
                sendJson(socket, 413, JSONObject().put("error", "too big"))
                return
            }

            val decoded = try {
                java.net.URLDecoder.decode(fileName, "UTF-8")
            } catch (t: Throwable) {
                fileName
            }
            val destination = File(Transfers.receivedDir(context), Transfers.safeName(decoded))
            var written = 0L
            var out: FileOutputStream? = null
            try {
                out = FileOutputStream(destination)
                val buffer = ByteArray(64 * 1024)
                var remaining = length
                while (remaining > 0) {
                    val want = if (remaining < buffer.size) remaining.toInt() else buffer.size
                    val read = input.read(buffer, 0, want)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    written += read
                    remaining -= read
                }
                out.flush()
            } finally {
                try { out?.close() } catch (t: Throwable) {}
            }

            if (written != length) {
                destination.delete()
                sendJson(socket, 400, JSONObject().put("error", "short").put("got", written).put("want", length))
                return
            }
            val reply = JSONObject()
            reply.put("ok", true)
            reply.put("name", destination.name)
            reply.put("size", written)
            sendJson(socket, 200, reply)
            onReceived(destination)
        } catch (t: Throwable) {
            Log.w(TAG, "upload failed", t)
            try { sendJson(socket, 500, JSONObject().put("error", "failed")) } catch (ignored: Throwable) {}
        } finally {
            try { socket.close() } catch (t: Throwable) {}
        }
    }

    /** Reads the request line and headers, stopping at the blank line, without eating the body. */
    private fun readHead(input: InputStream): String? {
        val headers = StringBuilder()
        val line = StringBuilder()
        var pendingCr = false
        while (headers.length < 8192) {
            val value = input.read()
            if (value < 0) {
                if (headers.isEmpty() && line.isEmpty()) return null
                return headers.toString() + line.toString()
            }
            if (pendingCr) {
                pendingCr = false
                if (value == '\n'.code) {
                    if (line.isEmpty()) return headers.toString()
                    headers.append(line).append("\r\n")
                    line.setLength(0)
                    continue
                }
                line.append('\r')
            }
            if (value == '\r'.code) {
                pendingCr = true
            } else {
                line.append(value.toChar())
            }
        }
        return headers.toString()
    }

    private fun sendJson(socket: Socket, code: Int, body: JSONObject) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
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
        const val TAG = "MasBrowserTv/Upload"
        const val MAX_BYTES = 300L * 1024L * 1024L
    }
}
