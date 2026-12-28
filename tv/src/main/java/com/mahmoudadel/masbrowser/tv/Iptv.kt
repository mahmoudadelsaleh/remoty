package com.mahmoudadel.masbrowser.tv

import java.util.Locale

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * IPTV playlists: a URL on its own, a URL with a username and password, or Xtream codes
 * where the host:port is separate from the credentials. Everything is parsed here and
 * cached on disk so the channel list survives a restart.
 */
object Iptv {

    data class Playlist(val name: String, val url: String, val user: String, val pass: String)

    data class Channel(val name: String, val url: String, val group: String, val logo: String)

    // region playlists

    fun playlists(context: Context): List<Playlist> {
        val raw = prefs(context).getString("playlists", "[]") ?: "[]"
        val out = ArrayList<Playlist>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(Playlist(o.optString("n"), o.optString("u"), o.optString("un"), o.optString("pw")))
            }
        } catch (t: Throwable) {
        }
        return out
    }

    fun savePlaylist(context: Context, index: Int, playlist: Playlist) {
        val list = playlists(context).toMutableList()
        if (index in list.indices) list[index] = playlist else list.add(playlist)
        val arr = JSONArray()
        for (p in list) {
            val o = JSONObject()
            o.put("n", p.name)
            o.put("u", p.url)
            o.put("un", p.user)
            o.put("pw", p.pass)
            arr.put(o)
        }
        prefs(context).edit().putString("playlists", arr.toString()).apply()
    }

    fun removePlaylist(context: Context, index: Int) {
        val list = playlists(context).toMutableList()
        if (index in list.indices) {
            val removed = list.removeAt(index)
            cacheFile(context, removed).delete()
        }
        val arr = JSONArray()
        for (p in list) {
            val o = JSONObject()
            o.put("n", p.name)
            o.put("u", p.url)
            o.put("un", p.user)
            o.put("pw", p.pass)
            arr.put(o)
        }
        prefs(context).edit().putString("playlists", arr.toString()).apply()
    }

    // endregion

    // region urls

    /** Turns the stored entry into the URL that actually serves the playlist. */
    fun resolve(playlist: Playlist): String {
        val raw = playlist.url.trim()
        if (raw.isEmpty()) return ""
        val withScheme = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "http://" + raw
        if (playlist.user.isBlank() && playlist.pass.isBlank()) return withScheme
        if (withScheme.contains("get.php")) {
            val separator = if (withScheme.contains("?")) "&" else "?"
            return withScheme + separator + "username=" + encode(playlist.user) + "&password=" + encode(playlist.pass)
        }
        val host = withScheme.removeSuffix("/")
        return host + "/get.php?username=" + encode(playlist.user) + "&password=" + encode(playlist.pass) + "&type=m3u_plus&output=ts"
    }

    private fun encode(value: String): String = try {
        URLEncoder.encode(value, "UTF-8")
    } catch (t: Throwable) {
        value
    }

    // endregion

    // region channels

    fun channels(context: Context, playlist: Playlist): List<Channel> {
        val file = cacheFile(context, playlist)
        if (!file.exists()) return emptyList()
        val text = try {
            file.readText()
        } catch (t: Throwable) {
            ""
        }
        if (text.isBlank()) return emptyList()
        val out = ArrayList<Channel>()
        try {
            val arr = JSONArray(text)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(Channel(o.optString("n"), o.optString("u"), o.optString("g"), o.optString("l")))
            }
        } catch (t: Throwable) {
        }
        return out
    }

    /** Downloads and parses the playlist. Returns success plus a message or the channel count. */
    fun refresh(context: Context, playlist: Playlist): Pair<Boolean, String> {
        val target = resolve(playlist)
        if (target.isEmpty()) return Pair(false, "الرابط فاضي")
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(target).openConnection() as HttpURLConnection
            connection.connectTimeout = 15000
            connection.readTimeout = 40000
            connection.setRequestProperty("User-Agent", "MasBrowser/0.1")
            val code = connection.responseCode
            if (code !in 200..299) {
                Pair(false, "السيرفر رجّع " + code)
            } else {
                val text = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).readText()
                val parsed = parse(text)
                if (parsed.isEmpty()) {
                    Pair(false, "الملف مش فيه قنوات")
                } else {
                    writeCache(context, playlist, parsed)
                    Pair(true, parsed.size.toString())
                }
            }
        } catch (t: Throwable) {
            Pair(false, "مش قادر أجيب القائمة: " + (t.message ?: ""))
        } finally {
            try { connection?.disconnect() } catch (t: Throwable) {}
        }
    }

    fun parse(text: String): List<Channel> {
        val out = ArrayList<Channel>()
        var name = ""
        var group = ""
        var logo = ""
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("#EXTINF")) {
                name = trimmed.substringAfterLast(',', "").trim()
                group = attribute(trimmed, "group-title")
                logo = attribute(trimmed, "tvg-logo")
            } else if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                val lower = trimmed.lowercase(Locale.US)
                if (lower.startsWith("http") || lower.startsWith("rtsp") || lower.startsWith("rtmp") || lower.startsWith("udp") || lower.startsWith("mms")) {
                    out.add(Channel(name.ifBlank { trimmed }, trimmed, group.ifBlank { "غير مصنف" }, logo))
                }
                name = ""
                group = ""
                logo = ""
            }
        }
        return out
    }

    private fun attribute(line: String, key: String): String {
        val marker = key + "=\""
        val start = line.indexOf(marker)
        if (start < 0) return ""
        val from = start + marker.length
        val end = line.indexOf('"', from)
        return if (end < 0) "" else line.substring(from, end)
    }

    private fun writeCache(context: Context, playlist: Playlist, channels: List<Channel>) {
        val arr = JSONArray()
        for (channel in channels) {
            val o = JSONObject()
            o.put("n", channel.name)
            o.put("u", channel.url)
            o.put("g", channel.group)
            o.put("l", channel.logo)
            arr.put(o)
        }
        try {
            cacheFile(context, playlist).writeText(arr.toString())
        } catch (t: Throwable) {
        }
    }

    private fun cacheFile(context: Context, playlist: Playlist): File {
        val key = Integer.toHexString((playlist.url + "|" + playlist.user).hashCode())
        return File(context.filesDir, "iptv_" + key + ".json")
    }

    // endregion

    // region favourites

    fun favourites(context: Context): Set<String> {
        val raw = prefs(context).getString("fav_channels", "[]") ?: "[]"
        val out = HashSet<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) out.add(arr.optString(i))
        } catch (t: Throwable) {
        }
        return out
    }

    fun toggleFavourite(context: Context, url: String): Boolean {
        val set = favourites(context).toMutableSet()
        val added = !set.contains(url)
        if (added) set.add(url) else set.remove(url)
        val arr = JSONArray()
        for (item in set) arr.put(item)
        prefs(context).edit().putString("fav_channels", arr.toString()).apply()
        return added
    }

    // endregion

    private fun prefs(context: Context) = context.getSharedPreferences("masbrowser", Context.MODE_PRIVATE)
}
