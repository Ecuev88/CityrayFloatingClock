package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.widget.SeekBar

internal class DefaultMarkedSeekBar(
    context: Context,
    private val defaultProgress: Int,
    markerColor: Int
) : SeekBar(context) {
    private val density = resources.displayMetrics.density
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = markerColor }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val fraction = defaultProgress.coerceIn(0, max) / max.coerceAtLeast(1).toFloat()
        val directed = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) 1f - fraction else fraction
        val x = paddingLeft + (width - paddingLeft - paddingRight) * directed
        canvas.drawCircle(x, height / 2f + 14f * density, 2f * density, marker)
    }
}
