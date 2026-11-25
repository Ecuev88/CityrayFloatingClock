package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.widget.FrameLayout
import kotlin.math.roundToInt

internal class ClockWidgetPreview(context: Context, private val renderContext: Context) : FrameLayout(context) {
    private val draw = Runnable {
        if (!isAttachedToWindow || width == 0 || height == 0) return@Runnable

        val density = renderContext.resources.displayMetrics.density
        val widthDp = (width / density).roundToInt().coerceAtLeast(1)
        val heightDp = (height / density).roundToInt().coerceAtLeast(1)
        val readings = if (JournalStore.enabled(renderContext)) JournalStore.readings(renderContext) else null
        val due = readings != null &&
            JournalStore.hasDueReminder(renderContext, readings, JournalStore.reminders(renderContext))
        val visual = ClockWidgetVisual(renderContext, ClockText.read(), ClockWidgetSettings.read(renderContext),
            review = readings?.review != null, due = due)
        val views = visual.views(widthDp, heightDp)
        val current = getChildAt(0)
        if (current == null) addView(views.apply(renderContext, this))
        else views.reapply(renderContext, current)
    }

    fun refresh() {
        removeCallbacks(draw)
        postOnAnimation(draw)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refresh()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(draw)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        refresh()
    }
}
