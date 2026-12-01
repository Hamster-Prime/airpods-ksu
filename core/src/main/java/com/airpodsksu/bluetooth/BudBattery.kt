package com.airpodsksu.bluetooth

import com.airpodsksu.protocol.aap.BatteryReading
import com.airpodsksu.protocol.aap.PodPlacement
import com.airpodsksu.protocol.ble.BlePodBattery

/** Percent and charging are independent: an exact but old AAP percent is useful even
 * when a newer BLE frame reports that this particular bud has left the case. */
internal fun budBattery(
    aap: BatteryReading?, batteryAt: Long, placement: PodPlacement?, placementAt: Long,
    ble: BlePodBattery?, bleAt: Long, inCase: Boolean?, inEar: Boolean,
    blePlacementAt: Long = bleAt,
): BatteryDisplay? {
    val level = aap?.percent ?: ble?.percent ?: return null
    val bleInCase = if (inEar) false else inCase
    val aapInCase = when (placement) {
        PodPlacement.IN_CASE -> true
        PodPlacement.NOT_IN_EAR, PodPlacement.IN_EAR -> false
        else -> null
    }
    val physicallyInCase = if (bleInCase != null && (aapInCase == null || blePlacementAt >= placementAt)) bleInCase else aapInCase
    val charging = if (ble != null && (aap == null || bleAt >= batteryAt)) ble.isCharging else aap?.charging?.isCharging == true
    return BatteryDisplay(level, charging && physicallyInCase != false, isExact = aap != null || ble?.isExact == true)
}
