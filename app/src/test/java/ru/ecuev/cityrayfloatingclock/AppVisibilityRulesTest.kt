package ru.ecuev.cityrayfloatingclock

import org.junit.Assert.*
import org.junit.Test

class AppVisibilityRulesTest {
    @Test fun oldRulesAndEmptyExplicitRules() {
        val old = "com.autolink.carplay.app\ncom.example.other\n"
        val migrated = AppVisibilityRules.decode(null, old)
        assertEquals(2, migrated.size)
        val mask = AppVisibilityRules.maskFor("com.autolink.carplay.app", migrated)
        for (element in OverlayElement.entries) assertEquals(element == OverlayElement.TIME || element == OverlayElement.DATE,
            AppVisibilityRules.hidden(mask, element))
        assertTrue(AppVisibilityRules.decode("", old).isEmpty())
    }
    @Test fun allMasksRoundTripAndRespectDisabled() {
        for (mask in 0..AppVisibilityRules.ALL) {
            val encoded = AppVisibilityRules.encode(mapOf("com.example.app" to mask))
            val restored = AppVisibilityRules.decode(encoded, "com.autolink.carplay.app")
            assertEquals(mask, AppVisibilityRules.maskFor("com.example.app", restored))
            assertEquals(0, AppVisibilityRules.maskFor("com.example.other", restored))
            for (e in OverlayElement.entries) {
                assertFalse(AppVisibilityRules.visible(mask, e, false))
                assertEquals(mask and e.bit == 0, AppVisibilityRules.visible(mask, e, true))
                assertTrue(AppVisibilityRules.hidden(AppVisibilityRules.set(mask,e,true),e))
                assertFalse(AppVisibilityRules.hidden(AppVisibilityRules.set(mask,e,false),e))
            }
        }
        assertEquals(9, OverlayElement.entries.map { it.bit }.toSet().size)
    }
    @Test fun invalidEntriesAndDormantJournal() {
        val decoded = AppVisibilityRules.decode("invalid package=3\ncom.example.app=512\ncom.valid=128\ncom.zero=0\ncom.negative=-1", "")
        assertEquals(mapOf("com.valid" to 128), decoded)
        val mask = AppVisibilityRules.ALL
        val available = mask and OverlayElement.JOURNAL.bit.inv()
        assertEquals(OverlayElement.JOURNAL.bit, mask and available.inv())
    }
}
