package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

internal enum class JournalDestination { OVERVIEW, ODOMETER, REMINDERS, ENGINE_TIMER }

internal enum class JournalSymbol(
    val resource: Int,
    val visibilityKey: String,
    val colorKey: String,
    val defaultColor: Int,
    val label: String,
    val description: String,
    val destination: JournalDestination
) {
    ODOMETER(R.drawable.ic_journal_warning, "journalIndicator.odometer", "journalIndicator.odometerColor", 0xFFFFB65A.toInt(),
        "Пробег", "Проверьте пробег по приборной панели", JournalDestination.ODOMETER),
    REMINDERS(R.drawable.ic_journal_bell, "journalIndicator.reminders", "journalIndicator.remindersColor", 0xFF69BCEB.toInt(),
        "ТО", "Есть напоминания к выполнению", JournalDestination.REMINDERS);

    val positionKeys get() = IndicatorPosition.Keys(visibilityKey)

    fun isEnabled(context: Context) = JournalStore.enabled(context) && Prefs.boolean(context, visibilityKey, true)

    fun color(context: Context): Int = Prefs.integer(context, colorKey, defaultColor)

    fun view(context: Context) = ImageView(context).apply {
        setImageResource(resource)
        setColorFilter(color(context))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}

internal class JournalIndicators(context: Context) : LinearLayout(context) {
    companion object {
        const val SHOW_LABELS = "journalIndicator.labels"
        const val BEFORE_CLOCK = "journalIndicator.beforeClock"
        const val STACKED = "journalIndicator.vertical"
        const val SIZE = "journalIndicator.size"
        const val DEFAULT_SIZE = 12
        const val SPACING = "journalIndicator.spacing"
        const val MAX_SPACING = 32
    }

    private val odometer = JournalBadge(context, JournalSymbol.ODOMETER)
    private val reminders = JournalBadge(context, JournalSymbol.REMINDERS)

    init {
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        addView(odometer, LayoutParams(-2, -2))
        addView(reminders, LayoutParams(-2, -2))
    }

    fun placeIn(panel: LinearLayout, anchor: View) {
        val before = Prefs.boolean(context, BEFORE_CLOCK, true)
        val current = panel.indexOfChild(this)
        val anchorIndex = panel.indexOfChild(anchor)
        if (current >= 0 && current == anchorIndex + (if (before) -1 else 1)) return
        if (current >= 0) panel.removeView(this)
        val insertAt = panel.indexOfChild(anchor) + if (before) 0 else 1
        panel.addView(this, insertAt, LayoutParams(-2, -2).apply {
            marginStart = if (before) 0 else dp(5)
            marginEnd = if (before) dp(5) else 0
        })
    }

    fun applyStyle(scale: Float = 1f) {
        orientation = if (Prefs.boolean(context, STACKED, true)) VERTICAL else HORIZONTAL
        odometer.applyStyle(scale)
        reminders.applyStyle(scale)
        updateSpacing()
    }

    fun widgetBadges(): List<Pair<JournalSymbol, View>> =
        listOf(odometer.symbol to odometer, reminders.symbol to reminders)

    private fun updateSpacing() {
        val gap = if (odometer.visibility != View.GONE && reminders.visibility != View.GONE) {
            dp(Prefs.integer(context, SPACING, 0).coerceIn(0, MAX_SPACING))
        } else 0
        val params = reminders.layoutParams as LayoutParams
        val top = if (orientation == VERTICAL) gap else 0
        val start = if (orientation == HORIZONTAL) gap else 0
        if (params.topMargin != top || params.marginStart != start) {
            params.topMargin = top
            params.marginStart = start
            reminders.layoutParams = params
        }
    }

    fun applyColors(color: Int, radius: Float, dx: Float, dy: Float, shadow: Int, darkText: Boolean?) {
        for (badge in listOf(odometer, reminders)) {
            badge.applyColors(color, radius, dx, dy, shadow, darkText)
        }
    }

    fun update(review: Boolean, due: Boolean): Boolean {
        val odometerVisibility = badgeVisibility(odometer.symbol.isEnabled(context), review)
        val remindersVisibility = badgeVisibility(reminders.symbol.isEnabled(context), due)
        val changed = odometer.visibility != odometerVisibility || reminders.visibility != remindersVisibility
        odometer.visibility = odometerVisibility
        reminders.visibility = remindersVisibility
        if (changed) updateSpacing()
        visibility = when {
            odometerVisibility == View.VISIBLE || remindersVisibility == View.VISIBLE -> View.VISIBLE
            odometerVisibility == View.INVISIBLE || remindersVisibility == View.INVISIBLE -> View.INVISIBLE
            else -> View.GONE
        }
        return changed
    }

    private fun badgeVisibility(enabled: Boolean, active: Boolean) = when {
        !enabled -> View.GONE
        active -> View.VISIBLE
        else -> View.INVISIBLE
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}

internal class JournalBadge(context: Context, val symbol: JournalSymbol) : LinearLayout(context) {
    private val icon = symbol.view(context)
    private val label = TextView(context).apply {
        text = symbol.label
        typeface = Typeface.DEFAULT_BOLD
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        maxLines = 1
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        contentDescription = symbol.description
        addView(icon)
        addView(label, LayoutParams(-2, -2))
    }

    fun applyStyle(scale: Float = 1f) {
        val size = Prefs.integer(context, JournalIndicators.SIZE, JournalIndicators.DEFAULT_SIZE).coerceIn(10, 32)
        val textPixels = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
            size.toFloat(), resources.displayMetrics) * scale
        val pixels = textPixels.roundToInt().coerceAtLeast(1)
        val inset = ((3 * resources.displayMetrics.density).roundToInt() * scale).roundToInt()
        setPadding(inset, 0, inset, 0)
        icon.layoutParams = LayoutParams(pixels, pixels)
        label.layoutParams = LayoutParams(-2, -2).apply { marginStart = inset }
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX, textPixels)
        label.visibility = if (Prefs.boolean(context, JournalIndicators.SHOW_LABELS, true)) View.VISIBLE else View.GONE
    }

    fun applyColors(color: Int, radius: Float, dx: Float, dy: Float, shadow: Int, darkText: Boolean?) {
        icon.setColorFilter(adaptiveIndicatorColor(symbol.color(context), darkText))
        label.setTextColor(color)
        label.setShadowLayer(radius, dx, dy, shadow)
    }
}
