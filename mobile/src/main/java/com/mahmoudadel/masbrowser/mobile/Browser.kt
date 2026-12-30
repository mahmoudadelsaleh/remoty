package com.mahmoudadel.masbrowser.mobile

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Message
import android.view.View
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.util.UUID

/** One browser tab: its WebView, where it is, and what it found. */
class Tab(
    val id: Long,
    val incognito: Boolean,
    val bridge: ExtBridge
) {
    var web: WebView? = null
    var url: String = ""
    var title: String = ""
    var progress: Int = 0
    var mediaUrl: String? = null
    var home: Boolean = true
    var token: String = ""
    val mediaList = ArrayList<String>()
}

const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/122.0.0.0 Safari/537.36"

private const val MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/122.0.0.0 Mobile Safari/537.36"

/** Builds the WebView for a tab and wires everything the page can reach. */
@SuppressLint("SetJavaScriptEnabled")
fun MainActivity.buildTab(url: String?, incognito: Boolean): Tab {
    val token = UUID.randomUUID().toString().replace("-", "")
    val bridge = ExtBridge(this, token)
    val tab = Tab(System.currentTimeMillis(), incognito, bridge)
    tab.token = token

    val w = WebView(this)
    bridge.web = w

    w.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(true)
        loadWithOverviewMode = true
        useWideViewPort = true
        builtInZoomControls = true
        displayZoomControls = false
        setSupportZoom(true)
        mediaPlaybackRequiresUserGesture = false
        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        cacheMode = WebSettings.LOAD_DEFAULT
        allowFileAccess = false
        allowContentAccess = true
        textZoom = store.textZoom
        userAgentString = if (store.desktop) DESKTOP_UA else MOBILE_UA
        if (Build.VERSION.SDK_INT >= 26) safeBrowsingEnabled = true
    }

    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(w, !incognito)

    w.addJavascriptInterface(bridge, "MasNative")

    w.webViewClient = object : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val u = request?.url?.toString() ?: return false
            return handleUrl(tab, u)
        }

        @Deprecated("Needed on API 23")
        override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
            val u = url ?: return false
            return handleUrl(tab, u)
        }

        override fun shouldInterceptRequest(
            view: WebView?,
            request: WebResourceRequest?
        ): WebResourceResponse? {
            val u = request?.url?.toString() ?: return null
            val host = hostOf(u)
            if (store.adBlock && AdBlock.blocked(u, store.isAllowed(hostOf(tab.url))) ) {
                noteBlocked(tab, host)
                return WebResourceResponse(
                    "text/plain",
                    "utf-8",
                    ByteArrayInputStream(ByteArray(0))
                )
            }
            if (looksLikeMedia(u)) {
                runOnUiThread { onMediaFound(tab, u) }
            }
            return null
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            val u = url ?: return
            tab.url = u
            tab.home = u == "about:blank"
            tab.progress = 5
            if (!tab.home) {
                onTabUrl(tab, u)
                onTabProgress(tab, 5)
                if (store.adBlock) {
                    view?.evaluateJavascript(AdBlock.cosmeticJs, null)
                    view?.evaluateJavascript(AdBlock.popupJs, null)
                }
                injectCss(view, u)
                injectExtensions(tab, view, u, early = true)
            }
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            val u = url ?: return
            tab.url = u
            tab.title = view?.title ?: tab.title
            if (!tab.incognito && !tab.home) store.addHistory(u, tab.title)
            onTabProgress(tab, 100)
            onTabUrl(tab, u)
            onTabTitle(tab, tab.title)
            injectExtensions(tab, view, u, early = false)
            if (store.adBlock) view?.evaluateJavascript(AdBlock.cosmeticJs, null)
            scanMedia(tab, view)
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            val u = url ?: return
            if (!tab.home) {
                tab.url = u
                onTabUrl(tab, u)
            }
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?
        ) {
            if (request?.isForMainFrame == true) {
                onTabProgress(tab, 100)
            }
        }

    }

    w.webChromeClient = object : WebChromeClient() {

        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            tab.progress = newProgress
            onTabProgress(tab, newProgress)
        }

        override fun onReceivedTitle(view: WebView?, title: String?) {
            val t = title ?: return
            tab.title = t
            onTabTitle(tab, t)
        }

        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
            if (view == null || callback == null) return
            this@buildTab.showFullscreen(view, callback)
        }

        override fun onHideCustomView() {
            this@buildTab.hideFullscreen()
        }

        override fun onCreateWindow(
            view: WebView?,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message?
        ): Boolean {
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            val temp = WebView(this@buildTab)
            temp.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    v: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val u = request?.url?.toString() ?: return true
                    temp.destroy()
                    if (AdBlock.junkPopup(u)) {
                        toast("قفلت نافذة إعلان")
                        return true
                    }
                    openTab(u, incognito = tab.incognito, select = true)
                    return true
                }
            }
            transport.webView = temp
            resultMsg.sendToTarget()
            return true
        }

        override fun onJsAlert(
            view: WebView?,
            url: String?,
            message: String?,
            result: JsResult?
        ): Boolean {
            return false
        }
    }

    w.setDownloadListener(DownloadListener { u, userAgent, contentDisposition, mime, _ ->
        Downloader.enqueue(this, u, userAgent, contentDisposition, mime, tab.url)
    })

    tab.web = w
    if (url != null) w.loadUrl(url) else w.loadUrl("about:blank")
    return tab
}

