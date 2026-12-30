package com.mahmoudadel.masbrowser.mobile

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

data class HistoryEntry(val url: String, val title: String, val ts: Long)
data class Dial(val url: String, val title: String)

/** Everything the browser keeps between launches. Small enough for one preferences file. */
class Store(context: Context) {

    private val p: SharedPreferences =
        context.applicationContext.getSharedPreferences("masbrowser", Context.MODE_PRIVATE)

    // ---- settings -------------------------------------------------------------------------

    var adBlock: Boolean
        get() = p.getBoolean("adblock", true)
        set(value) = p.edit().putBoolean("adblock", value).apply()

    var night: Boolean
        get() = p.getBoolean("night", true)
        set(value) = p.edit().putBoolean("night", value).apply()

    var desktop: Boolean
        get() = p.getBoolean("desktop", false)
        set(value) = p.edit().putBoolean("desktop", value).apply()

    var engine: String
        get() = p.getString("engine", "google") ?: "google"
        set(value) = p.edit().putString("engine", value).apply()

    var homepage: String
        get() = p.getString("homepage", "") ?: ""
        set(value) = p.edit().putString("homepage", value).apply()

    var textZoom: Int
        get() = p.getInt("textZoom", 100)
        set(value) = p.edit().putInt("textZoom", value).apply()

    var lockOnLeave: Boolean
        get() = p.getBoolean("lockOnLeave", true)
        set(value) = p.edit().putBoolean("lockOnLeave", value).apply()

    var openExternal: Boolean
        get() = p.getBoolean("openExternal", false)
        set(value) = p.edit().putBoolean("openExternal", value).apply()

    var pinSalt: String
        get() = p.getString("pinSalt", "") ?: ""
        set(value) = p.edit().putString("pinSalt", value).apply()

    var pinHash: String
        get() = p.getString("pinHash", "") ?: ""
        set(value) = p.edit().putString("pinHash", value).apply()

    var allowSites: String
        get() = p.getString("allowSites", "") ?: ""
        set(value) = p.edit().putString("allowSites", value).apply()

    fun isAllowed(host: String): Boolean {
        if (host.isEmpty()) return false
        for (entry in allowSites.split(",")) {
            val site = entry.trim()
            if (site.isEmpty()) continue
            if (host == site || host.endsWith("." + site)) return true
        }
        return false
    }

    fun allowSite(host: String) {
        if (host.isEmpty() || isAllowed(host)) return
        val list = allowSites.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        allowSites = (list + host).joinToString(",")
    }

    fun disallowSite(host: String) {
        val list = allowSites.split(",").map { it.trim() }.filter { it.isNotEmpty() && it != host }
        allowSites = list.joinToString(",")
    }

    var dialTitle: String
        get() = p.getString("dialTitle", "متصفح ماس") ?: "متصفح ماس"
        set(value) = p.edit().putString("dialTitle", value).apply()

    fun pinSet(): Boolean = pinHash.isNotEmpty() && pinSalt.isNotEmpty()

    fun setPin(pin: String) {
        val salt = UUID.randomUUID().toString().replace("-", "")
        pinSalt = salt
        pinHash = sha256(salt + pin)
    }

    fun checkPin(pin: String): Boolean =
        pinSet() && sha256(pinSalt + pin) == pinHash

    fun clearPin() {
        pinHash = ""
        pinSalt = ""
    }

    private fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        val sb = StringBuilder()
        for (b in bytes) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    // ---- history --------------------------------------------------------------------------

