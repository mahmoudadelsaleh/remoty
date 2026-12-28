package com.mahmoudadel.masbrowser.tv

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * File transfer and install: the password that protects it, the folder uploads land in, the
 * package installer, and what DownloadManager has downloaded.
 *
 * Browsing control stays open with no password; only transfer and install are gated.
 */
object Transfers {

    private const val TAG = "MasBrowserTv/Files"
    const val UPLOAD_PORT = 47821

    // region password

    @Volatile
    private var cachedPassword: String? = null

    @Synchronized
    fun password(context: Context): String {
        val cached = cachedPassword
        if (cached != null) return cached
        val prefs = context.getSharedPreferences("masbrowser", Context.MODE_PRIVATE)
        val stored = prefs.getString("transfer_password", null)
        val normalised = if (stored == null) "" else Digits.digitsOnly(stored)
        val value = if (normalised.length in 4..6) normalised else newPassword(context)
        cachedPassword = value
        return value
    }

    @Synchronized
    fun rotatePassword(context: Context): String = newPassword(context)

    private fun newPassword(context: Context): String {
        // Latin digits on purpose, same rule as everything else the app prints.
        val fresh = String.format(Locale.US, "%04d", java.security.SecureRandom().nextInt(10000))
        context.getSharedPreferences("masbrowser", Context.MODE_PRIVATE)
            .edit().putString("transfer_password", fresh).apply()
        cachedPassword = fresh
        return fresh
    }

    /** Trimmed, digit shapes folded, case-insensitive. */
    fun passwordMatches(given: String, expected: String): Boolean =
        Digits.latin(given).trim().uppercase(Locale.US) == Digits.latin(expected).trim().uppercase(Locale.US)

    // endregion

    // region received files

    fun receivedDir(context: Context): File {
        val dir = File(context.filesDir, "received")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun safeName(raw: String): String {
        val base = Digits.latin(raw).substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = base.filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' || it == ' ' }
        return if (cleaned.isBlank()) "upload.apk" else cleaned.take(80)
    }

    // endregion

    // region install

    fun canInstall(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return context.packageManager.canRequestPackageInstalls()
    }

    fun openInstallSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (t: Throwable) {
            Log.w(TAG, "cannot open install settings", t)
        }
    }

    /** Opens the system installer for a file we hold; Android asks for confirmation itself. */
    fun installFile(context: Context, file: File): String? {
        if (!file.exists()) return "الملف مش موجود"
        if (!canInstall(context)) return "لازم تسمح للتطبيق إنه يثبّت تطبيقات من الإعدادات"
        return try {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                context.packageName + ".files",
                file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            null
        } catch (t: Throwable) {
            Log.w(TAG, "install failed", t)
            "مش قادر أفتح المثبّت: " + (t.message ?: "خطأ")
        }
    }

    // endregion

    // region downloads

    fun downloads(context: Context): JSONArray {
        val out = JSONArray()
        val manager = context.getSystemService(DownloadManager::class.java) ?: return out
        val cursor = try {
            manager.query(DownloadManager.Query())
        } catch (t: Throwable) {
            return out
        }
        cursor.use { c ->
            while (c.moveToNext()) {
                val entry = JSONObject()
                entry.put("id", c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)))
                entry.put("name", c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)) ?: "ملف")
                entry.put("status", c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)))
                entry.put("size", c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)))
                entry.put("date", c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LAST_MODIFIED_TIMESTAMP)))
                entry.put("mime", c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_MEDIA_TYPE)) ?: "")
                out.put(entry)
            }
        }
        return out
    }

    fun openDownload(context: Context, id: Long, mime: String): String? {
        val manager = context.getSystemService(DownloadManager::class.java) ?: return "مش لاقي التحميلات"
        val uri = manager.getUriForDownloadedFile(id) ?: return "الملف مش موجود على الجهاز"
        val type = if (mime.isBlank()) "*/*" else mime
        return try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, type)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            null
        } catch (t: Throwable) {
            "مفيش تطبيق يفتح الملف ده"
        }
    }

    fun statusLabel(status: Int): String = when (status) {
        DownloadManager.STATUS_SUCCESSFUL -> "خلص"
        DownloadManager.STATUS_RUNNING -> "بينزل"
        DownloadManager.STATUS_PENDING -> "في الانتظار"
        DownloadManager.STATUS_PAUSED -> "موقوف"
        else -> "فشل"
    }

    /** "12.4 MB" style, always Latin digits. */
    fun sizeLabel(bytes: Long): String {
        if (bytes <= 0) return "حجم غير معروف"
        val kb = bytes / 1024.0
        return if (kb < 1024) {
            String.format(Locale.US, "%.0f KB", kb)
        } else {
            String.format(Locale.US, "%.1f MB", kb / 1024.0)
        }
    }

    fun dateLabel(millis: Long): String {
        if (millis <= 0) return ""
        val format = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        return format.format(java.util.Date(millis))
    }

    // endregion
}
