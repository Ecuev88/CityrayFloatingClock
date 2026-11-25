package ru.ecuev.cityrayfloatingclock

fun main() {
    val good = listOf(WhitelistEvidence.Probe.EXPECTED, WhitelistEvidence.Probe.EXPECTED)
    val unreachable = listOf(WhitelistEvidence.Probe.UNREACHABLE, WhitelistEvidence.Probe.UNREACHABLE)
    val ambiguous = listOf(WhitelistEvidence.Probe.EXPECTED, WhitelistEvidence.Probe.UNEXPECTED)
    val e = WhitelistEvidence()
    check(!e.record(good, unreachable)) // single transient result must not assert
    check(e.record(good, unreachable))  // confirmed pattern
    check(e.suspected)
    check(!e.record(good, good))         // recovery
    check(!e.record(unreachable, unreachable)) // total outage
    check(!e.record(good, ambiguous))    // one site / portal / unexpected HTTP
    check(!e.record(ambiguous, unreachable)) // insufficient local evidence
    check(!e.record(good, unreachable))
    e.reset()                           // network change, Wi-Fi off, or toggle off
    check(!e.record(good, unreachable))
    check(e.record(good, unreachable))
    check(!e.record(emptyList(), unreachable))
    check(IndicatorPosition(1400, 1900).fit(1440, 1920, 360, 40) == IndicatorPosition(1080, 1880))
    check(IndicatorPosition(-1, -10).fit(1440, 1920, 360, 40) == IndicatorPosition(0, 0))
    check(IndicatorPosition(100, 80).fit(1440, 1920, 360, 40) == IndicatorPosition(100, 80))
    val classify = WhitelistEvidence.Companion::classifyHttp
    check(classify(false, 200, "image/x-icon") == WhitelistEvidence.Probe.EXPECTED)
    check(classify(false, 200, "IMAGE/PNG; charset=binary") == WhitelistEvidence.Probe.EXPECTED)
    check(classify(false, 200, "text/html") == WhitelistEvidence.Probe.UNEXPECTED)
    check(classify(false, 200, null) == WhitelistEvidence.Probe.UNEXPECTED)
    check(classify(false, 302, "image/png") == WhitelistEvidence.Probe.UNEXPECTED)
    check(classify(true, 204, null) == WhitelistEvidence.Probe.EXPECTED)
    check(classify(true, 451, "text/html") == WhitelistEvidence.Probe.UNREACHABLE)
    check(classify(true, 200, "text/html") == WhitelistEvidence.Probe.UNEXPECTED)
    check(classify(true, 503, null) == WhitelistEvidence.Probe.UNEXPECTED)
    println("PASS: 23 checks (whitelist evidence, HTTP classification and position bounds)")
}