private fun MainActivity.handleUrl(tab: Tab, u: String): Boolean {
    val lower = u.lowercase()
    if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("about:")) {
        if (store.openExternal) {
            openExternal(u)
            return true
        }
        return false
    }
    if (lower.startsWith("ftp://")) {
        FtpActivity.open(this, u)
        return true
    }
    if (lower.startsWith("intent:")) {
        try {
            val intent = Intent.parseUri(u, Intent.URI_INTENT_SCHEME)
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            toast("مفيش تطبيق يفتح الرابط ده")
        } catch (e: Exception) {
            toast("مش قادر أفتح الرابط")
        }
        return true
    }
    val external = lower.startsWith("tel:") || lower.startsWith("mailto:") ||
        lower.startsWith("sms:") || lower.startsWith("whatsapp:") ||
        lower.startsWith("market:") || lower.startsWith("tg:") ||
        lower.startsWith("geo:") || lower.startsWith("maps:")
    if (external) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
        } catch (e: Exception) {
            toast("مفيش تطبيق يفتح الرابط ده")
        }
        return true
    }
    return false
}

fun MainActivity.openExternal(u: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
    } catch (e: Exception) {
        toast("مفيش تطبيق يفتح الرابط ده")
    }
}

fun looksLikeMedia(url: String): Boolean {
    val lower = url.lowercase()
    if (lower.startsWith("data:") || lower.startsWith("blob:")) return false
    val path = lower.substringBefore('?')
    return path.endsWith(".m3u8") || path.endsWith(".mpd") || path.endsWith(".mp4") ||
        path.endsWith(".webm") || path.endsWith(".mkv") || path.endsWith(".mov")
}

/** CSS first, so a page never flashes the thing an extension is about to hide. */
private fun MainActivity.injectCss(view: WebView?, url: String) {
    val host = hostOf(url)
    if (host.isEmpty()) return
    val list = ExtEngine.read(store.extensionsRaw()).filter { it.enabled && ExtEngine.matches(it, host) }
    for (e in list) {
        val css = ExtEngine.cssInject(e)
        if (css.isNotEmpty()) view?.evaluateJavascript(css, null)
    }
}

private fun MainActivity.injectExtensions(tab: Tab, view: WebView?, url: String, early: Boolean) {
    val host = hostOf(url)
    if (host.isEmpty()) return
    val list = ExtEngine.read(store.extensionsRaw()).filter { it.enabled && ExtEngine.matches(it, host) }
    for (e in list) {
        if (early && e.run != "start") continue
        if (!early && e.run == "start") {
            // already injected at page start
            continue
        }
        val js = ExtEngine.jsInject(e, tab.token)
        if (js.isNotEmpty()) view?.evaluateJavascript(js, null)
    }
}

fun hostOf(url: String): String {
    if (url.isEmpty()) return ""
    return try {
        Uri.parse(url).host?.lowercase() ?: ""
    } catch (e: Exception) {
        ""
    }
}

private fun MainActivity.scanMedia(tab: Tab, view: WebView?) {
    if (view == null) return
    val js = """
        (function(){
          try {
            var out = [];
            var nodes = document.querySelectorAll('video, video source, audio source');
            for (var i = 0; i < nodes.length; i++) {
              var s = nodes[i].currentSrc || nodes[i].src || '';
              if (!s) continue;
              if (s.indexOf('blob:') === 0) continue;
              if (out.indexOf(s) < 0) out.push(s);
            }
            return out.join('\n');
          } catch (e) { return ''; }
        })();
    """.trimIndent()
    view.evaluateJavascript(js) { raw ->
        val clean = raw?.trim()?.removeSurrounding("\"") ?: ""
        if (clean.isEmpty() || clean == "null") return@evaluateJavascript
        val first = clean.split("\\n").firstOrNull { it.startsWith("http") } ?: return@evaluateJavascript
        onMediaFound(tab, first)
    }
}
