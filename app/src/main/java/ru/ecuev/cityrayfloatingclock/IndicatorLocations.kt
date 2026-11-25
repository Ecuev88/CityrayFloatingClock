package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Point
import android.view.View
import kotlin.math.roundToInt

internal fun View.indicatorSize(): Point {
    val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    measure(unspecified, unspecified)
    return Point(measuredWidth, measuredHeight)
}

internal fun IndicatorPosition.Keys.isSaved(prefs: SharedPreferences) = prefs.contains(x) && prefs.contains(y)

internal fun IndicatorPosition.Keys.read(prefs: SharedPreferences, fallback: IndicatorPosition) =
    IndicatorPosition(prefs.getInt(x, fallback.x), prefs.getInt(y, fallback.y))

internal fun SharedPreferences.Editor.putPosition(keys: IndicatorPosition.Keys, position: IndicatorPosition) =
    putInt(keys.x, position.x).putInt(keys.y, position.y)

internal object IndicatorLocations {
    val keys = Indicator.entries.map { it.positionKeys } + JournalSymbol.entries.map { it.positionKeys }

    fun initial(
        context: Context, screen: Point, clock: ClockTapArea, badgeSizes: Map<JournalSymbol, Point>
    ): Map<IndicatorPosition.Keys, IndicatorPosition> {
        val prefs = Prefs.storage(context)
        val density = context.resources.displayMetrics.density
        val gap = (IndicatorPosition.INITIAL_GAP_DP * density).roundToInt()
        val icon = Indicator.iconSize(context)
        val spacing = Indicator.legacySpacing(context)
        val order = Indicator.legacyOrder(context)
        val enabled = order.filter { it.isEnabled(context) }
        val hasOldRow = prefs.contains(IndicatorPosition.LEGACY_X) || prefs.contains(IndicatorPosition.LEGACY_Y)
        val placedCount = if (hasOldRow) enabled.size.coerceAtLeast(1) else order.size

        val stacked = Prefs.boolean(context, JournalIndicators.STACKED, true)
        val before = Prefs.boolean(context, JournalIndicators.BEFORE_CLOCK, true)
        val badgeGap = (Prefs.integer(context, JournalIndicators.SPACING, 0)
            .coerceIn(0, JournalIndicators.MAX_SPACING) * density).roundToInt()
        val group = badgeSizes.values
        val badgeWidth = if (stacked) group.maxOf { it.x } else group.sumOf { it.x } + badgeGap
        val badgeHeight = if (stacked) group.sumOf { it.y } + badgeGap else group.maxOf { it.y }
        val badgeOrigin = IndicatorPosition.beside(clock, screen.x, screen.y, badgeWidth, badgeHeight,
            (5 * density).roundToInt(), preferLeft = before)

        val badgeRight = badgeOrigin.x + badgeWidth
        val badgeBottom = badgeOrigin.y + badgeHeight
        val left = minOf(clock.left, badgeOrigin.x)
        val top = minOf(clock.top, badgeOrigin.y)
        val clockWithBadges = ClockTapArea(left, top, maxOf(clock.right, badgeRight) - left,
            maxOf(clock.bottom, badgeBottom) - top)
        val rowWidth = placedCount * icon + (placedCount - 1) * spacing
        val beside = IndicatorPosition.beside(clockWithBadges, screen.x, screen.y, rowWidth, icon, gap)
        val start = IndicatorPosition(prefs.getInt(IndicatorPosition.LEGACY_X, beside.x),
            prefs.getInt(IndicatorPosition.LEGACY_Y, beside.y)).fit(screen.x, screen.y, rowWidth, icon)

        return buildMap {
            var badgeOffset = 0
            for (symbol in JournalSymbol.entries) {
                val size = badgeSizes.getValue(symbol)
                val x = if (stacked) badgeOrigin.x else badgeOrigin.x + badgeOffset
                val y = if (stacked) badgeOrigin.y + badgeOffset else badgeOrigin.y
                put(symbol.positionKeys, IndicatorPosition(x, y).fit(screen.x, screen.y, size.x, size.y))
                badgeOffset += (if (stacked) size.y else size.x) + badgeGap
            }
            val ordered = if (hasOldRow) enabled + order.filterNot(enabled::contains) else order
            val step = icon + spacing
            val firstRowCapacity = ((screen.x - start.x + spacing) / step).coerceAtLeast(1)
            val fullRowCapacity = ((screen.x + spacing) / step).coerceAtLeast(1)
            val rowStep = if (start.y + step + icon <= screen.y) step else -step
            for ((index, indicator) in ordered.withIndex()) {
                val position = if (index < firstRowCapacity) IndicatorPosition(start.x + index * step, start.y) else {
                    val extra = index - firstRowCapacity
                    IndicatorPosition(extra % fullRowCapacity * step, start.y + (1 + extra / fullRowCapacity) * rowStep)
                }
                put(indicator.positionKeys, position.fit(screen.x, screen.y, icon, icon))
            }
        }
    }
}
