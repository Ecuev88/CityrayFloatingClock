package ru.ecuev.cityrayfloatingclock

import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.RemoteViews
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

internal class ClockWidgetVisual(
    private val context: Context,
    private val labels: ClockText,
    private val settings: ClockWidgetSettings,
    private val review: Boolean,
    private val due: Boolean
) {
    private val metrics = context.resources.displayMetrics
    private val typeface = ClockFonts.typeface(context)
    private val shadow = Prefs.integer(context, "shadowColor", 0x99000000.toInt())
    private val radius = Prefs.integer(context, "shadowRadius", 4).coerceIn(0, 24).toFloat()
    private val dx = Prefs.integer(context, "shadowX", 1).coerceIn(-24, 24).toFloat()
    private val dy = Prefs.integer(context, "shadowY", 1).coerceIn(-24, 24).toFloat()
    private val opacity = Prefs.integer(context, "opacity", 100).coerceIn(10, 100)
    private val badgesFirst = Prefs.boolean(context, JournalIndicators.BEFORE_CLOCK, true)
    private val stacked = Prefs.boolean(context, JournalIndicators.STACKED, true)
    private val dateBelow = settings.showDate && settings.position == WidgetDatePosition.BELOW
    private val natural by lazy { Artwork(1f) }

    private inner class Artwork(private val scale: Float) {
        private val overflowX = ceil((radius + abs(dx)) * scale).toInt() + 1
        private val overflowY = ceil((radius + abs(dy)) * scale).toInt() + 1
        val gap = pixels(5)
        val face = LinearLayout(context).apply {
            orientation = if (dateBelow) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            clipChildren = false
            gravity = if (dateBelow) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
            if (dateBelow) {
                for ((value, size) in listOf(labels.time to settings.timeSize,
                    labels.date to settings.dateSize, labels.weekday to settings.dateSize)) {
                    val line = label(value, size).apply {
                        gravity = Gravity.CENTER
                        textAlignment = View.TEXT_ALIGNMENT_CENTER
                    }
                    addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT))
                }
            } else {
                addView(label(labels.time, settings.timeSize))
                if (settings.showDate) addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    clipChildren = false
                    setPadding(pixels(8), 0, 0, 0)
                    addView(label(labels.date, settings.dateSize))
                    addView(label(labels.weekday, settings.dateSize))
                })
            }
            measureAndLayout()
        }

        private val warningView = JournalIndicators(context).apply {
            applyStyle(scale)
            applyColors(settings.textColor, radius * scale, dx * scale, dy * scale, shadow, darkText = null)
            update(review, due)
            measureAndLayout()
        }

        val badges = warningView.widgetBadges().filter { it.second.visibility == View.VISIBLE }
        val badgeGap = if (badges.size == 2) pixels(Prefs.integer(context, JournalIndicators.SPACING, 0)
            .coerceIn(0, JournalIndicators.MAX_SPACING)) else 0
        val tapRows = if (stacked) badges.size.coerceAtLeast(1) else 1
        val width: Int
            get() {
                val badgesWidth = if (stacked) badges.maxOfOrNull { width(it.second) } ?: 0
                    else badges.sumOf { width(it.second) } + badgeGap
                return width(face) + badgesWidth + if (badges.isNotEmpty()) gap else 0
            }
        val height: Int
            get() {
                val badgesHeight = if (stacked) badges.sumOf { height(it.second) } + badgeGap
                    else badges.maxOfOrNull { height(it.second) } ?: 0
                return maxOf(height(face), badgesHeight)
            }

        private fun label(value: String, size: Int) = clockTextView(context).apply {
            text = value
            val sizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size.toFloat(), metrics) * scale
            setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx)
            typeface = this@ClockWidgetVisual.typeface
            setTextColor(settings.textColor)
            setShadowLayer(radius * scale, dx * scale, dy * scale, shadow)
        }

        private fun pixels(dp: Int) = (dp * metrics.density * scale).roundToInt()
        private fun width(view: View) = view.width + 2 * overflowX
        private fun height(view: View) = view.height + 2 * overflowY

        fun image(view: View): Bitmap {
            val bitmap = Bitmap.createBitmap(width(view), height(view), Bitmap.Config.ARGB_8888)
            bitmap.density = metrics.densityDpi
            val canvas = Canvas(bitmap)
            if (opacity < 100) canvas.saveLayerAlpha(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(),
                255 * opacity / 100)
            else canvas.save()
            canvas.translate(overflowX.toFloat(), overflowY.toFloat())
            view.draw(canvas)
            canvas.restore()
            return bitmap
        }
    }

    private fun View.measureAndLayout() {
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        measure(unspecified, unspecified)
        layout(0, 0, measuredWidth, measuredHeight)
    }

    fun views(widthDp: Int, heightDp: Int,
              tap: ((JournalSymbol?) -> PendingIntent)? = null): RemoteViews {
        val maxWidth = (widthDp * metrics.density).roundToInt().coerceIn(1, metrics.widthPixels.coerceAtLeast(1))
        val maxHeight = (heightDp * metrics.density).roundToInt().coerceIn(1, metrics.heightPixels.coerceAtLeast(1))
        var geometry = ClockWidgetGeometry.fit(natural.width, natural.height, natural.tapRows,
            maxWidth, maxHeight, ClockWidgetGeometry.cellScale(widthDp, heightDp))
        var artwork = if (geometry.scale == 1f) natural else Artwork(geometry.scale)
        val availableHeight = (maxHeight - (artwork.tapRows + 1) * geometry.tapExtension).coerceAtLeast(1)
        for (pass in 0 until 3) {
            val scale = geometry.scaleForMeasuredSize(artwork.width, artwork.height, maxWidth, availableHeight)
            if (scale == geometry.scale) break
            geometry = geometry.copy(scale = scale)
            artwork = Artwork(scale)
        }
        return render(artwork, geometry, tap)
    }

    private fun render(artwork: Artwork, geometry: ClockWidgetGeometry,
                       tap: ((JournalSymbol?) -> PendingIntent)?): RemoteViews {
        val root = RemoteViews(context.packageName, R.layout.clock_widget).apply {
            setOnClickPendingIntent(R.id.widget_content, null)
            removeAllViews(R.id.widget_content)
        }
        val clock = imageView(artwork.image(artwork.face), geometry, top = geometry.tapExtension).apply {
            setContentDescription(R.id.widget_image, description())
            tap?.let { setOnClickPendingIntent(R.id.widget_image, it(null)) }
        }
        val badgeGroup = if (artwork.badges.isNotEmpty()) {
            RemoteViews(context.packageName,
                if (stacked) R.layout.clock_widget_vertical else R.layout.clock_widget_horizontal).apply {
                removeAllViews(R.id.widget_group)
                setViewPadding(R.id.widget_group, if (badgesFirst) 0 else artwork.gap, 0,
                    if (badgesFirst) artwork.gap else 0, 0)
                artwork.badges.forEachIndexed { index, (symbol, badge) ->
                    val spacing = if (index > 0) artwork.badgeGap else 0
                    val edge = geometry.leadingTapPadding(index, stacked)
                    val item = imageView(artwork.image(badge), geometry,
                        top = edge + if (stacked) spacing else 0,
                        left = if (stacked) 0 else spacing)
                    item.setContentDescription(R.id.widget_image, symbol.description)
                    tap?.let { item.setOnClickPendingIntent(R.id.widget_image, it(symbol)) }
                    addView(R.id.widget_group, item)
                }
            }
        } else null
        if (badgesFirst && badgeGroup != null) root.addView(R.id.widget_content, badgeGroup)
        root.addView(R.id.widget_content, clock)
        if (!badgesFirst && badgeGroup != null) root.addView(R.id.widget_content, badgeGroup)
        return root
    }

    private fun imageView(bitmap: Bitmap, geometry: ClockWidgetGeometry, top: Int, left: Int = 0) =
        RemoteViews(context.packageName, R.layout.clock_widget_image).apply {
            setImageViewBitmap(R.id.widget_image, bitmap)
            setViewPadding(R.id.widget_image, left, top, 0, geometry.tapExtension)
        }

    private fun description() = if (settings.showDate) "${labels.time}, ${labels.date}, ${labels.weekday}" else labels.time
}
