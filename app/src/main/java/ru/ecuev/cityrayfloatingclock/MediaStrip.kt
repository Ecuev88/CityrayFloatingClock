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
    const val TWO_LINES = "mediaStrip.twoLines"
    const val SHOW_PLAYER = "mediaStrip.showPlayer"
    const val SHOW_STATUS = "mediaStrip.showStatus"
    fun showPlayer(context: Context) = Prefs.boolean(context, SHOW_PLAYER, true)
    fun showStatus(context: Context) = Prefs.boolean(context, SHOW_STATUS, true)
    fun twoLines(context: Context) = Prefs.boolean(context, TWO_LINES, false) && showPlayer(context)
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
        val height = (Prefs.integer(context, HEIGHT, 38).coerceIn(22, 100) * (if (twoLines(context)) 2 else 1) * density).roundToInt()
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
    private val titleLine = LoopingMediaText(context)
    private val textRows = LinearLayout(context)
    private val upperRow = LinearLayout(context)
    private val playback = PlaybackMark(context)
    private var twoLines = false
    private class PlaybackMark(context: Context) : View(context) {
        private val ink = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val triangle = android.graphics.Path()
        private var playing = false
        private var tint = Color.WHITE
        fun update(isPlaying: Boolean, color: Int) {
            if (playing == isPlaying && tint == color) return
            playing = isPlaying
            tint = color
            invalidate()
        }
        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val size = kotlin.math.min(width, height) * .68f
            val x = (width-size)/2f
            val y = (height-size)/2f
            ink.color = tint
            if (playing) {
                triangle.reset()
                triangle.moveTo(x,y)
                triangle.lineTo(x+size,y+size/2f)
                triangle.lineTo(x,y+size)
                triangle.close()
                canvas.drawPath(triangle,ink)
            } else {
                canvas.drawRoundRect(x,y,x+size*.32f,y+size,size*.06f,size*.06f,ink)
                canvas.drawRoundRect(x+size*.68f,y,x+size,y+size,size*.06f,size*.06f,ink)
            }
        }
    }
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
        textRows.orientation = VERTICAL
        upperRow.orientation = HORIZONTAL
        upperRow.gravity = Gravity.CENTER_VERTICAL
        playback.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        upperRow.addView(playback, LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(4) })
        upperRow.addView(titleLine, LayoutParams(0, -1, 1f))
        textRows.addView(upperRow, LayoutParams(-1, 0, 1f))
        textRows.addView(line, LayoutParams(-1, 0, 1f))
        addView(textRows, LayoutParams(0, -1, 1f))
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
        val nextTwoLines = m.twoLines(context)
        val style = listOf(padding, iconSize, gap, if (showIcon) 1 else 0, radius, stroke, bg, border, if (nextTwoLines) 1 else 0, if (m.showStatus(context)) 1 else 0, height)
        twoLines = nextTwoLines
        if (style != lastStyle) {
            lastStyle = style
            setPadding(dp(padding), 0, dp(padding), 0)
            // The same ImageView moves between the main strip and the title row.
            // In two-line mode the track row gets the full available width.
            val iconHost = if (nextTwoLines) upperRow else this
            if (icon.parent !== iconHost) {
                (icon.parent as? LinearLayout)?.removeView(icon)
                iconHost.addView(icon, 0, LayoutParams(dp(iconSize), dp(iconSize)))
            }
            icon.layoutParams = LayoutParams(dp(iconSize), dp(iconSize)).apply { marginEnd = dp(gap) }
            icon.visibility = if (showIcon) View.VISIBLE else View.GONE
            upperRow.visibility = View.VISIBLE
            playback.visibility = if (m.showStatus(context)) View.VISIBLE else View.GONE
            line.visibility = if (twoLines) View.VISIBLE else View.GONE
            val markSize = dp(kotlin.math.min(22, height - 4))
            playback.layoutParams = LayoutParams(markSize, markSize).apply { marginEnd = dp(4) }
            background = GradientDrawable().apply {
                cornerRadius = dp(radius).toFloat()
                setColor(bg)
                setStroke(dp(stroke), border)
            }
        }
        val size = Prefs.integer(context, m.SIZE, 16).coerceIn(10, 36)
        val color = Prefs.integer(context, m.COLOR, Color.WHITE)
        val font = ClockFonts.typeface(context)
        val speed = Prefs.integer(context, m.SPEED, 45).coerceIn(15, 130)
        val shadow = ElementShadow.read(context, ElementShadow.MEDIA)
        listOf(titleLine, line).forEach {
            it.setLineStyle(size, color, font)
            it.setSpeedDp(speed)
            it.setTextShadow(shadow.width, shadow.blur, shadow.x, shadow.y, shadow.color)
        }
        refreshText()
        refreshIcon()
    }
    fun showCard(card: ClockMediaEngine.Card) {
        this.card = card
        refreshText()
        refreshIcon()
    }
    fun visibilityReason(): String = if (wantsVisible()) "visible" else if (card == null) "no_card" else "not_playing"
    private fun refreshText() {
        val current = card
        val player = if (preview) "Яндекс Музыка" else current?.label.orEmpty().ifBlank { "Медиа" }
        val track = if (preview) "Исполнитель · Название композиции" else
            listOf(current?.artist.orEmpty(), current?.title.orEmpty()).filter { it.isNotBlank() }.distinct().joinToString(" · ")
        val playing = preview || current?.playing == true
        playback.update(playing, Prefs.integer(context, m.COLOR, Color.WHITE))
        playback.contentDescription = if (playing) "Воспроизведение" else "Пауза"
        if (twoLines) {
            titleLine.setLine(player)
            line.setLine(track.ifBlank { "Ожидание" })
        } else {
            titleLine.setLine(listOfNotNull(player.takeIf { m.showPlayer(context) }, track.ifBlank { "Ожидание" }).joinToString(" · "))
            line.setLine("")
        }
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
