package com.mahmoudadel.mascast.phone

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * The phone side of MasCast: find the TV on the network, pick a photo, a video, a song or a
 * link, and it is on the TV. Nothing is typed except the link itself, and no account exists.
 */
class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var statusView: TextView
    private lateinit var linkField: EditText
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var host = ""
    private var busy = false
    private val castRequest = 41
    private val dlnaRequest = 42

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("mascast", MODE_PRIVATE)
        host = prefs.getString("host", "") ?: ""
        buildUi()
        askNotifications()
        if (host.isBlank()) findTv() else status("التلفزيون جاهز — اختار حاجة تبعتها")
        main.postDelayed(poll, 4000)
    }

    override fun onDestroy() {
        main.removeCallbacks(poll)
        worker.shutdownNow()
        super.onDestroy()
    }

    // region UI

    private fun buildUi() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Design.BG)
        root.setPadding(dp(20), dp(24), dp(20), dp(20))

        val title = TextView(this)
        title.text = "MasCast"
        title.setTextColor(Design.TEXT)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
        root.addView(title)

        val sub = TextView(this)
        sub.text = "ماس كاست · إرسال للتلفزيون على نفس الواي فاي"
        sub.setTextColor(Design.TEXT_DIM)
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        sub.setPadding(0, dp(4), 0, dp(14))
        root.addView(sub)

        statusView = TextView(this)
        statusView.text = "بدور على التلفزيون…"
        statusView.setTextColor(Design.TEXT_DIM)
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        statusView.setPadding(dp(14), dp(10), dp(14), dp(10))
        statusView.background = Design.surface(this, Design.SURFACE, Design.RADIUS_CARD, Design.STROKE)
        val statusParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        statusParams.bottomMargin = dp(16)
        root.addView(statusView, statusParams)

        root.addView(primary("اختار صورة أو فيديو أو أغنية") { pick(castRequest) })

        val linkRow = LinearLayout(this)
        linkRow.orientation = LinearLayout.HORIZONTAL
        linkRow.setPadding(0, dp(10), 0, 0)
        linkField = EditText(this)
        linkField.hint = "أو الصق لينك فيديو أو صورة"
        linkField.setSingleLine(true)
        linkField.setTextColor(Color.WHITE)
        linkField.setHintTextColor(Design.TEXT_DIM)
        linkField.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        linkField.setBackground(Design.surface(this, Design.SURFACE_HIGH, Design.RADIUS_CARD, Design.STROKE))
        linkField.setPadding(dp(14), dp(10), dp(14), dp(10))
        linkRow.addView(linkField, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val show = Button(this)
        show.text = "اعرض"
        show.isAllCaps = false
        show.stateListAnimator = null
        show.setTextColor(Design.TEXT)
        show.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        show.background = Design.surface(this, Design.SURFACE, Design.RADIUS_CARD, Design.STROKE)
        show.setOnClickListener { sendLink() }
        val showParams = LinearLayout.LayoutParams(dp(86), ViewGroup.LayoutParams.WRAP_CONTENT)
        showParams.marginStart = dp(8)
        linkRow.addView(show, showParams)
        root.addView(linkRow)

        root.addView(spacer(dp(18)))
        val hint = TextView(this)
        hint.text = "اللي بيشتغل على التلفزيون"
        hint.setTextColor(Design.TEXT_DIM)
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        hint.setPadding(dp(4), 0, dp(4), dp(8))
        root.addView(hint)

        root.addView(primary("اقفل اللي على شاشة MasCast") { stopCast() })
        root.addView(spacer(dp(10)))
        root.addView(primary("شاشة تانية على الشبكة (DLNA)") { pick(dlnaRequest) })

        root.addView(spacer(dp(18)))
        val note = TextView(this)
        note.text = "الفيديو والصوت بيتشغلوا على مشغل التلفزيون (VLC أو أي مشغل مثبت)، والصور بتظهر على شاشة MasCast."
        note.setTextColor(Design.TEXT_DIM)
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        note.setPadding(dp(4), 0, dp(4), 0)
        root.addView(note)

        val scroll = ScrollView(this)
        scroll.addView(root)
        setContentView(scroll)
    }

    private fun primary(label: String, onClick: () -> Unit): Button {
        val view = Button(this)
        view.text = label
        view.isAllCaps = false
        view.stateListAnimator = null
        view.setTextColor(Design.TEXT)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        view.background = Design.surface(this, Design.SURFACE, Design.RADIUS_CARD, Design.STROKE)
        view.setPadding(dp(10), dp(14), dp(10), dp(14))
        view.setOnClickListener { onClick() }
        view.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        return view
    }

    private fun spacer(height: Int): View {
        val view = View(this)
        view.layoutParams = LinearLayout.LayoutParams(1, height)
        return view
    }

    private fun status(text: String) {
        statusView.text = text
        statusView.setTextColor(
            when {
                text.startsWith("✓") -> Design.SUCCESS
                text.contains("مش") || text.contains("لازم") || text.contains("مفيش") -> Design.DANGER
                else -> Design.TEXT_DIM
            }
        )
    }

    // endregion

    // region finding the TV

    private fun findTv(then: (() -> Unit)? = null) {
        val saved = prefs.getString("host", "") ?: ""
        if (saved.isNotBlank()) {
            host = saved
            status("التلفزيون جاهز")
            then?.invoke()
            return
        }
        status("بدور على التلفزيون على الشبكة…")
        Finder.browse(this@MainActivity) { address, _ ->
            main.post {
                if (host.isBlank()) {
                    useTv(address)
                    then?.invoke()
                }
            }
        }
        worker.execute {
            Finder.sweep { address, _ ->
                main.post {
                    if (host.isBlank()) {
                        useTv(address)
                        then?.invoke()
                    }
                }
            }
        }
    }

    private fun useTv(address: String) {
        host = address
        prefs.edit().putString("host", address).apply()
        status("لقيت التلفزيون — جاهز للإرسال")
    }

    private val poll = object : Runnable {
        override fun run() {
            if (host.isNotBlank() && !busy) {
                val target = host
                worker.execute {
                    val state = CastSender.state(this@MainActivity, target)
                    main.post {
                        if (!busy && state?.optBoolean("active") == true) {
                            val title = state.optString("title")
                            if (title.isNotBlank()) status("على شاشة التلفزيون: " + ltr(title))
                        }
                    }
                }
            }
            main.postDelayed(this, 6000)
        }
    }

    // endregion

    // region sending

    private fun pick(request: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        startActivityForResult(intent, request)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            castRequest -> send(uri)
            dlnaRequest -> sendDlna(uri)
        }
    }

    private fun send(uri: android.net.Uri) {
        if (host.isBlank()) {
            findTv { send(uri) }
            return
        }
        val name = CastSender.nameOf(this, uri)
        val mime = contentResolver.getType(uri) ?: ""
        val kind = CastSender.kindOf(name, mime)
        busy = true
        status("ببعت " + ltr(name) + "…")
        val target = host
        worker.execute {
            val reply = CastSender.sendFile(this@MainActivity, target, uri, name, kind) { percent ->
                main.post { status("ببعت " + ltr(name) + " — " + percent + "%") }
            }
            main.post {
                busy = false
                report(reply, name, kind)
            }
        }
    }

    private fun sendLink() {
        val raw = Digits.latin(linkField.text.toString().trim())
        if (raw.isEmpty()) {
            status("الصق اللينك الأول")
            return
        }
        if (host.isBlank()) {
            findTv { sendLink() }
            return
        }
        val url = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://" + raw
        busy = true
        status("ببعت اللينك للتلفزيون…")
        val target = host
        worker.execute {
            val reply = CastSender.sendLink(this@MainActivity, target, url, "")
            main.post {
                busy = false
                report(reply, url.substringAfterLast('/').ifBlank { "اللينك" }, "video")
            }
        }
    }

    private fun report(reply: CastSender.Reply, name: String, kind: String) {
        when {
            reply.ok && reply.shown == "player" -> {
                CastNotification.show(this@MainActivity, name, host, kind)
                status("✓ بيتشغل على التلفزيون: " + ltr(name))
            }
            reply.ok && reply.shown == "screen" -> {
                CastNotification.show(this@MainActivity, name, host, kind)
                status("✓ بيتعرض على شاشة التلفزيون: " + ltr(name))
            }
            reply.ok && reply.shown == "background" ->
                status("وصل التلفزيون — هيتشغل أول ما MasCast يبقى على الشاشة")
            reply.ok && reply.shown == "none" ->
                status("وصل التلفزيون، بس مفيش مشغل عليه — ثبّت VLC على التلفزيون")
            reply.ok -> status("✓ اتبعت للتلفزيون: " + ltr(name))
            reply.trust ->
                status("أول مرة: التلفزيون بيسأل عن التليفون. افتح MasCast على التلفزيون واضغط «أسمح»، وبعدها ابعت تاني")
            reply.code == 413 -> status("الملف كبير أوي على التلفزيون")
            reply.code == 0 -> status("مش واصل للتلفزيون — اتأكد إن الاتنين على نفس الواي فاي")
            else -> status("التلفزيون رفض الطلب (" + reply.code + ")")
        }
    }

    private fun stopCast() {
        if (host.isBlank()) {
            status("مش لاقي التلفزيون")
            return
        }
        val target = host
        worker.execute {
            val reply = CastSender.control(this@MainActivity, target, "stop")
            main.post {
                CastNotification.clear(this@MainActivity)
                status(if (reply.ok) "قفلت شاشة MasCast على التلفزيون" else "التلفزيون مش مستجيب")
            }
        }
    }

    // endregion

    // region DLNA

    private fun sendDlna(uri: android.net.Uri) {
        busy = true
        status("بدور على شاشات DLNA على الشبكة…")
        val name = CastSender.nameOf(this, uri)
        val mime = contentResolver.getType(uri) ?: "video/mp4"
        val size = CastSender.sizeOf(this, uri)
        worker.execute {
            val renderers = Dlna.discover(4000)
            main.post {
                busy = false
                when {
                    renderers.isEmpty() -> status("مفيش شاشة DLNA على الشبكة")
                    renderers.size == 1 -> playDlna(renderers[0], uri, name, mime, size)
                    else -> AlertDialog.Builder(this@MainActivity)
                        .setTitle("اختار الشاشة")
                        .setItems(renderers.map { it.name }.toTypedArray()) { _, which ->
                            playDlna(renderers[which], uri, name, mime, size)
                        }
                        .setNegativeButton("إلغاء", null)
                        .show()
                }
            }
        }
    }

    private fun playDlna(renderer: Dlna.Renderer, uri: android.net.Uri, name: String, mime: String, size: Long) {
        busy = true
        status("ببعت لـ " + renderer.name + "…")
        worker.execute {
            val url = MediaServer.offer(this@MainActivity, uri, size, mime, name)
            val ok = if (url == null) false else Dlna.play(renderer, url, name, mime)
            main.post {
                busy = false
                status(if (ok) "✓ بيتعرض على: " + renderer.name else "الشاشة دي مش قادرة تشغيل الملف ده")
            }
        }
    }

    // endregion

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT < 33) return
        try {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 51)
            }
        } catch (t: Throwable) {
        }
    }

    private fun ltr(text: String): String = "\u2066" + text + "\u2069"

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
