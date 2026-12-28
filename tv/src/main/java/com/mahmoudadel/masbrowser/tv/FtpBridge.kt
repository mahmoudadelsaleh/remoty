package com.mahmoudadel.masbrowser.tv

import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

/**
 * WebView cannot render ftp://, so ftp pages are rendered by this tiny HTTP server on
 * 127.0.0.1 and the browser shows that. It only ever binds to loopback.
 */
class FtpBridge(private val onDownload: (String, String) -> Unit) {

    companion object {
        const val PORT = 47990
        private const val TAG = "MasBrowserTv/Ftp"

        fun encode(value: String): String = try {
            URLEncoder.encode(value, "UTF-8")
        } catch (t: Throwable) {
            value
        }
    }

    @Volatile
    private var running = false
    private var server: ServerSocket? = null

    fun start() {
        if (running) return
        running = true
        val worker = Thread {
            try {
                val socket = ServerSocket(PORT, 8, java.net.InetAddress.getByName("127.0.0.1"))
                server = socket
                while (running) {
                    val client = try {
                        socket.accept()
                    } catch (t: Throwable) {
                        break
                    }
                    Thread { handle(client) }.start()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "bridge failed", t)
                running = false
            }
        }
        worker.isDaemon = true
        worker.start()
    }

    fun stop() {
        running = false
        try {
            server?.close()
        } catch (t: Throwable) {
        }
        server = null
    }

    fun pageUrl(ftpUrl: String): String = "http://127.0.0.1:" + PORT + "/ftp?u=" + encode(ftpUrl)

    private fun handle(client: Socket) {
        try {
            client.soTimeout = 15000
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            var line = reader.readLine()
            while (line != null && line.isNotEmpty()) line = reader.readLine()
            val target = requestLine.split(" ").getOrNull(1) ?: "/"
            val path = target.substringBefore('?')
            val params = target.substringAfter('?', "")
            val raw = params.split('&').firstOrNull { it.startsWith("u=") }?.substringAfter('=') ?: ""
            val ftpUrl = try {
                URLDecoder.decode(raw, "UTF-8")
            } catch (t: Throwable) {
                raw
            }
            val parsed = Ftp.parse(ftpUrl)
            when {
                parsed == null -> write(client, 400, "text/plain; charset=utf-8", "رابط FTP مش مفهوم")
                path == "/get" -> stream(client, parsed)
                path == "/dl" -> {
                    val name = ftpUrl.substringAfterLast('/').ifBlank { "download.bin" }
                    onDownload("http://127.0.0.1:" + PORT + "/get?u=" + encode(ftpUrl), name)
                    write(client, 200, "text/html; charset=utf-8", simple("بدأ التحميل", "الملف بينزل في مجلد Download/Mas Browser."))
                }
                else -> {
                    val listing = try {
                        Ftp.list(parsed)
                    } catch (t: Throwable) {
                        write(client, 200, "text/html; charset=utf-8", simple("مش قادر أوصل للسيرفر", (t.message ?: "خطأ شبكة") + " — اتأكد من العنوان والمنفذ."))
                        return
                    }
                    write(client, 200, "text/html; charset=utf-8", listingPage(parsed, listing.first, listing.second))
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "request failed", t)
        } finally {
            try {
                client.close()
            } catch (t: Throwable) {
            }
        }
    }

    private fun stream(client: Socket, target: Ftp.Target) {
        val name = target.path.substringAfterLast('/').ifBlank { "download.bin" }
        val lower = name.lowercase(Locale.US)
        val mime = when {
            lower.endsWith(".html") || lower.endsWith(".htm") -> "text/html; charset=utf-8"
            lower.endsWith(".txt") || lower.endsWith(".m3u") -> "text/plain; charset=utf-8"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".mp3") -> "audio/mpeg"
            lower.endsWith(".mp4") -> "video/mp4"
            else -> "application/octet-stream"
        }
        val head = "HTTP/1.1 200 OK\r\nContent-Type: " + mime + "\r\nConnection: close\r\n\r\n"
        val out: OutputStream = client.getOutputStream()
        out.write(head.toByteArray(Charsets.UTF_8))
        out.flush()
        try {
            Ftp.fetch(target, out)
        } catch (t: Throwable) {
            Log.w(TAG, "fetch failed", t)
        }
        out.flush()
    }

