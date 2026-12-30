package com.mahmoudadel.masbrowser.mobile

import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject

/**
 * An extension is a small package we write together: a manifest, some CSS, some JavaScript.
 * It runs inside the page and can read the page, restyle it, fetch data through the app and
 * put what it found in a panel the user can copy, share or save.
 */
data class Ext(
    val id: String,
    val name: String,
    val version: String,
    val about: String,
    val matches: List<String>,
    val run: String,
    val css: String,
    val js: String,
    val enabled: Boolean
)

object ExtEngine {

    private val idPattern = Regex("^[a-zA-Z0-9._-]{2,48}$")

    /** Parses the package a user pasted. Throws with a short Arabic reason when it is not usable. */
    fun parse(raw: String): Ext {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("الصق كود الإضافة الأول")
        val o = try {
            JSONObject(trimmed)
        } catch (e: Exception) {
            throw IllegalArgumentException("مش قادر أقرأ الملف. لازم يكون JSON زي المثال")
        }
        val id = o.optString("id", "").trim()
        if (!idPattern.matches(id)) {
            throw IllegalArgumentException("الـ id لازم حروف إنجليزي وأرقام ونقطة أو شرطة، من ٢ لـ ٤٨ حرف")
        }
        val name = o.optString("name", id).trim().ifEmpty { id }
        val js = o.optString("js", "")
        val css = o.optString("css", "")
        if (js.isBlank() && css.isBlank()) throw IllegalArgumentException("الإضافة مفيهاش js ولا css، يبقى مش هتعمل حاجة")

        val matches = ArrayList<String>()
        val mArr = o.optJSONArray("matches")
        if (mArr != null) {
            for (i in 0 until mArr.length()) {
                val m = mArr.optString(i, "").trim()
                if (m.isNotEmpty()) matches.add(m)
            }
        }
        if (matches.isEmpty()) matches.add("*")

        val run = o.optString("run", "end").trim().lowercase()
        return Ext(
            id = id,
            name = name,
            version = o.optString("version", "1.0").trim().ifEmpty { "1.0" },
            about = o.optString("about", "").trim(),
            matches = matches,
            run = if (run == "start") "start" else "end",
            css = css,
            js = js,
            enabled = o.optBoolean("enabled", true)
        )
    }

    fun toJson(e: Ext): JSONObject {
        val arr = JSONArray()
        for (m in e.matches) arr.put(m)
        return JSONObject()
            .put("id", e.id)
            .put("name", e.name)
            .put("version", e.version)
            .put("about", e.about)
            .put("matches", arr)
            .put("run", e.run)
            .put("css", e.css)
            .put("js", e.js)
            .put("enabled", e.enabled)
    }

