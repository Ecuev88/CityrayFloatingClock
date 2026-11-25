package ru.ecuev.cityrayfloatingclock

internal data class ClockTapArea(val left: Int, val top: Int, val width: Int, val height: Int) {
    val right get() = left + width
    val bottom get() = top + height

    fun stopAt(targets: List<ClockTapArea>): ClockTapArea? {
        var limit = bottom
        for (target in targets) {
            if (target.left < right && target.right > left && target.bottom > top) {
                limit = minOf(limit, target.top)
            }
        }
        return if (limit > top) copy(height = limit - top) else null
    }

    companion object {
        const val HEIGHT = "clockTapHeightPx"
        const val SIDE = "clockTapSidePx"
        const val SHOW_BORDER = "clockTapShowBorder"
        const val DEFAULT_HEIGHT = 72
        const val DEFAULT_SIDE = 12
        const val MAX_HEIGHT = 200
        const val MAX_SIDE = 80

        fun extensions(
            anchors: List<ClockTapArea>, frame: ClockTapArea, height: Int, side: Int
        ): List<ClockTapArea?> = anchors.map { anchor ->
            var minX = frame.left
            var maxX = frame.right
            for (neighbor in anchors) {
                // Both targets use the same boundary when their expansion reaches the gap.
                if (neighbor.right <= anchor.left) {
                    val middle = neighbor.right + (anchor.left - neighbor.right) / 2
                    minX = maxOf(minX, middle)
                }
                if (neighbor.left >= anchor.right) {
                    val middle = anchor.right + (neighbor.left - anchor.right) / 2
                    maxX = minOf(maxX, middle)
                }
            }
            below(anchor, minX, maxX, frame.top, frame.bottom, height, side)
        }

        fun below(
            anchor: ClockTapArea, minX: Int, maxX: Int, minY: Int, maxY: Int, height: Int, side: Int
        ): ClockTapArea? {
            val left = maxOf(anchor.left - side, minX)
            val right = minOf(anchor.right + side, maxX)
            val top = maxOf(anchor.bottom, minY)
            val bottom = minOf(top + height, maxY)
            return if (right > left && bottom > top) ClockTapArea(left, top, right - left, bottom - top)
            else null
        }
    }
}
