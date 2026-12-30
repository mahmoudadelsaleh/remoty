package com.mahmoudadel.masbrowser.mobile

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * The standalone phone browser: tabs, a spread of small controls, ad control, extensions,
 * an embedded player, a private window and a PIN lock over the whole thing.
 */
class MainActivity : Activity() {

    lateinit var store: Store
    lateinit var root: FrameLayout
    lateinit var webHost: FrameLayout
    lateinit var overlayHost: FrameLayout
    lateinit var homeView: LinearLayout
    lateinit var address: EditText
    lateinit var progress: ProgressBar
    lateinit var tabPill: TextView
    lateinit var shield: TextView
    lateinit var mediaPill: TextView
    lateinit var backBtn: TextView
    lateinit var forwardBtn: TextView
    lateinit var starBtn: TextView
    lateinit var topBar: LinearLayout
    lateinit var bottomBar: LinearLayout

    val tabs = ArrayList<Tab>()
    var activeIndex = -1
    var blockedCount = 0
    var pinGate: PinGate? = null

    private var fullscreenHost: FrameLayout? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var lastShieldUpdate = 0L
    private val main = Handler(Looper.getMainLooper())
    private var pendingUrl: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        Builtins.installIfMissing(store)
        Ui.applyTheme(store.night)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG

        pendingUrl = intent?.dataString

