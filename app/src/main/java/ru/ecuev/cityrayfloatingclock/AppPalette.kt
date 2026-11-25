package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.graphics.Color

internal enum class AppPalette(val label: String, background: Long, highlight: Long) {
    CITYRAY("Cityray", 0xFF0D121B, 0xFF69BCEB),
    GRAPHITE("Графит", 0xFF141414, 0xFFD1D5DB),
    OCEAN("Океан", 0xFF071B25, 0xFF59D8EF),
    FOREST("Лес", 0xFF0C1B13, 0xFF80D7A2),
    AMBER("Янтарь", 0xFF22180C, 0xFFF6C36E),
    VIOLET("Аметист", 0xFF1A1327, 0xFFC5A5FF),
    ROSE("Роза", 0xFF26131D, 0xFFF4A0BF),
    COPPER("Медь", 0xFF25150F, 0xFFF3AA89),
    SLATE("Сланец", 0xFF19202B, 0xFFB6C9EA),
    LIME("Лайм", 0xFF172009, 0xFFC3DF7C),
    TEAL("Бирюза", 0xFF082222, 0xFF76E2CA),
    RUBY("Рубин", 0xFF240F14, 0xFFFF99A7);

    val base = background.toInt()
    val accent = highlight.toInt()
    val surface = if (name == "CITYRAY") 0xFF171F2B.toInt() else blend(base, accent, 0.09f)
    val surfaceAlt = if (name == "CITYRAY") 0xFF202B3A.toInt() else blend(base, accent, 0.14f)
    val outline = if (name == "CITYRAY") 0xFF303B4D.toInt() else blend(base, accent, 0.27f)
    val heroStart = if (name == "CITYRAY") 0xFF24344A.toInt() else blend(base, accent, 0.21f)
    val ink = 0xFFF4F7FC.toInt()
    val muted = 0xFFA2AEC0.toInt()
    val onAccent = 0xFF08131C.toInt()

    companion object {
        private const val KEY = "appPalette"

        fun read(context: Context): AppPalette {
            val value = Prefs.string(context, KEY, CITYRAY.name)
            return entries.firstOrNull { it.name == value } ?: CITYRAY
        }

        fun save(context: Context, palette: AppPalette) = Prefs.putString(context, KEY, palette.name)
    }
}

private fun blend(base: Int, accent: Int, fraction: Float): Int {
    fun channel(from: Int, to: Int) = (from + (to - from) * fraction).toInt()
    return Color.rgb(channel(Color.red(base), Color.red(accent)),
        channel(Color.green(base), Color.green(accent)), channel(Color.blue(base), Color.blue(accent)))
}
