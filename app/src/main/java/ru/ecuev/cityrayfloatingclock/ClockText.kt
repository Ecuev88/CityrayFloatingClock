package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.graphics.Paint
import android.graphics.Canvas
import android.view.Gravity
import android.view.View
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class ClockText(val time: String, val date: String, val weekday: String) {
    companion object {
        private val locale = Locale("ru", "RU")

        fun read(now: Date = Date()) = ClockText(
            SimpleDateFormat("HH:mm", locale).format(now),
            SimpleDateFormat("dd MMMM yyyy", locale).format(now),
            SimpleDateFormat("EEEE", locale).format(now).replaceFirstChar { it.titlecase(locale) }
        )
    }
}

internal fun clockTextView(context: Context): TextView = ClockShadowTextView(context).apply {
    includeFontPadding = false
    gravity = Gravity.CENTER_VERTICAL
    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    paintFlags = paintFlags or Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.FILTER_BITMAP_FLAG
}

internal const val SHADOW_WIDTH = "shadowWidth"

internal fun TextView.applyClockShadow(radius: Float, dx: Float, dy: Float, color: Int, width: Float) {
    if (this is ClockShadowTextView) setClockShadow(radius, dx, dy, color, width)
    else setShadowLayer(radius, dx, dy, color)
}

/** Optional spread pass: text glyphs stay unchanged; width=0 preserves the old rendering. */
internal class ClockShadowTextView(context: Context) : TextView(context) {
    private var spread = 0f
    private var blur = 0f
    private var shiftX = 0f
    private var shiftY = 0f
    private var tint = 0
    fun setClockShadow(radius: Float, dx: Float, dy: Float, color: Int, width: Float) {
        val next = width.coerceIn(0f, 24f)
        if (spread == next && blur == radius && shiftX == dx && shiftY == dy && tint == color) return
        val changedWidth = spread != next
        spread = next; blur = radius; shiftX = dx; shiftY = dy; tint = color
        if (changedWidth) {
            val pad = kotlin.math.ceil(spread).toInt()
            setPadding(pad, pad, pad, pad)
        }
        if (spread == 0f) setShadowLayer(radius, dx, dy, color)
        else setShadowLayer(0f, 0f, 0f, 0)
        invalidate()
    }
    override fun onDraw(canvas: Canvas) {
        val content = layout
        if (spread > 0f && content != null && android.graphics.Color.alpha(tint) > 0) {
            val ink = content.paint
            val oldColor = ink.color
            val oldStyle = ink.style
            val oldWidth = ink.strokeWidth
            val oldJoin = ink.strokeJoin
            val save = canvas.save()
            try {
                canvas.translate(compoundPaddingLeft.toFloat()+shiftX, totalPaddingTop.toFloat()+shiftY)
                ink.color = tint
                ink.style = Paint.Style.FILL_AND_STROKE
                ink.strokeJoin = Paint.Join.ROUND
                ink.strokeWidth = 2f * spread
                if (blur > 0f) ink.setShadowLayer(blur, 0f, 0f, tint)
                content.draw(canvas)
            } finally {
                ink.clearShadowLayer()
                ink.color = oldColor; ink.style = oldStyle; ink.strokeWidth = oldWidth; ink.strokeJoin = oldJoin
                canvas.restoreToCount(save)
            }
        }
        super.onDraw(canvas)
    }
}
