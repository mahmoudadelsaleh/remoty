package com.mahmoudadel.masbrowser.tv

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * The phone (or any browser on the LAN) drives the TV over plain HTTP on one port. There is
 * no PIN, no token and no session: every request is a GET that carries what it needs, so a
 * dropped socket is never a failure. That also means anyone on the same Wi-Fi can control
 * the browser, which the app says plainly on screen.
 *
 *   GET /status                    JSON: url, title, focus, clients, version
 *   GET /key/<up|down|left|right|enter|back|home|refresh|menu|pointer|del>
 *   GET /text?v=<url encoded>      types into whatever the page has focused
 *   GET /url?v=<url encoded>       opens a page
 *   GET /fav                       favourites as JSON
 *   GET /fav/save?old=..&t=..&u=..
 *   GET /fav/delete?u=..
 *   GET /fav/move?u=..&d=-1|1
 *   GET /                          the pairing page with the QR and the endpoint list
 */
class ControlServer(
    private val port: Int,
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
        fun quickLinks(): JSONObject
        fun saveQuick(index: Int, title: String, url: String)
        fun removeQuick(index: Int)
        fun moveQuick(index: Int, delta: Int)
        fun message(text: String)
        fun closeMessage()
    }

    private val clients = ConcurrentHashMap<String, Long>()
    private val blocked: MutableSet<String> = Collections.synchronizedSet(HashSet<String>())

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

    /** Forgets every caller and refuses them until [allowAll]. Returns how many were dropped. */
    fun disconnectAll(): Int {
        val count = clients.size
        blocked.addAll(clients.keys)
        clients.clear()
        return count
    }

    fun allowAll() {
        blocked.clear()
    }

    fun blockedCount(): Int = blocked.size

    fun activeClients(): List<Pair<String, Long>> {
        val now = System.currentTimeMillis()
        clients.entries.removeAll { now - it.value > STALE_MS }
        return clients.entries.map { it.key to ((now - it.value) / 1000L) }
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
            while (true) {
                val line = input.readLine() ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                val name = line.substring(0, colon).trim().lowercase(Locale.US)
                if (name == "content-length") length = line.substring(colon + 1).trim().toIntOrNull() ?: 0
            }
            val body = readBody(input, length)
            path = target.substringBefore('?')
            val params = parseQuery(target.substringAfter('?', ""))

            if (method == "GET" && (path == "/" || path == "/index.html" || path == "/qr")) {
                sendRaw(socket, 200, "text/html; charset=utf-8", handler.page())
                Diagnostics.record(path, 200, from)
                return
            }
            if (path == "/ping") {
                val response = JSONObject()
                response.put("app", "Mas Browser")
                response.put("version", Wire.APP_VERSION)
                send(socket, 200, response.toString())
                Diagnostics.record(path, 200, from)
                return
            }
            if (blocked.contains(from)) {
                send(socket, 403, JSONObject().put("error", "blocked").toString())
                Diagnostics.record(path, 403, from)
                return
            }
            clients[from] = System.currentTimeMillis()

            val response: JSONObject
            when {
                path == "/status" || path == "/state" -> {
                    val json = handler.state()
                    val list = JSONArray()
                    for (client in activeClients()) {
                        val entry = JSONObject()
                        entry.put("ip", client.first)
                        entry.put("ago", client.second)
                        list.put(entry)
                    }
                    json.put("clients", list)
                    response = json
                }
                path.startsWith("/key/") -> {
                    val name = path.removePrefix("/key/").lowercase(Locale.US)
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
                path == "/message" -> {
                    val text = params["v"] ?: ""
                    if (text.isBlank()) {
                        code = 400
                        response = JSONObject().put("error", "v")
                    } else {
                        handler.message(text)
                        response = JSONObject().put("ok", true)
                    }
                }
                path == "/message/close" -> {
                    handler.closeMessage()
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
                path == "/quick" -> response = handler.quickLinks()
                path == "/quick/save" -> {
                    val url = params["v"] ?: params["u"] ?: ""
                    if (url.isEmpty()) {
                        code = 400
                        response = JSONObject().put("error", "v")
                    } else {
                        val index = (params["i"] ?: "").toIntOrNull() ?: -1
                        handler.saveQuick(index, params["t"] ?: "", url)
                        response = JSONObject().put("ok", true)
                    }
                }
                path == "/quick/delete" -> {
                    handler.removeQuick((params["i"] ?: "").toIntOrNull() ?: -1)
                    response = JSONObject().put("ok", true)
                }
                path == "/quick/move" -> {
                    handler.moveQuick(
                        (params["i"] ?: "").toIntOrNull() ?: -1,
                        (params["d"] ?: "0").toIntOrNull() ?: 0
                    )
                    response = JSONObject().put("ok", true)
                }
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
                    handler.key(jsonOf(body).optString("k", "").lowercase(Locale.US))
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
            send(socket, code, response.toString())
            Diagnostics.record(path, code, from)
        } catch (t: Throwable) {
            Log.w(TAG, "request failed", t)
            Diagnostics.record(if (path.isEmpty()) "?" else path, 0, from)
        } finally {
            try { socket.close() } catch (t: Throwable) {}
        }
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
            "Access-Control-Allow-Headers: Content-Type\r\n" +
            "Connection: close\r\n\r\n"
        val out: OutputStream = socket.getOutputStream()
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private companion object {
        const val TAG = "MasBrowserTv/Ctl"
        const val STALE_MS = 60_000L
    }
}
