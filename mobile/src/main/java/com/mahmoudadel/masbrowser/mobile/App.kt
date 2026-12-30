package com.mahmoudadel.masbrowser.mobile

import android.app.Application
import android.os.Build
import android.webkit.WebView
import java.io.File

/**
 * The private window runs in its own process with its own WebView data folder, so nothing it
 * touches is visible to the normal browser: no cookies, no storage, no cache.
 */
class App : Application() {

    override fun onCreate() {
        super.onCreate()
        if (inPrivateProcess()) {
            try {
                WebView.setDataDirectorySuffix("private")
            } catch (ignored: Exception) {
            }
        }
    }

    private fun inPrivateProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) {
            Application.getProcessName()
        } else {
            try {
                File("/proc/self/cmdline").readText().trim('\u0000', ' ')
            } catch (e: Exception) {
                null
            }
        }
        return name != null && name.endsWith(":private")
    }
}
