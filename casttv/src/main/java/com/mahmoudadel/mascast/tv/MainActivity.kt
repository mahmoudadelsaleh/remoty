package com.mahmoudadel.mascast.tv

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The whole TV side: it says whether receiving is on, remembers the phones that were allowed,
 * and asks once about a phone it has never seen. Everything else happens with no screen at all.
 */
class MainActivity : Activity() {

    private lateinit var root: FrameLayout
    private lateinit var statusView: TextView
    private lateinit var list: LinearLayout
    private lateinit var dialog: View?
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var awake = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        CastHub.start(this)
        fill()
    }

    override fun onResume() {
        super.onResume()
        awake = true
        CastHub.screen = this
        CastHub.awake = true
        fill()
    }

    override fun onPause() {
        awake = false
        CastHub.awake = false
        if (CastHub.screen === this) CastHub.screen = null
        super.onPause()
    }

    fun postStatus(text: String) {
        runOnUiThread { statusView.text = text }
    }

    /** Called by the receiving service when a phone it has never seen asks to send. */
    fun askDeviceNow(deviceId: String, deviceName: String): Boolean {
        val latch = CountDownLatch(1)
        val allowed = AtomicBoolean(false)
        askDevice(deviceName) { verdict ->
            if (verdict == "allow") {
                Cast.trust(this, deviceId, deviceName)
                allowed.set(true)
            } else if (verdict == "deny") {
                Cast.block(this, deviceId)
            }
            latch.countDown()
        }
        try { latch.await(42, TimeUnit.SECONDS) } catch (t: Throwable) {}
        if (allowed.get()) postStatus("اتسجل موبايل: " + deviceName)
        runOnUiThread { fill() }
        return allowed.get()
    }

    private fun buildUi() {
        root = FrameLayout(this)
        root.setBackgroundColor(Design.BG)

        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(dp(72), dp(44), dp(72), dp(24))

        val title = TextView(this)
        title.text = "MasCast"
        title.setTextColor(Design.TEXT)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f)
        column.addView(title)

        val sub = TextView(this)
        sub.text = "استقبال من الموبايل على نفس الواي فاي"
        sub.setTextColor(Design.TEXT_DIM)
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        sub.setPadding(0, dp(6), 0, dp(16))
        column.addView(sub)

        statusView = TextView(this)
        statusView.text = if (Cast.enabled(this)) "بيستقبل من الموبايل" else "الاستقبال مقفول"
        statusView.setTextColor(if (Cast.enabled(this)) Design.SUCCESS else Design.DANGER)
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        statusView.setPadding(0, 0, 0, dp(18))
        column.addView(statusView)

        val scroll = ScrollView(this)
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        scroll.addView(list)
        column.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)
    }

    private fun fill() {
        list.removeAllViews()
        row(
            if (Cast.enabled(this)) "الاستقبال: شغال" else "الاستقبال: مقفول",
            if (Cast.enabled(this)) "اضغط لو عايز تقفله" else "اضغط لو عايز تشغله"
        ) {
            Cast.setEnabled(this, !Cast.enabled(this))
            if (Cast.enabled(this)) CastHub.start(this) else CastHub.stop(this)
            statusView.text = if (Cast.enabled(this)) "بيستقبل من الموبايل" else "الاستقبال مقفول"
            statusView.setTextColor(if (Cast.enabled(this)) Design.SUCCESS else Design.DANGER)
            fill()
        }

        val canTakeover = Settings.canDrawOverlays(this)
        row(
            if (canTakeover) "ياخد الشاشة فورًا: مسموح" else "خلي اللي يتبعت ياخد الشاشة فورًا",
            if (canTakeover) "أي حاجة تتبعت بتظهر لوحدها حتى والتلفزيون في تطبيق تاني"
            else "محتاج إذن «العرض فوق التطبيقات»"
        ) {
            if (!canTakeover) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
                } catch (t: Throwable) {
                    try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (e: Throwable) {}
                }
            }
        }

        val phones = Cast.trusted(this)
        val heading = TextView(this)
        heading.text = if (phones.isEmpty()) "مفيش موبايلات موثوقة بعد" else "الموبايلات الموثوقة"
        heading.setTextColor(Design.TEXT_DIM)
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        heading.setPadding(0, dp(14), 0, dp(8))
        list.addView(heading)

        if (phones.isEmpty()) {
            row("أول ما تبعت من الموبايل", "هيظهر سؤال هنا: أسمح ولا أرفض") { }
        } else {
            for (phone in phones) {
                row(phone.second, "اضغط لو عايز تمسحه من الموثوقين") {
                    Cast.untrust(this, phone.first)
                    fill()
                }
            }
        }

        row("المشغل على التلفزيون", "الفيديو والصوت بيتشغلوا على VLC أو أي مشغل مثبت — التطبيق مش شايل مشغل") { }
    }

    private fun row(label: String, sub: String, onClick: () -> Unit) {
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
        list.addView(item, params)
    }

    /** Asks on the TV about a phone that has never sent before. One answer, then the card closes. */
    private fun askDevice(deviceName: String, onAnswer: (String) -> Unit) {
        val done = AtomicBoolean(false)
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
            val allow = chip("أسمح", Design.SUCCESS) { finish("allow") }
            actions.addView(allow)
            actions.addView(chip("أرفض", Design.DANGER) { finish("deny") })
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

    private fun chip(label: String, color: Int, onClick: () -> Unit): TextView {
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

    private fun closeDialog() {
        val view = dialog ?: return
        root.removeView(view)
        dialog = null
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
