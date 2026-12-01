package com.airpodsksu.protocol.aap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicCapabilityEngineTest {

    @Test
    fun metadataAloneNeverUnlocksFeaturesNoHardcodedModelTable() {
        var caps = ObservedCapabilities()
        caps = DynamicCapabilityEngine.reduce(
            caps,
            DecodedAapEvent.Metadata(DeviceMetadata(name = "AirPods Pro 2", modelNumber = "A3048")),
        )
        assertFalse(caps.supportsNoiseControl)
        assertFalse(caps.supportsAdaptive)
        assertTrue(caps.availableNoiseControlModes.isEmpty())
    }

    @Test
    fun legacyNonAncAirPodsRevealNoNoiseControl() {
        var caps = ObservedCapabilities()
        caps = DynamicCapabilityEngine.reduce(
            caps,
            DecodedAapEvent.Batteries(
                mapOf(
                    BatteryComponent.LEFT to BatteryReading(BatteryComponent.LEFT, 90, ChargingState.DISCHARGING),
                    BatteryComponent.RIGHT to BatteryReading(BatteryComponent.RIGHT, 88, ChargingState.DISCHARGING),
                    BatteryComponent.CASE to BatteryReading(BatteryComponent.CASE, 70, ChargingState.DISCHARGING),
                ),
            ),
        )
        caps = DynamicCapabilityEngine.reduce(
            caps,
            DecodedAapEvent.EarDetection(PodPlacement.IN_EAR, PodPlacement.IN_EAR),
        )

        assertEquals(BatteryLayout.DUAL_WITH_CASE, caps.batteryLayout)
        assertTrue(caps.supportsEarDetection)
        assertFalse(caps.supportsNoiseControl)
        assertFalse(caps.supportsAdaptive)
        assertTrue(caps.availableNoiseControlModes.isEmpty())
    }

    @Test
    fun pro1OrAncOnlyWithoutAdaptiveSignalsDoesNotShowAdaptive() {
        var caps = ObservedCapabilities()
        caps = DynamicCapabilityEngine.reduce(caps, DecodedAapEvent.NoiseControl(NoiseControlMode.ANC))
        caps = DynamicCapabilityEngine.reduce(caps, DecodedAapEvent.ListeningModeCycle(0x07)) // Off+ANC+Transparency

        assertTrue(caps.supportsNoiseControl)
        assertFalse(caps.supportsAdaptive)
        assertEquals(
            listOf(NoiseControlMode.OFF, NoiseControlMode.ANC, NoiseControlMode.TRANSPARENCY),
            caps.availableNoiseControlModes,
        )
    }

    @Test
    fun explicitPodSlotsUpgradeAnInitialAggregateBatteryAndStayDual() {
        val single = DecodedAapEvent.Batteries(mapOf(BatteryComponent.SINGLE to
            BatteryReading(BatteryComponent.SINGLE, 75, ChargingState.DISCHARGING)))
        val first = DynamicCapabilityEngine.reduce(ObservedCapabilities(), single)
        val components = DynamicCapabilityEngine.reduce(first, DecodedAapEvent.Batteries(
            mapOf(BatteryComponent.LEFT to BatteryReading(BatteryComponent.LEFT, 70, ChargingState.CHARGING))))
        assertEquals(BatteryLayout.DUAL_WITH_CASE, components.batteryLayout)
        assertEquals(BatteryLayout.DUAL_WITH_CASE, DynamicCapabilityEngine.reduce(components, single).batteryLayout)
    }

    @Test
    fun singleHeadsetLayoutInferredFromSingleBatteryComponent() {
        var caps = ObservedCapabilities()
        caps = DynamicCapabilityEngine.reduce(
            caps,
            DecodedAapEvent.Batteries(
                mapOf(BatteryComponent.SINGLE to BatteryReading(BatteryComponent.SINGLE, 75, ChargingState.DISCHARGING)),
            ),
        )
        caps = DynamicCapabilityEngine.reduce(caps, DecodedAapEvent.NoiseControl(NoiseControlMode.TRANSPARENCY))

        assertEquals(BatteryLayout.SINGLE_HEADSET, caps.batteryLayout)
        // Any ANC-capable headset (e.g. AirPods Max) always exposes OFF/ANC/TRANSPARENCY once
        // listening control is observed, even before a 0x1A cycle mask arrives.
        assertEquals(
            listOf(NoiseControlMode.OFF, NoiseControlMode.ANC, NoiseControlMode.TRANSPARENCY),
            caps.availableNoiseControlModes,
        )
    }

    @Test
    fun partialCycleMaskStillExposesFullAncTransparencyAndAdaptive() {
        // Regression test: AirPods 5 / Pro 2 stem cycle mask (0x1A) often contains only a subset
        // (e.g. OFF+ADAPTIVE = 0x09 or ANC+TRANSPARENCY = 0x06), yet the headset supports all four
        // modes: OFF, ANC, TRANSPARENCY, ADAPTIVE.
        var caps = DynamicCapabilityEngine.reduce(ObservedCapabilities(), DecodedAapEvent.AllowOffOption(true))
        assertTrue(caps.availableNoiseControlModes.isEmpty())

        caps = DynamicCapabilityEngine.reduce(caps, DecodedAapEvent.NoiseControl(NoiseControlMode.ANC))
        assertEquals(
            listOf(NoiseControlMode.OFF, NoiseControlMode.ANC, NoiseControlMode.TRANSPARENCY),
            caps.availableNoiseControlModes,
        )

        // Cycle mask with OFF + ADAPTIVE (0x09) unlocks all four modes; AllowOffOption=false hides OFF
        caps = DynamicCapabilityEngine.reduce(caps, DecodedAapEvent.ListeningModeCycle(0x09))
        assertEquals(
            listOf(NoiseControlMode.OFF, NoiseControlMode.ANC, NoiseControlMode.TRANSPARENCY, NoiseControlMode.ADAPTIVE),
            caps.availableNoiseControlModes,
        )

        caps = DynamicCapabilityEngine.reduce(caps, DecodedAapEvent.AllowOffOption(false))
        assertEquals(
            listOf(NoiseControlMode.ANC, NoiseControlMode.TRANSPARENCY, NoiseControlMode.ADAPTIVE),
            caps.availableNoiseControlModes,
        )
    }

    @Test
    fun adaptiveStrengthAndOneBudAncUnlockCorrespondingNoiseModesWhileUnrelatedEventsDoNot() {
        var caps = ObservedCapabilities()
        for (event in listOf(
            DecodedAapEvent.ConversationDetectToggle(false),
            DecodedAapEvent.PersonalizedVolumeToggle(true),
            DecodedAapEvent.ConversationAwarenessActivity(true, 1),
            DecodedAapEvent.AdaptiveVolumeEvent(byteArrayOf(1)),
            DecodedAapEvent.ListeningModeCycle(0),
        )) caps = DynamicCapabilityEngine.reduce(caps, event)
        assertFalse(caps.supportsAdaptive)
        assertTrue(caps.availableNoiseControlModes.isEmpty())

        // OneBudAnc implies ANC capability (OFF/ANC/TRANSPARENCY) without Adaptive
        val ancOnly = DynamicCapabilityEngine.reduce(caps, DecodedAapEvent.OneBudAnc(true))
        assertTrue(ancOnly.supportsNoiseControl)
        assertFalse(ancOnly.supportsAdaptive)
        assertEquals(
            listOf(NoiseControlMode.OFF, NoiseControlMode.ANC, NoiseControlMode.TRANSPARENCY),
            ancOnly.availableNoiseControlModes,
        )

        // AdaptiveAncStrength (0x2E) is direct evidence of Adaptive Audio support
        val withAdaptive = DynamicCapabilityEngine.reduce(caps, DecodedAapEvent.AdaptiveAncStrength(80))
        assertTrue(withAdaptive.supportsAdaptiveNoiseStrength)
        assertTrue(withAdaptive.supportsAdaptive)
        assertEquals(
            listOf(NoiseControlMode.OFF, NoiseControlMode.ANC, NoiseControlMode.TRANSPARENCY, NoiseControlMode.ADAPTIVE),
            withAdaptive.availableNoiseControlModes,
        )
    }
}
