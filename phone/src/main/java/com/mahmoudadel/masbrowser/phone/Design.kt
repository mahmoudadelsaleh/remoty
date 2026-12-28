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
    val BG = 0xFF0A0E14.toInt()
    val SURFACE = 0xFF131A24.toInt()
    val SURFACE_HIGH = 0xFF1B2532.toInt()
    val STROKE = 0xFF24303F.toInt()
    val TEXT = 0xFFEEF3F9.toInt()
    val TEXT_DIM = 0xFF93A1B5.toInt()
    val ACCENT = 0xFF4DA3FF.toInt()
    val ACCENT_DEEP = 0xFF2F6FEB.toInt()
    val AMBER = 0xFFFFB020.toInt()
    val DANGER = 0xFFFF5A5F.toInt()
    val SUCCESS = 0xFF35C07F.toInt()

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
