package ru.ecuev.cityrayfloatingclock

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors

internal data class ClockColors(val time: Int, val date: Int, val shadow: Int) {
    companion object {
        fun wallpaperPolarity(background: Int): Boolean =
            ColorLuminance.preferDarkText(Color.luminance(background), null)

        fun forBackground(context: Context, background: Int?): ClockColors {
            if (background == null) {
                return ClockColors(
                    Prefs.integer(context, "timeColor", Color.WHITE),
                    Prefs.integer(context, "dateColor", 0xFFD0D6DC.toInt()),
                    Prefs.integer(context, "shadowColor", 0x99000000.toInt())
                )
            }

            return forPolarity(wallpaperPolarity(background))
        }

        fun forPolarity(darkText: Boolean): ClockColors =
            if (darkText) {
                ClockColors(Color.BLACK, Color.BLACK, 0xA6FFFFFF.toInt())
            } else {
                ClockColors(Color.WHITE, Color.WHITE, 0xA6000000.toInt())
            }
    }
}

internal fun adaptiveIndicatorColor(color: Int, darkText: Boolean?): Int {
    if (darkText == null) return color
    val rgb = color and 0x00FFFFFF
    if (rgb != 0 && rgb != 0x00FFFFFF) return color
    return (color and 0xFF000000.toInt()) or (if (darkText) 0 else 0x00FFFFFF)
}

/** Observes the primary color that Android reports for the system wallpaper. Main-thread owned. */
internal class WallpaperContrast(
    private val context: Context,
    private val onChange: () -> Unit
) {
    var background: Int? = null
        private set

    private val handler = Handler(Looper.getMainLooper())
    private var observation: Observation? = null

    fun setEnabled(enabled: Boolean) {
        if (Build.VERSION.SDK_INT < 27) return
        val current = observation
        if (!enabled) {
            observation = null
            current?.close()
            publish(null)
        } else if (current == null) {
            observation = Observation(WallpaperManager.getInstance(context))
            observation?.open()
        }
    }

    fun refresh() {
        if (Build.VERSION.SDK_INT >= 27) observation?.refresh()
    }

    private fun publish(color: Int?) {
        if (background == color) return
        background = color
        onChange()
    }

    @android.annotation.TargetApi(27)
    private inner class Observation(private val manager: WallpaperManager) {
        private var revision = 0
        private var registered = false
        private val listener = WallpaperManager.OnColorsChangedListener { colors, which ->
            if (observation === this && which and WallpaperManager.FLAG_SYSTEM != 0) {
                revision++
                publish(colors?.primaryColor?.toArgb())
            }
        }

        fun open() {
            try {
                manager.addOnColorsChangedListener(listener, handler)
                registered = true
            } catch (error: RuntimeException) {
                Log.w(TAG, "Cannot observe wallpaper colors", error)
            }
            refresh()
        }

        fun refresh() {
            val request = ++revision
            reader.execute {
                val color = try {
                    manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb()
                } catch (error: RuntimeException) {
                    Log.w(TAG, "Cannot read wallpaper colors", error)
                    null
                }
                handler.post {
                    if (observation === this && revision == request) publish(color)
                }
            }
        }

        fun close() {
            if (!registered) return
            try {
                manager.removeOnColorsChangedListener(listener)
            } catch (error: RuntimeException) {
                Log.w(TAG, "Cannot stop observing wallpaper colors", error)
            }
        }
    }

    private companion object {
        const val TAG = "CityrayWallpaper"
        val reader = Executors.newSingleThreadExecutor()
    }
}
