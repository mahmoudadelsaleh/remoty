package com.mahmoudadel.masbrowser.tv

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

/**
 * A small FTP client. WebView has had no ftp:// support since Chrome dropped it, so the app
 * speaks FTP itself: log in, list a directory, fetch a file. Passive mode only.
 */
object Ftp {

    data class Target(val host: String, val port: Int, val user: String, val password: String, val path: String)

    data class Entry(val name: String, val dir: Boolean, val size: Long)

    fun parse(raw: String): Target? {
        val text = raw.trim()
        if (!text.lowercase(Locale.US).startsWith("ftp://")) return null
        val rest = text.substring(6)
        if (rest.isBlank()) return null
        val authority = rest.substringBefore('/')
        val rawPath = if (rest.contains('/')) "/" + rest.substringAfter('/') else "/"
        val hasCreds = authority.contains('@')
        val creds = if (hasCreds) authority.substringBefore('@') else ""
        val hostPort = if (hasCreds) authority.substringAfter('@') else authority
        val user = if (creds.isNotBlank()) creds.substringBefore(':').ifBlank { "anonymous" } else "anonymous"
        val password = if (creds.contains(':')) creds.substringAfter(':') else "anonymous@"
        val host = hostPort.substringBefore(':')
        val port = hostPort.substringAfter(':', "21").toIntOrNull() ?: 21
        if (host.isBlank()) return null
        return Target(host, port, user, password.ifBlank { "anonymous@" }, rawPath)
    }

    private class Session(val socket: Socket, val reader: BufferedReader) {
        fun command(line: String): String {
            val out = socket.getOutputStream()
            out.write((line + "\r\n").toByteArray(Charsets.UTF_8))
            out.flush()
            return readReply()
        }

        fun readReply(): String {
            val first = reader.readLine() ?: return ""
            if (first.length < 4) return first
            val code = first.take(3)
            if (first[3] == '-') {
                val builder = StringBuilder(first)
                while (true) {
                    val line = reader.readLine() ?: break
                    builder.append('\n').append(line)
                    if (line.startsWith(code + " ")) break
                }
                return builder.toString()
            }
            return first
        }
    }

    private fun open(target: Target): Session {
        val socket = Socket()
        socket.connect(InetSocketAddress(target.host, target.port), 12000)
        socket.soTimeout = 20000
        val session = Session(socket, BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8)))
        session.readReply()
        val userReply = session.command("USER " + target.user)
        if (userReply.startsWith("331")) session.command("PASS " + target.password)
        session.command("TYPE I")
        return session
    }

    /** The directory listing, with the folder it actually landed in. */
    fun list(target: Target): Pair<String, List<Entry>> {
        val session = open(target)
        try {
            val cwd = session.command("CWD " + target.path.ifBlank { "/" })
            val here = if (cwd.startsWith("2")) target.path else "/"
            val passive = session.command("PASV")
            val host = passiveHost(passive) ?: return Pair(here, emptyList())
            val data = Socket()
            data.connect(InetSocketAddress(host.first, host.second), 12000)
            data.soTimeout = 20000
            val listing = StringBuilder()
            try {
                session.command("LIST")
                val reader = BufferedReader(InputStreamReader(data.getInputStream(), Charsets.UTF_8))
                while (true) {
                    val line = reader.readLine() ?: break
                    listing.append(line).append('\n')
                }
            } finally {
                try {
                    data.close()
                } catch (t: Throwable) {
                }
            }
            session.readReply()
            return Pair(here, parseListing(listing.toString()))
        } finally {
            try {
                session.command("QUIT")
            } catch (t: Throwable) {
            }
            try {
                session.socket.close()
            } catch (t: Throwable) {
            }
        }
    }

    fun fetch(target: Target, sink: OutputStream): Boolean {
        val session = open(target)
        try {
            val passive = session.command("PASV")
            val host = passiveHost(passive) ?: return false
            val data = Socket()
            data.connect(InetSocketAddress(host.first, host.second), 12000)
            data.soTimeout = 30000
            var ok = false
            try {
                val reply = session.command("RETR " + target.path)
                ok = reply.startsWith("1")
                data.getInputStream().copyTo(sink, 64 * 1024)
            } finally {
                try {
                    data.close()
                } catch (t: Throwable) {
                }
            }
            session.readReply()
            return ok
        } finally {
            try {
                session.socket.close()
            } catch (t: Throwable) {
            }
        }
    }

    private fun passiveHost(reply: String): Pair<String, Int>? {
        val open = reply.indexOf('(')
        val close = reply.indexOf(')')
        if (open < 0 || close <= open) return null
        val parts = reply.substring(open + 1, close).split(',').map { it.trim().toIntOrNull() ?: return null }
        if (parts.size < 6) return null
        val host = parts[0].toString() + "." + parts[1] + "." + parts[2] + "." + parts[3]
        val port = parts[4] * 256 + parts[5]
        return Pair(host, port)
    }

    private fun parseListing(text: String): List<Entry> {
        val out = ArrayList<Entry>()
        for (line in text.split('\n')) {
            val row = line.trimEnd()
            if (row.isBlank()) continue
            if (row.startsWith("total ")) continue
            if (row.startsWith("d") || row.startsWith("-") || row.startsWith("l")) {
                val parts = row.split(Regex("\\s+"), 9)
                if (parts.size < 9) continue
                var name = parts[8]
                val dir = row.startsWith("d")
                if (row.startsWith("l")) name = name.substringAfterLast(" -> ", name)
                if (name == "." || name == "..") continue
                val size = parts[4].toLongOrNull() ?: 0L
                out.add(Entry(name, dir, size))
                continue
            }
            if (row.length > 39 && (row.contains("<DIR>") || row.contains(Regex("\\d{1,2}:\\d{2}")))) {
                val dir = row.contains("<DIR>")
                val name = row.substring(39).trim()
                if (name.isBlank() || name == "." || name == "..") continue
                val size = row.substring(0, 39).trim().split(Regex("\\s+")).lastOrNull()?.toLongOrNull() ?: 0L
                out.add(Entry(name, dir, size))
            }
        }
        return out.sortedWith(compareByDescending<Entry> { it.dir }.thenBy { it.name.lowercase(Locale.US) })
    }
}
