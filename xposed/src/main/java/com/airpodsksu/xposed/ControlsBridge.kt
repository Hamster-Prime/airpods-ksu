package com.airpodsksu.xposed

import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.airpodsksu.bluetooth.AirPodsCoordinator
import com.airpodsksu.protocol.aap.NoiseControlMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// These endpoints carry only the whitelisted controls; no BluetoothDevice, keys or raw packets.
private const val MODULE = "com.airpodsksu.xposed"
private const val SYSTEM_UI = "com.android.systemui"
private const val MODULE_PERMISSION = "$MODULE.permission.DEVICE_CONTROLS"
private const val BT_PRIVILEGED = "android.permission.BLUETOOTH_PRIVILEGED"
private const val QUERY = "$MODULE.controls.QUERY"
private const val SELECT_MODE = "$MODULE.controls.SELECT_MODE"
// Native preferences run as Settings, not as the APK that owns MODULE_PERMISSION.
// Keep only these device-scoped, allowlisted operations on a separately protected receiver.
private const val DETAILS_QUERY = "$MODULE.controls.DETAILS_QUERY"
private const val DETAILS_MODE = "$MODULE.controls.DETAILS_MODE"
private const val DETAILS_TOGGLE = "$MODULE.controls.DETAILS_TOGGLE"
private const val DETAILS_STRENGTH = "$MODULE.controls.DETAILS_STRENGTH"
private const val SETTINGS = "com.android.settings"
private const val LEVEL = "level"
private const val STRENGTH = "strength"
private const val STATE = "$MODULE.controls.STATE"
private const val ADDRESS = "address"
private const val MODE = "mode"
private const val TOGGLE = "toggle"
private const val ENABLED = "enabled"

private inline fun <reified T : Enum<T>> named(name: String?): T? =
    enumValues<T>().firstOrNull { it.name == name }

// Only registered receivers participate; neither package can be launched by a control message.
private fun packet(action: String, pkg: String, address: String): Intent =
    Intent(action).setPackage(pkg).addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY).putExtra(ADDRESS, address)

private fun Context.listen(receiver: BroadcastReceiver, filter: IntentFilter, senderPermission: String) {
    if (Build.VERSION.SDK_INT >= 33) {
        registerReceiver(receiver, filter, senderPermission, null, Context.RECEIVER_EXPORTED)
    } else {
        registerReceiver(receiver, filter, senderPermission, null)
    }
}

/** A read-only feed shared by the visible activity and Settings' Slice provider. */
internal fun Context.observeControls(onState: (String, DeviceControlsState) -> Unit): BroadcastReceiver {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != STATE) return
            val address = intent.getStringExtra(ADDRESS)?.takeIf(BluetoothAdapter::checkBluetoothAddress) ?: return
            onState(address, DeviceControlsState(
                connected = intent.getBooleanExtra("connected", false),
                ready = intent.getBooleanExtra("ready", false),
                name = intent.getStringExtra("name"),
                modes = intent.getStringArrayExtra("modes").orEmpty().mapNotNull { named<NoiseControlMode>(it) },
                confirmed = named<NoiseControlMode>(intent.getStringExtra("confirmed")),
                pending = named<NoiseControlMode>(intent.getStringExtra("pending")),
                toggles = DeviceToggle.entries.filter { intent.hasExtra(it.name) }
                    .associateWith { intent.getBooleanExtra(it.name, false) },
                adaptiveStrength = intent.getIntExtra(STRENGTH, -1).takeIf { it in 0..100 },
            ))
        }
    }
    // Sender must be privileged; sendBroadcast's second argument instead checks its receiver.
    listen(receiver, IntentFilter(STATE), BT_PRIVILEGED)
    return receiver
}

internal fun Context.queryControls(address: String) =
    sendBroadcast(packet(QUERY, SYSTEM_UI, address), BT_PRIVILEGED)

internal fun Context.selectDeviceMode(address: String, mode: NoiseControlMode) =
    sendBroadcast(packet(SELECT_MODE, SYSTEM_UI, address).putExtra(MODE, mode.name), BT_PRIVILEGED)

internal fun Context.queryFromDetails(address: String) =
    sendBroadcast(packet(DETAILS_QUERY, SYSTEM_UI, address), BT_PRIVILEGED)

