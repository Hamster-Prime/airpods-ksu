package com.airpodsksu.protocol.ble

import com.airpodsksu.protocol.aap.BatteryLayout

enum class BleLidState {
    OPEN,
    CLOSED,
    NOT_IN_CASE,
    UNKNOWN,
}

data class BlePodBattery(
    val percent: Int?,
    val isCharging: Boolean,
    val isExact: Boolean,
)

data class BleProximitySnapshot(
    val address: String,
    val rssi: Int,
    val isIrkMatch: Boolean,
    val layout: BatteryLayout,
    val left: BlePodBattery?,
    val right: BlePodBattery?,
    val caseBattery: BlePodBattery?,
    val singleBattery: BlePodBattery?,
    val isLeftInEar: Boolean,
    val isRightInEar: Boolean,
    val lidState: BleLidState,
    val colorCode: Int,
    val rawHex: String,
    val timestampMs: Long,
    val airPods5Variant: AirPods5Variant? = null,
    /** The advertising (primary) bud is the left one. */
    val primaryIsLeft: Boolean = true,
    /** Physical case occupancy, separate from wear sensors and the last battery flag. */
    val leftInCase: Boolean? = null,
    val rightInCase: Boolean? = null,
)

/**
 * Parses Apple Continuity 0x07 Proximity Pairing advertisements.
 * Sources: adolfintel/OpenPods PodsStatus.java & d4rken-org/capod DualApplePods.kt / ApplePods.kt.
 */
object ProximityPairingParser {

    fun parse(
        address: String,
        rssi: Int,
        manufacturerData: ByteArray,
        encKey: ByteArray? = null,
        isIrkMatch: Boolean = false,
        timestampMs: Long = System.currentTimeMillis(),
    ): BleProximitySnapshot? {
        val data = ContinuityDecoder.extractProximityPayload(manufacturerData) ?: return null
        return parsePayload(address, rssi, data, encKey, isIrkMatch, timestampMs)
    }

