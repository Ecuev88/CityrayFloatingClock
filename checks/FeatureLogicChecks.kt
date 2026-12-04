package ru.ecuev.cityrayfloatingclock
fun main() {
    val ok = WhitelistEvidence.Probe.EXPECTED
    val no = WhitelistEvidence.Probe.UNREACHABLE
    val unk = WhitelistEvidence.Probe.UNEXPECTED
    val f = WhitelistEvidence.Status.FILTERED
    val n = WhitelistEvidence.Status.NORMAL
    val u = WhitelistEvidence.Status.UNKNOWN
    check(WhitelistEvidence.classify(listOf(ok,ok),listOf(ok,ok)) == n)
    check(WhitelistEvidence.classify(listOf(ok,unk,ok,no),listOf(no,no,no,ok)) == f)
    check(WhitelistEvidence.classify(listOf(ok,ok),listOf(no,no),true) == u)
    val e = WhitelistEvidence()
    check(e.record(f) == u)
    check(e.record(f) == f)
    check(e.record(u) == f)
    check(e.record(n) == f)
    check(e.record(n) == n)
    e.reset()
    check(e.record(f) == u)
    check(IndicatorPosition(1400, 1900).fit(1440, 1920, 360, 40) == IndicatorPosition(1080, 1880))
    check(IndicatorPosition(-1, -10).fit(1440, 1920, 360, 40) == IndicatorPosition(0, 0))
    check(IndicatorPosition(100, 80).fit(1440, 1920, 360, 40) == IndicatorPosition(100, 80))
    println("PASS: network evidence and position checks")
}
