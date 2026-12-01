package com.airpodsksu.xposed

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsArtworkTest {
    @Test fun onlyOurOwnComponentUrisSelectTheNativeIconPath() {
        val own = "content://com.airpodsksu.xposed.art/"
        for (slot in 1..3) {
            assertTrue(useBuiltInPart(slot, own + "left?theme=dark&v=2"))
            assertFalse(useBuiltInPart(slot, "content://com.airpodsksu.xposed.art.other/left"))
            assertFalse(useBuiltInPart(slot, "content://oem/left"))
            assertFalse(useBuiltInPart(slot, null))
        }
        assertFalse(useBuiltInPart(4, own + "main"))
    }
}
