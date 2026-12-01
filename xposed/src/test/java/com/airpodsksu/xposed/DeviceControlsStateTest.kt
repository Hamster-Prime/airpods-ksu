package com.airpodsksu.xposed

import com.airpodsksu.bluetooth.AirPodsUiState
import com.airpodsksu.protocol.aap.AapCommand
import com.airpodsksu.protocol.aap.ConnectionState
import com.airpodsksu.protocol.aap.NoiseControlMode
import com.airpodsksu.protocol.aap.ObservedCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceControlsStateTest {
    private val address = "11:22:33:AA:BB:CC"
    private val caps = ObservedCapabilities(
        supportsEarDetectionToggle = true, supportsOneBudAnc = true,
        supportsConversationAwareness = true, supportsPersonalizedVolume = true,
        allowOffOptionKnown = true, allowOffEnabled = false,
        observedNoiseModes = setOf(NoiseControlMode.ANC),
    )
    private val ui = AirPodsUiState(
        deviceName = "My AirPods", deviceAddress = address, aapState = ConnectionState.READY,
        capabilities = caps, confirmedNoiseControl = NoiseControlMode.ANC,
        earDetectionEnabled = true, oneBudAncEnabled = false,
        conversationDetectEnabled = false, personalizedVolumeEnabled = true,
    )

    @Test fun differentDeviceOrBluetoothOffNeverExposesCurrentPair() {
        listOf(
            DeviceControlsState.from(ui, "11:22:33:AA:BB:00"),
            DeviceControlsState.from(ui.copy(bluetoothEnabled = false), address),
            DeviceControlsState.from(ui.copy(deviceAddress = null), address),
        ).forEach { state ->
            assertEquals(DeviceControlsState(), state)
            assertNull(state.command(NoiseControlMode.TRANSPARENCY))
            assertNull(state.command(DeviceToggle.ONE_BUD_ANC, true))
        }
    }

    @Test fun profileConnectionIsNotEvidenceOfAReadyControlChannel() {
        ConnectionState.entries.filterNot { it == ConnectionState.READY }.forEach { link ->
            val state = DeviceControlsState.from(ui.copy(aapState = link), address)
            assertTrue(state.connected)
            assertFalse(state.ready)
            assertTrue(state.modes.isEmpty() && state.toggles.isEmpty())
            assertNull(state.command(NoiseControlMode.TRANSPARENCY))
            assertNull(state.command(DeviceToggle.ONE_BUD_ANC, true))
        }
    }

    @Test fun togglesRequireBothCapabilityAndKnownValue() {
        val state = DeviceControlsState.from(ui.copy(
            // Ear placement is not evidence that automatic detection can be toggled.
            capabilities = ObservedCapabilities(supportsEarDetection = true, supportsConversationAwareness = true),
            conversationDetectEnabled = null,
        ), address)
        assertTrue(state.toggles.isEmpty())
        DeviceToggle.entries.forEach { assertNull(state.command(it, true)) }
        assertTrue(state.modes.isEmpty())
        assertNull(state.command(NoiseControlMode.TRANSPARENCY))
    }

    @Test fun eachReportedToggleTranslatesToItsCommandWithTheRequestedValue() {
        val state = DeviceControlsState.from(ui, address.lowercase())
        assertEquals(AapCommand.SetEarDetectionEnabled(false), state.command(DeviceToggle.EAR_DETECTION, false))
        assertEquals(AapCommand.SetOneBudAnc(true), state.command(DeviceToggle.ONE_BUD_ANC, true))
        assertEquals(AapCommand.SetConversationDetect(true), state.command(DeviceToggle.CONVERSATION, true))
        assertEquals(AapCommand.SetPersonalizedVolume(false), state.command(DeviceToggle.PERSONALIZED_VOLUME, false))
        assertEquals(AapCommand.SetAllowOffOption(true), state.command(DeviceToggle.ALLOW_OFF, true))
        assertEquals(5, state.toggles.size)
    }

    @Test fun newestRequestedModeIsShownSelectedAtOnce() {
        val pending = DeviceControlsState.from(ui.copy(pendingNoiseControl = NoiseControlMode.TRANSPARENCY), address)
        assertEquals(listOf(
            ModeRow(NoiseControlMode.ANC, ModeRowStatus.AVAILABLE),
            ModeRow(NoiseControlMode.TRANSPARENCY, ModeRowStatus.CURRENT),
        ), pending.modeRows())
        assertEquals(ModeRowStatus.AVAILABLE,
            DeviceControlsState.from(ui, address).modeRows().single { it.mode == NoiseControlMode.TRANSPARENCY }.status)
    }

    @Test fun staleOrUnsupportedDeviceHasNoModeRowsAndRejectsPreviousSelection() {
        for (state in listOf(
            DeviceControlsState.from(ui, "11:22:33:AA:BB:00"),
            DeviceControlsState.from(ui.copy(deviceAddress = null), address),
            DeviceControlsState.from(ui.copy(aapState = ConnectionState.DISCONNECTED), address),
            DeviceControlsState.from(ui.copy(capabilities = ObservedCapabilities()), address),
        )) {
            assertTrue(state.modeRows().isEmpty())
            NoiseControlMode.entries.forEach { assertNull(state.command(it)) }
        }
    }

    @Test fun onlyUnadvertisedModesAreFilteredBeforeDispatch() {
        val state = DeviceControlsState.from(ui, address)
        // A prior tap may already be in flight; only the engine has the current selection.
        assertEquals(AapCommand.SetNoiseControl(NoiseControlMode.ANC), state.command(NoiseControlMode.ANC))
        assertNull(state.command(NoiseControlMode.OFF))
        assertNull(state.command(NoiseControlMode.ADAPTIVE))
        assertEquals(AapCommand.SetNoiseControl(NoiseControlMode.TRANSPARENCY), state.command(NoiseControlMode.TRANSPARENCY))
    }

    @Test fun pendingModeNeverBlocksANewerRequest() {
        val state = DeviceControlsState.from(ui.copy(pendingNoiseControl = NoiseControlMode.TRANSPARENCY), address)
        assertEquals(NoiseControlMode.ANC, state.confirmed)
        assertEquals(NoiseControlMode.TRANSPARENCY, state.selectedMode)
        assertEquals(AapCommand.SetNoiseControl(NoiseControlMode.TRANSPARENCY), state.command(NoiseControlMode.TRANSPARENCY))
        assertEquals(AapCommand.SetNoiseControl(NoiseControlMode.ANC), state.command(NoiseControlMode.ANC))
        assertEquals(AapCommand.SetOneBudAnc(true), state.command(DeviceToggle.ONE_BUD_ANC, true))
    }

    @Test fun strengthIsOnlyOfferedWhenReported() {
        assertNull(DeviceControlsState.from(ui.copy(adaptiveAncStrength = 40), address).adaptiveStrength)
        val withStrength = DeviceControlsState.from(ui.copy(
            capabilities = caps.copy(supportsAdaptiveNoiseStrength = true), adaptiveAncStrength = 40,
        ), address)
        assertEquals(40, withStrength.adaptiveStrength)
        assertEquals(AapCommand.SetAdaptiveAncStrength(70), withStrength.strengthCommand(70))
        assertNull(withStrength.strengthCommand(101))
    }
}
