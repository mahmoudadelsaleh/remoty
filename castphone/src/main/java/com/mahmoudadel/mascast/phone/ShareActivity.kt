package com.mahmoudadel.mascast.phone

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/**
 * The phone's share sheet target: pick a photo, a video or a song in any app, choose «إرسال
 * للشاشة», and it lands on the TV. The app itself never has to be opened, and the TV is found
 * on the network the same way the remote finds it.
 */
class ShareActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var statusView: TextView
    private lateinit var actions: LinearLayout
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var stream: Uri? = null
    private var text: String = ""
    private var host: String = ""
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("masbrowser_remote", MODE_PRIVATE)
        buildUi()
        readIntent()
        host = prefs.getString("cast_host", "") ?: ""
        when {
            stream == null && text.isBlank() -> status("مفيش حاجة أرسلها")
            host.isNotBlank() -> send()
            else -> find()
        }
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun readIntent() {
        val incoming = intent ?: return
        if (incoming.action != Intent.ACTION_SEND) return
        stream = if (Build.VERSION.SDK_INT >= 33) {
            incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            incoming.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        text = incoming.getStringExtra(Intent.EXTRA_TEXT)?.trim() ?: ""
    }

    private fun buildUi() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.gravity = Gravity.CENTER
        root.setBackgroundColor(0xF20A0E14.toInt())
        root.setPadding(dp(22), dp(22), dp(22), dp(22))

        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(22), dp(20), dp(22), dp(18))
        card.background = Design.surface(this, Design.SURFACE, Design.RADIUS_CARD, Design.STROKE)

        val mark = TextView(this)
        mark.text = "إرسال للشاشة"
        mark.setTextColor(Design.TEXT)
        mark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        card.addView(mark)

        statusView = TextView(this)
        statusView.text = "بجهز…"
        statusView.setTextColor(Design.TEXT_DIM)
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        statusView.setPadding(0, dp(10), 0, dp(4))
        card.addView(statusView)

        actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.setPadding(0, dp(12), 0, 0)
        actions.visibility = View.GONE
        actions.addView(action("جرّب تاني") { if (!busy) send() })
        actions.addView(action("قفل") { finish() })
        card.addView(actions)

        root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)
    }

    private fun action(label: String, onClick: () -> Unit): TextView {
        val view = TextView(this)
        view.text = label
        view.setTextColor(Design.TEXT)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        view.gravity = Gravity.CENTER
        view.isClickable = true
        view.setPadding(dp(18), dp(12), dp(18), dp(12))
        view.background = Design.surface(this, Design.SURFACE_HIGH, Design.RADIUS_CARD, Design.STROKE)
        view.setOnClickListener { onClick() }
        val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        params.marginEnd = dp(8)
        view.layoutParams = params
        return view
    }

    private fun status(text: String) {
        statusView.text = text
        statusView.setTextColor(
            when {
                text.startsWith("✓") -> Design.SUCCESS
                text.contains("مش") || text.contains("لازم") -> Design.DANGER
                else -> Design.TEXT_DIM
            }
        )
    }

    private fun find() {
        status("بدور على التلفزيون على نفس الشبكة…")
        worker.execute {
            var found = ""
            Finder.browse(this@ShareActivity) { address, _ -> if (found.isEmpty()) found = address }
            Finder.sweep { address, _ -> if (found.isEmpty()) found = address }
            val deadline = System.currentTimeMillis() + 7000
            while (found.isEmpty() && System.currentTimeMillis() < deadline) {
                try { Thread.sleep(200) } catch (t: Throwable) { break }
            }
            main.post {
                if (found.isNotEmpty()) {
                    host = found
                    prefs.edit().putString("cast_host", found).apply()
                    send()
                } else {
                    dlnaFallback()
                }
            }
        }
    }

    /** No Mas Browser screen answered, so a plain DLNA screen on the network gets a turn. */
    private fun dlnaFallback() {
        status("مفيش Mas Browser — بدور على شاشة DLNA…")
        worker.execute {
            val renderers = Dlna.discover(4000)
            main.post {
                when {
                    renderers.isEmpty() -> {
                        status("مفيش شاشة على الشبكة — اتأكد إن التلفزيون والتليفون على نفس الواي فاي")
                        actions.visibility = View.VISIBLE
                    }
                    renderers.size == 1 -> playDlna(renderers[0])
                    else -> showRenderers(renderers)
                }
            }
        }
    }

    private fun showRenderers(renderers: List<Dlna.Renderer>) {
        status("اختار الشاشة:")
        actions.removeAllViews()
        for (renderer in renderers.take(3)) {
            actions.addView(action(renderer.name) { playDlna(renderer) })
        }
        actions.addView(action("قفل") { finish() })
        actions.visibility = View.VISIBLE
    }

    private fun playDlna(renderer: Dlna.Renderer) {
        if (busy) return
        busy = true
        status("ببعت لـ " + renderer.name + "…")
        val local = stream
        val link = text
        worker.execute {
            var ok = false
            if (local != null) {
                val name = CastSender.nameOf(this@ShareActivity, local)
                val mime = contentResolver.getType(local) ?: "video/mp4"
                val size = CastSender.sizeOf(this@ShareActivity, local)
                val url = MediaServer.offer(this@ShareActivity, local, size, mime, name)
                if (url != null) ok = Dlna.play(renderer, url, name, mime)
            } else if (link.isNotBlank()) {
                ok = Dlna.play(renderer, link, "رابط", "video/mp4")
            }
            main.post {
                busy = false
                if (ok) {
                    status("✓ بيتعرض على: " + renderer.name)
                    main.postDelayed({ finish() }, 1000)
                } else {
                    status("الشاشة دي مش قادرة تشغل الملف ده")
                    actions.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun send() {
        if (busy) return
        if (host.isBlank()) {
            find()
            return
        }
        val link = text
        val local = stream
        if (local == null && link.isNotBlank()) {
            status("ببعت اللينك للتلفزيون…")
            busy = true
            worker.execute {
                val reply = CastSender.sendLink(this@ShareActivity, host, link, "")
                main.post { busy = false; done(reply, link.take(40)) }
            }
            return
        }
        if (local == null) {
            status("مفيش حاجة أرسلها")
            return
        }
        val name = CastSender.nameOf(this@ShareActivity, local)
        val mime = contentResolver.getType(local) ?: ""
        val kind = CastSender.kindOf(name, mime)
        busy = true
        status("ببعت " + name + "…")
        worker.execute {
            val reply = CastSender.sendFile(this@ShareActivity, host, local, name, kind) { percent ->
                main.post { status("ببعت " + name + " — " + percent + "%") }
            }
            main.post { busy = false; done(reply, name) }
        }
    }

    private fun done(reply: CastSender.Reply, name: String) {
        when {
            reply.ok -> {
                CastNotification.show(this@ShareActivity, name, host, CastSender.kindOf(name, ""))
                status("✓ بيتعرض على التلفزيون: " + name)
                Toast.makeText(this, "اتعرض على التلفزيون", Toast.LENGTH_SHORT).show()
                main.postDelayed({ finish() }, 900)
            }
            reply.trust -> {
                status("أول مرة: التلفزيون بيسأل عن التليفون. افتح تطبيق التلفزيون واضغط «أسمح»، وبعدها جرّب تاني")
                actions.visibility = View.VISIBLE
            }
            reply.code == 413 -> {
                status("الملف كبير أوي على التلفزيون")
                actions.visibility = View.VISIBLE
            }
            reply.code == 0 -> {
                status("مش واصل للتلفزيون — اتأكد إن الاتنين على نفس الواي فاي")
                actions.visibility = View.VISIBLE
            }
            else -> {
                status("التلفزيون رفض الطلب (" + reply.code + ")")
                actions.visibility = View.VISIBLE
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
