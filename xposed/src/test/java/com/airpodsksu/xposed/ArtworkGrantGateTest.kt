package com.airpodsksu.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkGrantGateTest {
    @Test fun failedGrantCannotPublishAndIsRetriedWithoutBinderSpam() {
        var attempts = 0
        val gate = ArtworkGrantGate { ++attempts == 2 }
        assertFalse(gate.ready(false, 1))
        assertFalse(gate.ready(false, 2))
        assertTrue(gate.ready(false, 5_001))
        assertTrue(gate.ready(false, 100_000))
        assertEquals(2, attempts)
    }

    @Test fun themeAndNewDeviceMustPrepareTheirOwnGrantBeforePublication() {
        val requests = mutableListOf<Boolean>()
        val gate = ArtworkGrantGate { dark -> requests.add(dark); !dark }
        assertTrue(gate.ready(false, 1))
        assertFalse(gate.ready(true, 2))
        assertTrue(gate.ready(false, 3))
        gate.reset()
        assertTrue(gate.ready(false, 4))
        assertEquals(listOf(false, true, false, false), requests)
    }
}
