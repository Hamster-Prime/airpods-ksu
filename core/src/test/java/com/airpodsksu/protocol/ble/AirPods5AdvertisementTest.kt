package com.airpodsksu.protocol.ble

import com.airpodsksu.protocol.aap.BatteryLayout
import org.junit.Assert.*
import org.junit.Test

/**
 * Public portions of CAPod AirPodsGen5Test and AirPodsGen5WirelessTest (#713/#715).
 * No keys or real private tail: only public (10% increment) readings are asserted.
 */
class AirPods5AdvertisementTest {
    private fun bytes(hex: String) = hex.split(' ').map { it.toInt(16).toByte() }.toByteArray()
    private fun advert(prefix: String) = bytes(prefix) + ByteArray(16)
    private fun parse(frame: ByteArray) = ProximityPairingParser.parse("40:00:00:00:00:00", -47, frame)

    @Test fun standardCaseReportsLidTransitionsAndThreeChargingSlots() {
        val open = parse(advert("07 19 01 36 20 15 99 F9 51 00 04"))!!
        val closed = parse(advert("07 19 01 36 20 15 99 F9 59 00 04"))!!
        assertEquals(AirPods5Variant.STANDARD_CASE, open.airPods5Variant)
        assertEquals(BatteryLayout.DUAL_WITH_CASE, open.layout)
        assertEquals(BleLidState.OPEN, open.lidState)
        assertEquals(BleLidState.CLOSED, closed.lidState)
        assertEquals(List(3) { BlePodBattery(90, true, false) }, listOf(open.left, open.right, open.caseBattery))
        assertFalse(open.isLeftInEar || open.isRightInEar)
    }

    @Test fun wirelessCaseReadingsStayOnCorrectSidesAcrossPrimaryFlip() {
        val closed = parse(advert("07 19 01 30 20 55 A9 B9 5A 00 04"))!!
        val open = parse(advert("07 19 01 30 20 25 9A B9 53 00 00"))!!
        assertEquals(AirPods5Variant.WIRELESS_CASE, closed.airPods5Variant)
        assertEquals(BleLidState.CLOSED, closed.lidState)
        assertEquals(BleLidState.OPEN, open.lidState)
        for (frame in listOf(closed, open)) {
            assertEquals(BlePodBattery(100, true, false), frame.left)
            assertEquals(BlePodBattery(90, true, false), frame.right)
            assertEquals(BlePodBattery(90, false, false), frame.caseBattery)
        }
        val worn = parse(advert("07 19 01 30 20 0B A9 8F 13 00 05"))!!
        assertTrue(worn.isLeftInEar && worn.isRightInEar)
        assertEquals(BleLidState.NOT_IN_CASE, worn.lidState)
        assertNull(worn.caseBattery)
    }

    @Test fun unsupportedLayoutsAndTruncationsAreNotDecodedAsLegacyBatteries() {
        val frame = advert("07 19 01 30 20 25 9A B9 53 00 00")
        assertNull(parse(frame.copyOf(14)))
        assertNull(parse(advert("07 19 07 30 20 25 9A B9 53 00 00")))
        assertNull(parse(bytes("07 09 01 36 20 15 99 F9 51 00 04")))
        assertNull(parse(advert("07 19 01 20 36 25 9A B9 53 00 00"))?.airPods5Variant)
        // Independent records, prior empty and unrelated pairing records, upper length flags (#859).
        val combined = bytes("10 00 07 01 04") + frame.apply { this[1] = 0xF9.toByte() }
        assertEquals(AirPods5Variant.WIRELESS_CASE, parse(combined)?.airPods5Variant)
    }

    @Test fun missingPodDoesNotTurnGen5IntoAHeadset() {
        // Synthetic boundary: a single available nibble is still a bud on this dual-pod format.
        val frame = parse(advert("07 19 01 30 20 20 F8 0F 00 00 00"))!!
        assertEquals(BatteryLayout.DUAL_WITH_CASE, frame.layout)
        assertEquals(80, frame.left?.percent)
        assertNull(frame.right)
        assertNull(frame.caseBattery)
        assertNull(frame.singleBattery)
    }
}
