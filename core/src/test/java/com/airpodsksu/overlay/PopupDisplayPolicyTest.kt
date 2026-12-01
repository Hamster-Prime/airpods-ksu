package com.airpodsksu.overlay

import android.view.Display
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupDisplayPolicyTest {
    @Test fun interactiveLockscreenIsAllowedButAodAndScreenOffAreNot() {
        assertTrue(PopupOverlayController.allowsCard(true, Display.STATE_ON))
        assertFalse(PopupOverlayController.allowsCard(false, Display.STATE_ON))
        for (state in listOf(null, Display.STATE_UNKNOWN, Display.STATE_OFF, Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND)) {
            assertFalse(PopupOverlayController.allowsCard(true, state))
            assertFalse(PopupOverlayController.allowsCard(false, state))
        }
    }
}