    fun history(): MutableList<HistoryEntry> {
        val out = ArrayList<HistoryEntry>()
        val raw = p.getString("history", "[]") ?: "[]"
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("u", "")
                if (url.isEmpty()) continue
                out.add(HistoryEntry(url, o.optString("t", url), o.optLong("ts", 0L)))
            }
        } catch (ignored: Exception) {
        }
        return out
    }

    fun addHistory(url: String, title: String) {
        if (url.isEmpty() || url.startsWith("about:") || url.startsWith("data:")) return
        val list = history()
        if (list.isNotEmpty() && list[0].url == url) return
        list.removeAll { it.url == url }
        list.add(0, HistoryEntry(url, title.ifBlank { url }, System.currentTimeMillis()))
        while (list.size > 700) list.removeAt(list.size - 1)
        val arr = JSONArray()
        for (e in list) {
            arr.put(
                JSONObject()
                    .put("u", e.url)
                    .put("t", e.title)
                    .put("ts", e.ts)
            )
        }
        p.edit().putString("history", arr.toString()).apply()
    }

    fun clearHistory() = p.edit().putString("history", "[]").apply()

    fun removeHistory(url: String) {
        val arr = JSONArray()
        for (e in history()) {
            if (e.url == url) continue
            arr.put(JSONObject().put("u", e.url).put("t", e.title).put("ts", e.ts))
        }
        p.edit().putString("history", arr.toString()).apply()
    }

    // ---- bookmarks ------------------------------------------------------------------------

    fun bookmarks(): MutableList<HistoryEntry> {
        val out = ArrayList<HistoryEntry>()
        val raw = p.getString("bookmarks", "[]") ?: "[]"
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("u", "")
                if (url.isEmpty()) continue
                out.add(HistoryEntry(url, o.optString("t", url), o.optLong("ts", 0L)))
            }
        } catch (ignored: Exception) {
        }
        return out
    }

    fun isBookmarked(url: String): Boolean = bookmarks().any { it.url == url }

    /** Returns true when the page ended up bookmarked. */
    fun toggleBookmark(url: String, title: String): Boolean {
        val list = bookmarks()
        val existing = list.firstOrNull { it.url == url }
        if (existing != null) {
            list.remove(existing)
        } else {
            list.add(0, HistoryEntry(url, title.ifBlank { url }, System.currentTimeMillis()))
        }
        val arr = JSONArray()
        for (e in list) {
            arr.put(JSONObject().put("u", e.url).put("t", e.title).put("ts", e.ts))
        }
        p.edit().putString("bookmarks", arr.toString()).apply()
        return existing == null
    }

    fun removeBookmark(url: String) {
        if (isBookmarked(url)) toggleBookmark(url, url)
    }

    // ---- speed dial -----------------------------------------------------------------------

    fun dials(): MutableList<Dial> {
        val out = ArrayList<Dial>()
        val raw = p.getString("dials", "") ?: ""
        if (raw.isEmpty()) return defaultDials()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("u", "")
                if (url.isEmpty()) continue
                out.add(Dial(url, o.optString("t", url)))
            }
        } catch (ignored: Exception) {
        }
        return if (out.isEmpty()) defaultDials() else out
    }

    fun defaultDials(): MutableList<Dial> = mutableListOf(
        Dial("https://www.youtube.com", "يوتيوب"),
        Dial("https://www.google.com", "جوجل"),
        Dial("https://www.facebook.com", "فيسبوك"),
        Dial("https://web.whatsapp.com", "واتساب"),
        Dial("https://www.instagram.com", "إنستجرام"),
        Dial("https://x.com", "إكس"),
        Dial("https://www.tiktok.com", "تيك توك"),
        Dial("https://m.wikipedia.org", "ويكيبيديا")
    )

    fun saveDials(list: List<Dial>) {
        val arr = JSONArray()
        for (d in list) arr.put(JSONObject().put("u", d.url).put("t", d.title))
        p.edit().putString("dials", arr.toString()).apply()
    }

    fun addDial(url: String, title: String) {
        val list = dials()
        if (list.any { it.url == url }) return
        list.add(Dial(url, title.ifBlank { url }))
        saveDials(list)
    }

    fun removeDial(url: String) {
        val list = dials().filter { it.url != url }
        saveDials(list)
    }

    // ---- extensions -----------------------------------------------------------------------

    fun extensionsRaw(): String = p.getString("extensions", "[]") ?: "[]"

    fun saveExtensionsRaw(raw: String) = p.edit().putString("extensions", raw).apply()

    fun extensionStore(id: String, key: String): String =
        p.getString("ext:$id:$key", "") ?: ""

    fun putExtensionStore(id: String, key: String, value: String) =
        p.edit().putString("ext:$id:$key", value).apply()

    // ---- misc -----------------------------------------------------------------------------

    fun firstRun(): Boolean {
        val done = p.getBoolean("firstRunDone", false)
        return !done
    }

    fun markFirstRun() = p.edit().putBoolean("firstRunDone", true).apply()

    fun clearBrowsingData(clearCookies: Boolean, clearHistory: Boolean, clearCache: Boolean) {
        if (clearHistory) {
            clearHistory()
            p.edit().putString("dials", "").apply()
        }
        if (clearCache) p.edit().putString("history", "[]").apply()
        if (clearCookies) p.edit().putString("cookiesWiped", "1").apply()
    }
}
