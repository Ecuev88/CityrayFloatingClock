package ru.ecuev.cityrayfloatingclock

import org.junit.Assert.*
import org.junit.Test

class VisibilityPackageNameTest {
    @Test fun packageNames() {
        assertTrue(VisibilityPackageName.valid("com.autolink.carplay.app"))
        assertTrue(VisibilityPackageName.valid("android"))
        assertFalse(VisibilityPackageName.valid("com.autolink.carplay.app/.MainActivity"))
        assertFalse(VisibilityPackageName.valid("com.example\nother"))
        assertFalse(VisibilityPackageName.valid("com..example"))
        assertFalse(VisibilityPackageName.valid(""))
        assertFalse(VisibilityPackageName.valid("a".repeat(256)))
    }
    @Test fun onlySelectedPackageHidesClock() {
        val rules = setOf("com.autolink.carplay.app")
        assertEquals(OverlayVisibility.INDICATORS_ONLY, OverlayVisibility.forApp("com.autolink.carplay.app", rules))
        assertEquals(OverlayVisibility.CLOCK_AND_INDICATORS, OverlayVisibility.forApp("com.android.launcher3", rules))
        assertEquals(OverlayVisibility.CLOCK_AND_INDICATORS, OverlayVisibility.forApp(null, rules))
    }
}
