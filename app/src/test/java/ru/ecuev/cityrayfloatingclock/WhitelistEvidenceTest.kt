package ru.ecuev.cityrayfloatingclock
import org.junit.Test
import org.junit.Assert.assertEquals
class WhitelistEvidenceTest {
    private val ok = WhitelistEvidence.Probe.EXPECTED
    private val no = WhitelistEvidence.Probe.UNREACHABLE
    private val unk = WhitelistEvidence.Probe.UNEXPECTED
    private val normal = WhitelistEvidence.Status.NORMAL
    private val filtered = WhitelistEvidence.Status.FILTERED
    private val offline = WhitelistEvidence.Status.OFFLINE
    private val unknown = WhitelistEvidence.Status.UNKNOWN
    @Test fun quickNormal() { assertEquals(normal, WhitelistEvidence.classifyQuick(ok,null)) }
    @Test fun quickFiltered() { assertEquals(filtered, WhitelistEvidence.classifyQuick(no,ok)) }
    @Test fun quickOffline() { assertEquals(offline, WhitelistEvidence.classifyQuick(no,no)) }
    @Test fun quickUnexpected() { assertEquals(filtered, WhitelistEvidence.classifyQuick(unk,ok)) }
    @Test fun quickIncomplete() { assertEquals(unknown, WhitelistEvidence.classifyQuick(no,null)) }
    @Test fun offlineBackoff() {
        assertEquals(15000L,WhitelistEvidence.offlineDelay(0))
        assertEquals(60000L,WhitelistEvidence.offlineDelay(120000))
        assertEquals(120000L,WhitelistEvidence.offlineDelay(600000))
    }
    @Test fun ordinary() { assertEquals(normal, WhitelistEvidence.classify(listOf(ok,ok),listOf(ok,ok))) }
    @Test fun independentReserve() { assertEquals(filtered, WhitelistEvidence.classify(listOf(ok,unk,ok,no),listOf(no,no,no,ok))) }
    @Test fun oneExternalFailure() { assertEquals(normal, WhitelistEvidence.classify(listOf(ok,ok),listOf(ok,ok,no,unk))) }
    @Test fun insufficientEvidence() { assertEquals(unknown, WhitelistEvidence.classify(listOf(ok,no,unk),listOf(no,no,no))) }
    @Test fun captivePortal() { assertEquals(unknown, WhitelistEvidence.classify(listOf(ok),listOf(no,no,no),true)) }
    @Test fun falseCaptiveFlag() { assertEquals(filtered, WhitelistEvidence.classify(listOf(ok,ok),listOf(no,no,no),true)) }
    @Test fun totalOutage() { assertEquals(offline, WhitelistEvidence.classify(listOf(no,no),listOf(no,no))) }
    @Test fun hysteresis() {
        val x = WhitelistEvidence()
        assertEquals(unknown,x.record(filtered))
        assertEquals(filtered,x.record(filtered))
        assertEquals(filtered,x.record(unknown))
        assertEquals(filtered,x.record(filtered))
        assertEquals(filtered,x.record(normal))
        assertEquals(normal,x.record(normal))
        assertEquals(normal,x.record(filtered))
        x.reset()
        assertEquals(unknown,x.record(filtered))
    }
}
