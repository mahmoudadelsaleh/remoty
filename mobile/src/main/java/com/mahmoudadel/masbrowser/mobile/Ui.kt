package com.mahmoudadel.masbrowser.mobile

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The Mas Browser visual identity: near-black blue canvas, layered surfaces with a hairline
 * stroke, one blue accent, amber for what needs a look. Same family as the TV and remote apps.
 */
object Ui {
    var dark = true
        private set

    var BG = 0xFF0A0E14.toInt()
    var SURFACE = 0xFF131A24.toInt()
    var SURFACE_HIGH = 0xFF1B2532.toInt()
    var STROKE = 0xFF24303F.toInt()
    var TEXT = 0xFFEEF3F9.toInt()
    var TEXT_DIM = 0xFF93A1B5.toInt()
    var ACCENT = 0xFF4DA3FF.toInt()
    var ACCENT_DEEP = 0xFF2F6FEB.toInt()
    var AMBER = 0xFFFFB020.toInt()
    var DANGER = 0xFFFF5A5F.toInt()
    var SUCCESS = 0xFF35C07F.toInt()

    fun applyTheme(nightMode: Boolean) {
        dark = nightMode
        if (nightMode) {
            BG = 0xFF0A0E14.toInt()
            SURFACE = 0xFF131A24.toInt()
            SURFACE_HIGH = 0xFF1B2532.toInt()
            STROKE = 0xFF24303F.toInt()
            TEXT = 0xFFEEF3F9.toInt()
            TEXT_DIM = 0xFF93A1B5.toInt()
            ACCENT = 0xFF4DA3FF.toInt()
            ACCENT_DEEP = 0xFF2F6FEB.toInt()
            AMBER = 0xFFFFB020.toInt()
            DANGER = 0xFFFF5A5F.toInt()
            SUCCESS = 0xFF35C07F.toInt()
        } else {
            BG = 0xFFF2F5F9.toInt()
            SURFACE = 0xFFFFFFFF.toInt()
            SURFACE_HIGH = 0xFFE9EEF5.toInt()
            STROKE = 0xFFCFD8E3.toInt()
            TEXT = 0xFF0F1720.toInt()
            TEXT_DIM = 0xFF5A6B7C.toInt()
            ACCENT = 0xFF2F6FEB.toInt()
            ACCENT_DEEP = 0xFF2F6FEB.toInt()
            AMBER = 0xFF9A5B00.toInt()
            DANGER = 0xFFC62828.toInt()
            SUCCESS = 0xFF15805A.toInt()
        }
    }

    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    fun surface(
        context: Context,
        fill: Int,
        radiusDp: Int = 16,
        stroke: Int = STROKE
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(context, radiusDp).toFloat()
        setColor(fill)
        setStroke(dp(context, 1).coerceAtLeast(1), stroke)
    }

    fun round(context: Context, fill: Int, radiusDp: Int = 999): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(fill)
        }

    fun tappable(view: View, context: Context, base: Int, radiusDp: Int = 16, stroke: Int = STROKE) {
        val bg = surface(context, base, radiusDp, stroke)
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(0xFFFFFFFF.toInt())
        }
        view.background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, mask)
    }

    fun text(context: Context, value: String, sizeSp: Float, color: Int = TEXT): TextView =
        TextView(context).apply {
            text = value
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            includeFontPadding = false
        }

    fun medium(t: TextView): TextView {
        t.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        return t
    }

    fun bold(t: TextView): TextView {
        t.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        return t
    }

    fun mono(t: TextView): TextView {
        t.typeface = Typeface.create("monospace", Typeface.NORMAL)
        return t
    }

    /** A round glyph button used for the browser chrome. */
    fun icon(
        context: Context,
        glyph: String,
        sizeDp: Int = 38,
        color: Int = TEXT,
        onTap: () -> Unit
    ): TextView {
        val size = dp(context, sizeDp)
        val v = text(context, glyph, 17f, color)
        v.gravity = Gravity.CENTER
        v.layoutParams = LinearLayout.LayoutParams(size, size)
        tappable(v, context, SURFACE, 999)
        v.setOnClickListener { onTap() }
        return v
    }

    fun pill(
        context: Context,
        label: String,
        sizeSp: Float = 13f,
        bg: Int = SURFACE,
        fg: Int = TEXT,
        stroke: Int = STROKE,
        onTap: () -> Unit
    ): TextView {
        val v = medium(text(context, label, sizeSp, fg))
        v.gravity = Gravity.CENTER
        v.setPadding(dp(context, 14), dp(context, 9), dp(context, 14), dp(context, 9))
        tappable(v, context, bg, 999, stroke)
        v.setOnClickListener { onTap() }
        return v
    }

    fun hline(context: Context, color: Int = STROKE): View = View(context).apply {
        setBackgroundColor(color)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(context, 1).coerceAtLeast(1)
        )
    }

    fun gap(context: Context, sizeDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(context, sizeDp), dp(context, sizeDp))
    }

    fun row(context: Context, gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            this.gravity = gravity
        }

    fun col(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }
}
