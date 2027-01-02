package com.mahmoudadel.masbrowser.tv

import java.io.File
import java.util.Locale

import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Mas Browser for Android TV: one WebView, a focus model that works with a D-pad, a pointer
 * mode for pages that need a mouse, downloads through DownloadManager, and a LAN control
 * server the phone app drives.
 */
class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var root: FrameLayout
    private lateinit var column: LinearLayout
    private lateinit var web: WebView
    private lateinit var webHost: FrameLayout
    private lateinit var tabBar: LinearLayout
    private val tabs = ArrayList<Tab>()
    private var activeTab = 0
    private var tabSeq = 0

    /** One tab is one WebView with its own title and address. */
    private data class Tab(val id: Int, var web: WebView, var title: String, var url: String, var zoom: Int = 0)

    /** 25% to 400%, stepped like a desktop browser. */
    private val zoomSteps = listOf(25, 33, 50, 67, 75, 80, 90, 100, 110, 125, 150, 175, 200, 250, 300, 350, 400)
    private var zoomChip: TextView? = null
    private var chromeBar: LinearLayout? = null
    private var chromeHidden = false
    private val hideChromeTask = Runnable { autoHideChrome() }
    private lateinit var address: EditText
    private lateinit var statusView: TextView
    private lateinit var pinView: TextView
    private lateinit var diagView: TextView
    private lateinit var chrome: Chrome

    private var panel: View? = null
    private var panelKind = 0
    private var sheetTitle: TextView? = null
    private var sheetContent: LinearLayout? = null
    private val sheetPills = HashMap<Int, TextView>()
    private var qrOverlay: View? = null
    private var messageOverlay: View? = null
    private var dialog: View? = null
    private var fullscreenView: View? = null
    private var currentUrl: String = Wire.HOME_URL
    private var pointerMode = false
    private var imageMode = "full"
    private var blockedImages = 0
    private val imageSizes = HashMap<String, Long>()
    private lateinit var imageBadge: TextView
    private var progress = 100
    private var lastBackAt = 0L
    private var control: ControlServer? = null
    private var uploads: UploadServer? = null
    private var cast: CastServer? = null

    /** True while this screen is in front: the TV can only ask about a phone it can show. */
    @Volatile
    private var awake = false
    private var ftpBridge: FtpBridge? = null
    private var installMessage: String? = null
    private var installPackage: String? = null
    private var packageWatcher: BroadcastReceiver? = null
    private var lastReceived: java.io.File? = null
    private var downloadId = -1L
    private var downloadName = ""
    private var defaultUa = ""
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = Store(this)
        Design.applyTheme(store.nightMode)
        imageMode = store.imageMode
        buildUi()
        if (!store.seenNoPin) {
            store.seenNoPin = true
            showStatus("مفيش PIN: أي جهاز على نفس الواي فاي يقدر يتحكم — التفاصيل في حول التطبيق", false)
        }
        val verdict = LicenseHooks.entitlement.check(this)
        if (!verdict.licensed) {
            showStatus("التطبيق مش مفعّل: " + verdict.detail, false)
        }
        startControl()
        main.post(diagTick)
        loadHome()
        showControlInfo()
    }

    override fun onDestroy() {
        main.removeCallbacks(diagTick)
        hideMessage()
        control?.stop()
        uploads?.stop()
        cast?.stop()
        ftpBridge?.stop()
        ftpBridge = null
        packageWatcher?.let {
            try {
                unregisterReceiver(it)
            } catch (t: Throwable) {
            }
        }
        packageWatcher = null
        Discovery.unregister()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        awake = true
        // Something that arrived while the TV was in another app plays as soon as we are back.
        main.postDelayed({ if (!isFinishing) Cast.flushPending(this) }, 800)
    }

    override fun onPause() {
        awake = false
        super.onPause()
    }

    // region UI

    private fun buildUi() {
        root = FrameLayout(this)
        column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL

        val probe = WebView(this)
        defaultUa = probe.settings.userAgentString ?: ""
        probe.destroy()
        chrome = Chrome()

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setBackground(Design.surface(this, Design.SURFACE, 0, Design.STROKE))
        bar.setPadding(dp(12), dp(6), dp(12), dp(6))

        address = EditText(this)
        address.setSingleLine(true)
        address.hint = "عنوان الموقع أو بحث"
        address.setTextColor(Design.TEXT)
        address.setHintTextColor(Design.TEXT_DIM)
        address.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        address.imeOptions = EditorInfo.IME_ACTION_GO
        address.setBackground(Design.surface(this, Design.SURFACE_HIGH, Design.RADIUS_PILL))
        address.setPadding(dp(14), dp(4), dp(14), dp(4))
        address.setOnEditorActionListener { _, actionId, event ->
            val go = actionId == EditorInfo.IME_ACTION_GO || (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER)
            if (go) {
                val text = address.text.toString().trim()
                if (text.isNotEmpty()) load(text)
                address.clearFocus()
                web.requestFocus()
                true
            } else {
                false
            }
        }
        val addressParams = LinearLayout.LayoutParams(0, cdp(46), 1f)
        addressParams.marginEnd = dp(4)
        bar.addView(address, addressParams)

        bar.addView(chip("دخول") { goFromBar() })
        if (store.showStar) bar.addView(chip("★") { toggleBookmarkHere() })
        if (store.showDownloads) bar.addView(chip("⬇") { showPanel(PANEL_DOWNLOADS) })
        if (store.showStop) {
            bar.addView(chip("⟳") {
                if (progress in 1..99) {
                    web.stopLoading()
                    showStatus("وقفت التحميل", false)
                } else {
                    web.reload()
                }
            })
        }
        if (store.showSuggestions) bar.addView(chip("اقتراحات") { showPanel(PANEL_SUGGEST) })
        val zoomView = chip(currentZoom().toString() + "%") { showPanel(PANEL_ZOOM) }
        zoomChip = zoomView
        bar.addView(zoomView)
        bar.addView(chip("☰") { showPanel(PANEL_MENU) })

        chromeBar = bar
        column.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        tabBar = LinearLayout(this)
        tabBar.orientation = LinearLayout.HORIZONTAL
        tabBar.gravity = Gravity.CENTER_VERTICAL
        tabBar.setPadding(dp(10), dp(4), dp(10), dp(2))
        tabBar.visibility = if (store.showTabs) View.VISIBLE else View.GONE
        column.addView(tabBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        webHost = FrameLayout(this)
        column.addView(webHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        statusView = TextView(this)
        statusView.setTextColor(Design.TEXT)
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        statusView.background = Design.surface(this, Design.SURFACE, Design.RADIUS_PILL, Design.STROKE)
        statusView.setPadding(dp(16), dp(8), dp(16), dp(8))
        statusView.visibility = View.GONE
        val statusParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        statusParams.gravity = Gravity.BOTTOM or Gravity.START
        statusParams.setMargins(dp(16), 0, 0, dp(16))
        root.addView(statusView, statusParams)

        pinView = TextView(this)
        pinView.setTextColor(0xFFB9C4D4.toInt())
        pinView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        pinView.setBackgroundColor(0xCC101418.toInt())
        pinView.setPadding(dp(16), dp(8), dp(16), dp(8))
        pinView.visibility = View.GONE
        val pinParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        pinParams.gravity = Gravity.BOTTOM or Gravity.END
        pinParams.setMargins(0, 0, dp(16), dp(16))
        root.addView(pinView, pinParams)

        diagView = TextView(this)
        diagView.setTextColor(0xFF7C8798.toInt())
        diagView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        diagView.setBackgroundColor(0xCC0B0F14.toInt())
        diagView.setPadding(dp(12), dp(6), dp(12), dp(6))
        val diagParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        diagParams.gravity = Gravity.BOTTOM or Gravity.END
        diagParams.setMargins(0, 0, dp(16), dp(54))
        diagView.visibility = View.GONE
        root.addView(diagView, diagParams)

        imageBadge = TextView(this)
        imageBadge.setTextColor(Color.WHITE)
        imageBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        imageBadge.setBackgroundColor(0xCC2F6FEB.toInt())
        imageBadge.setPadding(dp(12), dp(5), dp(12), dp(5))
        imageBadge.visibility = View.GONE
        val badgeParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        badgeParams.gravity = Gravity.TOP or Gravity.START
        badgeParams.setMargins(dp(16), dp(58), 0, 0)
        root.addView(imageBadge, badgeParams)

        setContentView(root)
        openTab(store.homeUrl.ifBlank { Wire.HOME_URL }, true)
        updateControlInfo()
        updateImageBadge()
    }

    /** The toolbar size setting scales every chrome dimension. */
    private val chromeScale: Float
        get() = when (store.chromeScale) {
            0 -> 0.85f
            2 -> 1.22f
            else -> 1f
        }

    private fun cdp(value: Int): Int = (value * chromeScale * resources.displayMetrics.density).toInt()

    private fun chip(label: String, onClick: () -> Unit): TextView {
        val view = TextView(this)
        view.text = label
        view.setTextColor(Design.TEXT)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f * chromeScale)
        view.gravity = Gravity.CENTER
        view.isClickable = true
        view.setPadding(cdp(16), 0, cdp(16), 0)
        view.setOnClickListener { onClick() }
        Design.focusable(view, this, Design.SURFACE, Design.ACCENT_DEEP, Design.RADIUS_PILL)
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, cdp(42))
        params.marginStart = dp(8)
        view.layoutParams = params
        view.minWidth = dp(56)
        return view
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWeb(view: WebView) {
        view.setBackgroundColor(Color.BLACK)
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(false)
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            allowFileAccess = false
            allowContentAccess = false
            userAgentString = if (store.desktopUa) DESKTOP_UA else defaultUa
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        view.addJavascriptInterface(HomeBridge(), "MasHome")
        view.webViewClient = Client()
        view.webChromeClient = chrome
        view.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(url, userAgent, contentDisposition, mimeType)
        }
        view.settings.textZoom = store.textZoom
    }

    // region tabs

    private fun tabOf(view: WebView?): Tab? = tabs.firstOrNull { it.web === view }

    private fun openTab(url: String, switchTo: Boolean): Tab {
        val view = WebView(this)
        configureWeb(view)
        val tab = Tab(tabSeq++, view, "تاب جديد", url)
        tabs.add(tab)
        webHost.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (switchTo) {
            selectTab(tabs.size - 1)
            if (url == Wire.HOME_URL) loadHome() else load(url)
        } else {
            view.visibility = View.GONE
            if (url != Wire.HOME_URL) view.loadUrl(url)
        }
        renderTabBar()
        return tab
    }

    private fun selectTab(index: Int) {
        if (index !in tabs.indices) return
        activeTab = index
        tabs.forEachIndexed { i, tab -> tab.web.visibility = if (i == index) View.VISIBLE else View.GONE }
        web = tabs[index].web
        currentUrl = tabs[index].url
        web.settings.textZoom = if (tabs[index].zoom > 0) tabs[index].zoom else store.textZoom
        updateZoomChip()
        updateAddress()
        web.requestFocus()
        renderTabBar()
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        val tab = tabs.removeAt(index)
        webHost.removeView(tab.web)
        try {
            tab.web.destroy()
        } catch (t: Throwable) {
        }
        if (tabs.isEmpty()) {
            openTab(Wire.HOME_URL, true)
            return
        }
        selectTab(index.coerceAtMost(tabs.size - 1))
    }

    private fun renderTabBar() {
        if (!this::tabBar.isInitialized) return
        tabBar.removeAllViews()
        tabs.forEachIndexed { index, tab ->
            val label = tab.title.ifBlank { shortUrl(tab.url) }
            val pill = TextView(this)
            pill.text = if (label.length > 20) label.take(19) + "…" else label
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            pill.gravity = Gravity.CENTER
            pill.isClickable = true
            pill.setPadding(dp(16), dp(6), dp(16), dp(6))
            pill.setOnClickListener { selectTab(index) }
            if (index == activeTab) {
                pill.setTextColor(Color.WHITE)
                pill.background = Design.surface(this, Design.ACCENT_DEEP, Design.RADIUS_PILL, Design.ACCENT)
            } else {
                pill.setTextColor(Design.TEXT_DIM)
                Design.focusable(pill, this, Design.SURFACE, Design.SURFACE_HIGH, Design.RADIUS_PILL)
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, cdp(36))
            params.marginEnd = dp(6)
            tabBar.addView(pill, params)
        }
        val add = TextView(this)
        add.text = "＋"
        add.setTextColor(Design.ACCENT)
        add.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        add.gravity = Gravity.CENTER
        add.isClickable = true
        add.setPadding(dp(14), dp(4), dp(14), dp(4))
        Design.focusable(add, this, Design.SURFACE, Design.SURFACE_HIGH, Design.RADIUS_PILL)
        add.setOnClickListener { openTab(store.homeUrl.ifBlank { Wire.HOME_URL }, true) }
        val addParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36))
        addParams.marginEnd = dp(6)
        tabBar.addView(add, addParams)

        if (tabs.size > 1) {
            val close = TextView(this)
            close.text = "✕"
            close.setTextColor(Design.DANGER)
            close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            close.gravity = Gravity.CENTER
            close.isClickable = true
            close.setPadding(dp(14), dp(4), dp(14), dp(4))
            Design.focusable(close, this, Design.SURFACE, Design.SURFACE_HIGH, Design.RADIUS_PILL)
            close.setOnClickListener { closeTab(activeTab) }
            tabBar.addView(close, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)))
        }
    }

    // endregion

    // region navigation

    private fun load(raw: String) {
        val url = normalize(raw)
        currentUrl = url
        updateAddress()
        if (url.lowercase(Locale.US).startsWith("ftp://")) {
            val bridge = ensureFtpBridge()
            if (bridge == null) {
                showStatus("مش قادر أشغل عميل FTP", false)
                return
            }
            web.loadUrl(bridge.pageUrl(url))
        } else {
            web.loadUrl(url)
        }
        web.requestFocus()
        closePanel()
    }

    /** FTP is rendered by a loopback page, because WebView dropped ftp:// support. */
    private fun ensureFtpBridge(): FtpBridge? {
        val existing = ftpBridge
        if (existing != null) return existing
        return try {
            val bridge = FtpBridge { url, name ->
                runOnUiThread { startDownload(url, "", name, "application/octet-stream") }
            }
            bridge.start()
            ftpBridge = bridge
            bridge
        } catch (t: Throwable) {
            Log.w("MasBrowserTv/Ftp", "bridge start failed", t)
            null
        }
    }

    private fun normalize(raw: String): String {
        val text = Digits.latin(raw.trim())
        if (text.isEmpty()) return Wire.HOME_URL
        if (text == "home" || text == "about:home") return Wire.HOME_URL
        if (text.startsWith("http://") || text.startsWith("https://") || text.startsWith("ftp://") ||
            text.startsWith("about:") || text.startsWith("data:")
        ) return text
        if (looksLikeAddress(text)) {
            val host = text.substringBefore('/').substringBefore(':')
            val scheme = if (isIpAddress(host) || host == "localhost") "http://" else "https://"
            return scheme + text
        }
        return searchUrl(text)
    }

    private fun searchUrl(text: String): String = when (store.searchEngine) {
        "bing" -> "https://www.bing.com/search?q=" + Uri.encode(text)
        "duck" -> "https://duckduckgo.com/?q=" + Uri.encode(text)
        "youtube" -> "https://www.youtube.com/results?search_query=" + Uri.encode(text)
        else -> "https://www.google.com/search?q=" + Uri.encode(text)
    }

    private fun looksLikeAddress(text: String): Boolean {
        if (text.contains(" ")) return false
        val hostPart = text.substringBefore('/')
        if (hostPart.isEmpty()) return false
        val host = hostPart.substringBefore(':')
        if (isIpAddress(host)) return true
        if (hostPart.contains(':') && hostPart.substringAfter(':').toIntOrNull() != null) return true
        return host.contains(".") && !host.startsWith(".") && !host.endsWith(".")
    }

    private fun isIpAddress(host: String): Boolean {
        val parts = host.split(".")
        if (parts.size != 4) return false
        for (part in parts) {
            val value = part.toIntOrNull() ?: return false
            if (value < 0 || value > 255) return false
        }
        return true
    }

    private fun goFromBar() {
        val text = address.text.toString().trim()
        if (text.isEmpty()) {
            showStatus("اكتب عنوان أو كلام في الشريط الأول", false)
            return
        }
        load(text)
    }

    private fun searchFromBar() {
        val text = address.text.toString().trim()
        if (text.isEmpty()) {
            showStatus("اكتب اللي عايز تبحث عنه", false)
            return
        }
        load(searchUrl(text))
    }

    private fun currentUrlLabel(): String = if (currentUrl == Wire.HOME_URL) "افتح موقع الأول" else shortUrl(currentUrl)

    private fun loadHome() {
        val custom = store.homeUrl
        if (custom.isNotBlank()) {
            load(custom)
            return
        }
        currentUrl = Wire.HOME_URL
        address.setText("")
        web.loadDataWithBaseURL(Wire.HOME_URL, homeHtml(), "text/html", "UTF-8", null)
        web.requestFocus()
        closePanel()
    }

    private fun updateAddress() {
        if (currentUrl == Wire.HOME_URL) {
            address.setText("")
            address.hint = "عنوان الموقع أو بحث"
        } else {
            address.setText(displayUrl(currentUrl))
        }
    }

    private fun displayUrl(url: String): String {
        if (url == Wire.HOME_URL) return ""
        return url.removePrefix("https://").removePrefix("http://").removePrefix("www.")
    }

    private fun shortUrl(url: String): String {
        val clean = displayUrl(url)
        return if (clean.length > 46) clean.substring(0, 46) + "…" else clean
    }

    private fun homeHtml(): String {
        val fixed = listOf(
            "جوجل" to "https://www.google.com",
            "يوتيوب" to "https://www.youtube.com",
            "ويكيبيديا" to "https://ar.wikipedia.org",
            "فيسبوك" to "https://www.facebook.com"
        )
        val top = store.topSites(8)
        val quick = store.quickLinks()
        val builder = StringBuilder()
        builder.append("<!doctype html><html dir=\"rtl\" lang=\"ar\"><head><meta charset=\"utf-8\">")
        builder.append("<meta name=\"viewport\" content=\"width=1280\"><title>Mas Browser</title><style>")
        builder.append(":root{--bg:" + Design.hex(Design.BG) + ";--surface:" + Design.hex(Design.SURFACE) +
            ";--high:" + Design.hex(Design.SURFACE_HIGH) + ";--stroke:" + Design.hex(Design.STROKE) +
            ";--text:" + Design.hex(Design.TEXT) + ";--dim:" + Design.hex(Design.TEXT_DIM) +
            ";--accent:" + Design.hex(Design.ACCENT) + "}")
        builder.append("*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font-family:system-ui,'Segoe UI',sans-serif}")
        builder.append(".top{display:flex;align-items:center;justify-content:space-between;padding:20px 56px 0}")
        builder.append(".brand{display:flex;align-items:center;gap:14px}")
        builder.append(".mark{width:38px;height:38px;border-radius:11px;background:linear-gradient(135deg," + Design.hex(Design.ACCENT) + "," + Design.hex(Design.ACCENT_DEEP) + ");display:flex;align-items:center;justify-content:center;font-weight:700;font-size:20px;color:#06111f}")
        builder.append(".name{font-size:24px;font-weight:700}")
        builder.append(".pill{font-size:15px;color:var(--dim);border:1px solid var(--stroke);background:var(--surface);padding:8px 16px;border-radius:999px}")
        builder.append(".hero{margin:24px 56px 6px;padding:32px 34px;border-radius:22px;border:1px solid var(--stroke);background:var(--surface);display:flex;gap:34px;align-items:center;justify-content:space-between}")
        builder.append(".hero h1{margin:0 0 10px;font-size:38px;line-height:1.15}")
        builder.append(".hero p{margin:0;color:var(--dim);font-size:18px;line-height:1.6;max-width:600px}")
        builder.append(".qr{width:176px;height:176px;background:#fff;border-radius:16px;padding:10px}")
        builder.append(".pin{margin-top:10px;color:var(--accent);font-size:18px;text-align:center}")
        builder.append(".section{margin:28px 56px 0;font-size:19px;color:var(--dim)}")
        builder.append(".grid{display:flex;flex-wrap:wrap;gap:16px;margin:14px 56px 0}")
        builder.append(".tile{width:232px;padding:16px 18px;border-radius:18px;background:var(--surface);border:2px solid var(--stroke);cursor:pointer;outline:none;transition:transform .08s ease}")
        builder.append(".tile:focus,.tile:hover{border-color:var(--accent);background:var(--high);transform:translateY(-2px)}")
        builder.append(".row{display:flex;align-items:center;gap:12px}")
        builder.append(".let{width:42px;height:42px;border-radius:12px;background:var(--high);color:var(--accent);display:flex;align-items:center;justify-content:center;font-size:19px;font-weight:700}")
        builder.append(".t{font-size:19px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;max-width:150px}")
        builder.append(".u{margin-top:8px;color:var(--dim);font-size:13px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}")
        builder.append(".add{border-style:dashed;border-color:var(--accent)}.add .let{background:var(--high)}")
        builder.append(".iptv{border-color:var(--accent)}.iptv .let{background:var(--high);color:var(--accent)}")
        builder.append(".note{margin:28px 56px 48px;padding:16px 20px;border-radius:16px;background:var(--surface);border:1px solid " + Design.hex(Design.AMBER) + ";color:" + Design.hex(Design.AMBER) + ";font-size:16px;line-height:1.7}")
        builder.append("</style></head><body>")
        builder.append("<div class=\"top\"><div class=\"brand\"><div class=\"mark\">M</div><div class=\"name\">Mas Browser</div></div>")
        builder.append("<div class=\"pill\">تحكم من الموبايل على نفس الواي فاي · بدون PIN</div></div>")
        builder.append("<div class=\"hero\"><div><h1>ابدأ من هنا</h1>")
        builder.append("<p>امسح الكود من تطبيق Mas Browser على الموبايل، وبعدها تكتب وتتنقل من الموبايل. أو افتح أي موقع من الشريط فوق.</p></div>")
        builder.append("<div><img class=\"qr\" src=\"" + Qr.dataUri(controlPayload(), 420) + "\" alt=\"QR\">")
        builder.append("</div></div>")
        if (quick.isNotEmpty()) {
            builder.append("<div class=\"section\">روابطك السريعة</div><div class=\"grid\">")
            for (site in quick) builder.append(tile(site.title, site.url))
            builder.append("<div class=\"tile add\" tabindex=\"0\" onclick=\"MasHome.addQuick()\"><div class=\"row\"><div class=\"let\">+</div><div class=\"t\">رابط سريع</div></div><div class=\"u\">ضيف اللي انت عايزه</div></div>")
            builder.append("</div>")
        }
        builder.append("<div class=\"section\">المواقع الأكثر زيارة</div><div class=\"grid\">")
        for (site in top) builder.append(tile(site.title, site.url))
        for (pair in fixed) {
            if (top.none { it.url == pair.second }) builder.append(tile(pair.first, pair.second))
        }
        builder.append("<div class=\"tile iptv\" tabindex=\"0\" onclick=\"MasHome.iptv()\"><div class=\"row\"><div class=\"let\">▤</div><div class=\"t\">IPTV</div></div><div class=\"u\">قوائم التشغيل والقنوات</div></div>")
        if (quick.isEmpty()) {
            builder.append("<div class=\"tile add\" tabindex=\"0\" onclick=\"MasHome.addQuick()\"><div class=\"row\"><div class=\"let\">+</div><div class=\"t\">رابط سريع</div></div><div class=\"u\">ضيف اللي انت عايزه</div></div>")
        }
        builder.append("</div>")
        builder.append("</body></html>")
        return builder.toString()
    }

    private fun tile(title: String, url: String): String {
        val heading = escapeHtml(title.ifBlank { url })
        val sub = escapeHtml(shortUrl(url))
        val letter = escapeHtml(title.trim().take(1).ifBlank { "•" })
        val js = escapeJs(url)
        return "<div class=\"tile\" tabindex=\"0\" onclick=\"MasHome.open('" + js + "')\"><div class=\"row\"><div class=\"let\">" +
            letter + "</div><div class=\"t\">" + heading + "</div></div><div class=\"u\">" + sub + "</div></div>"
    }

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun escapeJs(value: String): String = value
        .replace("\\", "\\\\")
        .replace("'", "\\'")

    // endregion

    // region web clients

    private inner class Client : WebViewClient() {

        /**
         * WebView has no image-quality switch, so a reduced mode skips image requests here:
         * over the threshold for the mode, or every image in "بدون صور". The page itself is
         * never touched, and a page that is one image (a direct image URL) always loads.
         */
        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            val url = request?.url?.toString() ?: return null
            if (request.isForMainFrame) return null
            if (imageMode == "full") return null
            if (!looksLikeImage(request, url)) return null
            if (imageMode == "none") {
                blockedImages++
                return blockedImage()
            }
            val limit = if (imageMode == "medium") MEDIUM_IMAGE_LIMIT else LIGHT_IMAGE_LIMIT
            val size = imageSize(url, request)
            if (size > limit) {
                blockedImages++
                return blockedImage()
            }
            return null
        }

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val url = request?.url?.toString() ?: return false
            return intercept(url)
        }

        @Deprecated("Deprecated in Java")
        override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
            val target = url ?: return false
            return intercept(target)
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            val tab = tabOf(view)
            if (tab != null) tab.url = url ?: tab.url
            if (view === web) {
                currentUrl = url ?: currentUrl
                progress = 0
                showChrome()
                updateAddress()
            }
            renderTabBar()
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            val tab = tabOf(view)
            if (tab != null) {
                tab.url = url ?: tab.url
                val title = view?.title
                if (!title.isNullOrBlank()) tab.title = title
            }
            if (view === web) {
                currentUrl = url ?: currentUrl
                progress = 100
                val saved = store.zoomFor(hostOf(currentUrl))
                if (saved > 0) {
                    val activeRef = tabs.getOrNull(activeTab)
                    if (activeRef != null) {
                        activeRef.zoom = saved
                        view.settings.textZoom = saved
                        updateZoomChip()
                    }
                }
                updateAddress()
                store.visit(currentUrl, view?.title ?: "")
                if (pointerMode) installCursor()
                hideStatus()
            }
            renderTabBar()
        }

        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
            if (request?.isForMainFrame == true && view === web) {
                showStatus("مش قادر أفتح الصفحة. جرّب موقع تاني أو اتأكد من النت.", false)
                web.loadDataWithBaseURL(null, errorPage(request.url.toString(), error?.description?.toString() ?: ""), "text/html", "UTF-8", null)
            }
        }
    }

    private fun looksLikeImage(request: WebResourceRequest, url: String): Boolean {
        val accept = request.requestHeaders?.get("Accept")?.lowercase(Locale.US) ?: ""
        if (accept.contains("image")) return true
        val path = url.substringBefore('?').lowercase(Locale.US)
        return path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg") ||
            path.endsWith(".gif") || path.endsWith(".webp") || path.endsWith(".bmp") ||
            path.endsWith(".avif") || path.endsWith(".svg") || path.endsWith(".ico")
    }

    /** -1 means "unknown", and an unknown size is allowed through so a page never breaks. */
    private fun imageSize(url: String, request: WebResourceRequest): Long {
        imageSizes[url]?.let { return it }
        if (imageSizes.size > 400) imageSizes.clear()
        var connection: java.net.HttpURLConnection? = null
        val size = try {
            connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            connection.requestMethod = "HEAD"
            connection.connectTimeout = 1200
            connection.readTimeout = 1200
            connection.instanceFollowRedirects = true
            val cookie = CookieManager.getInstance().getCookie(url)
            if (!cookie.isNullOrBlank()) connection.setRequestProperty("Cookie", cookie)
            val agent = request.requestHeaders?.get("User-Agent") ?: web.settings.userAgentString
            if (!agent.isNullOrBlank()) connection.setRequestProperty("User-Agent", agent)
            // contentLengthLong is API 24+, and the TV box may be older: read the header.
            val header = connection.getHeaderField("Content-Length")
            val length = header?.trim()?.toLongOrNull() ?: connection.contentLength.toLong()
            if (length > 0) length else -1L
        } catch (t: Throwable) {
            -1L
        } finally {
            try { connection?.disconnect() } catch (t: Throwable) {}
        }
        imageSizes[url] = size
        return size
    }

    private fun blockedImage(): WebResourceResponse {
        val empty = android.util.Base64.decode(TRANSPARENT_GIF, android.util.Base64.DEFAULT)
        return WebResourceResponse("image/gif", "utf-8", java.io.ByteArrayInputStream(empty))
    }

    private fun updateImageBadge() {
        if (imageMode == "full") {
            imageBadge.visibility = View.GONE
            return
        }
        val label = when (imageMode) {
            "medium" -> "صور متوسطة"
            "light" -> "صور خفيفة"
            else -> "بدون صور"
        }
        imageBadge.text = label + " · اتشال " + blockedImages + " صورة"
        imageBadge.visibility = View.VISIBLE
    }

    private fun setImageMode(mode: String) {
        imageMode = mode
        store.imageMode = mode
        blockedImages = 0
        imageSizes.clear()
        updateImageBadge()
        web.reload()
        showStatus(if (mode == "full") "الصور كاملة" else "قللت الصور — الصفحة بتترجع تاني", false)
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            if (view !== web) return
            progress = newProgress
            if (newProgress in 1..99) showStatus("جاري التحميل… " + newProgress + "%", true)
        }

        override fun onReceivedTitle(view: WebView?, title: String?) {
            val tab = tabOf(view) ?: return
            if (!title.isNullOrBlank()) tab.title = title
            renderTabBar()
        }

        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
            if (view == null) return
            fullscreenView = view
            root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            column.visibility = View.GONE
            showStatus("رجوع يخرج من الفيديو", false)
        }

        override fun onHideCustomView() {
            val view = fullscreenView ?: return
            root.removeView(view)
            fullscreenView = null
            column.visibility = View.VISIBLE
        }

        override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            val tab = openTab("about:blank", true)
            transport.webView = tab.web
            resultMsg.sendToTarget()
            return true
        }
    }

    /** The page shown when a site cannot be reached, in Arabic and with a way back. */
    private fun errorPage(url: String, detail: String): String {
        val safeUrl = escapeHtml(url)
        val safeDetail = escapeHtml(detail)
        return "<!doctype html><html dir=\"rtl\" lang=\"ar\"><head><meta charset=\"utf-8\"><style>" +
            "body{margin:0;background:" + Design.hex(Design.BG) + ";color:" + Design.hex(Design.TEXT) + ";font-family:system-ui,sans-serif;display:flex;" +
            "align-items:center;justify-content:center;height:100vh;text-align:center}" +
            ".card{max-width:720px;padding:40px;border:1px solid " + Design.hex(Design.STROKE) + ";border-radius:20px;background:" + Design.hex(Design.SURFACE) + "}" +
            "h1{font-size:30px;margin:0 0 12px}p{color:" + Design.hex(Design.TEXT_DIM) + ";font-size:18px;line-height:1.7;margin:0 0 10px}" +
            ".u{color:#4DA3FF;font-size:15px;word-break:break-all}" +
            "button{margin-top:22px;padding:14px 26px;border-radius:14px;border:1px solid #4DA3FF;background:#2F6FEB;" +
            "color:#fff;font-size:18px}" +
            "</style></head><body><div class=\"card\"><h1>الصفحة مش فاتحة</h1>" +
            "<p>مفيش اتصال بالموقع ده. اتأكد من الإنترنت أو جرّب تاني.</p>" +
            "<div class=\"u\">" + safeUrl + "</div>" +
            (if (safeDetail.isBlank()) "" else "<p>" + safeDetail + "</p>") +
            "<button onclick=\"location.href='" + Wire.HOME_URL + "'\">الرئيسية</button></div></body></html>"
    }

    private inner class HomeBridge {
        @JavascriptInterface
        fun open(url: String) {
            runOnUiThread { load(url) }
        }

        @JavascriptInterface
        fun bookmark(url: String, title: String) {
            runOnUiThread {
                store.toggleBookmark(url, title)
                loadHome()
            }
        }

        @JavascriptInterface
        fun iptv() {
            runOnUiThread { openIptv() }
        }

        @JavascriptInterface
        fun addQuick() {
            runOnUiThread { editQuick(-1, null) }
        }

        @JavascriptInterface
        fun menu() {
            runOnUiThread { showPanel(PANEL_MENU) }
        }
    }

    private fun intercept(url: String): Boolean {
        if (url.lowercase(Locale.US).startsWith("ftp://")) {
            load(url)
            return true
        }
        val scheme = Uri.parse(url).scheme?.lowercase(Locale.US) ?: ""
        return when (scheme) {
            "http", "https", "about", "data", "file", "javascript" -> false
            "mailto", "tel", "sms", "market", "intent" -> {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (t: Throwable) {
                    showStatus("مفيش تطبيق يفتح الرابط ده", false)
                }
                true
            }
            else -> false
        }
    }

    // endregion

    // region keys and pointer

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        if (down) {
            if (dialog != null && (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE)) {
                closeDialog()
                return true
            }
            if (qrOverlay != null && (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE)) {
                closeQrOverlay()
                return true
            }
            if (panel != null && (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE)) {
                closePanel()
                return true
            }
            if (messageOverlay != null && (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER)) {
                hideMessage()
                return true
            }
            if (code == KeyEvent.KEYCODE_GUIDE || code == KeyEvent.KEYCODE_INFO) {
                if (chromeHidden) showChrome() else hideChrome()
                return true
            }
            if (code == KeyEvent.KEYCODE_BACK) {
                if (chromeHidden) {
                    showChrome()
                    return true
                }
                handleBack()
                return true
            }
            if (code == KeyEvent.KEYCODE_MENU) {
                showChrome()
                showPanel(PANEL_MENU)
                return true
            }
            touchChrome()
            if (pointerMode && panel == null && fullscreenView == null) {
                when (code) {
                    KeyEvent.KEYCODE_DPAD_UP -> { moveCursor("up"); return true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { moveCursor("down"); return true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> { moveCursor("left"); return true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { moveCursor("right"); return true }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { clickCursor(); return true }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleBack() {
        if (dialog != null) {
            closeDialog()
            return
        }
        if (qrOverlay != null) {
            closeQrOverlay()
            return
        }
        if (panel != null) {
            closePanel()
            return
        }
        if (fullscreenView != null) {
            chrome.onHideCustomView()
            return
        }
        if (address.hasFocus()) {
            address.clearFocus()
            web.requestFocus()
            return
        }
        if (pointerMode) {
            togglePointer()
            return
        }
        if (web.canGoBack()) {
            web.goBack()
            return
        }
        if (currentUrl != Wire.HOME_URL) {
            loadHome()
            return
        }
        // Back never leaves the app: the menu has an explicit exit with a confirmation.
        showStatus("رجوع مش بيقفل التطبيق — للخروج: القائمة ☰ ← خروج من التطبيق", false)
    }

    private fun sendKey(code: Int) {
        if (!web.hasFocus()) web.requestFocus()
        val now = SystemClock.uptimeMillis()
        web.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        web.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
    }

    private fun moveCursor(direction: String) {
        val step = 64
        val dx = when (direction) { "left" -> -step; "right" -> step; else -> 0 }
        val dy = when (direction) { "up" -> -step; "down" -> step; else -> 0 }
        web.evaluateJavascript(Js.move(dx, dy), null)
    }

    private fun clickCursor() {
        web.evaluateJavascript(Js.CLICK, null)
    }

    private fun installCursor() {
        web.evaluateJavascript(Js.INSTALL, null)
    }

    private fun togglePointer() {
        pointerMode = !pointerMode
        if (pointerMode) {
            installCursor()
            showStatus("وضع المؤشر: حرّك بالأسهم واضغط OK للضغط. رجوع يقفله.", false)
        } else {
            web.evaluateJavascript(Js.HIDE, null)
            showStatus("وضع المؤشر مقفول", false)
        }
        closePanel()
    }

    // endregion

    // region panels

    private fun showPanel(kind: Int) {
        if (panel != null && sheetContent != null && kind in tabKinds()) {
            fillPanel(kind, false)
            return
        }
        buildSheet(kind)
    }

    private fun tabKinds(): List<Int> = listOf(PANEL_MENU, PANEL_QUICK, PANEL_CONTROL, PANEL_FILES, PANEL_CAST)

    private fun buildSheet(kind: Int) {
        closePanel()
        panelKind = kind
        sheetPills.clear()

        val box = FrameLayout(this)
        box.setBackgroundColor(Design.BG)

        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(dp(56), dp(26), dp(56), 0)

        val title = TextView(this)
        title.text = panelTitle(kind)
        title.setTextColor(Design.TEXT)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
        title.setPadding(0, 0, 0, dp(14))
        column.addView(title)
        sheetTitle = title

        val strip = tabStrip(kind)
        val stripScroll = HorizontalScrollView(this)
        stripScroll.isHorizontalScrollBarEnabled = false
        stripScroll.setPadding(0, 0, 0, dp(16))
        stripScroll.addView(strip)
        column.addView(stripScroll)

        val scroll = ScrollView(this)
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(0, 0, 0, dp(30))
        scroll.addView(list)
        column.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        sheetContent = list

        box.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        panel = box
        fillPanel(kind, true)
    }

    /** Swaps the sheet body while the pill strip stays put, so D-pad focus never jumps. */
    private fun fillPanel(kind: Int, grabFocus: Boolean) {
        val list = sheetContent ?: return
        panelKind = kind
        list.removeAllViews()
        sheetTitle?.text = panelTitle(kind)
        paintStrip(kind)

        when (kind) {
            PANEL_MENU -> {
                imageRow(list, "full", "جودة الصور: كاملة (الافتراضي)", "كل الصور بتحمّل — أبطأ بس الشكل كامل")
                imageRow(list, "medium", "جودة الصور: متوسطة", "بتشيل الصور الأكبر من 500 كيلوبايت")
                imageRow(list, "light", "جودة الصور: خفيفة", "بتشيل الصور الأكبر من 150 كيلوبايت")
                imageRow(list, "none", "جودة الصور: بدون صور", "أسرع حاجة — مفيش صور خالص")
                row(list, if (store.desktopUa) "نسخة سطح المكتب: شغالة" else "نسخة الموبايل: شغالة", "بدّل شكل المواقع") {
                    store.desktopUa = !store.desktopUa
                    web.settings.userAgentString = if (store.desktopUa) DESKTOP_UA else defaultUa
                    web.reload()
                    closePanel()
                }
                row(list, "التحكم من الموبايل", "على نفس الواي فاي · بدون PIN") {
                    showControlInfo()
                    closePanel()
                }
                row(list, if (Cast.enabled(this)) "استقبال من الموبايل: شغال" else "استقبال من الموبايل: مقفول",
                    "صور وفيديو وأغاني و GIF من الموبايل · أول مرة بس بيسأل") { showPanel(PANEL_CAST) }
                row(list, "افصل الكل", "يقطع الأجهزة اللي بتتحكم دلوقتي") {
                    val dropped = control?.disconnectAll() ?: 0
                    closePanel()
                    showStatus("اتفصل " + dropped + " جهاز. لو عايز ترجعهم: اسمح للكل تاني", false)
                }
                if ((control?.blockedCount() ?: 0) > 0) {
                    row(list, "اسمح للكل تاني", (control?.blockedCount() ?: 0).toString() + " جهاز ممنوع") {
                        control?.allowAll()
                        closePanel()
                        showStatus("سمحت للكل تاني", false)
                    }
                }
                row(list, "المظهر: " + if (store.nightMode) "ليلي" else "نهاري", "بدّل عشان تنور الشاشة أو تهدّيها") {
                    store.nightMode = !store.nightMode
                    recreate()
                }
                row(list, "حجم الشريط: " + chromeScaleLabel(), "صغير / عادي / كبير — بيتحفظ") {
                    store.chromeScale = (store.chromeScale + 1) % 3
                    recreate()
                }
                row(list, "عناصر الشريط", "اختار الأزرار اللي تظهر فوق") { showPanel(PANEL_CHROME) }
                row(list, "الصفحة الرئيسية", if (store.homeUrl.isBlank()) "صفحة المواقع الافتراضية" else shortUrl(store.homeUrl)) {
                    editDialog("الصفحة الرئيسية", "", store.homeUrl) { _, url ->
                        store.homeUrl = Digits.latin(url).trim()
                        showStatus("اتحفظت الصفحة الرئيسية", false)
                        showPanel(PANEL_MENU)
                    }
                }
                row(list, "محرك البحث: " + searchEngineLabel(), "بيستخدمه الشريط لما تكتب كلام مش رابط") {
                    cycleSearchEngine()
                }
                row(list, "تكبير الصفحات", "من 25% لـ 400%، بيتحفظ لكل موقع") { showPanel(PANEL_ZOOM) }
                row(list, "بحث داخل الصفحة", "دوّر على كلمة في الصفحة اللي مفتوحة") { findInPage() }
                row(list, "مسح الكوكيز والبيانات", "بيمسح تسجيل الدخول والكاش — التطبيق يفضل زي ما هو") { confirmClearData() }
                row(list, "حول التطبيق", "محمود عادل · الإصدار " + Wire.APP_VERSION) { showAbout() }
                row(list, "خروج من التطبيق", "بيقفل المتصفح — بس بعد تأكيد") { confirmExit() }
            }
            PANEL_CAST -> {
                row(list, if (Cast.enabled(this)) "الاستقبال: شغال" else "الاستقبال: مقفول",
                    if (Cast.enabled(this)) "أي موبايل موثوق يبعت على طول — اضغط لو عايز تقفله"
                    else "مفيش حاجة بتوصل — اضغط لو عايز تشغله") {
                    Cast.setEnabled(this, !Cast.enabled(this))
                    cast?.stop()
                    cast = CastServer(this, Wire.CAST_PORT, castHandler)
                    if (Cast.enabled(this)) cast?.start()
                    showPanel(PANEL_CAST)
                    showStatus(if (Cast.enabled(this)) "الاستقبال شغال" else "الاستقبال مقفول", false)
                }
                val phones = Cast.trusted(this)
                sectionLabel(list, "الموبايلات الموثوقة")
                if (phones.isEmpty()) {
                    row(list, "مفيش موبايلات لسه", "أول ما تبعت من الموبايل هيظهر سؤال هنا: أسمح ولا أرفض") { }
                } else {
                    for (phone in phones) {
                        val line = LinearLayout(this)
                        line.orientation = LinearLayout.HORIZONTAL
                        line.gravity = Gravity.CENTER_VERTICAL
                        line.setPadding(0, 0, 0, dp(10))
                        val label = TextView(this)
                        label.text = phone.second
                        label.setTextColor(Design.TEXT)
                        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                        line.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        line.addView(smallChip("امسح", Design.DANGER) {
                            Cast.untrust(this, phone.first)
                            showPanel(PANEL_CAST)
                            showStatus("اتمسح: " + phone.second, false)
                        })
                        list.addView(line)
                    }
                }
                row(list, "امنع كل الموبايلات", "بيمسح الموثوقين ويرفض اللي هييجي بعد كده") {
                    for (phone in Cast.trusted(this)) {
                        Cast.untrust(this, phone.first)
                        Cast.block(this, phone.first)
                    }
                    showPanel(PANEL_CAST)
                    showStatus("اتمنع كل الموبايلات — تقدر توافق من جديد لو حبيت", false)
                }
            }
            PANEL_CONTROL -> {
                row(list, "الرئيسية", "صفحة مواقعك") { loadHome() }
                row(list, "رجوع", "يرجع في الصفحة الأول") { web.goBack(); closePanel() }
                row(list, "تقدّم", "") { if (web.canGoForward()) web.goForward(); closePanel() }
                row(list, "تحديث", "") { web.reload(); closePanel() }
                row(list, if (pointerMode) "وضع المؤشر: شغال" else "وضع المؤشر: مقفول", "للصفحات اللي محتاجة ماوس") { togglePointer() }
                row(list, "الشريط", "روح لخانة العنوان واكتب منها") {
                    closePanel()
                    address.requestFocus()
                }
                row(list, "IPTV — القنوات", "قوائم التشغيل والقنوات") { openIptv() }
            }
            PANEL_BOOKMARKS -> {
                val items = store.bookmarks()
                row(list, "+ إضافة الصفحة الحالية", currentUrlLabel()) {
                    toggleBookmarkHere()
                    showPanel(PANEL_BOOKMARKS)
                }
                if (items.isEmpty()) row(list, "مفيش مواقع محفوظة", "افتح موقع واضغط ★") { closePanel() }
                items.forEachIndexed { index, site ->
                    actionRow(
                        list, 0, site.title, shortUrl(site.url),
                        onOpen = { load(site.url) },
                        onEdit = { editFavorite(index, site) },
                        onUp = { if (store.moveBookmark(index, -1)) showPanel(PANEL_BOOKMARKS) },
                        onDown = { if (store.moveBookmark(index, 1)) showPanel(PANEL_BOOKMARKS) },
                        onDelete = { store.removeBookmark(index); showPanel(PANEL_BOOKMARKS) }
                    )
                }
            }
            PANEL_IMAGES -> {
                imageRow(list, "full", "صور كاملة (الافتراضي)", "كل الصور بتحمّل — أبطأ بس الشكل كامل")
                imageRow(list, "medium", "متوسطة", "بتشيل الصور الأكبر من 500 كيلوبايت بس")
                imageRow(list, "light", "خفيفة", "بتشيل الصور الأكبر من 150 كيلوبايت")
                imageRow(list, "none", "بدون صور", "أسرع حاجة — مفيش صور خالص، الأيقونات الصغيرة بس اللي بترسم")
            }
            PANEL_QUICK -> {
                val items = store.quickLinks()
                row(list, "+ إضافة رابط سريع", "اسم ورابط تختارهم بنفسك") { editQuick(-1, null) }
                if (items.isEmpty()) row(list, "مفيش روابط سريعة", "اضغط + إضافة فوق وتقدر ترتبهم بعد كده") { closePanel() }
                items.forEachIndexed { index, site ->
                    actionRow(
                        list, index + 1, site.title, shortUrl(site.url),
                        onOpen = { load(site.url) },
                        onEdit = { editQuick(index, site) },
                        onUp = { if (store.moveQuick(index, -1)) showPanel(PANEL_QUICK) },
                        onDown = { if (store.moveQuick(index, 1)) showPanel(PANEL_QUICK) },
                        onDelete = { store.removeQuick(index); showPanel(PANEL_QUICK) }
                    )
                }
            }
            PANEL_HISTORY -> {
                val items = store.recent(30)
                if (items.isEmpty()) row(list, "السجل فاضي", "") { closePanel() }
                for (site in items) {
                    row(list, site.title, shortUrl(site.url)) { load(site.url) }
                }
            }
            PANEL_ZOOM -> {
                val now = currentZoom()
                val upNext = zoomSteps.firstOrNull { it > now } ?: zoomSteps.last()
                val downNext = zoomSteps.lastOrNull { it < now } ?: zoomSteps.first()
                row(list, "أكبر: " + upNext + "%", "بيكبر نص الصفحة ويرجع ينسّقها") { stepZoom(true) }
                row(list, "أصغر: " + downNext + "%", "بينزّل لحد 25%") { stepZoom(false) }
                row(list, "الحالي: " + now + "%", "التكبير بيتحفظ لكل موقع على حدة") { showPanel(PANEL_ZOOM) }
                row(list, "100%", "الحجم الطبيعي") { applyZoom(100) }
                row(list, "امسح تكبير الموقع ده", "يرجع للمقاس الافتراضي") { resetZoomForSite() }
            }
            PANEL_CHROME -> {
                row(list, if (store.showStar) "✓ المفضلة (★)" else "المفضلة (★)", "زرار الحفظ في الشريط") {
                    store.showStar = !store.showStar
                    showPanel(PANEL_CHROME)
                }
                row(list, if (store.showDownloads) "✓ التحميلات (⬇)" else "التحميلات (⬇)", "زرار التحميلات") {
                    store.showDownloads = !store.showDownloads
                    showPanel(PANEL_CHROME)
                }
                row(list, if (store.showStop) "✓ تحديث/توقف (⟳)" else "تحديث/توقف (⟳)", "زرار التحديث في الشريط") {
                    store.showStop = !store.showStop
                    showPanel(PANEL_CHROME)
                }
                row(list, if (store.showSuggestions) "✓ اقتراحات" else "اقتراحات", "قايمة الاقتراحات من السجل") {
                    store.showSuggestions = !store.showSuggestions
                    showPanel(PANEL_CHROME)
                }
                row(list, if (store.autoHideChrome) "✓ إخفاء الشريط تلقائيًا" else "إخفاء الشريط تلقائيًا", "يختفي لما تقرأ ويرجع لما تحتاجه") {
                    store.autoHideChrome = !store.autoHideChrome
                    showPanel(PANEL_CHROME)
                }
                row(list, if (store.showTabs) "✓ شريط التابات" else "شريط التابات", "إظهار أو إخفاء التابات فوق") {
                    store.showTabs = !store.showTabs
                    showPanel(PANEL_CHROME)
                }
                row(list, "طبّق وارجع", "الأزرار الجديدة تظهر في الشريط") { recreate() }
            }
            PANEL_SUGGEST -> {
                val typed = address.text.toString().trim()
                val matches = store.recent(40).filter {
                    typed.isEmpty() || it.url.contains(typed, true) || it.title.contains(typed, true)
                }.take(14)
                if (matches.isEmpty()) {
                    row(list, "مفيش اقتراحات لسه", "اكتب حاجة في الشريط أو افتح مواقع وارجع هنا") { closePanel() }
                }
                for (site in matches) {
                    row(list, site.title.ifBlank { shortUrl(site.url) }, shortUrl(site.url)) { load(site.url) }
                }
            }
            PANEL_FILES -> filesTab(list)
        }

        if (grabFocus && list.childCount > 0) list.getChildAt(0).requestFocus()
    }


    private fun panelTitle(kind: Int): String = when (kind) {
        PANEL_BOOKMARKS -> "المفضلة"
        PANEL_HISTORY -> "السجل"
        PANEL_DOWNLOADS -> "التحميلات"
        PANEL_QUICK -> "روابط سريعة"
        PANEL_IMAGES -> "جودة الصور"
        PANEL_CONTROL -> "تحكم في التصفح"
        PANEL_SUGGEST -> "اقتراحات"
        PANEL_CHROME -> "شكل الشريط"
        PANEL_ZOOM -> "تكبير الصفحة"
        PANEL_FILES -> "الملفات"
        PANEL_CAST -> "الاستقبال من الموبايل"
        else -> "القائمة"
    }

    private fun row(parent: LinearLayout, label: String, sub: String, onClick: () -> Unit) {
        val item = TextView(this)
        item.text = if (sub.isBlank()) label else label + "\n" + sub
        item.setTextColor(Design.TEXT)
        item.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        item.setLineSpacing(dp(4).toFloat(), 1f)
        item.setPadding(dp(22), dp(14), dp(22), dp(14))
        item.isClickable = true
        item.setOnClickListener { onClick() }
        Design.focusable(item, this, Design.SURFACE)
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.bottomMargin = dp(10)
        parent.addView(item, params)
    }

    private fun confirmExit() {
        closePanel()
        closeDialog()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setBackgroundColor(0xFF0E131A.toInt())
        box.setPadding(dp(44), dp(28), dp(44), dp(28))

        val title = TextView(this)
        title.text = "تقفل Mas Browser؟"
        title.setTextColor(Color.WHITE)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
        box.addView(title)

        val note = TextView(this)
        note.text = "التحميلات اللي شغالة هتوقف، والتحكم من الموبايل هيقف."
        note.setTextColor(0xFFB9C4D4.toInt())
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        note.setPadding(0, dp(8), 0, 0)
        box.addView(note)

        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.setPadding(0, dp(16), 0, 0)
        actions.addView(chip("خروج") { finish() })
        actions.addView(chip("إلغاء") { closeDialog() })
        box.addView(actions)

        val overlay = FrameLayout(this)
        overlay.setBackgroundColor(0xE6000000.toInt())
        overlay.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dialog = overlay
    }

    private fun showAbout() {
        closePanel()
        closeDialog()

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setBackgroundColor(0xFF0E131A.toInt())
        box.setPadding(dp(52), dp(30), dp(52), dp(30))

        val avatar = android.widget.ImageView(this)
        val bitmap = Avatar.circular(this, R.drawable.mas_about, dp(92))
        if (bitmap != null) avatar.setImageBitmap(bitmap)
        box.addView(avatar, LinearLayout.LayoutParams(dp(92), dp(92)))

        val name = TextView(this)
        name.text = "محمود عادل"
        name.setTextColor(Color.WHITE)
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        name.setPadding(0, dp(12), 0, 0)
        box.addView(name)

        val latin = TextView(this)
        latin.text = "Mahmoud Adel"
        latin.setTextColor(0xFF8A93A3.toInt())
        latin.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        box.addView(latin)

        val version = TextView(this)
        version.text = "Mas Browser — الإصدار " + Wire.APP_VERSION
        version.setTextColor(0xFF4DA3FF.toInt())
        version.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        version.setPadding(0, dp(12), 0, 0)
        box.addView(version)

        val line = TextView(this)
        line.text = "متصفح للتلفزيون بتحكم من الموبايل، تحميل ملفات، وقسم IPTV."
        line.setTextColor(0xFFB9C4D4.toInt())
        line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        line.setPadding(0, dp(8), 0, 0)
        box.addView(line)

        val open = TextView(this)
        open.text = "مفيش PIN على التحكم: أي جهاز على نفس الواي فاي يقدر يتحكم في المتصفح. النقل والتثبيت بس اللي عليهم كلمة سر."
        open.setTextColor(0xFF8A93A3.toInt())
        open.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        open.setPadding(0, dp(10), 0, 0)
        box.addView(open)

        val drm = TextView(this)
        drm.text = "ملاحظة: مواقع الفيديو المحمية (نتفليكس وديزني وشبهها) مش هتشتغل جوه المتصفح، لأنها محتاجة Widevine. يوتيوب والمواقع العادية شغالة."
        drm.setTextColor(0xFF8A93A3.toInt())
        drm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        drm.setPadding(0, dp(12), 0, 0)
        box.addView(drm)

        val code = TextView(this)
        code.text = "كود الجهاز: " + License.deviceCode(this)
        code.setTextColor(0xFF8A93A3.toInt())
        code.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        code.setPadding(0, dp(14), 0, 0)
        box.addView(code)

        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.setPadding(0, dp(16), 0, 0)
        actions.addView(chip("رجوع") { closeDialog() })
        box.addView(actions)

        val overlay = FrameLayout(this)
        overlay.setBackgroundColor(0xE6000000.toInt())
        overlay.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dialog = overlay
    }

    private val diagTick = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            diagView.text = ""
            main.postDelayed(this, 1000)
        }
    }

    private fun openIptv() {
        closePanel()
        try {
            startActivity(Intent(this, IptvActivity::class.java))
        } catch (t: Throwable) {
            showStatus("مش قادر أفتح قسم IPTV", false)
        }
    }

    private fun controlPayload(): String = Qr.payload(localIp(), Wire.CONTROL_PORT)

    private fun showQrOverlay() {
        closePanel()
        closeQrOverlay()
        val box = FrameLayout(this)
        box.setBackgroundColor(0xFF0B0F14.toInt())
        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER_HORIZONTAL
        column.setPadding(dp(40), dp(28), dp(40), dp(28))

        val title = TextView(this)
        title.text = "امسح الكود بكاميرا الموبايل"
        title.setTextColor(Color.WHITE)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
        title.setPadding(0, 0, 0, dp(14))
        column.addView(title)

        val qr = android.widget.ImageView(this)
        val bitmap = Qr.bitmap(controlPayload(), 720)
        if (bitmap != null) qr.setImageBitmap(bitmap)
        qr.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        qr.setBackgroundColor(Color.WHITE)
        column.addView(qr, LinearLayout.LayoutParams(dp(430), dp(430)))

        val hint = TextView(this)
        hint.text = "اكتب العنوان في تطبيق الموبايل أو امسح الكود"
        hint.setTextColor(0xFF8A93A3.toInt())
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        hint.setPadding(0, dp(10), 0, 0)
        column.addView(hint)

        box.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        root.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        qrOverlay = box
        hint.isFocusable = true
        hint.requestFocus()
    }

    private fun closeQrOverlay() {
        val view = qrOverlay ?: return
        root.removeView(view)
        qrOverlay = null
        web.requestFocus()
    }

    private fun controlPage(): String {
        val host = localIp()
        val uri = Qr.dataUri(Qr.payload(host, Wire.CONTROL_PORT), 480)
        val builder = StringBuilder()
        builder.append("<!doctype html><html dir=\"rtl\" lang=\"ar\"><head><meta charset=\"utf-8\">")
        builder.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Mas Browser</title>")
        builder.append("<style>body{background:#0b0f14;color:#e8edf5;font-family:sans-serif;margin:0;padding:26px;text-align:center}")
        builder.append("h2{font-size:22px;margin:0 0 14px}img{width:250px;height:250px;background:#fff;border-radius:14px;padding:10px}")
        builder.append(".pin{font-size:34px;letter-spacing:6px;margin:16px 0 6px;color:#4da3ff}")
        builder.append(".url{color:#8a93a3;font-size:16px}")
        builder.append(".note{margin-top:20px;color:#8a93a3;font-size:14px;line-height:1.8}")
        builder.append(".api{margin-top:18px;background:#151c26;border:1px solid #1f2a38;border-radius:12px;padding:14px 16px;color:#b9c4d4;font-size:13px;line-height:1.9;word-break:break-all}</style></head><body>")
        builder.append("<h2>Mas Browser</h2>")
        builder.append("<img src=\"" + uri + "\" alt=\"QR\">")


        builder.append("<div class=\"note\">افتح تطبيق Mas Browser على الموبايل واضغط «امسح QR»، أو اكتب الـ IP والبورت يدويًا.<br><b>مفيش PIN:</b> أي جهاز على نفس الواي فاي يقدر يتحكم بالمتصفح.</div>")
        builder.append("<div class=\"api\"><b>تقدر تتحكم من أي متصفح:</b><br>")
        builder.append("/status<br>")
        builder.append("/key/up &nbsp; (up, down, left, right, enter, back, home, refresh, menu, pointer, del)<br>")
        builder.append("/text?v=كلام<br>")
        builder.append("/url?v=https://example.com<br>")
        builder.append("/fav<br>")
        builder.append("كله GET، مفيش جلسة ومفيش PIN، فلو الاتصال اتقطع مش مشكلة.</div>")
        builder.append("</body></html>")
        return builder.toString()
    }

    private fun toggleBookmarkHere() {
        if (currentUrl.isEmpty() || currentUrl == Wire.HOME_URL) {
            showStatus("افتح موقع الأول وبعدين احفظه بالمفتاح ★", false)
            return
        }
        val added = store.toggleBookmark(currentUrl, web.title ?: currentUrl)
        showStatus(if (added) "اتحفظ في المفضلة ★" else "اتشال من المفضلة", false)
    }

    private fun actionRow(
        parent: LinearLayout,
        position: Int,
        title: String,
        sub: String,
        onOpen: () -> Unit,
        onEdit: () -> Unit,
        onUp: () -> Unit,
        onDown: () -> Unit,
        onDelete: () -> Unit
    ) {
        val holder = LinearLayout(this)
        holder.orientation = LinearLayout.HORIZONTAL
        holder.gravity = Gravity.CENTER_VERTICAL
        holder.background = Design.surface(this, Design.SURFACE)

        val label = TextView(this)
        val head = if (position > 0) position.toString() + " · " + title else title
        label.text = if (sub.isBlank()) head else head + "\n" + sub
        label.setTextColor(Design.TEXT)
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        label.setLineSpacing(dp(3).toFloat(), 1f)
        label.setPadding(dp(20), dp(12), dp(20), dp(12))
        label.isFocusable = true
        label.isClickable = true
        label.setOnClickListener { onOpen() }
        label.setOnFocusChangeListener { v, hasFocus ->
            v.background = if (hasFocus) Design.surface(this, Design.SURFACE_HIGH, Design.RADIUS_CARD, Design.ACCENT)
            else Design.surface(this, Design.SURFACE)
        }
        holder.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        holder.addView(smallChip("➡") { onUp() })
        holder.addView(smallChip("⬅") { onDown() })
        holder.addView(smallChip("تعديل") { onEdit() })
        holder.addView(smallChip("✕ حذف", Design.DANGER) { onDelete() })

        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.bottomMargin = dp(10)
        parent.addView(holder, params)
    }

    private fun smallChip(label: String, color: Int = Design.TEXT, onClick: () -> Unit): TextView {
        val view = TextView(this)
        view.text = label
        view.setTextColor(color)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        view.gravity = Gravity.CENTER
        view.isClickable = true
        view.setOnClickListener { onClick() }
        Design.focusable(view, this, Design.SURFACE_HIGH, Design.ACCENT_DEEP, Design.RADIUS_CARD)
        view.setPadding(dp(22), 0, dp(22), 0)
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(62))
        params.marginEnd = dp(14)
        view.layoutParams = params
        return view
    }

    private fun editFavorite(index: Int, site: Store.Site?) {
        val startUrl = site?.url ?: if (currentUrl == Wire.HOME_URL) "" else currentUrl
        val startTitle = site?.title ?: (web.title ?: "")
        editDialog(if (site == null) "إضافة للمفضلة" else "تعديل المفضلة", startTitle, startUrl) { title, url ->
            store.saveBookmark(index, title, Digits.latin(url))
            showPanel(PANEL_BOOKMARKS)
        }
    }

    private fun editQuick(index: Int, site: Store.Site?) {
        editDialog(if (site == null) "إضافة رابط سريع" else "تعديل رابط سريع", site?.title ?: "", site?.url ?: "") { title, url ->
            store.saveQuick(index, title, Digits.latin(url))
            loadHome()
            showPanel(PANEL_QUICK)
        }
    }

    private fun editDialog(title: String, initialTitle: String, initialUrl: String, onSave: (String, String) -> Unit) {
        closePanel()
        closeDialog()

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(40), dp(26), dp(40), dp(26))
        box.setBackgroundColor(0xFF0E131A.toInt())

        val heading = TextView(this)
        heading.text = title
        heading.setTextColor(Color.WHITE)
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        box.addView(heading)

        val titleField = EditText(this)
        titleField.hint = "الاسم"
        titleField.setSingleLine(true)
        titleField.setText(initialTitle)
        styleField(titleField)
        box.addView(titleField)

        val urlField = EditText(this)
        urlField.hint = "الرابط مثل google.com"
        urlField.setSingleLine(true)
        urlField.setText(initialUrl)
        styleField(urlField)
        box.addView(urlField)

        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.setPadding(0, dp(14), 0, 0)
        actions.addView(chip("حفظ") {
            onSave(titleField.text.toString(), urlField.text.toString())
            closeDialog()
        })
        actions.addView(chip("إلغاء") { closeDialog() })
        box.addView(actions)

        val overlay = FrameLayout(this)
        overlay.setBackgroundColor(0xE6000000.toInt())
        overlay.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dialog = overlay
        titleField.requestFocus()
    }

    private fun styleField(field: EditText) {
        field.setTextColor(Color.WHITE)
        field.setHintTextColor(0xFF8A93A3.toInt())
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        field.setBackgroundColor(0xFF1B2230.toInt())
        field.setPadding(dp(12), dp(10), dp(12), dp(10))
        val params = LinearLayout.LayoutParams(dp(580), ViewGroup.LayoutParams.WRAP_CONTENT)
        params.topMargin = dp(12)
        field.layoutParams = params
    }

    private fun closeDialog() {
        val view = dialog ?: return
        root.removeView(view)
        dialog = null
        web.requestFocus()
    }

    private fun hostOf(url: String): String = try {
        Uri.parse(url).host ?: ""
    } catch (t: Throwable) {
        ""
    }

    private fun currentZoom(): Int {
        val tab = tabs.getOrNull(activeTab) ?: return store.textZoom
        return if (tab.zoom > 0) tab.zoom else store.textZoom
    }

    private fun applyZoom(percent: Int) {
        val value = percent.coerceIn(25, 400)
        val tab = tabs.getOrNull(activeTab) ?: return
        tab.zoom = value
        tab.web.settings.textZoom = value
        store.setZoomFor(hostOf(tab.url), value)
        updateZoomChip()
        showStatus("تكبير الصفحة: " + value + "%", false)
        if (panelKind == PANEL_ZOOM) showPanel(PANEL_ZOOM)
    }

    private fun stepZoom(up: Boolean) {
        val now = currentZoom()
        val next = if (up) {
            zoomSteps.firstOrNull { it > now } ?: zoomSteps.last()
        } else {
            zoomSteps.lastOrNull { it < now } ?: zoomSteps.first()
        }
        applyZoom(next)
    }

    private fun updateZoomChip() {
        zoomChip?.text = currentZoom().toString() + "%"
    }

    private fun resetZoomForSite() {
        val tab = tabs.getOrNull(activeTab) ?: return
        store.setZoomFor(hostOf(tab.url), 0)
        tab.zoom = store.textZoom
        tab.web.settings.textZoom = store.textZoom
        updateZoomChip()
        showStatus("رجع تكبير الموقع للافتراضي", false)
        showPanel(PANEL_ZOOM)
    }

    /** Chrome slides away while he reads, and comes back when he reaches for it. */
    private fun touchChrome() {
        if (chromeHidden) {
            showChrome()
            return
        }
        main.removeCallbacks(hideChromeTask)
        if (store.autoHideChrome) main.postDelayed(hideChromeTask, 2500)
    }

    private fun autoHideChrome() {
        if (!store.autoHideChrome || chromeHidden) return
        if (panel != null || dialog != null || qrOverlay != null || fullscreenView != null) return
        if (currentUrl == Wire.HOME_URL) return
        if (this::address.isInitialized && address.hasFocus()) return
        web.evaluateJavascript("(function(){return Math.round(window.scrollY||0);})()") { result ->
            val scrolled = result?.trim()?.trim('"')?.toIntOrNull() ?: 0
            if (scrolled > 40) hideChrome()
        }
    }

    private fun hideChrome() {
        if (chromeHidden) return
        val bar = chromeBar ?: return
        if (panel != null || dialog != null) return
        chromeHidden = true
        for (view in listOf(bar, tabBar)) {
            view.animate().translationY(-(view.height + dp(8)).toFloat()).alpha(0f).setDuration(220).withEndAction {
                if (chromeHidden) view.visibility = View.GONE
            }.start()
        }
    }

    private fun showChrome() {
        main.removeCallbacks(hideChromeTask)
        if (!chromeHidden) return
        chromeHidden = false
        val bar = chromeBar ?: return
        for (view in listOf(bar, tabBar)) {
            view.visibility = View.VISIBLE
            view.alpha = 0f
            view.translationY = -(view.height + dp(8)).toFloat()
            view.animate().translationY(0f).alpha(1f).setDuration(200).start()
        }
        if (store.autoHideChrome) main.postDelayed(hideChromeTask, 2500)
    }

    /** A short message from the phone, full screen and warm. */
    private fun showMessage(text: String) {
        hideMessage()
        val overlay = FrameLayout(this)
        overlay.setBackgroundColor(0xF20A0E14.toInt())
        overlay.isClickable = true

        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER
        column.setPadding(dp(90), dp(60), dp(90), dp(60))

        val body = TextView(this)
        body.text = text
        body.setTextColor(0xFFFFD8A8.toInt())
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (text.length <= 24) 92f else if (text.length <= 60) 64f else 44f)
        body.gravity = Gravity.CENTER
        body.setLineSpacing(dp(12).toFloat(), 1.1f)
        column.addView(body)

        val hint = TextView(this)
        hint.text = "رجوع يقفل الرسالة"
        hint.setTextColor(0xFF7C8798.toInt())
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        hint.gravity = Gravity.CENTER
        hint.setPadding(0, dp(34), 0, 0)
        column.addView(hint)

        overlay.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        overlay.alpha = 0f
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        overlay.animate().alpha(1f).setDuration(180).start()
        messageOverlay = overlay
        showStatus("وصلت رسالة من الموبايل", false)
    }

    private fun hideMessage() {
        val view = messageOverlay ?: return
        root.removeView(view)
        messageOverlay = null
    }

    private fun chromeScaleLabel(): String = when (store.chromeScale) {
        0 -> "صغير"
        2 -> "كبير"
        else -> "عادي"
    }

    private fun searchEngineLabel(): String = when (store.searchEngine) {
        "bing" -> "بينج"
        "duck" -> "DuckDuckGo"
        "youtube" -> "يوتيوب"
        else -> "جوجل"
    }

    private fun cycleSearchEngine() {
        val order = listOf("google", "bing", "duck", "youtube")
        val next = order[(order.indexOf(store.searchEngine).coerceAtLeast(0) + 1) % order.size]
        store.searchEngine = next
        showStatus("محرك البحث: " + searchEngineLabel(), false)
        showPanel(PANEL_MENU)
    }

    private fun cycleTextZoom() {
        val steps = listOf(100, 115, 130, 85)
        val next = steps[(steps.indexOf(store.textZoom).coerceAtLeast(0) + 1) % steps.size]
        store.textZoom = next
        tabs.forEach { it.web.settings.textZoom = next }
        showStatus("حجم الخط: " + next + "%", false)
        showPanel(PANEL_MENU)
    }

    private fun findInPage() {
        val field = EditText(this)
        styleField(field)
        field.hint = "الكلمة اللي بتدور عليها"
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.background = Design.surface(this, Design.SURFACE)
        box.setPadding(dp(40), dp(26), dp(40), dp(26))
        val heading = TextView(this)
        heading.text = "بحث داخل الصفحة"
        heading.setTextColor(Design.TEXT)
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        box.addView(heading)
        box.addView(field)
        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.setPadding(0, dp(14), 0, 0)
        actions.addView(chip("دوّر") {
            val text = field.text.toString().trim()
            closeDialog()
            if (text.isEmpty()) {
                showStatus("اكتب كلمة الأول", false)
            } else {
                web.findAllAsync(text)
                showStatus("بندور على: " + text, false)
            }
        })
        actions.addView(chip("إلغاء") { closeDialog() })
        box.addView(actions)
        val overlay = FrameLayout(this)
        overlay.setBackgroundColor(0xE6000000.toInt())
        overlay.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dialog = overlay
        field.requestFocus()
    }

    private fun confirmClearData() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.background = Design.surface(this, Design.SURFACE)
        box.setPadding(dp(40), dp(26), dp(40), dp(26))
        val heading = TextView(this)
        heading.text = "مسح الكوكيز والبيانات؟"
        heading.setTextColor(Design.TEXT)
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        box.addView(heading)
        val note = TextView(this)
        note.text = "هتخرج من كل المواقع وهيتشال الكاش. المواقع السريعة والمفضلة مش هتتأثر."
        note.setTextColor(Design.TEXT_DIM)
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        note.setPadding(0, dp(10), 0, 0)
        box.addView(note)
        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.setPadding(0, dp(16), 0, 0)
        actions.addView(chip("امسح") {
            closeDialog()
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            android.webkit.WebStorage.getInstance().deleteAllData()
            tabs.forEach { it.web.clearCache(true); it.web.clearFormData(); it.web.clearHistory() }
            showStatus("اتمسحت الكوكيز والبيانات", false)
        })
        actions.addView(chip("إلغاء") { closeDialog() })
        box.addView(actions)
        val overlay = FrameLayout(this)
        overlay.setBackgroundColor(0xE6000000.toInt())
        overlay.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dialog = overlay
    }

    /** Enter in a field should send the form, not just click whatever is under the cursor. */
    private fun submitOrCenter() {
        web.evaluateJavascript(Js.SUBMIT) { result ->
            if (result == null || result.contains("nofocus")) {
                sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
            }
        }
    }

    private fun imageModeLabel(): String = when (imageMode) {
        "medium" -> "متوسطة"
        "light" -> "خفيفة"
        "none" -> "بدون صور"
        else -> "كاملة"
    }

    private fun imageRow(parent: LinearLayout, mode: String, title: String, description: String) {
        val mark = if (imageMode == mode) "✓ " else ""
        row(parent, mark + title, description) {
            setImageMode(mode)
            closePanel()
        }
    }

    private fun tabStrip(active: Int): LinearLayout {
        val strip = LinearLayout(this)
        strip.orientation = LinearLayout.HORIZONTAL
        val tabs = listOf(
            PANEL_MENU to "إعدادات",
            PANEL_QUICK to "مواقع سريعة",
            PANEL_CONTROL to "تحكم في التصفح",
            PANEL_FILES to "الملفات"
        )
        for (tab in tabs) {
            val view = TextView(this)
            view.text = tab.second
            view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            view.gravity = Gravity.CENTER
            view.isClickable = true
            view.isFocusable = true
            view.setPadding(dp(20), dp(10), dp(20), dp(10))
            view.setOnClickListener { fillPanel(tab.first, false) }
            view.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus && tab.first != panelKind) fillPanel(tab.first, false)
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(46))
            params.marginEnd = dp(8)
            view.layoutParams = params
            strip.addView(view)
            sheetPills[tab.first] = view
        }
        paintStrip(active)
        return strip
    }

    /** The pill that matches the visible tab: filled accent, the rest quiet surfaces. */
    private fun paintStrip(active: Int) {
        for ((kind, pill) in sheetPills) {
            val on = kind == active
            pill.setTextColor(if (on) Color.WHITE else Design.TEXT_DIM)
            pill.background = if (on) Design.surface(this, Design.ACCENT_DEEP, Design.RADIUS_PILL, Design.ACCENT)
            else Design.surface(this, Design.SURFACE, Design.RADIUS_PILL, Design.STROKE)
        }
    }

    private fun filesTab(list: LinearLayout) {
        val passwordLine = TextView(this)
        passwordLine.text = "كلمة سر النقل والتثبيت: " + Transfers.password(this)
        passwordLine.setTextColor(0xFF4DA3FF.toInt())
        passwordLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
        passwordLine.setPadding(dp(18), dp(12), dp(18), dp(12))
        list.addView(passwordLine)

        row(list, "كلمة سر جديدة", "بتتغير على طول وبتظهر هنا") {
            Transfers.rotatePassword(this)
            showPanel(PANEL_FILES)
        }

        if (Transfers.canInstall(this)) {
            row(list, "التثبيت مسموح ✓", "تقدر تثبت أي APK من القايمة تحت") {
                showStatus("التثبيت مسموح — دوس تثبيت جنب أي ملف", false)
            }
        } else {
            row(list, "افتح إعدادات التثبيت", "التثبيت مقفول دلوقتي — اسمح لـ Mas Browser وارجع") {
                Transfers.openInstallSettings(this)
            }
        }

        val message = installMessage
        if (!message.isNullOrBlank()) {
            val line = TextView(this)
            line.text = message
            line.setTextColor(
                when {
                    message.startsWith("تم") -> Design.SUCCESS
                    message.startsWith("فشل") || message.contains("مش APK") || message.contains("مقفول") -> Design.DANGER
                    else -> Design.ACCENT
                }
            )
            line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            line.setPadding(dp(6), dp(4), dp(6), dp(14))
            list.addView(line)
        }

        val received = Transfers.received(this)
        if (received.isEmpty()) {
            row(list, "مفيش ملفات وصلت لسه", "من الموبايل: إرسال ملف للتلفزيون") { closePanel() }
        } else {
            sectionLabel(list, "ملفات وصلت من الموبايل")
            for (file in received.take(12)) fileCard(list, file)
        }

        val downloads = Transfers.downloads(this)
        sectionLabel(list, "تحميلات المتصفح · مجلد Download/Mas Browser")
        if (downloads.length() == 0) {
            row(list, "مفيش تحميلات لسه", "أي ملف تنزله من المتصفح يظهر هنا") { closePanel() }
            return
        }
        for (index in 0 until downloads.length()) {
            val entry = downloads.optJSONObject(index) ?: continue
            val id = entry.optLong("id")
            val name = entry.optString("name")
            val size = entry.optLong("size")
            val date = entry.optLong("date")
            val status = entry.optInt("status")
            val mime = entry.optString("mime")
            val sub = Transfers.sizeLabel(size) + " · " + Transfers.dateLabel(date) + " · " + Transfers.statusLabel(status)
            val isApk = name.lowercase(Locale.US).endsWith(".apk")
            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.background = Design.surface(this, Design.SURFACE)
            card.setPadding(dp(20), dp(14), dp(20), dp(12))
            val title = TextView(this)
            title.text = name
            title.setTextColor(Design.TEXT)
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            card.addView(title)
            val line = TextView(this)
            line.text = sub
            line.setTextColor(Design.TEXT_DIM)
            line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            card.addView(line)
            val actions = LinearLayout(this)
            actions.orientation = LinearLayout.HORIZONTAL
            actions.setPadding(0, dp(10), 0, 0)
            if (isApk) {
                actions.addView(smallChip("تثبيت", Design.ACCENT) {
                    installMessage = "جاري التثبيت: " + name + " — أكّد على الشاشة"
                    val error = installDownloaded(id)
                    if (error != null) installMessage = "فشل التثبيت: " + error
                    showPanel(PANEL_FILES)
                })
            }
            actions.addView(smallChip("فتح") {
                val error = if (isApk) installDownloaded(id) else Transfers.openDownload(this, id, mime)
                if (error != null) showStatus(error, false)
            })
            card.addView(actions)
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.bottomMargin = dp(10)
            list.addView(card, params)
        }
    }

    private fun sectionLabel(parent: LinearLayout, text: String) {
        val label = TextView(this)
        label.text = text
        label.setTextColor(Design.TEXT_DIM)
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        label.setPadding(dp(4), dp(16), dp(4), dp(10))
        parent.addView(label)
    }

    private fun fileCard(parent: LinearLayout, file: File) {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.background = Design.surface(this, Design.SURFACE)
        card.setPadding(dp(20), dp(14), dp(20), dp(12))

        val info = Transfers.apkInfo(this, file)
        val title = TextView(this)
        title.text = file.name
        title.setTextColor(Design.TEXT)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
        card.addView(title)

        val bits = ArrayList<String>()
        bits.add(Transfers.sizeLabel(file.length()))
        bits.add(Transfers.dateLabel(file.lastModified()))
        if (info != null) {
            bits.add(info.label + " " + info.versionName + " · " + info.packageName)
        } else {
            bits.add("مش APK صالح")
        }
        val line = TextView(this)
        line.text = bits.joinToString(" · ")
        line.setTextColor(Design.TEXT_DIM)
        line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        card.addView(line)

        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.setPadding(0, dp(10), 0, 0)
        if (file.name.lowercase(Locale.US).endsWith(".apk")) {
            actions.addView(smallChip("تثبيت", Design.ACCENT) { startInstall(file) })
        }
        actions.addView(smallChip("فتح") {
            val error = Transfers.openFile(this, file)
            if (error != null) showStatus(error, false)
        })
        actions.addView(smallChip("حذف", Design.DANGER) {
            Transfers.delete(file)
            if (lastReceived?.absolutePath == file.absolutePath) lastReceived = null
            installMessage = null
            showPanel(PANEL_FILES)
        })
        card.addView(actions)

        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.bottomMargin = dp(10)
        parent.addView(card, params)
    }

    private fun installDownloaded(id: Long): String? {
        if (!Transfers.canInstall(this)) return "لازم تسمح للتطبيق إنه يثبّت تطبيقات من الإعدادات"
        val manager = getSystemService(DownloadManager::class.java) ?: return "مش لاقي التحميلات"
        val uri = manager.getUriForDownloadedFile(id) ?: return "الملف مش موجود على الجهاز"
        return try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            null
        } catch (t: Throwable) {
            "مش قادر أفتح المثبّت"
        }
    }

    private fun closePanel() {
        val view = panel ?: return
        root.removeView(view)
        panel = null
        web.requestFocus()
    }

    // endregion

    // region downloads

    private fun startDownload(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            showStatus("التحميل من الرابط ده مش مدعوم. جرّب زرار التحميل في الصفحة نفسه.", false)
            return
        }
        var name = URLUtil.guessFileName(url, contentDisposition, mimeType)
        val lowerUrl = url.lowercase(Locale.US)
        val isPlaylist = lowerUrl.contains(".m3u8") || lowerUrl.contains(".m3u") || (mimeType?.lowercase()?.contains("mpegurl") == true)
        if (isPlaylist && !name.lowercase(Locale.US).endsWith(".m3u") && !name.lowercase(Locale.US).endsWith(".m3u8")) {
            name = name + if (lowerUrl.contains(".m3u8")) ".m3u8" else ".m3u"
        }
        val request = DownloadManager.Request(Uri.parse(url))
        request.setTitle(name)
        request.setDescription("Mas Browser")
        request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Mas Browser/" + name)
        request.setAllowedOverMetered(true)
        request.setAllowedOverRoaming(true)
        if (isPlaylist) request.setMimeType("audio/x-mpegurl") else if (!mimeType.isNullOrBlank()) request.setMimeType(mimeType)
        val cookie = CookieManager.getInstance().getCookie(url)
        if (!cookie.isNullOrBlank()) request.addRequestHeader("Cookie", cookie)
        if (!userAgent.isNullOrBlank()) request.addRequestHeader("User-Agent", userAgent)
        if (currentUrl.startsWith("http")) request.addRequestHeader("Referer", currentUrl)
        try {
            val manager = getSystemService(DownloadManager::class.java)
            downloadId = manager.enqueue(request)
            downloadName = name
            showStatus("بدأ التحميل: " + name, true)
            watchDownload()
        } catch (t: Throwable) {
            showStatus("التحميل فشل: " + (t.message ?: "خطأ"), false)
        }
    }

    private fun watchInstalls() {
        if (packageWatcher != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: Intent?) {
                val pkg = intent?.data?.schemeSpecificPart ?: return
                if (pkg != installPackage) return
                val version = try {
                    packageManager.getPackageInfo(pkg, 0).versionName
                } catch (t: Throwable) {
                    "?"
                }
                installPackage = null
                installMessage = "تم تثبيت " + pkg + " — الإصدار " + version
                showStatus(installMessage ?: "", false)
                if (panelKind == PANEL_FILES) showPanel(PANEL_FILES)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        try {
            registerReceiver(receiver, filter)
            packageWatcher = receiver
        } catch (t: Throwable) {
            Log.w("MasBrowserTv/Files", "cannot watch installs", t)
        }
    }

    private fun startInstall(file: File) {
        if (!file.exists()) {
            installMessage = "الملف مش موجود"
            refreshFiles()
            return
        }
        if (!file.name.lowercase(Locale.US).endsWith(".apk")) {
            installMessage = "الملف ده مش APK: " + file.name
            refreshFiles()
            return
        }
        val info = Transfers.apkInfo(this, file)
        if (info == null) {
            installMessage = "الملف مش APK صالح أو ناقص (" + Transfers.sizeLabel(file.length()) + ") — جرّب ترسله تاني"
            refreshFiles()
            return
        }
        if (!Transfers.canInstall(this)) {
            installMessage = "التثبيت مقفول: اسمح لـ Mas Browser بتثبيت التطبيقات الأول"
            refreshFiles()
            return
        }
        installPackage = info.packageName
        installMessage = "جاري التثبيت: " + info.label + " " + info.versionName + " — أكّد على الشاشة"
        refreshFiles()
        val error = Transfers.installFile(this, file)
        if (error != null) {
            installPackage = null
            installMessage = "فشل التثبيت: " + error
            refreshFiles()
            return
        }
        main.postDelayed({
            if (installPackage == info.packageName) {
                installMessage = "لسه مستني تأكيد التثبيت على الشاشة: " + info.label
                if (panelKind == PANEL_FILES) showPanel(PANEL_FILES)
            }
        }, 180000)
    }

    private fun refreshFiles() {
        if (panelKind == PANEL_FILES) showPanel(PANEL_FILES)
    }

    private fun watchDownload() {
        val id = downloadId
        if (id < 0) return
        val manager = getSystemService(DownloadManager::class.java)
        val cursor = manager.query(DownloadManager.Query().setFilterById(id))
        cursor.use { c ->
            if (!c.moveToFirst()) return
            val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            val percent = if (total > 0) (done * 100 / total).toInt() else 0
            when (status) {
                DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PENDING -> {
                    showStatus("⬇ " + downloadName + " · " + percent + "%", true)
                    main.postDelayed({ watchDownload() }, 900)
                }
                DownloadManager.STATUS_SUCCESSFUL -> {
                    downloadId = -1
                    val lower = downloadName.lowercase(Locale.US)
                    val extra = if (lower.endsWith(".m3u") || lower.endsWith(".m3u8")) " — قائمة تشغيل، تقدر تضيفها في IPTV" else ""
                    showStatus("خلص التحميل في مجلد Download/Mas Browser: " + downloadName + extra, false)
                }
                DownloadManager.STATUS_FAILED -> {
                    val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                    downloadId = -1
                    showStatus("التحميل فشل (كود " + reason + ")", false)
                }
                else -> Unit
            }
        }
    }

    private fun downloadRows(list: LinearLayout) {
        val manager = getSystemService(DownloadManager::class.java)
        val cursor = manager.query(DownloadManager.Query())
        var shown = 0
        cursor.use { c ->
            while (c.moveToNext() && shown < 20) {
                val name = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)) ?: "ملف"
                val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val label = when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> "خلص · Download/Mas Browser"
                    DownloadManager.STATUS_RUNNING -> "بينزل…"
                    DownloadManager.STATUS_PENDING -> "في الانتظار"
                    else -> "فشل"
                }
                row(list, name, label) { showStatus("المكان: Download/Mas Browser/" + name, false); closePanel() }
                shown++
            }
        }
        if (shown == 0) row(list, "مفيش تحميلات لسه", "") { closePanel() }
    }

    // endregion

    // region phone control

    private fun startControl() {
        control?.stop()
        val server = ControlServer(Wire.CONTROL_PORT, controlHandler)
        server.start()
        control = server
        uploads?.stop()
        uploads = UploadServer(this, Transfers.UPLOAD_PORT) { file ->
            runOnUiThread {
                val tidy = Transfers.tidyName(this, file)
                lastReceived = tidy
                val info = Transfers.apkInfo(this, tidy)
                val detail = if (info != null) {
                    " · " + info.label + " " + info.versionName + " (" + info.packageName + ")"
                } else {
                    " · مش APK"
                }
                installMessage = "وصل من الموبايل: " + tidy.name + detail
                showStatus("وصل ملف: " + tidy.name + detail, false)
                if (panelKind == PANEL_FILES) showPanel(PANEL_FILES)
            }
        }.also { it.start() }
        cast?.stop()
        cast = CastServer(this, Wire.CAST_PORT, castHandler)
        if (Cast.enabled(this)) cast?.start()
        Discovery.register(this, Wire.CONTROL_PORT)
        watchInstalls()
    }

    private val controlHandler = object : ControlServer.Handler {
        override fun state(): JSONObject = stateJson()

        override fun key(name: String) {
            runOnUiThread { onRemoteKey(name) }
        }

        override fun text(value: String) {
            runOnUiThread { setFocusedText(value) }
        }

        override fun open(url: String) {
            runOnUiThread { load(url) }
        }

        override fun page(): String = controlPage()

        override fun favorites(): JSONObject = favoritesJson()

        override fun saveFavorite(oldUrl: String, title: String, url: String) {
            runOnUiThread {
                val index = if (oldUrl.isBlank()) -1 else store.bookmarks().indexOfFirst { it.url == oldUrl }
                store.saveBookmark(index, title, url)
            }
        }

        override fun removeFavorite(url: String) {
            runOnUiThread { store.removeBookmarkByUrl(url) }
        }

        override fun moveFavorite(url: String, delta: Int) {
            runOnUiThread { store.moveBookmarkByUrl(url, delta) }
        }

        override fun quickLinks(): JSONObject = quickLinksJson()

        override fun saveQuick(index: Int, title: String, url: String) {
            runOnUiThread {
                store.saveQuick(index, title, Digits.latin(url))
                loadHome()
                if (panelKind == PANEL_QUICK) showPanel(PANEL_QUICK)
            }
        }

        override fun removeQuick(index: Int) {
            runOnUiThread {
                store.removeQuick(index)
                loadHome()
                if (panelKind == PANEL_QUICK) showPanel(PANEL_QUICK)
            }
        }

        override fun message(text: String) {
            runOnUiThread { showMessage(text) }
        }

        override fun closeMessage() {
            runOnUiThread { hideMessage() }
        }

        override fun moveQuick(index: Int, delta: Int) {
            runOnUiThread {
                if (store.moveQuick(index, delta)) {
                    loadHome()
                    if (panelKind == PANEL_QUICK) showPanel(PANEL_QUICK)
                }
            }
        }
    }

    // region receiving from the phone

    private val castHandler = object : CastServer.Handler {
        override fun ready(): Boolean = awake

        override fun approve(deviceId: String, deviceName: String): Boolean {
            if (deviceId.isBlank()) return false
            if (Cast.isTrusted(this@MainActivity, deviceId)) return true
            if (Cast.blocked(this@MainActivity).contains(deviceId)) return false
            if (!awake) return false
            val latch = CountDownLatch(1)
            val allowed = java.util.concurrent.atomic.AtomicBoolean(false)
            askDevice(deviceName) { verdict ->
                if (verdict == "allow") {
                    Cast.trust(this@MainActivity, deviceId, deviceName)
                    allowed.set(true)
                } else if (verdict == "deny") {
                    Cast.block(this@MainActivity, deviceId)
                }
                latch.countDown()
            }
            try { latch.await(42, TimeUnit.SECONDS) } catch (t: Throwable) {}
            if (allowed.get()) runOnUiThread { showStatus("اتسجل موبايل: " + deviceName, false) }
            return allowed.get()
        }

        override fun receiveFile(file: File, kind: String, title: String): String {
            val shown = Cast.show(this@MainActivity, kind, file.absolutePath, "", title)
            runOnUiThread { showStatus("وصل من الموبايل: " + title, false) }
            return shown
        }

        override fun receiveLink(url: String, kind: String, title: String): String {
            val shown = Cast.show(this@MainActivity, kind, "", url, title)
            runOnUiThread { showStatus("وصل لينك من الموبايل", false) }
            return shown
        }

        override fun control(action: String, ms: Long) {
            val screen = CastActivity.current ?: return
            when (action) {
                "play" -> screen.remotePlay()
                "pause" -> screen.remotePause()
                "stop" -> screen.remoteStop()
                "seek" -> screen.remoteSeekTo(ms)
            }
        }

        override fun state(): JSONObject {
            val screen = CastActivity.current
                ?: return JSONObject().put("ok", true).put("active", false)
            if (Looper.myLooper() == Looper.getMainLooper()) return screen.snapshot()
            var out: JSONObject? = null
            val latch = CountDownLatch(1)
            runOnUiThread {
                out = screen.snapshot()
                latch.countDown()
            }
            try { latch.await(2, TimeUnit.SECONDS) } catch (t: Throwable) {}
            return out ?: JSONObject().put("ok", true).put("active", false)
        }
    }

    /** Asks on the TV about a phone that has never sent before. One answer, then the card closes. */
    private fun askDevice(deviceName: String, onAnswer: (String) -> Unit) {
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val finish = { verdict: String ->
            if (done.compareAndSet(false, true)) {
                closeDialog()
                onAnswer(verdict)
            }
        }
        runOnUiThread {
            if (!awake) {
                finish("timeout")
                return@runOnUiThread
            }
            closeDialog()
            val box = LinearLayout(this)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding(dp(44), dp(28), dp(44), dp(28))
            box.background = Design.surface(this, Design.SURFACE, 24, Design.STROKE)

            val heading = TextView(this)
            heading.text = "جهاز جديد عايز يبعت للتلفزيون"
            heading.setTextColor(Design.TEXT)
            heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            box.addView(heading)

            val name = TextView(this)
            name.text = if (deviceName.isBlank()) "موبايل" else deviceName
            name.setTextColor(Design.ACCENT)
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
            name.setPadding(0, dp(12), 0, dp(6))
            box.addView(name)

            val sub = TextView(this)
            sub.text = "لو وافقت، هيتسجل كجهاز موثوق ومش هيسأل تاني."
            sub.setTextColor(Design.TEXT_DIM)
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            box.addView(sub)

            val actions = LinearLayout(this)
            actions.orientation = LinearLayout.HORIZONTAL
            actions.setPadding(0, dp(20), 0, 0)
            val allow = smallChip("أسمح", Design.SUCCESS) { finish("allow") }
            actions.addView(allow)
            actions.addView(smallChip("أرفض", Design.DANGER) { finish("deny") })
            box.addView(actions)

            val overlay = FrameLayout(this)
            overlay.setBackgroundColor(0xE6000000.toInt())
            overlay.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            dialog = overlay
            allow.requestFocus()
            main.postDelayed({ finish("timeout") }, 38_000)
        }
    }

    // endregion

    private fun quickLinksJson(): JSONObject {
        if (Looper.myLooper() == Looper.getMainLooper()) return buildQuickLinks()
        var out: JSONObject? = null
        val latch = CountDownLatch(1)
        runOnUiThread {
            out = buildQuickLinks()
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
        return out ?: JSONObject()
    }

    private fun buildQuickLinks(): JSONObject {
        val items = org.json.JSONArray()
        for (site in store.quickLinks()) {
            val entry = JSONObject()
            entry.put("u", site.url)
            entry.put("t", site.title)
            items.put(entry)
        }
        val json = JSONObject()
        json.put("items", items)
        return json
    }

    private fun stateJson(): JSONObject {
        if (Looper.myLooper() == Looper.getMainLooper()) return buildState()
        var out: JSONObject? = null
        val latch = CountDownLatch(1)
        runOnUiThread {
            out = buildState()
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
        return out ?: JSONObject().put("url", "").put("error", "busy")
    }

    private fun favoritesJson(): JSONObject {
        if (Looper.myLooper() == Looper.getMainLooper()) return buildFavorites()
        var out: JSONObject? = null
        val latch = CountDownLatch(1)
        runOnUiThread {
            out = buildFavorites()
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
        return out ?: JSONObject()
    }

    private fun buildFavorites(): JSONObject {
        val items = org.json.JSONArray()
        for (site in store.bookmarks()) {
            val entry = JSONObject()
            entry.put("u", site.url)
            entry.put("t", site.title)
            items.put(entry)
        }
        val json = JSONObject()
        json.put("items", items)
        return json
    }

    private fun focusState(): String = when {
        address.hasFocus() -> "address"
        pointerMode -> "pointer"
        web.hasFocus() -> "page"
        else -> "none"
    }

    private fun buildState(): JSONObject {
        val json = JSONObject()
        json.put("app", "Mas Browser")
        json.put("version", Wire.APP_VERSION)
        json.put("url", currentUrl)
        json.put("title", web.title ?: "")
        json.put("canBack", web.canGoBack())
        json.put("pointer", pointerMode)
        json.put("loading", progress < 100)
        json.put("focus", focusState())
        return json
    }

    private fun onRemoteKey(name: String) {
        when (name) {
            "up", "down", "left", "right" -> {
                if (pointerMode) {
                    moveCursor(name)
                } else {
                    val code = when (name) {
                        "up" -> KeyEvent.KEYCODE_DPAD_UP
                        "down" -> KeyEvent.KEYCODE_DPAD_DOWN
                        "left" -> KeyEvent.KEYCODE_DPAD_LEFT
                        else -> KeyEvent.KEYCODE_DPAD_RIGHT
                    }
                    sendKey(code)
                }
            }
            "enter", "ok" -> if (pointerMode) clickCursor() else submitOrCenter()
            "top" -> web.evaluateJavascript("window.scrollTo({top:0,behavior:'smooth'});", null)
            "bottom" -> web.evaluateJavascript(
                "window.scrollTo({top:Math.max(document.body.scrollHeight,document.documentElement.scrollHeight),behavior:'smooth'});",
                null
            )
            "pageup" -> web.evaluateJavascript(
                "window.scrollBy({top:-Math.round(window.innerHeight*0.9),behavior:'smooth'});",
                null
            )
            "pagedown" -> web.evaluateJavascript(
                "window.scrollBy({top:Math.round(window.innerHeight*0.9),behavior:'smooth'});",
                null
            )
            "back" -> handleBack()
            "home" -> loadHome()
            "refresh" -> web.reload()
            "menu" -> showPanel(PANEL_MENU)
            "pointer" -> togglePointer()
            "del" -> sendKey(KeyEvent.KEYCODE_DEL)
            "escape" -> {
                address.clearFocus()
                web.requestFocus()
            }
            else -> Log.w(TAG, "unknown key " + name)
        }
    }

    private fun setFocusedText(value: String) {
        if (address.hasFocus()) {
            address.setText(value)
            address.setSelection(address.text.length)
            return
        }
        web.evaluateJavascript(Js.setText(JSONObject.quote(value))) { result ->
            if (result != null && result.contains("nofocus")) {
                showStatus("اضغط الأول على خانة الكتابة في الصفحة بالريموت، وبعدين اكتب من الموبايل.", false)
            }
        }
    }

    // endregion

    // region small helpers

    private fun updateControlInfo() {
        pinView.text = "أي جهاز على نفس الواي فاي يقدر يتحكم بالمتصفح — مفيش PIN"
    }

    private fun showControlInfo() {
        updateControlInfo()
        pinView.visibility = View.VISIBLE
        main.removeCallbacks(hideControlInfo)
        main.postDelayed(hideControlInfo, 15000)
    }

    private val hideControlInfo = Runnable { pinView.visibility = View.GONE }

    private fun showStatus(text: String, sticky: Boolean) {
        if (isFinishing || isDestroyed) return
        statusView.text = text
        statusView.visibility = View.VISIBLE
        main.removeCallbacks(hideStatusRunnable)
        if (!sticky) main.postDelayed(hideStatusRunnable, 5000)
    }

    private fun hideStatus() {
        main.removeCallbacks(hideStatusRunnable)
        main.postDelayed(hideStatusRunnable, 1200)
    }

    private val hideStatusRunnable = Runnable { statusView.visibility = View.GONE }

    private fun localIp(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val network = interfaces.nextElement()
                if (!network.isUp || network.isLoopback) continue
                val addresses = network.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (address is Inet4Address && !address.isLoopbackAddress && address.isSiteLocalAddress) {
                        return address.hostAddress ?: ""
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "no local ip", t)
        }
        return "?"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // endregion

    private companion object {
        const val TAG = "MasBrowserTv"
        const val PANEL_MENU = 0
        const val PANEL_BOOKMARKS = 1
        const val PANEL_HISTORY = 2
        const val PANEL_DOWNLOADS = 3
        const val PANEL_QUICK = 4
        const val PANEL_IMAGES = 5
        const val PANEL_CONTROL = 6
        const val PANEL_SUGGEST = 7
        const val PANEL_CHROME = 8
        const val PANEL_ZOOM = 9
        const val PANEL_CAST = 10
        const val PANEL_FILES = 3
        const val MEDIUM_IMAGE_LIMIT = 500L * 1024L
        const val LIGHT_IMAGE_LIMIT = 150L * 1024L
        const val TRANSPARENT_GIF = "R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7"
        const val DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36 MasBrowser/0.1"
    }
}
