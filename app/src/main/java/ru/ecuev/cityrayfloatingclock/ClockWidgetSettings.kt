package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.graphics.Color

internal enum class WidgetDatePosition(val key: String, val label: String) {
    RIGHT("right", "Справа от времени"),
    BELOW("below", "Под временем, по центру");
}

internal data class ClockWidgetSettings(
    val showDate: Boolean,
    val position: WidgetDatePosition,
    val timeSize: Int,
    val dateSize: Int,
    val textColor: Int
) {
    companion object {
        const val SHOW_DATE = "widget.showDate"
        const val DATE_POSITION = "widget.datePosition"
        const val TIME_SIZE = "widget.timeSize"
        const val DATE_SIZE = "widget.dateSize"
        const val TEXT_COLOR = "widget.textColor"

        const val DEFAULT_TIME_SIZE = 42
        const val DEFAULT_DATE_SIZE = 18
        const val DEFAULT_TEXT_COLOR = Color.WHITE

        fun read(context: Context): ClockWidgetSettings {
            val position = Prefs.string(context, DATE_POSITION, WidgetDatePosition.RIGHT.key)
            return ClockWidgetSettings(
                Prefs.boolean(context, SHOW_DATE, true),
                WidgetDatePosition.entries.firstOrNull { it.key == position } ?: WidgetDatePosition.RIGHT,
                Prefs.integer(context, TIME_SIZE, DEFAULT_TIME_SIZE).coerceIn(16, 100),
                Prefs.integer(context, DATE_SIZE, DEFAULT_DATE_SIZE).coerceIn(10, 48),
                Prefs.integer(context, TEXT_COLOR, DEFAULT_TEXT_COLOR)
            )
        }
    }
}
