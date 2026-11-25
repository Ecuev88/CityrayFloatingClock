package ru.ecuev.cityrayfloatingclock

internal enum class OverlayVisibility {
    CLOCK_AND_INDICATORS, INDICATORS_ONLY;

    companion object {
        fun forApp(app: String?, blacklist: Set<String>): OverlayVisibility =
            if (app != null && app in blacklist) INDICATORS_ONLY else CLOCK_AND_INDICATORS
    }
}
