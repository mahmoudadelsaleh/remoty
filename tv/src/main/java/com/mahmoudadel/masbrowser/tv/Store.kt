package com.mahmoudadel.masbrowser.tv

import java.util.Locale

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/** Everything the browser remembers: PIN, user agent, visits, favourites, quick links. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("masbrowser", Context.MODE_PRIVATE)

    data class Site(val url: String, val title: String, val visits: Int, val last: Long)

    @Volatile
    private var cachedPin: String? = null

    /**
     * The single source of truth: the screen, the QR payload, the page at / and every
     * control check read this one value. It is loaded once, normalised once, and only
     * [rotatePin] can change it.
     */
    @Synchronized
    fun pin(): String {
        val cached = cachedPin
        if (cached != null) return cached
        val stored = prefs.getString("pin", null)
        val normalised = if (stored == null) "" else Digits.latin(stored).trim().uppercase(Locale.US)
        val value = if (normalised.length == 4) normalised else newPin()
        if (stored != value) prefs.edit().putString("pin", value).apply()
        cachedPin = value
        return value
    }

    @Synchronized
    fun rotatePin(): String {
        val value = newPin()
        prefs.edit().putString("pin", value).apply()
        cachedPin = value
        return value
    }

    /** Latin digits only, so the printed PIN and the typed PIN can never disagree on shape. */
    private fun newPin(): String = String.format(Locale.US, "%04d", SecureRandom().nextInt(10000))

    var desktopUa: Boolean
        get() = prefs.getBoolean("desktop_ua", true)
        set(value) {
            prefs.edit().putBoolean("desktop_ua", value).apply()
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
