package com.mahmoudadel.masbrowser.tv

import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Locale

/**
 * The phone (or any browser) drives the TV over plain HTTP on one port. Stateless on
 * purpose: every request carries the PIN in the query string, there is no session and no
 * persistent connection, so a dropped socket is never a failure.
 *
 *   GET /status?pin=..                  JSON: url, title, focus, pin, version
 *   GET /key/<up|down|left|right|enter|back|home|refresh|menu|pointer|del>?pin=..
 *   GET /text?pin=..&v=<url encoded>    types into whatever the page has focused
 *   GET /url?pin=..&v=<url encoded>     opens a page
 *   GET /fav?pin=..                     favourites as JSON
 *   GET /fav/save?pin=..&old=..&t=..&u=..
 *   GET /fav/delete?pin=..&u=..
 *   GET /fav/move?pin=..&u=..&d=-1|1
 *   GET /                               the pairing page with the PIN and the QR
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
                Diagnostics.serverState = "شغال"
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
                Diagnostics.serverState = "فشل: " + (t.message ?: "مش قادر أفتح البورت")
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
        Diagnostics.serverState = "مقفول"
    }

    private fun serve(socket: Socket) {
        var path = ""
        var code = 200
        val from = try {
            socket.inetAddress?.hostAddress ?: ""
        } catch (t: Throwable) {
            ""
        }
        try {
            socket.soTimeout = 8000
            val input = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val requestLine = input.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.US)
            val target = parts[1]
            var length = 0
            var headerPin = ""
            while (true) {
                val line = input.readLine() ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                val name = line.substring(0, colon).trim().lowercase(Locale.US)
                val value = line.substring(colon + 1).trim()
                when (name) {
                    "content-length" -> length = value.toIntOrNull() ?: 0
                    "x-pin" -> headerPin = value
                }
            }
            val body = readBody(input, length)
            path = target.substringBefore('?')
            val params = parseQuery(target.substringAfter('?', ""))

            val givenPin = params["pin"] ?: headerPin
            val expectedPin = pin()

            if (method == "GET" && (path == "/" || path == "/index.html" || path == "/qr")) {
                sendRaw(socket, 200, "text/html; charset=utf-8", handler.page())
                Diagnostics.record(path, 200, from)
                return
            }
            if (path == "/ping") {
                val response = JSONObject()
                response.put("app", "Mas Browser")
                response.put("version", Wire.APP_VERSION)
                response.put("pinRequired", true)
                send(socket, 200, response.toString())
                Diagnostics.record(path, 200, from)
                return
            }

            val response: JSONObject
            if (!samePin(givenPin, expectedPin)) {
                code = 401
                // The page at / already shows this PIN to anyone on the LAN, so naming it
                // here costs nothing and makes a rejected call diagnosable in one screenshot.
                response = JSONObject().put("error", "pin").put("expected", expectedPin)
            } else {
                when {
                    path == "/status" || path == "/state" -> response = handler.state()
                    path.startsWith("/key/") -> {
                        val name = path.removePrefix("/key/")
                        if (name.isEmpty()) {
                            code = 400
                            response = JSONObject().put("error", "key")
                        } else {
                            handler.key(name)
                            response = JSONObject().put("ok", true).put("key", name)
                        }
                    }
                    path == "/text" -> {
                        handler.text(params["v"] ?: "")
                        response = JSONObject().put("ok", true)
                    }
                    path == "/url" -> {
                        val url = params["v"] ?: ""
                        if (url.isEmpty()) {
                            code = 400
                            response = JSONObject().put("error", "v")
                        } else {
                            handler.open(url)
                            response = JSONObject().put("ok", true)
                        }
                    }
                    path == "/fav" -> response = handler.favorites()
                    path == "/fav/save" -> {
                        val url = params["u"] ?: ""
                        if (url.isEmpty()) {
                            code = 400
                            response = JSONObject().put("error", "u")
                        } else {
                            handler.saveFavorite(params["old"] ?: "", params["t"] ?: "", url)
                            response = JSONObject().put("ok", true)
                        }
                    }
                    path == "/fav/delete" -> {
                        handler.removeFavorite(params["u"] ?: "")
                        response = JSONObject().put("ok", true)
                    }
                    path == "/fav/move" -> {
                        handler.moveFavorite(params["u"] ?: "", (params["d"] ?: "0").toIntOrNull() ?: 0)
                        response = JSONObject().put("ok", true)
                    }
                    method == "POST" && path == "/key" -> {
                        val name = jsonOf(body).optString("k", "")
                        handler.key(name)
                        response = JSONObject().put("ok", true)
                    }
                    method == "POST" && path == "/text" -> {
                        handler.text(jsonOf(body).optString("t", ""))
                        response = JSONObject().put("ok", true)
                    }
                    method == "POST" && path == "/url" -> {
                        handler.open(jsonOf(body).optString("u", ""))
                        response = JSONObject().put("ok", true)
                    }
                    else -> {
                        code = 404
                        response = JSONObject().put("error", "not found")
                    }
                }
            }
            send(socket, code, response.toString())
            Diagnostics.record(path, code, from)
        } catch (t: Throwable) {
            Log.w(TAG, "request failed", t)
            Diagnostics.record(if (path.isEmpty()) "?" else path, 0, from)
        } finally {
            try { socket.close() } catch (t: Throwable) {}
        }
    }

    /** Trimmed, digit shapes folded, case-insensitive: the comparison can never fail on shape. */
    private fun samePin(given: String, expected: String): Boolean =
        Digits.latin(given).trim().uppercase(Locale.US) == Digits.latin(expected).trim().uppercase(Locale.US)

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