internal fun Context.selectFromDetails(address: String, mode: NoiseControlMode) =
    sendBroadcast(packet(DETAILS_MODE, SYSTEM_UI, address).putExtra(MODE, mode.name), BT_PRIVILEGED)

internal fun Context.toggleFromDetails(address: String, toggle: DeviceToggle, enabled: Boolean) =
    sendBroadcast(packet(DETAILS_TOGGLE, SYSTEM_UI, address)
        .putExtra(TOGGLE, toggle.name).putExtra(ENABLED, enabled), BT_PRIVILEGED)

internal fun Context.strengthFromDetails(address: String, level: Int) =
    sendBroadcast(packet(DETAILS_STRENGTH, SYSTEM_UI, address).putExtra(LEVEL, level), BT_PRIVILEGED)

/** SystemUI side. Both directions are package-targeted and permission-protected. */
internal class ControlsBridge(private val context: Context, private val coordinator: AirPodsCoordinator) {
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val address = intent.getStringExtra(ADDRESS)?.takeIf(BluetoothAdapter::checkBluetoothAddress) ?: return
            val state = DeviceControlsState.from(coordinator.uiState.value, address)
            val command = when (intent.action) {
                QUERY, DETAILS_QUERY -> { publish(address, state); return }
                SELECT_MODE, DETAILS_MODE -> named<NoiseControlMode>(intent.getStringExtra(MODE))?.let { state.command(it) }
                DETAILS_TOGGLE -> if (intent.hasExtra(ENABLED)) {
                    named<DeviceToggle>(intent.getStringExtra(TOGGLE))?.let {
                        state.command(it, intent.getBooleanExtra(ENABLED, false))
                    }
                } else null
                DETAILS_STRENGTH -> state.strengthCommand(intent.getIntExtra(LEVEL, -1))
                else -> return
            }
            // A rejected click may not change the coordinator StateFlow; explicitly
            // restore the widget that Settings already toggled on the user's tap.
            if (command == null || !coordinator.sendSettingForDevice(address, command)) {
                publish(address, DeviceControlsState.from(coordinator.uiState.value, address))
            }
        }
    }

    fun start(scope: CoroutineScope) {
        context.listen(receiver, IntentFilter(QUERY).apply { addAction(SELECT_MODE) }, MODULE_PERMISSION)
        // A separate receiver instance is required: Android retains the permission of the
        // first registration for some re-registrations of the same Binder receiver.
        context.listen(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action in setOf(DETAILS_QUERY, DETAILS_MODE, DETAILS_TOGGLE, DETAILS_STRENGTH)) {
                    receiver.onReceive(context, intent)
                }
            }
        }, IntentFilter(DETAILS_QUERY).apply { addAction(DETAILS_MODE); addAction(DETAILS_TOGGLE); addAction(DETAILS_STRENGTH) }, BT_PRIVILEGED)
        scope.launch(Dispatchers.Main.immediate) {
            var previous: Pair<String, DeviceControlsState>? = null
            coordinator.uiState.collect { ui ->
                val current = ui.deviceAddress?.let { it to DeviceControlsState.from(ui, it) }
                if (previous != current) {
                    previous?.first?.takeIf { it != current?.first }?.let {
                        publish(it, DeviceControlsState.from(ui, it))
                    }
                    current?.let { publish(it.first, it.second) }
                    previous = current
                }
            }
        }
    }

    private fun publish(address: String, state: DeviceControlsState) {
        val intent = packet(STATE, MODULE, address)
            .putExtra("connected", state.connected).putExtra("ready", state.ready).putExtra("name", state.name)
            .putExtra("modes", state.modes.map { it.name }.toTypedArray())
            .putExtra("confirmed", state.confirmed?.name).putExtra("pending", state.pending?.name)
        state.toggles.forEach { (key, enabled) -> intent.putExtra(key.name, enabled) }
        state.adaptiveStrength?.let { intent.putExtra(STRENGTH, it) }
        // Only the module APK, which holds its own signature permission, may receive state.
        runCatching {
            context.sendBroadcast(intent, MODULE_PERMISSION)
            context.sendBroadcast(Intent(intent).setPackage(SETTINGS), BT_PRIVILEGED)
        }
            .onFailure { XLog.e("无法向控件页发送状态", it) }
    }
}
