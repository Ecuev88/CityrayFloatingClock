package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.graphics.Color
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.roundToInt

internal object MediaStripSettings {
    const val ENABLED = "mediaStrip.enabled"
    fun enabled(context: Context) = Prefs.boolean(context, ENABLED, false)
    const val WIDTH = "mediaStrip.width"
    const val SIZE = "mediaStrip.size"
    const val COLOR = "mediaStrip.color"
    const val BACKGROUND = "mediaStrip.background"
    const val HEIGHT = "mediaStrip.height"
    const val RADIUS = "mediaStrip.radius"
    const val BORDER_DP = "mediaStrip.borderDp"
    const val BORDER_COLOR = "mediaStrip.borderColor"
    const val BG_ALPHA = "mediaStrip.bgAlpha"
    const val BORDER_ALPHA = "mediaStrip.borderAlpha"
    const val ICON_SIZE = "mediaStrip.iconSize"
    const val ICON_GAP = "mediaStrip.iconGap"
    const val PADDING = "mediaStrip.padding"
    const val SPEED = "mediaStrip.speed"
    const val SHOW_ICON = "mediaStrip.showIcon"
    const val HIDE_IDLE = "mediaStrip.hideIdle"
    const val MOVABLE = "mediaStrip.movable"
    val DEFAULT_BACKGROUND = 0xB0202732.toInt()
    val position = IndicatorPosition.Keys("mediaStrip")
    fun defaultBgAlpha(context: Context) = Color.alpha(Prefs.integer(context, BACKGROUND, DEFAULT_BACKGROUND))
    fun dimensions(context: Context, screen: Point): Point {
        val density = context.resources.displayMetrics.density
        val width = (Prefs.integer(context, WIDTH, 360).coerceIn(150, 1000) * density).roundToInt()
        val height = (Prefs.integer(context, HEIGHT, 38).coerceIn(22, 100) * density).roundToInt()
        return Point(width.coerceIn(1, screen.x.coerceAtLeast(1)), height.coerceIn(1, screen.y.coerceAtLeast(1)))
    }
    fun initial(context: Context, screen: Point, clock: ClockTapArea): IndicatorPosition {
        val size = dimensions(context, screen)
        val gap = (8 * context.resources.displayMetrics.density).roundToInt()
        return IndicatorPosition(clock.left, clock.bottom + gap).fit(screen.x, screen.y, size.x, size.y)
    }
}
internal class MediaStrip(context: Context, private val preview: Boolean = false) : LinearLayout(context) {
    private val m = MediaStripSettings
    private val icon = ImageView(context)
    private val line = LoopingMediaText(context)
    private var card: ClockMediaEngine.Card? = null
    private var iconKey: String? = null
    private var lastStyle: List<Int>? = null
    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        icon.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(icon, LayoutParams(dp(19), dp(19)))
        addView(line, LayoutParams(0, -1, 1f))
        line.setLine(if (preview) "Исполнитель · Название композиции" else "Медиа · ожидание")
        applyStyle()
    }
    fun wantsVisible(): Boolean = preview || !Prefs.boolean(context, m.HIDE_IDLE, false) || card?.playing == true
    fun applyStyle() {
        val height = Prefs.integer(context, m.HEIGHT, 38).coerceIn(22, 100)
        val padding = Prefs.integer(context, m.PADDING, 9).coerceIn(2, 28)
        val iconSize = Prefs.integer(context, m.ICON_SIZE, 19).coerceIn(12, 72).coerceAtMost(height - 4)
        val gap = Prefs.integer(context, m.ICON_GAP, 7).coerceIn(0, 22)
        val showIcon = Prefs.boolean(context, m.SHOW_ICON, true)
        val radius = Prefs.integer(context, m.RADIUS, 13).coerceIn(0, 32).coerceAtMost(height / 2)
        val stroke = Prefs.integer(context, m.BORDER_DP, 1).coerceIn(0, 5)
        val bg = (Prefs.integer(context, m.BG_ALPHA, m.defaultBgAlpha(context)).coerceIn(0,255) shl 24) or
            (Prefs.integer(context, m.BACKGROUND, m.DEFAULT_BACKGROUND) and 0xFFFFFF)
        val border = (Prefs.integer(context, m.BORDER_ALPHA, 165).coerceIn(0,255) shl 24) or
            (Prefs.integer(context, m.BORDER_COLOR, 0xFF88C8FF.toInt()) and 0xFFFFFF)
        val style = listOf(padding, iconSize, gap, if (showIcon) 1 else 0, radius, stroke, bg, border)
        if (style != lastStyle) {
            lastStyle = style
            setPadding(dp(padding), 0, dp(padding), 0)
            icon.layoutParams = LayoutParams(dp(iconSize), dp(iconSize)).apply { marginEnd = dp(gap) }
            icon.visibility = if (showIcon) View.VISIBLE else View.GONE
            background = GradientDrawable().apply {
                cornerRadius = dp(radius).toFloat()
                setColor(bg)
                setStroke(dp(stroke), border)
            }
        }
        line.setLineStyle(Prefs.integer(context, m.SIZE, 16).coerceIn(10, 36),
            Prefs.integer(context, m.COLOR, Color.WHITE), ClockFonts.typeface(context))
        line.setSpeedDp(Prefs.integer(context, m.SPEED, 45).coerceIn(15, 130))
        refreshIcon()
    }
    fun showCard(card: ClockMediaEngine.Card) {
        this.card = card
        val prefix = if (card.playing) "▶" else "♪"
        val value = listOf(card.label, card.artist, card.title).filter { it.isNotBlank() }.distinct().joinToString(" · ")
        line.setLine("$prefix  $value")
        refreshIcon()
    }
    private fun refreshIcon() {
        if (icon.visibility != View.VISIBLE || !wantsVisible()) {
            if (iconKey != null) { icon.setImageDrawable(null); iconKey = null }
            return
        }
        val current = card
        val key = if (preview) "preview" else "${current?.packageName}:${current?.source}"
        if (key == iconKey) return
        iconKey = key
        // Same package selection as MediaWidget 0.1.12; if no real app icon is available, use a source glyph.
        val pm = context.packageManager
        val pkg = current?.packageName.orEmpty().ifEmpty {
            if (current?.source?.isNative() == true) {
                listOf("com.geely.mediawidget", "com.geely.mediacenterservice").firstOrNull {
                    runCatching { pm.getLaunchIntentForPackage(it) != null }.getOrDefault(false)
                }.orEmpty()
            } else ""
        }
        val drawable = if (pkg.isNotEmpty()) runCatching { pm.getApplicationIcon(pkg) }.getOrNull() else null
        if (drawable != null) icon.setImageDrawable(drawable) else icon.setImageResource(R.drawable.ic_nav_media)
    }
}
