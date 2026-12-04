package ru.ecuev.cityrayfloatingclock

import org.junit.Assert.assertEquals
import org.junit.Test

class ClockFaceVisibilityTest {
    @Test fun independentlyVisible() {
        val rules = setOf("com.autolink.carplay.app")
        for (time in listOf(false, true)) for (date in listOf(false, true)) {
            val expected = if (time || date) OverlayVisibility.CLOCK_AND_INDICATORS else OverlayVisibility.INDICATORS_ONLY
            assertEquals(expected, OverlayVisibility.forApp("com.android.launcher3", rules, time, date))
            assertEquals(OverlayVisibility.INDICATORS_ONLY, OverlayVisibility.forApp("com.autolink.carplay.app", rules, time, date))
        }
    }
}
