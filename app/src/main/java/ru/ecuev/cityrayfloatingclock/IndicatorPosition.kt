package ru.ecuev.cityrayfloatingclock

internal data class IndicatorPosition(val x: Int, val y: Int) {
    fun fit(screenWidth: Int, screenHeight: Int, width: Int, height: Int) =
        IndicatorPosition(x.coerceIn(0, (screenWidth - width).coerceAtLeast(0)),
            y.coerceIn(0, (screenHeight - height).coerceAtLeast(0)))

    fun alignVertically(clockY: Int, clockHeight: Int, height: Int, screenHeight: Int) =
        copy(y = (clockY + (clockHeight - height) / 2)
            .coerceIn(0, (screenHeight - height).coerceAtLeast(0)))

    data class Keys(private val prefix: String) {
        val x get() = "$prefix.x"
        val y get() = "$prefix.y"
    }

    companion object {
        const val LEGACY_X = "indicatorX"
        const val LEGACY_Y = "indicatorY"
        const val INITIAL_GAP_DP = 10

        fun beside(
            clock: ClockTapArea, screenWidth: Int, screenHeight: Int, width: Int, height: Int, gap: Int,
            preferLeft: Boolean = false
        ): IndicatorPosition {
            val centeredY = clock.top + (clock.height - height) / 2
            val position = when {
                preferLeft && clock.left - gap - width >= 0 ->
                    IndicatorPosition(clock.left - gap - width, centeredY)
                !preferLeft && clock.right + gap + width <= screenWidth ->
                    IndicatorPosition(clock.right + gap, centeredY)
                clock.left - gap - width >= 0 ->
                    IndicatorPosition(clock.left - gap - width, centeredY)
                clock.bottom + gap + height <= screenHeight ->
                    IndicatorPosition(clock.left, clock.bottom + gap)
                else -> IndicatorPosition(clock.left, clock.top - gap - height)
            }
            return position.fit(screenWidth, screenHeight, width, height)
        }
    }
}
