package com.airpodsksu.bluetooth

/** Main-thread A2DP + HFP membership, never the adapter's global 'connected' bit. */
internal class AudioLinkTracker<T> {
    private val byProfile = mutableMapOf<Int, Set<T>>()
    val devices: Set<T> get() = byProfile.values.flatten().toSet()

    fun snapshot(profile: Int, actualDevices: Set<T>) { byProfile[profile] = actualDevices }

    fun event(profile: Int, device: T, connected: Boolean) {
        val prior = byProfile[profile].orEmpty()
        byProfile[profile] = if (connected) prior + device else prior - device
    }

    fun lostDevice(device: T) { byProfile.replaceAll { _, devices -> devices - device } }
}
