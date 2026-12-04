package ru.ecuev.cityrayfloatingclock
import org.junit.Test
import org.junit.Assert.assertEquals
class WifiAssociationTest {
    @Test fun offOverridesStaleConnection() {
        assertEquals(SignalState.OFF,WifiAssociation.resolve(false,true,true))
    }
    @Test fun enabledButDisconnected() {
        assertEquals(SignalState.ON,WifiAssociation.resolve(true,false,true))
        assertEquals(SignalState.ON,WifiAssociation.resolve(true,false,false))
    }
    @Test fun associatedEvenWithoutInternet() {
        assertEquals(SignalState.CONNECTED,WifiAssociation.resolve(true,true,false))
    }
    @Test fun fallbackWhenSupplicantUnavailable() {
        assertEquals(SignalState.CONNECTED,WifiAssociation.resolve(true,null,true))
        assertEquals(SignalState.ON,WifiAssociation.resolve(true,null,false))
        assertEquals(SignalState.ON,WifiAssociation.resolve(true,null,null))
    }
}
