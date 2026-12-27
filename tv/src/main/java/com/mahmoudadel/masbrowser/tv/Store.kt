package com.mahmoudadel.masbrowser.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/** Everything the browser remembers: the phone PIN, the user agent choice, visits, bookmarks. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("masbrowser", Context.MODE_PRIVATE)

    data class Site(val url: String, val title: String, val visits: Int, val last: Long)

    fun pin(): String {
        val existing = prefs.getString("pin", null)
        if (existing != null && existing.length == 4) return existing
        return rotatePin()
    }

    fun rotatePin(): String {
        val fresh = "%04d".format(SecureRandom().nextInt(10000))
        prefs.edit().putString("pin", fresh).apply()
        return fresh
    }

    var desktopUa: Boolean
        get() = prefs.getBoolean("desktop_ua", true)
        set(value) {
            prefs.edit().putBoolean("desktop_ua", value).apply()
        }

    private fun sitesObject(): JSONObject = try {
        JSONObject(prefs.getString("sites", "{}") ?: "{}")
    } catch (t: Throwable) {
        JSONObject()
    }

    fun visit(url: String, title: String) {
        if (url.isEmpty() || url.startsWith("about:") || url.startsWith("data:") || url == Wire.HOME_URL) return
        val all = sitesObject()
        val previous = all.optJSONObject(url)
        val visits = (previous?.optInt("v", 0) ?: 0) + 1
        val cleanTitle = if (title.isBlank()) (previous?.optString("t", "") ?: "") else title
        val entry = JSONObject()
        entry.put("t", cleanTitle.ifBlank { url })
        entry.put("v", visits)
        entry.put("l", System.currentTimeMillis())
        all.put(url, entry)
        trim(all)
        prefs.edit().putString("sites", all.toString()).apply()
    }

    fun setTitle(url: String, title: String) {
        if (title.isBlank()) return
        val all = sitesObject()
        val entry = all.optJSONObject(url) ?: return
        entry.put("t", title)
        all.put(url, entry)
        prefs.edit().putString("sites", all.toString()).apply()
    }

    private fun trim(all: JSONObject) {
        if (all.length() <= 400) return
        val keys = all.keys().asSequence().toList()
            .sortedByDescending { key -> all.optJSONObject(key)?.optLong("l", 0L) ?: 0L }
        for (key in keys.drop(300)) all.remove(key)
    }

    fun topSites(limit: Int): List<Site> {
        val all = sitesObject()
        val out = ArrayList<Site>()
        for (key in all.keys()) {
            val o = all.optJSONObject(key) ?: continue
            out.add(Site(key, o.optString("t", key), o.optInt("v", 0), o.optLong("l", 0L)))
        }
        out.sortWith(compareByDescending<Site> { it.visits }.thenByDescending { it.last })
        return out.take(limit)
    }

    fun recent(limit: Int): List<Site> {
        val all = sitesObject()
        val out = ArrayList<Site>()
        for (key in all.keys()) {
            val o = all.optJSONObject(key) ?: continue
            out.add(Site(key, o.optString("t", key), o.optInt("v", 0), o.optLong("l", 0L)))
        }
        out.sortByDescending { it.last }
        return out.take(limit)
    }

    fun bookmarks(): List<Site> {
        val raw = prefs.getString("bookmarks", "[]") ?: "[]"
        val out = ArrayList<Site>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(Site(o.optString("u"), o.optString("t"), 0, o.optLong("l", 0L)))
            }
        } catch (t: Throwable) {
        }
        return out
    }

    fun isBookmarked(url: String): Boolean = bookmarks().any { it.url == url }

    fun toggleBookmark(url: String, title: String): Boolean {
        val list = bookmarks().toMutableList()
        val existing = list.firstOrNull { it.url == url }
        val added = existing == null
        if (existing != null) {
            list.remove(existing)
        } else {
            list.add(0, Site(url, if (title.isBlank()) url else title, 0, System.currentTimeMillis()))
        }
        val arr = JSONArray()
        for (site in list) {
            val o = JSONObject()
            o.put("u", site.url)
            o.put("t", site.title)
            o.put("l", site.last)
            arr.put(o)
        }
        prefs.edit().putString("bookmarks", arr.toString()).apply()
        return added
    }
}