    fun read(raw: String): MutableList<Ext> {
        val out = ArrayList<Ext>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                if (id.isEmpty()) continue
                val matches = ArrayList<String>()
                val mArr = o.optJSONArray("matches")
                if (mArr != null) for (k in 0 until mArr.length()) matches.add(mArr.optString(k, ""))
                if (matches.isEmpty()) matches.add("*")
                out.add(
                    Ext(
                        id = id,
                        name = o.optString("name", id),
                        version = o.optString("version", "1.0"),
                        about = o.optString("about", ""),
                        matches = matches,
                        run = o.optString("run", "end"),
                        css = o.optString("css", ""),
                        js = o.optString("js", ""),
                        enabled = o.optBoolean("enabled", true)
                    )
                )
            }
        } catch (ignored: Exception) {
        }
        return out
    }

    fun write(list: List<Ext>): String {
        val arr = JSONArray()
        for (e in list) arr.put(toJson(e))
        return arr.toString()
    }

    /** "*" is everywhere, "site.com" covers the site and its subdomains, "*.site.com" subdomains only. */
    fun matches(e: Ext, host: String): Boolean {
        if (host.isEmpty()) return false
        val h = host.lowercase()
        for (pattern in e.matches) {
            val p = pattern.trim().lowercase()
            if (p.isEmpty()) continue
            if (p == "*") return true
            if (p.startsWith("*.")) {
                val base = p.substring(2)
                if (h.endsWith(".$base")) return true
            } else if (p.startsWith(".")) {
                val base = p.substring(1)
                if (h == base || h.endsWith(".$base")) return true
            } else {
                if (h == p || h.endsWith(".$p")) return true
            }
        }
        return false
    }

    fun cssInject(e: Ext): String {
        if (e.css.isBlank()) return ""
        return """
            (function(){
              try {
                var s = document.createElement('style');
                s.setAttribute('data-mas-ext', ${JSONObject.quote(e.id)});
                s.textContent = ${JSONObject.quote(e.css)};
                (document.head || document.documentElement).appendChild(s);
              } catch (err) {}
            })();
        """.trimIndent()
    }

    /** The page-facing API plus the extension body, in one closure with a private token. */
    fun jsInject(e: Ext, token: String): String {
        if (e.js.isBlank()) return ""
        return """
(function(){
  var T = ${JSONObject.quote(token)}, ID = ${JSONObject.quote(e.id)};
  var pending = {};
  var waiting = {};
  window.__masResolve = window.__masResolve || function(rid, payload){
    var cb = pending[rid];
    if (!cb) return;
    delete pending[rid];
    var data;
    try { data = JSON.parse(payload); } catch (err) { data = {error: 'bad payload'}; }
    cb(data);
  };
  window.__masStore = window.__masStore || function(rid, value){
    var cb = waiting[rid];
    if (!cb) return;
    delete waiting[rid];
    cb(value);
  };
  var mediaPending = {};
  window.__masMedia = window.__masMedia || function(rid, payload){
    var cb = mediaPending[rid];
    if (!cb) return;
    delete mediaPending[rid];
    var data = [];
    try { data = JSON.parse(payload); } catch (err) { data = []; }
    cb(data);
  };
  function nid(p){ return p + Math.random().toString(36).slice(2) + Date.now().toString(36); }
  var Mas = {
    id: ID,
    css: function(text){
      try {
        var s = document.createElement('style');
        s.textContent = String(text);
        (document.head || document.documentElement).appendChild(s);
      } catch (err) {}
    },
    toast: function(text){ MasNative.call(T, 'toast', ID, String(text)); },
    copy: function(text){ MasNative.call(T, 'copy', ID, String(text)); },
    panel: function(title, body){
      MasNative.call(T, 'panel', ID, JSON.stringify({title: String(title || ''), body: String(body || '')}));
    },
    download: function(url, name){
      MasNative.call(T, 'download', ID, JSON.stringify({url: String(url), name: String(name || '')}));
    },
    log: function(text){ MasNative.call(T, 'log', ID, String(text)); },
    fetch: function(url, opts){
      opts = opts || {};
      return new Promise(function(resolve){
        var rid = nid('f');
        pending[rid] = resolve;
        MasNative.call(T, 'fetch', ID, JSON.stringify({
          rid: rid,
          url: String(url),
          method: (opts.method || 'GET').toUpperCase(),
          headers: opts.headers || {},
          body: opts.body ? String(opts.body) : ''
        }));
      });
    },
    media: function(){
      return new Promise(function(resolve){
        var rid = nid('m');
        mediaPending[rid] = resolve;
        MasNative.call(T, 'media', ID, JSON.stringify({rid: rid}));
      });
    },
    list: function(title, items){
      MasNative.call(T, 'list', ID, JSON.stringify({title: String(title || ''), items: items || []}));
    },
    recStart: function(id){ MasNative.call(T, 'recStart', ID, String(id)); },
    recChunk: function(id, data){
      MasNative.call(T, 'recChunk', ID, JSON.stringify({id: String(id), data: String(data)}));
    },
    recEnd: function(id){ MasNative.call(T, 'recEnd', ID, String(id)); },
    storage: {
      get: function(key, cb){
        var rid = nid('s');
        waiting[rid] = cb;
        MasNative.call(T, 'storeGet', ID, JSON.stringify({rid: rid, key: String(key)}));
      },
      set: function(key, value){
        MasNative.call(T, 'storeSet', ID, JSON.stringify({key: String(key), value: String(value)}));
      }
    }
  };
  try {
    (function(Mas){
${e.js}
    })(Mas);
  } catch (err) {
    MasNative.call(T, 'log', ID, 'error: ' + err);
  }
})();
        """.trimIndent()
    }
}

/**
 * The bridge the injected extension talks to. A call must carry the tab's private token, which
 * only lives inside the injected closure, so an ordinary page script cannot use it.
 */
class ExtBridge(private val activity: MainActivity, private val token: String) {

    var web: WebView? = null

    @JavascriptInterface
    fun call(token: String, action: String, extId: String, payload: String) {
        if (token != this.token) return
        activity.runOnUiThread { activity.onExtCall(this, action, extId, payload) }
    }
}
