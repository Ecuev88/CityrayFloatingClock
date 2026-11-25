package ru.ecuev.cityrayfloatingclock

import android.content.Context

object Prefs {
    internal fun storage(c: Context) = c.getSharedPreferences("clock", Context.MODE_PRIVATE)
    private fun p(c: Context) = storage(c)
    fun integer(c: Context, k: String, default: Int) = p(c).getInt(k, default)
    fun boolean(c: Context, k: String, default: Boolean) = p(c).getBoolean(k, default)
    fun string(c: Context, k: String, default: String) = p(c).getString(k, default) ?: default
    fun putInt(c: Context, k: String, v: Int) = p(c).edit().putInt(k,v).apply()
    fun putBool(c: Context, k: String, v: Boolean) = p(c).edit().putBoolean(k,v).apply()
    fun putString(c: Context, k: String, v: String) = p(c).edit().putString(k,v).apply()
}

internal object ScreenContrastPreference {
    private const val KEY = "screenContrast"

    fun enabled(context: Context) = Prefs.boolean(context, KEY, false)
    fun setEnabled(context: Context, enabled: Boolean) = Prefs.putBool(context, KEY, enabled)
    fun needsConsent(context: Context, captureActive: Boolean) = enabled(context) && !captureActive
}

internal enum class ClockTapAction(val label: String) {
    SETTINGS("Настройки приложения"),
    JOURNAL("Быстрый журнал ТО");

    companion object {
        private const val KEY = "clockTapAction"

        fun read(context: Context): ClockTapAction {
            if (!JournalStore.enabled(context)) return SETTINGS
            val value = Prefs.string(context, KEY, SETTINGS.name)
            return entries.firstOrNull { it.name == value } ?: SETTINGS
        }

        fun save(context: Context, action: ClockTapAction) {
            Prefs.putString(context, KEY, action.name)
        }
    }
}
