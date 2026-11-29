package com.airpodsksu.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import com.airpodsksu.protocol.ble.ContinuityDecoder

@SuppressLint("MissingPermission")
object AppleDeviceDetector {

    private val APPLE_UUID_STRINGS = (
        ContinuityDecoder.APPLE_BLE_FEATURE_UUIDS.map { it.uuid.toString().lowercase() } +
            listOf(
                "00000000-deca-fade-deca-deafdecacafe",
                "a82efa21-ae5c-3dde-9bbc-f16da7b16c5a",
                "8901dfa8-5c7e-4d8f-9f0c-c2b70683f5f0",
            )
        ).toSet()

    fun isAppleHeadset(device: BluetoothDevice, knownMacs: Set<String> = emptySet()): Boolean {
        if (device.address in knownMacs) {
            return true
        }
        val uuids = runCatching { device.uuids }.getOrNull()
        if (uuids != null && uuids.any { it.uuid.toString().lowercase() in APPLE_UUID_STRINGS }) {
            return true
        }
        val name = runCatching { device.name }.getOrNull().orEmpty()
        return name.contains("airpods", ignoreCase = true) ||
            name.contains("beats", ignoreCase = true)
    }

    fun findBondedAppleHeadsets(adapter: BluetoothAdapter?, knownMacs: Set<String> = emptySet()): List<BluetoothDevice> {
        if (adapter == null) return emptyList()
        return runCatching {
            adapter.bondedDevices.orEmpty().filter { isAppleHeadset(it, knownMacs) }
        }.getOrDefault(emptyList())
    }
}