    /** Caller has checked the 25-byte type/subtype in ContinuityDecoder. */
    internal fun parsePayload(
        address: String,
        rssi: Int,
        data: ByteArray,
        encKey: ByteArray? = null,
        isIrkMatch: Boolean = false,
        timestampMs: Long = System.currentTimeMillis(),
    ): BleProximitySnapshot {
        val variant = AirPods5Variant.fromProductBytes(data[1], data[2])
        val pubStatus = data[3].toInt() and 0xFF
        val pubPodsBattery = data[4].toInt() and 0xFF
        val pubByte5 = data[5].toInt() and 0xFF
        val pubFlags = (pubByte5 ushr 4) and 0x0F
        val pubCaseNibble = pubByte5 and 0x0F
        val pubCaseLidState = data[6].toInt() and 0xFF
        val colorCode = data[7].toInt() and 0xFF

        // Bit 5 set => left pod is primary; unset => nibbles and flags are flipped.
        val isFlipped = (pubStatus and (1 shl 5)) == 0
        val isThisPodInCase = (pubStatus and (1 shl 6)) != 0
        val isOnePodInCase = (pubStatus and (1 shl 4)) != 0
        val areBothPodsInCase = (pubStatus and (1 shl 2)) != 0
        val hasCaseContext = isThisPodInCase || isOnePodInCase || areBothPodsInCase
        val lidReliable = isThisPodInCase || areBothPodsInCase

        val lidState = when {
            !hasCaseContext -> BleLidState.NOT_IN_CASE
            !lidReliable -> BleLidState.UNKNOWN
            ((pubCaseLidState ushr 3) and 0x01) == 0 -> BleLidState.OPEN
            else -> BleLidState.CLOSED
        }

        val earFlip = isFlipped xor isThisPodInCase
        val isLeftInEar = (pubStatus and (if (earFlip) (1 shl 3) else (1 shl 1))) != 0
        val isRightInEar = (pubStatus and (if (earFlip) (1 shl 1) else (1 shl 3))) != 0

        val lowerNibble = pubPodsBattery and 0x0F
        val upperNibble = (pubPodsBattery ushr 4) and 0x0F

        val decrypted = if (encKey != null && data.size == ContinuityDecoder.PROXIMITY_MESSAGE_LENGTH) {
            ProximityDecrypter.decrypt(data, encKey)
        } else {
            null
        }

        val pubLeftNibble = if (isFlipped) upperNibble else lowerNibble
        val pubRightNibble = if (isFlipped) lowerNibble else upperNibble
        val pubLeftCharging = (pubFlags and (if (isFlipped) 0x02 else 0x01)) != 0
        val pubRightCharging = (pubFlags and (if (isFlipped) 0x01 else 0x02)) != 0
        val pubCaseCharging = (pubFlags and 0x04) != 0

        val privLeft = decrypted?.let { ProximityDecrypter.readBatterySlot(it, if (isFlipped) 2 else 1) }
        val privRight = decrypted?.let { ProximityDecrypter.readBatterySlot(it, if (isFlipped) 1 else 2) }
        val privCase = decrypted?.let { ProximityDecrypter.readBatterySlot(it, 3) }
        val privSingle = decrypted?.let { ProximityDecrypter.readBatterySlot(it, 1) }

        val leftBattery = buildPodBattery(privLeft, pubLeftNibble, pubLeftCharging)
        val rightBattery = buildPodBattery(privRight, pubRightNibble, pubRightCharging)
        val caseBattery = buildPodBattery(privCase, pubCaseNibble, pubCaseCharging)
        val singleRaw = buildPodBattery(privSingle, lowerNibble, (pubFlags and 0x01) != 0)

        // The two Gen 5 records are documented dual-pod payloads: an absent
        // second bud is not a single headset. This selects the wire layout, not features.
        val layout = when {
            variant != null -> BatteryLayout.DUAL_WITH_CASE
            caseBattery != null || hasCaseContext -> BatteryLayout.DUAL_WITH_CASE
            upperNibble == 15 && pubCaseNibble == 15 && lowerNibble <= 10 && !hasCaseContext -> BatteryLayout.SINGLE_HEADSET
            leftBattery != null && rightBattery != null -> BatteryLayout.DUAL_WITH_CASE
            singleRaw != null -> BatteryLayout.SINGLE_HEADSET
            else -> BatteryLayout.UNKNOWN
        }

        // Public bytes only; no raw private payload in local diagnostics.
        val hex = "07 19 " + data.take(9).joinToString(" ") { "%02X".format(it) }
        val primaryInCase = isThisPodInCase || areBothPodsInCase
        val secondaryInCase = areBothPodsInCase || (isOnePodInCase && !isThisPodInCase)
        return BleProximitySnapshot(
            address = address,
            rssi = rssi,
            isIrkMatch = isIrkMatch,
            layout = layout,
            left = if (layout != BatteryLayout.SINGLE_HEADSET) leftBattery else null,
            right = if (layout != BatteryLayout.SINGLE_HEADSET) rightBattery else null,
            caseBattery = if (layout != BatteryLayout.SINGLE_HEADSET) caseBattery else null,
            singleBattery = if (layout == BatteryLayout.SINGLE_HEADSET) singleRaw else null,
            isLeftInEar = isLeftInEar,
            isRightInEar = isRightInEar,
            lidState = lidState,
            colorCode = colorCode,
            rawHex = hex,
            timestampMs = timestampMs,
            airPods5Variant = variant,
            primaryIsLeft = !isFlipped,
            leftInCase = (if (isFlipped) secondaryInCase else primaryInCase).takeIf { layout == BatteryLayout.DUAL_WITH_CASE },
            rightInCase = (if (isFlipped) primaryInCase else secondaryInCase).takeIf { layout == BatteryLayout.DUAL_WITH_CASE },
        )
    }

    private fun buildPodBattery(
        priv: DecryptedBatterySlot?,
        pubNibble: Int,
        pubCharging: Boolean,
    ): BlePodBattery? {
        if (priv != null) {
            return BlePodBattery(percent = priv.percent, isCharging = priv.isCharging, isExact = true)
        }
        val pct = decodeDecile(pubNibble) ?: return null
        return BlePodBattery(percent = pct, isCharging = pubCharging, isExact = false)
    }

    private fun decodeDecile(nibble: Int): Int? = when {
        nibble == 15 -> null
        nibble > 10 -> 100
        else -> nibble * 10
    }
}
