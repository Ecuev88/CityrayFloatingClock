package ru.ecuev.cityrayfloatingclock

import kotlin.math.ceil
import kotlin.math.sqrt

internal const val CLOCK_TAP_EXTENSION_PX = 40

internal data class ClockWidgetGeometry(val scale: Float, val tapExtension: Int) {
    fun leadingTapPadding(index: Int, stacked: Boolean): Int =
        if (!stacked || index == 0) tapExtension else 0

    fun scaleForMeasuredSize(width: Int, height: Int, maxWidth: Int, maxHeight: Int): Float {
        val ratio = minOf(maxWidth.toFloat() / width, maxHeight.toFloat() / height)
        // Font hinting, line metrics and integer padding can differ from the initial estimate.
        return if (ratio < 1f) scale * ratio * 0.98f else scale
    }

    companion object {
        fun fit(
            width: Int, height: Int, tapRows: Int, maxWidth: Int, maxHeight: Int, cellScale: Float
        ): ClockWidgetGeometry {
            // Allow for rounding individual bitmaps and gaps in the launcher.
            val usableWidth = (maxWidth - 4).coerceAtLeast(1)
            val usableHeight = (maxHeight - 4).coerceAtLeast(1)
            val widthScale = minOf(cellScale, usableWidth.toFloat() / width)
            val freeHeight = usableHeight - ceil(height * widthScale).toInt()
            // Balance the bottom tap extension with matching space above the visible content.
            // Stacked indicators also need space between them for individual targets.
            val paddingRows = tapRows + 1
            val tapExtension = minOf(CLOCK_TAP_EXTENSION_PX,
                maxOf(freeHeight, usableHeight / 4) / paddingRows)
            val inkHeight = (usableHeight - paddingRows * tapExtension).coerceAtLeast(1)
            val scale = minOf(widthScale, inkHeight.toFloat() / height)
            return ClockWidgetGeometry(scale, tapExtension)
        }

        // The default holder measures about 180 × 42 dp. Grow with either dimension
        // without letting a change in aspect ratio stretch the text or icons.
        fun cellScale(widthDp: Int, heightDp: Int): Float =
            sqrt(widthDp / 180f * (heightDp / 42f))
    }
}
