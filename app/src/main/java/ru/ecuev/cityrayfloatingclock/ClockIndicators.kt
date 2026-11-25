package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import kotlin.math.roundToInt

internal enum class SignalState(val key: String, val label: String) {
    OFF("off", "Выключен"),
    ON("on", "Включён"),
    CONNECTED("connected", "Есть соединение")
}

internal enum class Indicator(
    val key: String,
    val label: String,
    private val connectedColor: Int,
    val settingsAction: String
) {
    WIFI("wifi", "Wi-Fi", 0xFF54D980.toInt(), Settings.ACTION_WIFI_SETTINGS),
    BLUETOOTH("bluetooth", "Bluetooth", 0xFF62C9FF.toInt(), Settings.ACTION_BLUETOOTH_SETTINGS),
    GPS("gps", "GPS", 0xFFFFAA47.toInt(), Settings.ACTION_LOCATION_SOURCE_SETTINGS);

    companion object {
        const val ORDER_KEY = "indicatorOrder"
        const val SIZE = "indicatorSize"
        const val LEGACY_SPACING = "indicatorSpacing"
        const val WHITELIST_WARNING_COLOR = "wifiWhitelistWarningColor"
        val DEFAULT_WHITELIST_WARNING_COLOR = 0xFFFF3B30.toInt()

        fun iconSize(context: Context) =
            (Prefs.integer(context, SIZE, 18).coerceIn(10, 48) * context.resources.displayMetrics.density)
                .roundToInt().coerceAtLeast(1)

        fun legacySpacing(context: Context) =
            (Prefs.integer(context, LEGACY_SPACING, 6).coerceIn(0, 32) * context.resources.displayMetrics.density).roundToInt()

        fun legacyOrder(context: Context): List<Indicator> {
            val keys = Prefs.string(context, ORDER_KEY, "").split(',')
            val saved = keys.mapNotNull { key -> entries.firstOrNull { it.key == key } }.distinct()
            return saved + entries.filterNot(saved::contains)
        }

    }

    val visibilityKey get() = "indicator.$key.visible"
    val positionKeys get() = IndicatorPosition.Keys("indicator.$key")

    fun isEnabled(context: Context) = Prefs.boolean(context, visibilityKey, false)

    fun colorKey(state: SignalState) = "indicator.$key.${state.key}"

    fun defaultColor(state: SignalState) = when (state) {
        SignalState.OFF -> 0xFF8E949E.toInt()
        SignalState.ON -> 0xFFF5F5F5.toInt()
        SignalState.CONNECTED -> connectedColor
    }

    fun stateLabel(state: SignalState) =
        if (this == GPS && state == SignalState.CONNECTED) "Позиция определена" else state.label
}

internal class IndicatorRow(context: Context) : LinearLayout(context) {
    private val symbols = Indicator.entries.associateWith { IndicatorIcon(context, it) }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        for (view in symbols.values) addView(view, LayoutParams(0, 0))
    }

    fun update(states: Map<Indicator, SignalState>, darkText: Boolean?) {
        val size = Indicator.iconSize(context)
        var firstVisible = true
        for ((indicator, view) in symbols) {
            view.visibility = if (indicator.isEnabled(context)) View.VISIBLE else View.GONE
            if (view.visibility != View.VISIBLE) continue
            val params = view.layoutParams as LayoutParams
            val margin = if (firstVisible) 0 else Indicator.legacySpacing(context)
            firstVisible = false
            if (params.width != size || params.height != size || params.marginStart != margin) {
                params.width = size
                params.height = size
                params.marginStart = margin
                view.layoutParams = params
            }
            view.update(states[indicator] ?: SignalState.ON, darkText)
        }
        visibility = if (symbols.values.any { it.visibility == View.VISIBLE }) View.VISIBLE else View.GONE
    }
}