    private fun write(client: Socket, code: Int, mime: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 " + code + " OK\r\nContent-Type: " + mime +
            "\r\nContent-Length: " + bytes.size + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        val out = client.getOutputStream()
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun shell(title: String, body: String): String {
        val bg = Design.hex(Design.BG)
        val surface = Design.hex(Design.SURFACE)
        val stroke = Design.hex(Design.STROKE)
        val text = Design.hex(Design.TEXT)
        val dim = Design.hex(Design.TEXT_DIM)
        val accent = Design.hex(Design.ACCENT)
        return "<!doctype html><html dir=\"rtl\" lang=\"ar\"><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=1280\"><title>" + title + "</title><style>" +
            "body{margin:0;background:$bg;color:$text;font-family:system-ui,sans-serif;padding:28px 56px}" +
            "h1{font-size:30px;margin:0 0 6px}.sub{color:$dim;font-size:16px;margin-bottom:18px}" +
            ".row{display:flex;align-items:center;gap:14px;background:$surface;border:1px solid $stroke;" +
            "border-radius:14px;padding:14px 18px;margin-bottom:8px;text-decoration:none;color:$text;font-size:19px}" +
            ".row:hover{border-color:$accent}.ico{width:34px;height:34px;border-radius:10px;background:$stroke;" +
            "display:flex;align-items:center;justify-content:center;font-size:17px;color:$accent}" +
            ".meta{margin-inline-start:auto;color:$dim;font-size:14px}" +
            "a{color:$accent}</style></head><body>" + body + "</body></html>"
    }

    private fun simple(title: String, note: String): String =
        shell(title, "<h1>" + title + "</h1><div class=\"sub\">" + note + "</div>")

    private fun listingPage(target: Ftp.Target, dir: String, entries: List<Ftp.Entry>): String {
        val host = target.host + if (target.port != 21) ":" + target.port else ""
        val path = if (dir.endsWith("/")) dir else dir + "/"
        val parent = path.trimEnd('/').substringBeforeLast('/', "")
        val base = "ftp://" + (if (target.user != "anonymous") target.user + "@" else "") + host
        val builder = StringBuilder()
        builder.append("<h1>" + host + "</h1>")
        builder.append("<div class=\"sub\">" + path + " · " + entries.size + " عنصر</div>")
        if (path != "/") {
            builder.append("<a class=\"row\" href=\"/ftp?u=" + encode(base + (parent.ifBlank { "/" })) + "\">")
            builder.append("<div class=\"ico\">↑</div><div>فوق</div></a>")
        }
        for (entry in entries.take(400)) {
            val full = base + path + entry.name
            val link = if (entry.dir) "/ftp?u=" + encode(full) else "/get?u=" + encode(full)
            builder.append("<a class=\"row\" href=\"" + link + "\">")
            builder.append("<div class=\"ico\">" + (if (entry.dir) "▸" else "▤") + "</div>")
            builder.append("<div>" + escape(entry.name) + "</div>")
            builder.append("<div class=\"meta\">" + (if (entry.dir) "مجلد" else sizeLabel(entry.size)) + "</div>")
            builder.append("</a>")
        }
        if (entries.isEmpty()) builder.append("<div class=\"sub\">المجلد فاضي أو السيرفر مش بيرسل قايمة.</div>")
        return shell(host, builder.toString())
    }

    private fun sizeLabel(size: Long): String = when {
        size <= 0 -> ""
        size < 1024 -> String.format(Locale.US, "%d B", size)
        size < 1024 * 1024 -> String.format(Locale.US, "%.0f KB", size / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", size / (1024.0 * 1024.0))
    }

    private fun escape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
