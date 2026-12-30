package com.mahmoudadel.masbrowser.mobile

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The PIN lock. It covers the whole browser, not one page, so nothing is readable behind it.
 * Four digits, keypad only, no keyboard to peek at.
 */
class PinGate(private val host: MainActivity) {

    private var overlay: View? = null
    private var buffer = ""
    private var firstPin = ""
    private var setupMode = false
    private var onDone: () -> Unit = {}
    private var dots: TextView? = null
    private var heading: TextView? = null

    fun isLocked(): Boolean = overlay != null

    fun lock() {
        if (overlay != null) return
        showUnlock {}
    }

    fun showUnlock(after: () -> Unit) {
        setupMode = false
        firstPin = ""
        onDone = after
        build("قفل المتصفح", "اكتب الرقم السري")
    }

    fun setup(after: () -> Unit) {
        setupMode = true
        firstPin = ""
        onDone = after
        build("رقم سري جديد", "اكتب ٤ أرقام")
    }

    fun dismiss() {
        val view = overlay ?: return
        val parent = view.parent as? ViewGroup
        parent?.removeView(view)
        overlay = null
        buffer = ""
        val callback = onDone
        onDone = {}
        callback()
    }

    private fun build(title: String, hint: String) {
        val view = overlay
        if (view != null) {
            val parent = view.parent as? ViewGroup
            parent?.removeView(view)
            overlay = null
        }

        val root = Ui.col(host)
        root.setBackgroundColor(Ui.BG)
        root.gravity = Gravity.CENTER
        root.setPadding(Ui.dp(host, 28), Ui.dp(host, 28), Ui.dp(host, 28), Ui.dp(host, 28))

        val logo = Ui.bold(Ui.text(host, "🔒", 34f, Ui.ACCENT))
        logo.gravity = Gravity.CENTER
        root.addView(logo)
        root.addView(Ui.gap(host, 14))

        heading = Ui.bold(Ui.text(host, title, 19f, Ui.TEXT))
        heading?.gravity = Gravity.CENTER
        root.addView(heading)
        root.addView(Ui.gap(host, 6))
        val subtitle = Ui.text(host, hint, 12.5f, Ui.TEXT_DIM)
        subtitle.gravity = Gravity.CENTER
        root.addView(subtitle)
        root.addView(Ui.gap(host, 20))

        dots = Ui.bold(Ui.text(host, "○○○○", 26f, Ui.TEXT))
        dots?.gravity = Gravity.CENTER
        dots?.letterSpacing = 0.3f
        root.addView(dots)
        root.addView(Ui.gap(host, 24))

        val pad = Ui.col(host)
        pad.gravity = Gravity.CENTER
        val keys = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("⌫", "0", "✓")
        )
        for (rowKeys in keys) {
            val row = Ui.row(host, Gravity.CENTER)
            for (key in rowKeys) {
                val button = Ui.medium(Ui.text(host, key, 20f, Ui.TEXT))
                button.gravity = Gravity.CENTER
                val size = Ui.dp(host, 66)
                val params = LinearLayout.LayoutParams(size, size)
                params.setMargins(Ui.dp(host, 7), Ui.dp(host, 7), Ui.dp(host, 7), Ui.dp(host, 7))
                Ui.tappable(button, host, Ui.SURFACE, 999)
                button.layoutParams = params
                button.setOnClickListener { onKey(key) }
                row.addView(button)
            }
            pad.addView(row)
        }
        root.addView(pad)

        if (!setupMode && host.store.pinSet()) {
            root.addView(Ui.gap(host, 18))
            val forgot = Ui.text(host, "نسيت الرقم؟ امسح بيانات المتصفح من إعدادات الجهاز", 11f, Ui.TEXT_DIM)
            forgot.gravity = Gravity.CENTER
            root.addView(forgot)
        }

        val frame = FrameLayout(host)
        frame.setBackgroundColor(Ui.BG)
        frame.addView(
            root,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        host.root.addView(
            frame,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        overlay = frame
        updateDots()
    }

    private fun updateDots() {
        val filled = buffer.length.coerceAtMost(4)
        val text = StringBuilder()
        for (i in 0 until 4) text.append(if (i < filled) "●" else "○")
        dots?.text = text.toString()
    }

    private fun onKey(key: String) {
        when (key) {
            "⌫" -> {
                if (buffer.isNotEmpty()) buffer = buffer.dropLast(1)
                updateDots()
            }
            "✓" -> submit()
            else -> {
                if (buffer.length < 4) buffer += key
                updateDots()
                if (buffer.length == 4) submit()
            }
        }
    }

    private fun submit() {
        if (buffer.length < 4) {
            host.toast("الرقم ٤ أرقام")
            return
        }
        if (setupMode) {
            if (firstPin.isEmpty()) {
                firstPin = buffer
                buffer = ""
                heading?.text = "أكد الرقم"
                updateDots()
            } else if (firstPin == buffer) {
                host.store.setPin(buffer)
                host.toast("الرقم السري اتحفظ")
                setupMode = false
                firstPin = ""
                dismiss()
            } else {
                firstPin = ""
                buffer = ""
                heading?.text = "الرقمين مش زي بعض، من الأول"
                updateDots()
            }
            return
        }
        if (host.store.checkPin(buffer)) {
            dismiss()
        } else {
            buffer = ""
            updateDots()
            host.toast("الرقم غلط")
        }
    }
}
