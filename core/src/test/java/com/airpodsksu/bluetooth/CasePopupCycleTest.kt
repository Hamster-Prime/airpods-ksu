package com.airpodsksu.bluetooth

import com.airpodsksu.protocol.ble.BleLidState.*
import org.junit.Assert.*
import org.junit.Test

class CasePopupCycleTest {
    @Test fun disconnectBeforeTheLastOpenPacketDoesNotReopenTheCard() {
        val gate = CasePopupCycle()
        assertTrue(gate.connected("pair", 0L))
        assertTrue(gate.disconnected("pair", 5_000L))
        assertFalse(gate.connected("pair", 5_010L))
        assertNull(gate.observe("pair", OPEN, false, true))
        assertTrue(gate.observe("pair", CLOSED, false, true) is PopupEvent.Dismiss)
        assertFalse(gate.connected("pair", 5_020L))
        assertTrue(gate.observe("pair", OPEN, false, true) is PopupEvent.Show)
    }

    @Test fun profileLossAndSilentOpenBroadcastsCannotEndAnObservedLidCycle() {
        val gate = CasePopupCycle()
        assertTrue(gate.observe("pair", OPEN, false, true) is PopupEvent.Show)
        assertFalse(gate.connected("pair", 0L))
        assertTrue(gate.disconnected("pair", 1_000L))
        assertNull(gate.observe("pair", UNKNOWN, false, true))
        assertFalse(gate.connected("pair", 3600_000L))
        assertNull(gate.observe("pair", OPEN, false, true))
        assertTrue(gate.observe("pair", CLOSED, false, true) is PopupEvent.Dismiss)
        assertTrue(gate.observe("pair", OPEN, true, true) is PopupEvent.Show)
    }

    @Test fun returningBudsWithoutRecentInEarUpdatesIsNotALidOpen() {
        val gate = CasePopupCycle()
        assertNull(gate.observe("one", NOT_IN_CASE, false, true))
        assertFalse(gate.connected("one", 500_000L))
        assertNull(gate.observe("one", OPEN, false, true))
        assertTrue(gate.observe("other", OPEN, false, true) is PopupEvent.Show)
    }

    @Test fun disablingEarlyLidPopupStillAllowsTheFirstConnection() {
        val gate = CasePopupCycle()
        assertNull(gate.observe("pair", OPEN, false, false))
        assertNull(gate.observe("pair", OPEN, false, false))
        assertTrue(gate.connected("pair", 1L))
        assertFalse(gate.connected("pair", 2L))
    }
}
