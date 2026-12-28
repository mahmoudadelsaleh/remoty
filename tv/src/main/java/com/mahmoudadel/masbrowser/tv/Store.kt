package com.mahmoudadel.masbrowser.tv


import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Everything the browser remembers: user agent, visits, favourites, quick links. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("masbrowser", Context.MODE_PRIVATE)

    data class Site(val url: String, val title: String, val visits: Int, val last: Long)

    /** full | medium | light | none — how much of the images the browser fetches. */
    var imageMode: String
        get() = prefs.getString("image_mode", "full") ?: "full"
        set(value) {
            prefs.edit().putString("image_mode", value).apply()
        }

    var desktopUa: Boolean
        get() = prefs.getBoolean("desktop_ua", true)
        set(value) {
            prefs.edit().putBoolean("desktop_ua", value).apply()
        }

    /** Empty means the built-in tile page. */
    var homeUrl: String
        get() = prefs.getString("home_url", "") ?: ""
        set(value) {
            prefs.edit().putString("home_url", value).apply()
        }

    /** google | bing | duck | youtube */
    var searchEngine: String
        get() = prefs.getString("search_engine", "google") ?: "google"
        set(value) {
            prefs.edit().putString("search_engine", value).apply()
        }

    /** Chrome slides out of the way while reading. */
    var autoHideChrome: Boolean
        get() = prefs.getBoolean("auto_hide_chrome", true)
        set(value) {
            prefs.edit().putBoolean("auto_hide_chrome", value).apply()
        }

    /** The no-PIN warning is shown once, then lives in About. */
    var seenNoPin: Boolean
        get() = prefs.getBoolean("seen_no_pin", false)
        set(value) {
            prefs.edit().putBoolean("seen_no_pin", value).apply()
        }

    /** Night is the default; day is for a bright room. */
    var nightMode: Boolean
        get() = prefs.getBoolean("night_mode", true)
        set(value) {
            prefs.edit().putBoolean("night_mode", value).apply()
        }

    /** 0 small, 1 normal, 2 large. */
    var chromeScale: Int
        get() = prefs.getInt("chrome_scale", 1)
        set(value) {
            prefs.edit().putInt("chrome_scale", value).apply()
        }

    var showStar: Boolean
        get() = prefs.getBoolean("chrome_star", true)
        set(value) {
            prefs.edit().putBoolean("chrome_star", value).apply()
        }

    var showDownloads: Boolean
        get() = prefs.getBoolean("chrome_downloads", true)
        set(value) {
            prefs.edit().putBoolean("chrome_downloads", value).apply()
        }

    var showStop: Boolean
        get() = prefs.getBoolean("chrome_stop", true)
        set(value) {
            prefs.edit().putBoolean("chrome_stop", value).apply()
        }

    var showSuggestions: Boolean
        get() = prefs.getBoolean("chrome_suggestions", true)
        set(value) {
            prefs.edit().putBoolean("chrome_suggestions", value).apply()
        }

    var showTabs: Boolean
        get() = prefs.getBoolean("chrome_tabs", true)
        set(value) {
            prefs.edit().putBoolean("chrome_tabs", value).apply()
        }

    /** Per-site zoom, keyed by host. Zero means "use the default". */
    private fun zoomObject(): JSONObject = try {
        JSONObject(prefs.getString("zoom_sites", "{}") ?: "{}")
    } catch (t: Throwable) {
        JSONObject()
    }

    fun zoomFor(host: String): Int = if (host.isBlank()) 0 else zoomObject().optInt(host, 0)

    fun setZoomFor(host: String, percent: Int) {
        if (host.isBlank()) return
        val obj = zoomObject()
        if (percent <= 0) obj.remove(host) else obj.put(host, percent)
        prefs.edit().putString("zoom_sites", obj.toString()).apply()
    }

    /** Text zoom for pages, in percent. */
    var textZoom: Int
        get() = prefs.getInt("text_zoom", 100)
        set(value) {
            prefs.edit().putInt("text_zoom", value).apply()
        }

    // region visits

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

    fun topSites(limit: Int): List<Site> = sortedSites().sortedWith(
        compareByDescending<Site> { it.visits }.thenByDescending { it.last }
    ).take(limit)

    fun recent(limit: Int): List<Site> = sortedSites().sortedByDescending { it.last }.take(limit)

    private fun sortedSites(): List<Site> {
        val all = sitesObject()
        val out = ArrayList<Site>()
        for (key in all.keys()) {
            val o = all.optJSONObject(key) ?: continue
            out.add(Site(key, o.optString("t", key), o.optInt("v", 0), o.optLong("l", 0L)))
        }
        return out
    }

    // endregion

    // region favourites

    fun bookmarks(): List<Site> = readSites("bookmarks")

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
        writeSites("bookmarks", list)
        return added
    }

    /** index < 0 adds; otherwise replaces the entry at that position. */
    fun saveBookmark(index: Int, title: String, url: String) {
        val list = bookmarks().toMutableList()
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) return
        val entry = Site(cleanUrl, title.trim().ifBlank { cleanUrl }, 0, System.currentTimeMillis())
        if (index in list.indices) list[index] = entry else list.add(0, entry)
        writeSites("bookmarks", list)
    }

    fun removeBookmark(index: Int) {
        val list = bookmarks().toMutableList()
        if (index in list.indices) list.removeAt(index)
        writeSites("bookmarks", list)
    }

    fun removeBookmarkByUrl(url: String) {
        val list = bookmarks().toMutableList()
        list.removeAll { it.url == url }
        writeSites("bookmarks", list)
    }

    fun moveBookmark(index: Int, delta: Int): Boolean {
        val list = bookmarks().toMutableList()
        if (index !in list.indices) return false
        val target = index + delta
        if (target !in list.indices) return false
        val item = list.removeAt(index)
        list.add(target, item)
        writeSites("bookmarks", list)
        return true
    }

    fun moveBookmarkByUrl(url: String, delta: Int): Boolean {
        val index = bookmarks().indexOfFirst { it.url == url }
        return if (index < 0) false else moveBookmark(index, delta)
    }

    // endregion

    // region quick links

    fun quickLinks(): List<Site> = readSites("quick")

    fun saveQuick(index: Int, title: String, url: String) {
        val list = quickLinks().toMutableList()
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) return
        val entry = Site(cleanUrl, title.trim().ifBlank { cleanUrl }, 0, System.currentTimeMillis())
        if (index in list.indices) list[index] = entry else list.add(entry)
        writeSites("quick", list)
    }

    fun removeQuick(index: Int) {
        val list = quickLinks().toMutableList()
        if (index in list.indices) list.removeAt(index)
        writeSites("quick", list)
    }

    fun moveQuick(index: Int, delta: Int): Boolean {
        val list = quickLinks().toMutableList()
        if (index !in list.indices) return false
        val target = index + delta
        if (target !in list.indices) return false
        val item = list.removeAt(index)
        list.add(target, item)
        writeSites("quick", list)
        return true
    }

    // endregion

    private fun readSites(key: String): List<Site> {
        val raw = prefs.getString(key, "[]") ?: "[]"
        val out = ArrayList<Site>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("u")
                if (url.isEmpty()) continue
                out.add(Site(url, o.optString("t", url), 0, o.optLong("l", 0L)))
            }
        } catch (t: Throwable) {
        }
        return out
    }

    private fun writeSites(key: String, list: List<Site>) {
        val arr = JSONArray()
        for (site in list) {
            val o = JSONObject()
            o.put("u", site.url)
            o.put("t", site.title)
            o.put("l", site.last)
            arr.put(o)
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }
}
