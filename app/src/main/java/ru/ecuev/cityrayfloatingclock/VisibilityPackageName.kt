package ru.ecuev.cityrayfloatingclock

internal object VisibilityPackageName {
    private val syntax = Regex("[A-Za-z][A-Za-z0-9_]*([.][A-Za-z][A-Za-z0-9_]*)*")
    fun valid(value: String): Boolean = value.length in 1..255 && syntax.matches(value)
}
