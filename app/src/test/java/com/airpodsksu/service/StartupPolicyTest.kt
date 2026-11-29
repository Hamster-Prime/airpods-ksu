package com.airpodsksu.service

import com.airpodsksu.bluetooth.AudioLinkTracker
import com.airpodsksu.ksu.ModuleRuntimeGuard
import com.airpodsksu.protocol.aap.NoiseControlMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupPolicyTest {
    @Test fun nearbyPermissionsAreBothRequiredBeforeStartingConnectedDevice() {
        for (api in listOf(31, 34, 35, 37)) {
            assertFalse(AirPodsForegroundService.requiredPermissionsGranted(api, false, false, true))
            assertFalse(AirPodsForegroundService.requiredPermissionsGranted(api, true, false, true))
            assertFalse(AirPodsForegroundService.requiredPermissionsGranted(api, false, true, true))
            assertTrue(AirPodsForegroundService.requiredPermissionsGranted(api, true, true, false))
        }
    }

    @Test fun android11RequiresLocationForScanningNotNewBluetoothGrants() {
        assertFalse(AirPodsForegroundService.requiredPermissionsGranted(30, true, true, false))
        assertTrue(AirPodsForegroundService.requiredPermissionsGranted(30, false, false, true))
    }

    @Test fun freshManualInstallAndEnrolledInstallHaveDifferentBootBehavior() {
        assertFalse(ModuleRuntimeGuard.disabled(null, 44, false)) // fresh manual launcher
        assertFalse(ModuleRuntimeGuard.disabled(44, 44, false)) // process restart, same boot
        assertTrue(ModuleRuntimeGuard.disabled(44, 45, false)) // disabled + reboot
        assertTrue(ModuleRuntimeGuard.disabled(-1, -1, false)) // counter unavailable
        assertFalse(ModuleRuntimeGuard.disabled(-1, -1, true)) // module activated in this process
    }

    @Test fun profilesIdentifyAlreadyConnectedDeviceAndNeverConfuseOtherHeadsets() {
        val links = AudioLinkTracker<String>()
        links.snapshot(2, setOf("A")) // A2DP proxy when service starts after audio did
        links.event(1, "A", true) // HFP adds same headset, not another popup
        links.event(2, "A", false)
        links.event(2, "B", true)
        assertEquals(setOf("A", "B"), links.devices)
        links.event(1, "A", false)
        assertEquals(setOf("B"), links.devices)
        links.lostDevice("A")
        assertEquals(setOf("B"), links.devices)
        links.lostDevice("B")
        assertTrue(links.devices.isEmpty())
    }

    @Test fun notificationActionsExposeAllThreeOtherModesInFourModeSetup() {
        val allFour = listOf(
            NoiseControlMode.OFF,
            NoiseControlMode.ANC,
            NoiseControlMode.TRANSPARENCY,
            NoiseControlMode.ADAPTIVE,
        )
        assertEquals(
            listOf(NoiseControlMode.ANC, NoiseControlMode.TRANSPARENCY, NoiseControlMode.ADAPTIVE),
            AirPodsNotificationManager.selectNotificationActionModes(allFour, NoiseControlMode.OFF),
        )
        assertEquals(
            listOf(NoiseControlMode.TRANSPARENCY, NoiseControlMode.ADAPTIVE, NoiseControlMode.OFF),
            AirPodsNotificationManager.selectNotificationActionModes(allFour, NoiseControlMode.ANC),
        )
        assertEquals(
            listOf(NoiseControlMode.ANC, NoiseControlMode.ADAPTIVE, NoiseControlMode.OFF),
            AirPodsNotificationManager.selectNotificationActionModes(allFour, NoiseControlMode.TRANSPARENCY),
        )
        assertEquals(
            listOf(NoiseControlMode.ANC, NoiseControlMode.TRANSPARENCY, NoiseControlMode.OFF),
            AirPodsNotificationManager.selectNotificationActionModes(allFour, NoiseControlMode.ADAPTIVE),
        )
        // Three-mode headset shows all three modes directly
        val three = listOf(NoiseControlMode.OFF, NoiseControlMode.ANC, NoiseControlMode.TRANSPARENCY)
        assertEquals(three, AirPodsNotificationManager.selectNotificationActionModes(three, NoiseControlMode.ANC))
    }
}
