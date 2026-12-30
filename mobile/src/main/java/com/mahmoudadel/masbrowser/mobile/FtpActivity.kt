package com.mahmoudadel.masbrowser.mobile

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import java.io.File
import java.io.FileOutputStream

/**
 * Plain FTP, the way a file browser does it: connect, walk the folders, tap a file to download it.
 * A WebView cannot open ftp:// links, so this is a screen of its own.
 */
class FtpActivity : Activity() {

    private lateinit var hostField: EditText
    private lateinit var portField: EditText
    private lateinit var userField: EditText
    private lateinit var passField: EditText
    private lateinit var status: TextView
    private lateinit var pathView: TextView
    private lateinit var listBox: LinearLayout
    private val client = FTPClient()
    private var connected = false
    private var path = "/"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyTheme(true)
        window.statusBarColor = Ui.BG

        val root = Ui.col(this)
        root.setBackgroundColor(Ui.BG)
        root.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12))

        val head = Ui.row(this)
        head.addView(Ui.icon(this, "✕", 36, Ui.TEXT) { finish() })
        head.addView(Ui.gap(this, 8))
        head.addView(Ui.bold(Ui.text(this, "FTP", 18f, Ui.TEXT)), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(Ui.pill(this, "اتصل", 13f, Ui.ACCENT_DEEP, 0xFFFFFFFF.toInt(), Ui.ACCENT) { connect() })
        root.addView(head)
        root.addView(Ui.gap(this, 10))

        hostField = field("السيرفر، مثال: 192.168.1.10 أو ftp.site.com")
        portField = field("البورت 21")
        userField = field("اسم المستخدم")
        passField = field("كلمة السر")
        passField.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD

        root.addView(hostField)
        root.addView(Ui.gap(this, 6))
        root.addView(portField)
        root.addView(Ui.gap(this, 6))
        root.addView(userField)
        root.addView(Ui.gap(this, 6))
        root.addView(passField)
        root.addView(Ui.gap(this, 8))

        status = Ui.text(this, "اكتب بيانات السيرفر واضغط اتصل", 12f, Ui.TEXT_DIM)
        root.addView(status)
        pathView = Ui.medium(Ui.text(this, "/", 13f, Ui.ACCENT))
        root.addView(pathView)
        root.addView(Ui.gap(this, 6))

        listBox = Ui.col(this)
        val scroll = ScrollView(this)
        scroll.addView(listBox)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(
            FrameLayout(this).apply {
                setBackgroundColor(Ui.BG)
                addView(
                    root,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }
        )

        val start = intent?.getStringExtra("url")
        if (!start.isNullOrBlank()) {
            fillFromUrl(start)
            connect()
        }
    }

    private fun field(hint: String): EditText {
        val input = EditText(this)
        input.hint = hint
        input.setSingleLine(true)
        input.setTextColor(Ui.TEXT)
        input.setHintTextColor(Ui.TEXT_DIM)
        input.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f)
        input.setBackground(Ui.surface(this, Ui.SURFACE, 12))
        input.setPadding(Ui.dp(this, 12), Ui.dp(this, 9), Ui.dp(this, 12), Ui.dp(this, 9))
        return input
    }

    private fun fillFromUrl(url: String) {
        try {
            val clean = url.removePrefix("ftp://")
            val parts = clean.split("/", limit = 2)
            val hostPort = parts[0].split(":")
            hostField.setText(hostPort[0])
            portField.setText(if (hostPort.size > 1) hostPort[1] else "21")
            if (parts.size > 1) path = "/" + parts[1]
            userField.setText("anonymous")
            passField.setText("")
        } catch (ignored: Exception) {
        }
    }

    private fun connect() {
        val host = hostField.text.toString().trim()
        if (host.isEmpty()) {
            status.text = "اكتب اسم السيرفر"
            return
        }
        val port = portField.text.toString().trim().toIntOrNull() ?: 21
        val user = userField.text.toString().trim().ifEmpty { "anonymous" }
        val pass = passField.text.toString()
        status.text = "بفتح اتصال…"
        Thread {
            val ok = try {
                client.connect(host, port)
                client.enterLocalPassiveMode()
                client.setFileType(FTP.BINARY_FILE_TYPE)
                client.login(user, pass)
            } catch (e: Exception) {
                false
            }
            connected = ok
            runOnUiThread {
                if (ok) {
                    status.text = "متصل بـ " + host
                    load(path)
                } else {
                    status.text = "الاتصال فشل. اتأكد من العنوان والبورت والبيانات"
                }
            }
        }.start()
    }

    private fun load(target: String) {
        status.text = "بقرأ المجلد…"
        Thread {
            val files = try {
                client.listFiles(target)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (files == null) {
                    status.text = "مش قادر أقرأ المجلد"
                    return@runOnUiThread
                }
                path = target
                pathView.text = target
                render(files.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })))
                status.text = files.size.toString() + " عنصر"
            }
        }.start()
    }

    private fun render(files: List<FTPFile>) {
        listBox.removeAllViews()
        if (path != "/") {
            listBox.addView(rowView("⬆ رجوع", "المجلد الأعلى") { load(parentOf(path)) })
            listBox.addView(Ui.gap(this, 6))
        }
        if (files.isEmpty()) {
            listBox.addView(Ui.text(this, "المجلد فاضي", 12f, Ui.TEXT_DIM))
        }
        for (file in files) {
            val name = file.name
            if (name == "." || name == "..") continue
            val subtitle = if (file.isDirectory) "مجلد" else humanSize(file.size)
            listBox.addView(rowView((if (file.isDirectory) "📁 " else "📄 ") + name, subtitle) {
                if (file.isDirectory) {
                    load(joinPath(path, name))
                } else {
                    download(name, file.size)
                }
            })
            listBox.addView(Ui.gap(this, 6))
        }
    }

    private fun rowView(title: String, subtitle: String, onTap: () -> Unit): LinearLayout {
        val row = Ui.col(this)
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
        Ui.tappable(row, this, Ui.SURFACE, 12)
        val name = Ui.medium(Ui.text(this, title, 13f, Ui.TEXT))
        name.maxLines = 1
        row.addView(name)
        row.addView(Ui.text(this, subtitle, 11f, Ui.TEXT_DIM))
        row.setOnClickListener { onTap() }
        return row
    }

    private fun download(name: String, size: Long) {
        val remote = joinPath(path, name)
        status.text = "بينزل " + name + "…"
        Thread {
            var saved = false
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                        put(MediaStore.MediaColumns.MIME_TYPE, guessMime(name))
                        put(
                            MediaStore.MediaColumns.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS + "/MasBrowser"
                        )
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        contentResolver.openOutputStream(uri)?.use { out ->
                            saved = client.retrieveFile(remote, out)
                        }
                    }
                } else {
                    val dir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        "MasBrowser"
                    )
                    if (!dir.exists()) dir.mkdirs()
                    FileOutputStream(File(dir, name)).use { out ->
                        saved = client.retrieveFile(remote, out)
                    }
                }
            } catch (e: Exception) {
                saved = false
            }
            runOnUiThread {
                status.text = if (saved) "اتحفظ في Download/MasBrowser/" + name else "التحميل فشل"
            }
        }.start()
    }

    private fun guessMime(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".mp4") -> "video/mp4"
            lower.endsWith(".mkv") -> "video/x-matroska"
            lower.endsWith(".mp3") -> "audio/mpeg"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".zip") -> "application/zip"
            lower.endsWith(".apk") -> "application/vnd.android.package-archive"
            else -> "application/octet-stream"
        }
    }

    private fun humanSize(size: Long): String {
        if (size <= 0) return "ملف"
        val kb = size / 1024.0
        if (kb < 1024) return String.format(java.util.Locale.US, "%.0f كيلو", kb)
        val mb = kb / 1024.0
        return String.format(java.util.Locale.US, "%.1f ميجا", mb)
    }

    private fun joinPath(base: String, name: String): String =
        if (base.endsWith("/")) base + name else base + "/" + name

    private fun parentOf(current: String): String {
        val trimmed = current.trimEnd('/')
        val index = trimmed.lastIndexOf('/')
        return if (index <= 0) "/" else trimmed.substring(0, index)
    }

    override fun onDestroy() {
        try {
            if (connected) client.disconnect()
        } catch (ignored: Exception) {
        }
        super.onDestroy()
    }

    companion object {
        fun open(activity: Activity, url: String?) {
            val intent = Intent(activity, FtpActivity::class.java)
            if (!url.isNullOrBlank()) intent.putExtra("url", url)
            activity.startActivity(intent)
        }
    }
}
