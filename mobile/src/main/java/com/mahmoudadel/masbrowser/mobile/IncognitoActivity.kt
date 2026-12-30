package com.mahmoudadel.masbrowser.mobile

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewDatabase
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * The private window: its own process, its own WebView data folder, no history, and everything
 * wiped the moment it closes.
 */
class IncognitoActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var address: EditText
    private lateinit var progress: ProgressBar

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyTheme(true)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG

        val root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)

        val column = Ui.col(this)

        val top = Ui.row(this)
        top.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 6))
        top.setBackgroundColor(Ui.BG)

        top.addView(Ui.icon(this, "✕", 38, Ui.TEXT) { finish() })
        top.addView(Ui.gap(this, 6))

        address = EditText(this)
        address.setSingleLine(true)
        address.hint = "ابحث أو اكتب عنوان — الوضع الخفي"
        address.setHintTextColor(Ui.TEXT_DIM)
        address.setTextColor(Ui.TEXT)
        address.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
        address.setBackground(Ui.round(this, Ui.SURFACE, 999))
        address.setPadding(Ui.dp(this, 14), Ui.dp(this, 9), Ui.dp(this, 14), Ui.dp(this, 9))
        address.imeOptions = EditorInfo.IME_ACTION_GO
        address.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                go(address.text.toString())
                true
            } else {
                false
            }
        }
        top.addView(address, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(Ui.gap(this, 6))
        top.addView(Ui.icon(this, "⟳", 38, Ui.TEXT) { web.reload() })

        column.addView(top)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress.max = 100
        progress.progressTintList = android.content.res.ColorStateList.valueOf(Ui.ACCENT)
        column.addView(
            progress,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 2))
        )

        web = WebView(this)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
        }
        CookieManager.getInstance().setAcceptCookie(false)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)

        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (!url.isNullOrEmpty()) address.setText(url)
                view?.clearHistory()
                progress.visibility = View.GONE
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
            }
        }
        web.setDownloadListener(DownloadListener { url, ua, cd, mime, _ ->
            Downloader.enqueue(this, url, ua, cd, mime, null)
        })

        column.addView(
            web,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        val bottom = Ui.row(this, Gravity.CENTER)
        bottom.setBackgroundColor(Ui.BG)
        bottom.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 8))
        bottom.addView(Ui.icon(this, "←", 40, Ui.TEXT) { if (web.canGoBack()) web.goBack() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bottom.addView(Ui.icon(this, "→", 40, Ui.TEXT) { if (web.canGoForward()) web.goForward() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bottom.addView(Ui.icon(this, "⌂", 40, Ui.TEXT) { web.loadUrl("about:blank"); address.setText("") },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bottom.addView(Ui.pill(this, "امسح واقفل", 12f, Ui.SURFACE, Ui.DANGER) { finish() })
        column.addView(bottom)

        root.addView(
            column,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)
        web.loadUrl("about:blank")
    }

    private fun go(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        val lower = text.lowercase()
        val url = when {
            lower.startsWith("http://") || lower.startsWith("https://") -> text
            !text.contains(" ") && text.contains(".") -> "https://" + text
            else -> "https://www.google.com/search?q=" + android.net.Uri.encode(text)
        }
        web.loadUrl(url)
    }

    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else finish()
    }

    override fun onDestroy() {
        try {
            web.clearHistory()
            web.clearCache(true)
            web.clearFormData()
            web.loadUrl("about:blank")
            web.destroy()
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            WebViewDatabase.getInstance(this).clearFormData()
            WebViewDatabase.getInstance(this).clearHttpAuthUsernamePassword()
        } catch (ignored: Exception) {
        }
        super.onDestroy()
    }
}