internal class IndicatorIcon(context: Context, private val indicator: Indicator) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.85f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }

    private var whitelistSuspected = false
    private val warningInk = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Indicator.DEFAULT_WHITELIST_WARNING_COLOR
        strokeWidth = 2.5f
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }

    private fun refreshWarningColor() {
        val selected = Prefs.integer(context, Indicator.WHITELIST_WARNING_COLOR,
            Indicator.DEFAULT_WHITELIST_WARNING_COLOR) or 0xFF000000.toInt()
        if (warningInk.color != selected) {
            warningInk.color = selected
            if (whitelistSuspected) invalidate()
        }
    }

    fun setWhitelistSuspected(value: Boolean) {
        if (indicator != Indicator.WIFI || whitelistSuspected == value) return
        whitelistSuspected = value
        if (value) refreshWarningColor()
        invalidate()
    }

    // White Wi-Fi with a centered warning mark. The gap is transparent, not a dark plate.
    // Separate paint leaves the normal state colors and auto-contrast untouched.
    private fun drawWhitelistWarning(canvas: Canvas) {
        val previousColor = ink.color
        ink.color = Color.WHITE
        for (side in 0..1) {
            val saved = canvas.save()
            if (side == 0) canvas.clipRect(0f, 0f, 9.8f, 24f)
            else canvas.clipRect(14.2f, 0f, 24f, 24f)
            canvas.drawArc(-2f, 4f, 26f, 32f, 225f, 90f, false, ink)
            canvas.drawArc(2f, 9f, 22f, 29f, 225f, 90f, false, ink)
            canvas.drawArc(6f, 14f, 18f, 26f, 225f, 90f, false, ink)
            canvas.restoreToCount(saved)
        }
        ink.color = previousColor
        canvas.drawLine(12f, 3.8f, 12f, 15f, warningInk)
        warningInk.style = Paint.Style.FILL
        canvas.drawCircle(12f, 20f, 1.6f, warningInk)
        warningInk.style = Paint.Style.STROKE
    }

    private val bluetooth = Path().apply {
        moveTo(6f, 6f)
        lineTo(17f, 17f)
        lineTo(12f, 21f)
        lineTo(12f, 3f)
        lineTo(17f, 7f)
        lineTo(6f, 18f)
    }

    fun update(state: SignalState, darkText: Boolean?, opensSettings: Boolean = false) {
        val color = Prefs.integer(context, indicator.colorKey(state), indicator.defaultColor(state))
        val stateDescription = "${indicator.label} · ${indicator.stateLabel(state)}"
        val label = if (indicator == Indicator.WIFI && whitelistSuspected) "$stateDescription. Возможны ограничения по белым спискам" else stateDescription
        val description = if (opensSettings) "$label. Открыть настройки" else label
        if (contentDescription != description) contentDescription = description
        if (indicator == Indicator.WIFI) refreshWarningColor()
        setTint(adaptiveIndicatorColor(color, darkText))
    }

    fun setTint(color: Int) {
        if (ink.color == color) return
        ink.color = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val saved = canvas.save()
        canvas.scale(width / 24f, height / 24f)
        when (indicator) {
            Indicator.WIFI -> {
                if (whitelistSuspected) {
                    drawWhitelistWarning(canvas)
                } else {
                    canvas.drawArc(-2f, 4f, 26f, 32f, 225f, 90f, false, ink)
                    canvas.drawArc(2f, 9f, 22f, 29f, 225f, 90f, false, ink)
                    canvas.drawArc(6f, 14f, 18f, 26f, 225f, 90f, false, ink)
                    canvas.drawPoint(12f, 20f, ink)
                }
            }
            Indicator.BLUETOOTH -> canvas.drawPath(bluetooth, ink)
            Indicator.GPS -> {
                canvas.drawCircle(12f, 12f, 6.5f, ink)
                canvas.drawCircle(12f, 12f, 1.4f, ink)
                canvas.drawLine(12f, 2.5f, 12f, 6.3f, ink)
                canvas.drawLine(12f, 17.7f, 12f, 21.5f, ink)
                canvas.drawLine(2.5f, 12f, 6.3f, 12f, ink)
                canvas.drawLine(17.7f, 12f, 21.5f, 12f, ink)
            }
        }
        canvas.restoreToCount(saved)
    }
}
