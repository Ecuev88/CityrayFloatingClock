package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.graphics.Paint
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

internal fun clockTextView(context: Context) = TextView(context).apply {
    includeFontPadding = false
    gravity = Gravity.CENTER_VERTICAL
    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    paintFlags = paintFlags or Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.FILTER_BITMAP_FLAG
}
