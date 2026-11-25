package ru.ecuev.cityrayfloatingclock

fun main() {
    check(IndicatorPosition(100, 900).alignVertically(20, 60, 20, 720) == IndicatorPosition(100, 40))
    check(IndicatorPosition(200, 0).alignVertically(20, 60, 40, 720) == IndicatorPosition(200, 30))
    check(IndicatorPosition(300, 20).alignVertically(0, 30, 80, 720) == IndicatorPosition(300, 0))
    check(IndicatorPosition(400, 20).alignVertically(700, 60, 50, 720) == IndicatorPosition(400, 670))
    check(IndicatorPosition(500, 20).alignVertically(0, 30, 800, 720) == IndicatorPosition(500, 0))
    check(IndicatorPosition(600, 45).alignVertically(20, 60, 10, 720) == IndicatorPosition(600, 45))
    println("PASS: 6 alignment checks")
}
