package com.airpodsksu.bluetooth

import com.airpodsksu.protocol.aap.*
import com.airpodsksu.protocol.ble.BlePodBattery
import com.airpodsksu.protocol.ble.ProximityPairingParser
import org.junit.Assert.*
import org.junit.Test

class BudBatteryTest {
    @Test fun oneBudRemovedButNotWornStopsChargingOnCorrectSide() {
        for (primaryLeft in listOf(true, false)) {
            val packet = ByteArray(27).apply {
                this[0] = 7; this[1] = 25; this[2] = 1; this[3] = 0x0e; this[4] = 0x20
                // Advertising bud outside, other bud in the case, neither worn. Both
                // battery slots still carry their old charging bits.
                this[5] = (0x10 or (if (primaryLeft) 0x20 else 0)).toByte()
                this[6] = 0x88.toByte(); this[7] = 0x38
            }
            val ble = ProximityPairingParser.parse("test", -42, packet)!!
            assertEquals(!primaryLeft, ble.leftInCase)
            assertEquals(primaryLeft, ble.rightInCase)
            for (left in listOf(true, false)) {
                val aap = BatteryReading(if (left) BatteryComponent.LEFT else BatteryComponent.RIGHT, 83, ChargingState.CHARGING)
                val battery = budBattery(aap, 1, PodPlacement.IN_CASE, 2,
                    if (left) ble.left else ble.right, 3, if (left) ble.leftInCase else ble.rightInCase, false)
                assertEquals(BatteryDisplay(83, left != primaryLeft, true), battery)
            }
        }
    }

    @Test fun newerCasePlacementAndBatteryCanRestoreCharging() {
        val aap = BatteryReading(BatteryComponent.RIGHT, 82, ChargingState.CHARGING)
        val oldBle = BlePodBattery(80, false, false)
        assertEquals(true, budBattery(aap, 4, PodPlacement.IN_CASE, 3, oldBle, 1, false, true)?.isCharging)
        assertEquals(false, budBattery(aap, 4, PodPlacement.NOT_IN_EAR, 3, oldBle, 1, true, false)?.isCharging)
    }

    @Test fun lastOutsidePlacementSurvivesBleExpiryAndLaterStaleChargingFlag() {
        val charging = BatteryReading(BatteryComponent.LEFT, 82, ChargingState.CHARGING)
        assertEquals(false, budBattery(charging, 15, PodPlacement.IN_CASE, 5, null, 0,
            false, false, blePlacementAt = 10)?.isCharging)
        assertEquals(true, budBattery(charging, 15, PodPlacement.IN_CASE, 20, null, 0,
            false, false, blePlacementAt = 10)?.isCharging)
    }
}
