package com.airpodsksu.bluetooth

import android.content.SharedPreferences
import com.airpodsksu.data.AppPreferences
import com.airpodsksu.protocol.aap.BatteryLayout
import com.airpodsksu.protocol.ble.AirPods5Variant
import com.airpodsksu.protocol.ble.BleLidState
import com.airpodsksu.protocol.ble.BlePodBattery
import com.airpodsksu.protocol.ble.BleProximitySnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AirPodsCoordinatorTest {

    private fun fakeAppPreferences(initialPopupEnabled: Boolean = true): AppPreferences {
        val map = mutableMapOf<String, Any?>("popup_enabled" to initialPopupEnabled)
        val editor = object : SharedPreferences.Editor {
            override fun putString(key: String, value: String?) = apply { map[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { map[key] = values }
            override fun putInt(key: String, value: Int) = apply { map[key] = value }
            override fun putLong(key: String, value: Long) = apply { map[key] = value }
            override fun putFloat(key: String, value: Float) = apply { map[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { map[key] = value }
            override fun remove(key: String) = apply { map.remove(key) }
            override fun clear() = apply { map.clear() }
            override fun commit() = true
            override fun apply() {}
        }
        val prefs = object : SharedPreferences {
            override fun getAll(): MutableMap<String, *> = map
            override fun getString(key: String, defValue: String?) = map[key] as? String ?: defValue
            @Suppress("UNCHECKED_CAST")
            override fun getStringSet(key: String, defValues: MutableSet<String>?) = map[key] as? MutableSet<String> ?: defValues
            override fun getInt(key: String, defValue: Int) = map[key] as? Int ?: defValue
            override fun getLong(key: String, defValue: Long) = map[key] as? Long ?: defValue
            override fun getFloat(key: String, defValue: Float) = map[key] as? Float ?: defValue
            override fun getBoolean(key: String, defValue: Boolean) = map[key] as? Boolean ?: defValue
            override fun contains(key: String) = map.containsKey(key)
            override fun edit() = editor
            override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
            override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        }
        return AppPreferences(prefs)
    }

    private fun bleSnapshot(lid: BleLidState, nowMs: Long) = BleProximitySnapshot(
        address = "41:22:33:44:55:66",
        rssi = -45,
        isIrkMatch = true,
        layout = BatteryLayout.DUAL_WITH_CASE,
        left = BlePodBattery(90, false, isExact = true),
        right = BlePodBattery(95, false, isExact = true),
        caseBattery = BlePodBattery(70, true, isExact = true),
        singleBattery = null,
        isLeftInEar = false,
        isRightInEar = false,
        lidState = lid,
        colorCode = 0,
        rawHex = "07 19",
        timestampMs = nowMs,
    )

    @Test
    fun popupRespectsMasterSwitchAndDismissesOnCloseOrBluetoothOff() = runTest {
        var now = 100_000L
        val prefs = fakeAppPreferences(initialPopupEnabled = false)
        val coordinator = AirPodsCoordinator(
            preferences = prefs,
            timeProvider = { now },
            scope = backgroundScope,
        )

        val events = mutableListOf<PopupEvent>()
        val job = launch(StandardTestDispatcher(testScheduler)) {
            coordinator.popupEvents.collect { events.add(it) }
        }
        runCurrent()

        // When popup setting is OFF, lid open must NEVER trigger Show
        coordinator.onBleSnapshotReceived("AA:BB:CC:DD:EE:FF", bleSnapshot(BleLidState.OPEN, now))
        runCurrent()
        assertFalse(events.any { it is PopupEvent.Show })

        // Enable popup, close lid then open lid -> Show fires
        prefs.setPopupEnabled(true)
        runCurrent()
        now += 20_000L
        coordinator.onBleSnapshotReceived("AA:BB:CC:DD:EE:FF", bleSnapshot(BleLidState.CLOSED, now))
        runCurrent()
        now += 1_000L
        coordinator.onBleSnapshotReceived("AA:BB:CC:DD:EE:FF", bleSnapshot(BleLidState.OPEN, now))
        runCurrent()
        assertEquals(1, events.count { it is PopupEvent.Show })
        assertEquals(90, coordinator.uiState.value.leftBattery?.percent)
        assertEquals("AA:BB:CC:DD:EE:FF", coordinator.uiState.value.batteryAddress)
        assertEquals(null, coordinator.uiState.value.deviceAddress)

        // Closing lid dismisses popup
        now += 1_000L
        coordinator.onBleSnapshotReceived("AA:BB:CC:DD:EE:FF", bleSnapshot(BleLidState.CLOSED, now))
        runCurrent()
        assertTrue(events.last() is PopupEvent.Dismiss)

        // Turning off Bluetooth clears state and emits Dismiss
        coordinator.onBluetoothStateChanged(false)
        runCurrent()
        assertFalse(coordinator.uiState.value.bluetoothEnabled)
        assertFalse(coordinator.uiState.value.hasAnyBattery)
        assertTrue(events.last() is PopupEvent.Dismiss)

        // Turning off popup while active emits Dismiss
        coordinator.onBluetoothStateChanged(true)
        now += 20_000L
        coordinator.onBleSnapshotReceived("AA:BB:CC:DD:EE:FF", bleSnapshot(BleLidState.OPEN, now))
        runCurrent()
        prefs.setPopupEnabled(false)
        runCurrent()
        assertTrue(events.last() is PopupEvent.Dismiss)

        job.cancel()
    }

    @Test
    fun returningWornBudsToAnOpenCaseDoesNotPopButALidOpenDoes() = runTest {
        var now = 100_000L
        val coordinator = AirPodsCoordinator(fakeAppPreferences(), timeProvider = { now }, scope = backgroundScope)
        val events = mutableListOf<PopupEvent>()
        val job = launch(StandardTestDispatcher(testScheduler)) { coordinator.popupEvents.collect { events.add(it) } }
        runCurrent()
        val mac = "AA:BB:CC:DD:EE:FF"

        // Buds worn (not in case), then put back into the already open case.
        coordinator.onBleSnapshotReceived(mac, bleSnapshot(BleLidState.NOT_IN_CASE, now).copy(isLeftInEar = true, isRightInEar = true))
        now += 3_000L
        coordinator.onBleSnapshotReceived(mac, bleSnapshot(BleLidState.OPEN, now))
        runCurrent()
        assertTrue(events.none { it is PopupEvent.Show })

        // Closing always dismisses; a real reopen pops.
        now += 2_000L
        coordinator.onBleSnapshotReceived(mac, bleSnapshot(BleLidState.CLOSED, now))
        runCurrent()
        assertTrue(events.last() is PopupEvent.Dismiss)
        now += 20_000L
        coordinator.onBleSnapshotReceived(mac, bleSnapshot(BleLidState.CLOSED, now))
        now += 2_000L
        coordinator.onBleSnapshotReceived(mac, bleSnapshot(BleLidState.OPEN, now))
        runCurrent()
        assertEquals(1, events.count { it is PopupEvent.Show })

        // An open case that keeps advertising does not pop again.
        now += 2_000L
        coordinator.onBleSnapshotReceived(mac, bleSnapshot(BleLidState.OPEN, now))
        runCurrent()
        assertEquals(1, events.count { it is PopupEvent.Show })
        job.cancel()
    }

    @Test
    fun budInEarIsNeverShownAsCharging() = runTest {
        val now = 100_000L
        val coordinator = AirPodsCoordinator(fakeAppPreferences(), timeProvider = { now }, scope = backgroundScope)
        coordinator.onBleSnapshotReceived("AA:BB:CC:DD:EE:FF", bleSnapshot(BleLidState.NOT_IN_CASE, now).copy(
            left = BlePodBattery(80, true, isExact = true), right = BlePodBattery(80, true, isExact = true),
            isLeftInEar = true,
        ))
        runCurrent()
        assertEquals(false, coordinator.uiState.value.leftBattery?.isCharging)
        assertEquals(true, coordinator.uiState.value.rightBattery?.isCharging)
    }

    @Test
    fun unverifiedGen5IsOnlyANearbyPreviewAndExpiresWithoutMoreFrames() = runTest {
        val coordinator = AirPodsCoordinator(
            preferences = fakeAppPreferences(),
            timeProvider = { 100_000L + testScheduler.currentTime },
            scope = backgroundScope,
        )
        val events = mutableListOf<PopupEvent>()
        backgroundScope.launch { coordinator.popupEvents.collect { events.add(it) } }
        runCurrent()
        val nearby = bleSnapshot(BleLidState.OPEN, 100_000L).copy(
            airPods5Variant = AirPods5Variant.WIRELESS_CASE, isIrkMatch = false,
        )
        coordinator.onBleSnapshotReceived(null, nearby)
        runCurrent()
        val state = coordinator.uiState.value
        assertEquals(AirPods5Variant.WIRELESS_CASE, state.nearbyPreview?.airPods5Variant)
        assertEquals(90, state.nearbyPreview?.left?.percent)
        assertEquals(null, state.deviceName)
        assertEquals(null, state.batteryAddress)
        assertFalse(state.isConnected)
        assertTrue(events.isEmpty())
        assertTrue(state.capabilities.availableNoiseControlModes.isEmpty())
        assertFalse(state.hasAnyBattery)
        advanceTimeBy(30_001)
        runCurrent()
        assertFalse(coordinator.uiState.value.hasAnyBattery)
        assertEquals(null, coordinator.uiState.value.nearbyPreview)
    }
}
