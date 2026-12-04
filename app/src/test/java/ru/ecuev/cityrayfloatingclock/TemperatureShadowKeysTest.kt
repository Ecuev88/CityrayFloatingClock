package ru.ecuev.cityrayfloatingclock

import org.junit.Assert.*
import org.junit.Test

class TemperatureShadowKeysTest {
    @Test fun distinctTemperatureShadowKeysIncludedInBackupSchema() {
        val outdoor = ElementShadow.fields.map { TemperatureKind.OUTSIDE.shadowPrefix + it }
        val indoor = ElementShadow.fields.map { TemperatureKind.INSIDE.shadowPrefix + it }
        assertEquals(5, outdoor.size)
        assertEquals(5, indoor.size)
        assertTrue(outdoor.intersect(indoor.toSet()).isEmpty())
        assertTrue(ElementShadow.keys.containsAll(outdoor + indoor))
        assertEquals(ElementShadow.keys.size, ElementShadow.keys.toSet().size)
    }
}