        root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)

        webHost = FrameLayout(this)
        root.addView(webHost, frame(Gravity.NO_GRAVITY))

        homeView = buildHome()
        root.addView(homeView, frame(Gravity.NO_GRAVITY))

        topBar = buildTopBar()
        root.addView(
            topBar,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )

        bottomBar = buildBottomBar()
        root.addView(
            bottomBar,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )

        mediaPill = Ui.pill(this, "▶ شغل في المشغل", 12f, Ui.ACCENT_DEEP, Color.WHITE, Ui.ACCENT) {
            val tab = activeTab() ?: return@pill
            val media = tab.mediaUrl ?: return@pill
            PlayerActivity.open(this, media, tab.title.ifBlank { "فيديو" }, tab.url)
        }
        mediaPill.visibility = View.GONE
        val pillParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        )
        pillParams.bottomMargin = Ui.dp(this, 74)
        pillParams.rightMargin = Ui.dp(this, 14)
        root.addView(mediaPill, pillParams)

        overlayHost = FrameLayout(this)
        overlayHost.visibility = View.GONE
        root.addView(overlayHost, frame(Gravity.NO_GRAVITY))

        setContentView(root)

        pinGate = PinGate(this)
        if (store.pinSet()) {
            pinGate?.showUnlock { openTab(pendingUrl ?: store.homepage.ifEmpty { null }, false) }
        } else {
            openTab(pendingUrl ?: store.homepage.ifEmpty { null }, false)
        }
        if (store.firstRun()) {
            store.markFirstRun()
            main.postDelayed({ showWelcome() }, 600)
        }
    }

    private fun frame(gravity: Int): FrameLayout.LayoutParams {
        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            gravity
        )
        if (gravity == Gravity.NO_GRAVITY) {
            params.topMargin = Ui.dp(this, 58)
            params.bottomMargin = Ui.dp(this, 60)
        }
        return params
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val url = intent?.dataString ?: return
        openTab(url, false)
    }

    private var pausedAt = 0L

    override fun onPause() {
        super.onPause()
        pausedAt = System.currentTimeMillis()
    }

    override fun onResume() {
        super.onResume()
        if (pausedAt > 0 && store.pinSet() && store.lockOnLeave) {
            val away = System.currentTimeMillis() - pausedAt
            if (away > 20000) pinGate?.lock()
        }
    }

    override fun onBackPressed() {
        if (overlayHost.visibility == View.VISIBLE) {
            closeOverlay()
            return
        }
        if (fullscreenHost != null) {
            hideFullscreen()
            return
        }
        val web = activeTab()?.web
        if (web != null && web.canGoBack()) {
            web.goBack()
            return
        }
        if (tabs.size > 1) {
            activeTab()?.let { closeTab(it) }
            return
        }
        super.onBackPressed()
    }

    // ---- chrome -----------------------------------------------------------------------------

    private fun buildTopBar(): LinearLayout {
        val bar = Ui.col(this)
        bar.setBackgroundColor(Ui.BG)
        bar.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), 0)

        val row = Ui.row(this)

        shield = Ui.pill(this, "🛡 0", 12f, Ui.SURFACE, Ui.TEXT_DIM) { showAdControl() }
        row.addView(shield)

        row.addView(Ui.gap(this, 6))

        address = EditText(this)
        address.setSingleLine(true)
        address.setBackground(Ui.round(this, Ui.SURFACE, 999))
        address.setTextColor(Ui.TEXT)
        address.setHintTextColor(Ui.TEXT_DIM)
        address.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f)
        address.hint = "ابحث في جوجل أو اكتب عنوان"
        address.setPadding(Ui.dp(this, 14), Ui.dp(this, 9), Ui.dp(this, 14), Ui.dp(this, 9))
        address.inputType = InputType.TYPE_TEXT_VARIATION_URI
        address.imeOptions = EditorInfo.IME_ACTION_GO
        address.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                navigate(address.text.toString())
                hideKeyboard()
                true
            } else {
                false
            }
        }
        address.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) address.selectAll()
        }
        val addressParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        row.addView(address, addressParams)

        row.addView(Ui.gap(this, 6))
        row.addView(Ui.icon(this, "⟳", 38, Ui.TEXT) { reload() })
        row.addView(Ui.gap(this, 6))
        row.addView(Ui.icon(this, "☰", 38, Ui.TEXT) { showMenu() })

        bar.addView(row)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress.max = 100
        progress.progressTintList = android.content.res.ColorStateList.valueOf(Ui.ACCENT)
        progress.visibility = View.GONE
        val progressParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            Ui.dp(this, 2)
        )
        progressParams.topMargin = Ui.dp(this, 6)
        bar.addView(progress, progressParams)

        return bar
    }

    private fun buildBottomBar(): LinearLayout {
        val bar = Ui.row(this, Gravity.CENTER)
        bar.setBackgroundColor(Ui.BG)
        bar.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 8))

        backBtn = Ui.icon(this, "←", 40, Ui.TEXT) { goBack() }
        forwardBtn = Ui.icon(this, "→", 40, Ui.TEXT) { goForward() }
        starBtn = Ui.icon(this, "☆", 40, Ui.TEXT) { toggleBookmark() }
        val homeBtn = Ui.icon(this, "⌂", 40, Ui.TEXT) { showHome() }
        tabPill = Ui.pill(this, "1", 13f, Ui.SURFACE, Ui.TEXT) { showTabs() }

        for (v in listOf<View>(backBtn, forwardBtn, homeBtn, starBtn)) {
            val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            bar.addView(v, params)
        }
        bar.addView(tabPill)
        return bar
    }

    fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(address.windowToken, 0)
        address.clearFocus()
    }

    // ---- tabs -------------------------------------------------------------------------------

    fun activeTab(): Tab? = tabs.getOrNull(activeIndex)

    fun openTab(url: String?, incognito: Boolean, select: Boolean = true): Tab {
        val tab = buildTab(url, incognito)
        tabs.add(tab)
        if (select) selectTab(tab) else updateTabPill()
        return tab
    }

    fun selectTab(tab: Tab) {
        val index = tabs.indexOf(tab)
        if (index < 0) return
        activeIndex = index
        val web = tab.web ?: return
        if (web.parent == null) {
            webHost.addView(
                web,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }
        for (t in tabs) {
            t.web?.visibility = if (t === tab) View.VISIBLE else View.GONE
        }
        tab.web?.requestFocus()
        address.setText(if (tab.home) "" else tab.url)
        homeView.visibility = if (tab.home) View.VISIBLE else View.GONE
        mediaPill.visibility = if (tab.mediaUrl != null) View.VISIBLE else View.GONE
        updateNav()
        updateTabPill()
    }

    fun closeTab(tab: Tab) {
        tabs.remove(tab)
        tab.web?.let { w ->
            webHost.removeView(w)
            w.destroy()
        }
        if (tabs.isEmpty()) {
            activeIndex = -1
            openTab(null, false)
            return
        }
        if (activeIndex >= tabs.size) activeIndex = tabs.size - 1
        if (activeIndex < 0) activeIndex = 0
        selectTab(tabs[activeIndex])
    }

    private fun updateTabPill() {
        tabPill.text = tabs.size.toString()
    }

    fun updateNav() {
        val web = activeTab()?.web
        backBtn.alpha = if (web?.canGoBack() == true) 1f else 0.35f
        forwardBtn.alpha = if (web?.canGoForward() == true) 1f else 0.35f
        val url = activeTab()?.url ?: ""
        val marked = url.isNotEmpty() && store.isBookmarked(url)
        starBtn.text = if (marked) "★" else "☆"
        starBtn.setTextColor(if (marked) Ui.AMBER else Ui.TEXT)
    }

    fun showHome() {
        val tab = activeTab() ?: return
        tab.home = true
        tab.web?.loadUrl("about:blank")
        homeView.visibility = View.VISIBLE
        address.setText("")
        mediaPill.visibility = View.GONE
        hideKeyboard()
    }

    fun navigate(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        val tab = activeTab() ?: return
        tab.home = false
        homeView.visibility = View.GONE
        tab.web?.loadUrl(toUrl(text))
    }

    fun toUrl(text: String): String {
        val lower = text.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) return text
        if (lower.startsWith("about:") || lower.startsWith("data:")) return text
        val looksHost = !text.contains(" ") && (text.contains(".") || lower.startsWith("localhost"))
        if (looksHost) return "https://" + text
        val q = android.net.Uri.encode(text)
        return when (store.engine) {
            "bing" -> "https://www.bing.com/search?q=" + q
            "duck" -> "https://duckduckgo.com/?q=" + q
            else -> "https://www.google.com/search?q=" + q
        }
    }

    fun goBack() {
        val web = activeTab()?.web ?: return
        if (web.canGoBack()) web.goBack() else toast("مفيش صفحة ورا")
    }

    fun goForward() {
        val web = activeTab()?.web ?: return
        if (web.canGoForward()) web.goForward() else toast("مفيش صفحة قدام")
    }

    fun reload() {
        activeTab()?.web?.reload()
    }

    fun toggleBookmark() {
        val tab = activeTab() ?: return
        if (tab.home || tab.url.isEmpty()) {
            toast("افتح صفحة الأول")
            return
        }
        val added = store.toggleBookmark(tab.url, tab.title)
        toast(if (added) "اتضافت للمفضلة" else "اتشالت من المفضلة")
        updateNav()
    }

    // ---- callbacks from the page -------------------------------------------------------------

    fun onTabProgress(tab: Tab, value: Int) {
        if (tab !== activeTab()) return
        if (value >= 100) {
            progress.visibility = View.GONE
        } else {
            progress.visibility = View.VISIBLE
            progress.progress = value
        }
    }

    fun onTabTitle(tab: Tab, title: String) {
        if (tab !== activeTab()) return
        updateNav()
    }

    fun onTabUrl(tab: Tab, url: String) {
        if (tab !== activeTab()) return
        if (!tab.home) address.setText(url)
        updateNav()
    }

    val blockedHosts = LinkedHashMap<String, Int>()

    fun noteBlocked(tab: Tab, host: String) {
        synchronized(this) {
            blockedCount++
            if (host.isNotEmpty()) blockedHosts[host] = (blockedHosts[host] ?: 0) + 1
        }
        val now = System.currentTimeMillis()
        if (now - lastShieldUpdate < 400) return
        lastShieldUpdate = now
        val count = blockedCount
        runOnUiThread { shield.text = "🛡 " + count }
    }

    fun onMediaFound(tab: Tab, url: String) {
        synchronized(tab.mediaList) {
            if (!tab.mediaList.contains(url)) {
                tab.mediaList.add(url)
                while (tab.mediaList.size > 40) tab.mediaList.removeAt(0)
            }
        }
        if (url == tab.mediaUrl) return
        tab.mediaUrl = url
        if (tab === activeTab()) runOnUiThread { mediaPill.visibility = View.VISIBLE }
    }

    // ---- home -------------------------------------------------------------------------------

    private fun buildHome(): LinearLayout {
        val wrap = Ui.col(this)
        wrap.setBackgroundColor(Ui.BG)
        val scroll = android.widget.ScrollView(this)
        val content = Ui.col(this)
        content.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 24))

        val title = Ui.bold(Ui.text(this, store.dialTitle, 26f, Ui.TEXT))
        content.addView(title)
        content.addView(Ui.gap(this, 4))
        content.addView(Ui.text(this, "ابحث، تصفح، وحمّل من غير ما تسيب المتصفح", 12.5f, Ui.TEXT_DIM))
        content.addView(Ui.gap(this, 16))

        val searchRow = Ui.row(this)
        val search = EditText(this)
        search.setSingleLine(true)
        search.hint = "ابحث في جوجل"
        search.setHintTextColor(Ui.TEXT_DIM)
        search.setTextColor(Ui.TEXT)
        search.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
        search.setBackground(Ui.surface(this, Ui.SURFACE, 999))
        search.setPadding(Ui.dp(this, 16), Ui.dp(this, 11), Ui.dp(this, 16), Ui.dp(this, 11))
        search.inputType = InputType.TYPE_CLASS_TEXT
        search.imeOptions = EditorInfo.IME_ACTION_GO
        search.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                navigate(search.text.toString())
                search.setText("")
                hideKeyboard()
                true
            } else {
                false
            }
        }
        searchRow.addView(search, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        searchRow.addView(Ui.gap(this, 8))
        searchRow.addView(Ui.icon(this, "🔍", 44, Ui.TEXT) {
            navigate(search.text.toString())
            search.setText("")
            hideKeyboard()
        })
        content.addView(searchRow)

        content.addView(Ui.gap(this, 14))

        val chips = Ui.row(this)
        chips.addView(Ui.pill(this, "السجل", 12f, Ui.SURFACE, Ui.TEXT_DIM) { showHistory() })
        chips.addView(Ui.gap(this, 6))
        chips.addView(Ui.pill(this, "المفضلة", 12f, Ui.SURFACE, Ui.TEXT_DIM) { showBookmarks() })
        chips.addView(Ui.gap(this, 6))
        chips.addView(Ui.pill(this, "التنزيلات", 12f, Ui.SURFACE, Ui.TEXT_DIM) { showDownloads() })
        chips.addView(Ui.gap(this, 6))
        chips.addView(Ui.pill(this, "الإضافات", 12f, Ui.SURFACE, Ui.TEXT_DIM) { showExtensions() })
        content.addView(chips)

        content.addView(Ui.gap(this, 18))

        val dials = store.dials().toMutableList()
        dials.add(Dial("", "أضف موقع"))
        var index = 0
        while (index < dials.size) {
            val rowView = Ui.row(this)
            for (col in 0 until 4) {
                val position = index + col
                if (position >= dials.size) {
                    rowView.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                    continue
                }
                val dial = dials[position]
                rowView.addView(dialTile(dial), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            content.addView(rowView)
            index += 4
        }

        scroll.addView(content)
        wrap.addView(
            scroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        return wrap
    }

    private fun dialTile(dial: Dial): LinearLayout {
        val tile = Ui.col(this)
        tile.gravity = Gravity.CENTER_HORIZONTAL
        tile.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8))

        val label = if (dial.url.isEmpty()) "＋" else dial.title.take(1)
        val avatar = Ui.bold(Ui.text(this, label, 17f, if (dial.url.isEmpty()) Ui.ACCENT else Ui.TEXT))
        avatar.gravity = Gravity.CENTER
        val size = Ui.dp(this, 52)
        avatar.layoutParams = LinearLayout.LayoutParams(size, size)
        avatar.background = Ui.round(this, if (dial.url.isEmpty()) Ui.SURFACE else Ui.SURFACE_HIGH, 999)
        tile.addView(avatar)
        tile.addView(Ui.gap(this, 4))

        val name = Ui.text(this, dial.title, 11.5f, Ui.TEXT_DIM)
        name.gravity = Gravity.CENTER
        name.maxLines = 1
        tile.addView(name)

        tile.setOnClickListener {
            if (dial.url.isEmpty()) {
                addDialDialog()
            } else {
                navigate(dial.url)
            }
        }
        tile.setOnLongClickListener {
            if (dial.url.isNotEmpty()) {
                store.removeDial(dial.url)
                refreshHome()
                toast("اتشال من السريع")
            }
            true
        }
        return tile
    }

    fun refreshHome() {
        val parent = homeView.parent as? ViewGroup ?: return
        val index = parent.indexOfChild(homeView)
        parent.removeView(homeView)
        homeView = buildHome()
        parent.addView(homeView, index, frame(Gravity.NO_GRAVITY))
        homeView.visibility = if (activeTab()?.home == true) View.VISIBLE else View.GONE
    }

    private fun addDialDialog() {
        val input = EditText(this)
        input.hint = "example.com"
        input.setTextColor(Ui.TEXT)
        input.setHintTextColor(Ui.TEXT_DIM)
        input.setBackground(Ui.surface(this, Ui.SURFACE, 12))
        input.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
        val nameInput = EditText(this)
        nameInput.hint = "الاسم"
        nameInput.setTextColor(Ui.TEXT)
        nameInput.setHintTextColor(Ui.TEXT_DIM)
        nameInput.setBackground(Ui.surface(this, Ui.SURFACE, 12))
        nameInput.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
        val box = Ui.col(this)
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8))
        box.addView(input)
        box.addView(Ui.gap(this, 8))
        box.addView(nameInput)
        android.app.AlertDialog.Builder(this)
            .setTitle("موقع في السريع")
            .setView(box)
            .setPositiveButton("أضف") { _, _ ->
                val url = toUrl(input.text.toString().trim())
                if (input.text.toString().isNotBlank()) {
                    store.addDial(url, nameInput.text.toString().trim().ifEmpty { input.text.toString().trim() })
                    refreshHome()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ---- fullscreen page video ---------------------------------------------------------------

    fun showFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (fullscreenHost != null) return
        val host = FrameLayout(this)
        host.setBackgroundColor(Color.BLACK)
        host.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val close = Ui.icon(this, "✕", 40, Color.WHITE) { hideFullscreen() }
        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        )
        params.topMargin = Ui.dp(this, 12)
        params.rightMargin = Ui.dp(this, 12)
        host.addView(close, params)
        root.addView(
            host,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        fullscreenHost = host
        fullscreenCallback = callback
        topBar.visibility = View.GONE
        bottomBar.visibility = View.GONE
        mediaPill.visibility = View.GONE
    }

    fun hideFullscreen() {
        val host = fullscreenHost ?: return
        root.removeView(host)
        fullscreenHost = null
        fullscreenCallback?.onCustomViewHidden()
        fullscreenCallback = null
        topBar.visibility = View.VISIBLE
        bottomBar.visibility = View.VISIBLE
    }

    // ---- what an extension can ask the app to do ---------------------------------------------

    fun copyToClipboard(value: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Mas Browser", value))
        toast("اتنسخ")
    }

    fun onExtCall(bridge: ExtBridge, action: String, extId: String, payload: String) {
        try {
            when (action) {
                "toast" -> toast(payload)
                "copy" -> copyToClipboard(payload)
                "log" -> Unit
                "panel" -> {
                    val o = JSONObject(payload)
                    showPanel(o.optString("title", "نتيجة الإضافة"), o.optString("body", ""))
                }
                "download" -> {
                    val o = JSONObject(payload)
                    Downloader.enqueue(
                        this,
                        o.optString("url"),
                        null,
                        null,
                        null,
                        activeTab()?.url
                    )
                }
                "fetch" -> runFetch(bridge, payload)
                "media" -> {
                    val o = JSONObject(payload)
                    val tab = tabs.firstOrNull { it.bridge === bridge }
                    val arr = org.json.JSONArray()
                    val list = tab?.mediaList ?: ArrayList()
                    synchronized(list) { for (u in list) arr.put(u) }
                    val js = "window.__masMedia(" + JSONObject.quote(o.optString("rid")) + "," +
                        JSONObject.quote(arr.toString()) + ")"
                    bridge.web?.evaluateJavascript(js, null)
                }
                "recStart" -> Recorder.start(this, payload)
                "recChunk" -> {
                    val o = JSONObject(payload)
                    Recorder.append(this, o.optString("id"), o.optString("data"))
                }
                "recEnd" -> {
                    val name = Recorder.finish(this, payload)
                    toast(
                        if (name != null) "اتحفظ التسجيل في Download/MasBrowser/" + name
                        else "التسجيل مش اتحفظ"
                    )
                }
                "list" -> {
                    val o = JSONObject(payload)
                    val arr = o.optJSONArray("items") ?: org.json.JSONArray()
                    val items = ArrayList<Triple<String, String, String>>()
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val link = item.optString("url", "")
                        if (link.isEmpty()) continue
                        items.add(
                            Triple(
                                item.optString("title", "فيديو"),
                                item.optString("subtitle", ""),
                                link
                            )
                        )
                    }
                    showMediaList(o.optString("title", "الفيديو اللي في الصفحة"), items)
                }
                "storeGet" -> {
                    val o = JSONObject(payload)
                    val value = store.extensionStore(extId, o.optString("key"))
                    val js = "window.__masStore(" + JSONObject.quote(o.optString("rid")) + "," +
                        JSONObject.quote(value) + ")"
                    bridge.web?.evaluateJavascript(js, null)
                }
                "storeSet" -> {
                    val o = JSONObject(payload)
                    store.putExtensionStore(extId, o.optString("key"), o.optString("value"))
                }
            }
        } catch (e: Exception) {
            toast("الإضافة بعتت طلب مش مفهوم")
        }
    }

    private fun runFetch(bridge: ExtBridge, payload: String) {
        val o = JSONObject(payload)
        val rid = o.optString("rid")
        val url = o.optString("url")
        val method = o.optString("method", "GET")
        val body = o.optString("body", "")
        val headers = o.optJSONObject("headers")
        Thread {
            val result = JSONObject()
            var conn: HttpURLConnection? = null
            try {
                conn = URL(url).openConnection() as HttpURLConnection
                conn.requestMethod = method
                conn.connectTimeout = 20000
                conn.readTimeout = 25000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 Chrome/122 Mobile Safari/537.36"
                )
                if (headers != null) {
                    val keys = headers.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        conn.setRequestProperty(key, headers.optString(key))
                    }
                }
                if (body.isNotEmpty() && method != "GET") {
                    conn.doOutput = true
                    conn.outputStream.use { it.write(body.toByteArray()) }
                }
                val code = conn.responseCode
                val stream: InputStream = if (code in 200..299) {
                    conn.inputStream
                } else {
                    conn.errorStream ?: conn.inputStream
                }
                var text = stream.use { it.readBytes().toString(Charsets.UTF_8) }
                if (text.length > 400000) text = text.substring(0, 400000)
                result.put("status", code)
                result.put("ok", code in 200..299)
                result.put("body", text)
            } catch (e: Exception) {
                result.put("status", 0)
                result.put("ok", false)
                result.put("body", "")
                result.put("error", e.message ?: "network")
            } finally {
                conn?.disconnect()
            }
            runOnUiThread {
                val js = "window.__masResolve(" + JSONObject.quote(rid) + "," +
                    JSONObject.quote(result.toString()) + ")"
                bridge.web?.evaluateJavascript(js, null)
            }
        }.start()
    }
}
