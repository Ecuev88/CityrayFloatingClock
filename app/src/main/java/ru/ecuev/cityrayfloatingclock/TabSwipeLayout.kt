package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import kotlin.math.abs

internal class TabSwipeLayout(
    context: Context,
    private val canChangeTab: (Int) -> Boolean,
    private val changeTab: (Int) -> Unit
) : LinearLayout(context) {
    var page: View? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val rootOnScreen = IntArray(2)
    private val minSwipe = (48 * resources.displayMetrics.density).coerceAtLeast(slop * 2f)
    private var x = 0f
    private var y = 0f
    private var tracking = false
    private var sliding = false
    private var transitioning = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x = event.rawX
                y = event.rawY
                sliding = false
                rootView.getLocationOnScreen(rootOnScreen)
                tracking = !transitioning && !insideHorizontalControl(
                    this, x.toInt() - rootOnScreen[0], y.toInt() - rootOnScreen[1]
                )
            }
            MotionEvent.ACTION_MOVE -> if (startSlide(event)) return true
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> tracking = false
        }
        return super.onInterceptTouchEvent(event)
    }

    private fun startSlide(event: MotionEvent): Boolean {
        if (!tracking) return false
        val dx = abs(event.rawX - x)
        val dy = abs(event.rawY - y)
        if (dx > slop && dx > dy * 1.5f) {
            sliding = true
            drag(event.rawX - x)
            return true
        }
        if (dy > slop && dy >= dx) tracking = false
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (sliding) drag(event.rawX - x) else startSlide(event)
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> finishSlide(0)
            MotionEvent.ACTION_UP -> {
                val dx = event.rawX - x
                val step = if (dx < 0f) 1 else -1
                finishSlide(if (sliding && abs(dx) >= minSwipe && canChangeTab(step)) step else 0)
            }
        }
        return true
    }

    private fun drag(dx: Float) {
        val content = page ?: return
        val limit = slideDistance(content)
        val step = if (dx < 0f) 1 else -1
        val resistance = if (canChangeTab(step)) 0.55f else 0.15f
        content.translationX = (dx * resistance).coerceIn(-limit, limit)
        content.alpha = 1f - abs(content.translationX) / limit * 0.25f
    }

    private fun finishSlide(step: Int) {
        tracking = false
        if (!sliding) return
        sliding = false
        val content = page ?: return
        transitioning = true
        val distance = slideDistance(content)
        val animation = content.animate().setInterpolator(DecelerateInterpolator())
        if (step == 0) {
            animation.translationX(0f).alpha(1f).setDuration(135L)
                .withEndAction { transitioning = false }.start()
        } else {
            animation.translationX(-step * distance).alpha(0f).setDuration(90L).withEndAction {
                changeTab(step)
                content.translationX = step * distance
                content.animate().translationX(0f).alpha(1f).setDuration(185L)
                    .withEndAction { transitioning = false }.start()
            }.start()
        }
    }

    private fun slideDistance(content: View): Float =
        (content.width * 0.25f).coerceIn(minSwipe, minSwipe * 3f)

    private fun insideHorizontalControl(view: View, x: Int, y: Int): Boolean {
        val area = Rect()
        if (!view.isShown || !view.getGlobalVisibleRect(area) || !area.contains(x, y)) return false
        if (view is SeekBar) return view.isEnabled
        if (view is HorizontalScrollView) return view.canScrollHorizontally(-1) || view.canScrollHorizontally(1)
        if (view is ViewGroup) {
            for (index in view.childCount - 1 downTo 0) {
                if (insideHorizontalControl(view.getChildAt(index), x, y)) return true
            }
        }
        return false
    }
}
