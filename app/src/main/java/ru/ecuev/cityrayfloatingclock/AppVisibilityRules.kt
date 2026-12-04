package ru.ecuev.cityrayfloatingclock

import android.content.Context

// Explicit stable bits: order can change without altering saved settings.
internal enum class OverlayElement(val bit: Int, val label: String, val glyph: String) {
    TIME(1, "Часы", "clock"),
    DATE(2, "Дата", "date"),
    OUTSIDE(4, "Наружная температура", "outside"),
    INSIDE(8, "Температура салона", "inside"),
    WIFI(16, "Wi-Fi", "wifi"),
    BLUETOOTH(32, "Bluetooth", "bluetooth"),
    GPS(64, "GPS", "gps"),
    MEDIA(128, "Медиаполоска", "media"),
    JOURNAL(256, "Предупреждения и напоминания ТО", "journal")
}
internal object AppVisibilityRules {
    const val KEY = "overlayRulesV2"
    const val LEGACY = "blacklist"
    const val CLOCK = 3
    const val ALL = 511
    fun maskFor(app: String?, rules: Map<String, Int>): Int = rules[app] ?: 0
    fun hidden(mask: Int, element: OverlayElement) = mask and element.bit != 0
    fun visible(mask: Int, element: OverlayElement, enabled: Boolean) = enabled && !hidden(mask, element)
    fun decode(encoded: String?, legacy: String): Map<String, Int> {
        // A present, empty v2 value means the user explicitly removed all rules.
        if (encoded == null) return legacy.lineSequence().map { it.trim() }
            .filter(VisibilityPackageName::valid).associateWith { CLOCK }
        val rules = linkedMapOf<String, Int>()
        for (line in encoded.lineSequence()) {
            val pkg = line.substringBefore('=').trim()
            val bits = line.substringAfter('=', "").toIntOrNull() ?: continue
            if (VisibilityPackageName.valid(pkg) && bits in 1..ALL) rules[pkg] = bits
        }
        return rules
    }
    fun encode(rules: Map<String, Int>) = rules.toSortedMap().entries
        .filter { VisibilityPackageName.valid(it.key) && it.value in 1..ALL }
        .joinToString("\n") { "${it.key}=${it.value}" }
    fun set(mask: Int, element: OverlayElement, hide: Boolean) =
        if (hide) mask or element.bit else mask and element.bit.inv()
    fun read(context: Context): Map<String, Int> {
        val prefs = Prefs.storage(context)
        return decode(prefs.getString(KEY, null), prefs.getString(LEGACY, "").orEmpty())
    }
    fun save(context: Context, rules: Map<String, Int>) {
        // Preserve the exactly representable subset for a downgrade, atomically.
        Prefs.storage(context).edit().putString(KEY, encode(rules))
            .putString(LEGACY, rules.filterValues { it and CLOCK == CLOCK }.keys.sorted().joinToString("\n")).apply()
    }
}
