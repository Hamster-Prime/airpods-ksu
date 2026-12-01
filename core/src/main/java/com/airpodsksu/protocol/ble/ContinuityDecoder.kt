package com.airpodsksu.protocol.ble

import android.bluetooth.le.ScanFilter
import android.os.ParcelUuid

data class ContinuityMessage(
    val type: Int,
    val length: Int,
    val data: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ContinuityMessage) return false
        return type == other.type && length == other.length && data.contentEquals(other.data)
    }

    override fun hashCode(): Int = 31 * (31 * type + length) + data.contentHashCode()
}

/**
 * Display identity only. CAPod #713 and commit 6eb49325 match these two on-air byte
 * sequences to the reporters' case variants. Never infer control support from them.
 */
enum class AirPods5Variant(val labelZh: String) {
    STANDARD_CASE("AirPods 5（标准充电盒）"),
    WIRELESS_CASE("AirPods 5（无线充电盒）");

    companion object {
        fun fromProductBytes(first: Byte, second: Byte): AirPods5Variant? = when {
            first == 0x36.toByte() && second == 0x20.toByte() -> STANDARD_CASE
            first == 0x30.toByte() && second == 0x20.toByte() -> WIRELESS_CASE
            else -> null
        }
    }
}

object ContinuityDecoder {
    const val APPLE_COMPANY_ID = 0x004C
    const val TYPE_PROXIMITY_PAIRING = 0x07
    const val PROXIMITY_MESSAGE_LENGTH = 25
    const val PLAINTEXT_PREFIX = 0x01

    val APPLE_BLE_FEATURE_UUIDS: Set<ParcelUuid> = setOf(
        ParcelUuid.fromString("74ec2172-0bad-4d01-8f77-997b2be0722a"),
        ParcelUuid.fromString("2a72e02b-7b99-778f-014d-ad0b7221ec74"),
    )

    fun decodeManufacturerData(manufacturerData: ByteArray): List<ContinuityMessage> {
        val messages = mutableListOf<ContinuityMessage>()
        var offset = 0
        while (offset + 2 <= manufacturerData.size) {
            val type = manufacturerData[offset].toInt() and 0xFF
            // The high three bits are flags on newer Apple advertisements.  They are
            // not part of the record length (LibrePods PR #859 documents this for the
            // AirPods 5 case advertiser).
            val len = manufacturerData[offset + 1].toInt() and 0x1F
            if (len == 0) {
                // Some scanners prepend an empty Apple TLV. Do not spin forever on it.
                offset += 2
                continue
            }
            val start = offset + 2
            val end = start + len
            if (end > manufacturerData.size) {
                break
            }
            messages.add(
                ContinuityMessage(
                    type = type,
                    length = len,
                    data = manufacturerData.copyOfRange(start, end),
                ),
            )
            offset = end
        }
        return messages
    }

    fun extractProximityPayload(manufacturerData: ByteArray): ByteArray? {
        return decodeManufacturerData(manufacturerData).firstOrNull {
            it.type == TYPE_PROXIMITY_PAIRING && it.length == PROXIMITY_MESSAGE_LENGTH &&
                (it.data[0].toInt() and 0xFF) == PLAINTEXT_PREFIX
        }?.data
    }

    fun buildScanFilters(): List<ScanFilter> {
        // A valid proximity record may follow another Apple TLV. Hardware matching at
        // a fixed offset loses these frames; filter on company ID, then validate TLVs.
        return listOf(ScanFilter.Builder().setManufacturerData(APPLE_COMPANY_ID, byteArrayOf()).build())
    }
}
