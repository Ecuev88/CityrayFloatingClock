package ru.ecuev.cityrayfloatingclock

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.Dialog
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.ContextThemeWrapper
import android.view.WindowManager.LayoutParams

internal class AppDialogs(private val host: Context) {
    private val palette = AppPalette.read(host)
    private val theme = when (palette) {
        AppPalette.CITYRAY -> R.style.ClockDialog_CITYRAY
        AppPalette.GRAPHITE -> R.style.ClockDialog_GRAPHITE
        AppPalette.OCEAN -> R.style.ClockDialog_OCEAN
        AppPalette.FOREST -> R.style.ClockDialog_FOREST
        AppPalette.AMBER -> R.style.ClockDialog_AMBER
        AppPalette.VIOLET -> R.style.ClockDialog_VIOLET
        AppPalette.ROSE -> R.style.ClockDialog_ROSE
        AppPalette.COPPER -> R.style.ClockDialog_COPPER
        AppPalette.SLATE -> R.style.ClockDialog_SLATE
        AppPalette.LIME -> R.style.ClockDialog_LIME
        AppPalette.TEAL -> R.style.ClockDialog_TEAL
        AppPalette.RUBY -> R.style.ClockDialog_RUBY
    }
    val context = ContextThemeWrapper(host, theme)

    fun builder() = object : AlertDialog.Builder(host, theme) {
        override fun create(): AlertDialog = super.create().apply { fitToWindow() }
    }

    fun date(listener: DatePickerDialog.OnDateSetListener, year: Int, month: Int, day: Int) =
        DatePickerDialog(host, theme, listener, year, month, day).apply { fitToWindow() }

    private fun Dialog.fitToWindow() {
        window?.let { dialogWindow ->
            // Install the floating decor before overriding the width from its theme.
            dialogWindow.decorView
            dialogWindow.setBackgroundDrawable(ColorDrawable(palette.surface))
            dialogWindow.setLayout(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
    }
}
