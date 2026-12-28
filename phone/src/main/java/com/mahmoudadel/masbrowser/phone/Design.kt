package com.mahmoudadel.masbrowser.phone

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.widget.TextView

/**
 * One visual identity for Mas Browser and Mas Mirror: near-black blue canvas, layered
 * surfaces with a hairline stroke, one blue accent, amber for what needs a look.
 */
object Design {
    var night = true
        private set

    var BG = 0xFF0A0E14.toInt()
        private set
    var SURFACE = 0xFF131A24.toInt()
        private set
    var SURFACE_HIGH = 0xFF1B2532.toInt()
        private set
    var STROKE = 0xFF24303F.toInt()
        private set
    var TEXT = 0xFFEEF3F9.toInt()
        private set
    var TEXT_DIM = 0xFF93A1B5.toInt()
        private set
    var ACCENT = 0xFF4DA3FF.toInt()
        private set
    var ACCENT_DEEP = 0xFF2F6FEB.toInt()
        private set
    var AMBER = 0xFFFFB020.toInt()
        private set
    var DANGER = 0xFFFF5A5F.toInt()
        private set
    var SUCCESS = 0xFF35C07F.toInt()
        private set

    /** Two palettes: the dark one for night viewing, a light one for a bright room. */
    fun applyTheme(nightMode: Boolean) {
        night = nightMode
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

    fun hex(color: Int): String = String.format(java.util.Locale.US, "#%06X", 0xFFFFFF and color)

    const val RADIUS_CARD = 16
    const val RADIUS_PILL = 999

    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    fun surface(context: Context, fill: Int, radiusDp: Int = RADIUS_CARD, stroke: Int = STROKE): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(fill)
            setStroke(dp(context, 1).coerceAtLeast(1), stroke)
        }

    fun text(context: Context, value: String, sizeSp: Float, color: Int = TEXT): TextView = TextView(context).apply {
        text = value
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    }

    /** The focus treatment: accent ring plus a lifted surface, obvious from a sofa. */
    fun focusable(view: View, context: Context, normalFill: Int, focusedFill: Int = SURFACE_HIGH, radiusDp: Int = RADIUS_CARD) {
        view.isFocusable = true
        view.background = surface(context, normalFill, radiusDp)
        view.setOnFocusChangeListener { v, hasFocus ->
            v.background = if (hasFocus) surface(context, focusedFill, radiusDp, ACCENT) else surface(context, normalFill, radiusDp)
            v.scaleX = if (hasFocus) 1.02f else 1f
            v.scaleY = if (hasFocus) 1.02f else 1f
        }
    }
}
