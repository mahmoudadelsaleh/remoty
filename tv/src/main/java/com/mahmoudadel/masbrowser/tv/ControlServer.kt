package com.mahmoudadel.masbrowser.tv

import java.util.Locale

import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket

/**
 * The phone controller talks to this over the LAN: plain HTTP on one port, the 4 digit PIN
 * from the TV screen in the X-Pin header, JSON in and out. No pairing, no cloud.
 */
class ControlServer(
    private val port: Int,
    private val pin: () -> String,
    private val handler: Handler
) {
    interface Handler {
        fun state(): JSONObject
        fun key(name: String)
        fun text(value: String)
        fun open(url: String)
        fun page(): String
        fun favorites(): JSONObject
        fun saveFavorite(oldUrl: String, title: String, url: String)
        fun removeFavorite(url: String)
        fun moveFavorite(url: String, delta: Int)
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
                Log.i(TAG, "control server on " + port)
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
                Log.w(TAG, "control server failed on " + port, t)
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
            socket.soTimeout = 8000
            val input = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val requestLine = input.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.US)
            val target = parts[1]
            var length = 0
            var givenPin = ""
            while (true) {
                val line = input.readLine() ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                val name = line.substring(0, colon).trim().lowercase(Locale.US)
                val value = line.substring(colon + 1).trim()
                when (name) {
                    "content-length" -> length = value.toIntOrNull() ?: 0
                    "x-pin" -> givenPin = value
                }
            }
            val body = readBody(input, length)
            val path = target.substringBefore('?')
            if (method == "GET" && (path == "/" || path == "/index.html" || path == "/qr")) {
                sendRaw(socket, 200, "text/html; charset=utf-8", handler.page())
                return
            }
            val queryPin = if (target.contains("pin=")) target.substringAfter("pin=").substringBefore('&') else ""
            val effectivePin = if (givenPin.isNotEmpty()) givenPin else queryPin

            var code = 200
            val response: JSONObject
            when {
                method == "OPTIONS" -> {
                    code = 204
                    response = JSONObject()
                }
                path == "/ping" -> response = JSONObject().apply {
                    put("app", "Mas Browser")
                    put("version", Wire.APP_VERSION)
                    put("pinRequired", true)
                }
                Digits.latin(effectivePin).trim() != Digits.latin(pin()).trim() -> {
                    code = 401
                    response = JSONObject().put("error", "pin")
                }
                method == "GET" && path == "/state" -> response = handler.state()
                method == "GET" && path == "/fav" -> response = handler.favorites()
                method == "POST" && path == "/fav/save" -> {
                    val bodyJson = jsonOf(body)
                    val url = bodyJson.optString("u", "")
                    if (url.isEmpty()) {
                        code = 400
                        response = JSONObject().put("error", "u")
                    } else {
                        handler.saveFavorite(bodyJson.optString("old", ""), bodyJson.optString("t", ""), url)
                        response = JSONObject().put("ok", true)
                    }
                }
                method == "POST" && path == "/fav/delete" -> {
                    handler.removeFavorite(jsonOf(body).optString("u", ""))
                    response = JSONObject().put("ok", true)
                }
                method == "POST" && path == "/fav/move" -> {
                    val bodyJson = jsonOf(body)
                    handler.moveFavorite(bodyJson.optString("u", ""), bodyJson.optInt("d", 0))
                    response = JSONObject().put("ok", true)
                }
                method == "POST" && path == "/key" -> {
                    val key = jsonOf(body).optString("k", "")
                    if (key.isEmpty()) {
                        code = 400
                        response = JSONObject().put("error", "k")
                    } else {
                        handler.key(key)
                        response = JSONObject().put("ok", true)
                    }
                }
                method == "POST" && path == "/text" -> {
                    handler.text(jsonOf(body).optString("t", ""))
                    response = JSONObject().put("ok", true)
                }
                method == "POST" && path == "/url" -> {
                    val url = jsonOf(body).optString("u", "")
                    if (url.isEmpty()) {
                        code = 400
                        response = JSONObject().put("error", "u")
                    } else {
                        handler.open(url)
                        response = JSONObject().put("ok", true)
                    }
                }
                else -> {
                    code = 404
                    response = JSONObject().put("error", "not found")
                }
            }
            send(socket, code, response.toString())
        } catch (t: Throwable) {
            Log.w(TAG, "request failed", t)
        } finally {
            try { socket.close() } catch (t: Throwable) {}
        }
    }

    private fun jsonOf(body: String): JSONObject = try {
        JSONObject(body)
    } catch (t: Throwable) {
        JSONObject()
    }

    private fun readBody(input: BufferedReader, length: Int): String {
        if (length <= 0) return ""
        val buffer = CharArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(buffer, read, length - read)
            if (n <= 0) break
            read += n
        }
        return String(buffer, 0, read)
    }

    private fun send(socket: Socket, code: Int, body: String) {
        sendRaw(socket, code, "application/json; charset=utf-8", body)
    }

    private fun sendRaw(socket: Socket, code: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 " + code + " " + (if (code == 200) "OK" else "ERR") + "\r\n" +
            "Content-Type: " + contentType + "\r\n" +
            "Content-Length: " + bytes.size + "\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Access-Control-Allow-Headers: X-Pin, Content-Type\r\n" +
            "Connection: close\r\n\r\n"
        val out: OutputStream = socket.getOutputStream()
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private companion object {
        const val TAG = "MasBrowserTv/Ctl"
    }
}
