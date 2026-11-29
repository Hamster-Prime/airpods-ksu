package com.airpodsksu.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.airpodsksu.AirPodsApp
import com.airpodsksu.bluetooth.AppleDeviceDetector
import com.airpodsksu.bluetooth.AudioLinkTracker
import com.airpodsksu.bluetooth.BleMonitor
import com.airpodsksu.bluetooth.PopupEvent
import com.airpodsksu.ksu.ModuleRuntimeGuard
import com.airpodsksu.overlay.PopupOverlayController
import com.airpodsksu.protocol.aap.NoiseControlMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

@SuppressLint("MissingPermission")
class AirPodsForegroundService : Service() {
    private val app get() = application as AirPodsApp
    private val coordinator get() = app.coordinator
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var overlay: PopupOverlayController? = null
    private var monitor: BleMonitor? = null
    private var profiles: ProfileWatch? = null
    private var registered = false
    private var running = false
    private val adapter get() = getSystemService(BluetoothManager::class.java)?.adapter

    // Do not reject the boot stamp in onCreate: that callback cannot see the start Intent.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (intent?.action == ACTION_MODULE_BOOT && !ModuleRuntimeGuard.markModuleBoot(this)) {
                return reject("无法保存模块启动状态", startId)
            }
            if (ModuleRuntimeGuard.isDisabledByKernelSu(this)) return reject(MODULE_INACTIVE, startId)
            if (!hasRequiredBluetoothPermissions(this)) return reject(MISSING_PERMISSION, startId)
            if (!running) {
                val nm = AirPodsNotificationManager(this).apply { ensureChannels() }
                startForeground(
                    AirPodsNotificationManager.NOTIFICATION_ID,
                    nm.buildNotification(coordinator.uiState.value, app.preferences.state.value.ongoingNotificationEnabled),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                )
                startMonitoring(nm)
                running = true
            }
            if (intent?.action == ACTION_SWITCH_NOISE_MODE) {
                val wire = intent.getIntExtra(EXTRA_NOISE_MODE_WIRE, -1)
                NoiseControlMode.fromWire(wire)?.let { mode ->
                    coordinator.switchNoiseControl(mode)
                }
            }
            issue.value = null
            return START_STICKY
        } catch (e: RuntimeException) {
            Log.w(TAG, "Unable to start connected-device monitor", e)
            return reject("无法启动监听：${e.javaClass.simpleName}。请检查权限后重新打开应用。", startId)
        }
    }

    private fun reject(message: String, startId: Int): Int {
        issue.value = message
        stopSelfResult(startId)
        return START_NOT_STICKY
    }

    private fun startMonitoring(nm: AirPodsNotificationManager) {
        overlay = PopupOverlayController(this, app.preferences, coordinator::switchNoiseControl)
        monitor = BleMonitor(adapter, app.keyStore, coordinator::onBleSnapshotReceived, coordinator::onScanLog)
        serviceScope.launch {
            combine(coordinator.uiState, app.preferences.state) { ui, prefs -> ui to prefs }
                .collect { (ui, prefs) ->
                    nm.update(ui, prefs.ongoingNotificationEnabled)
                    overlay?.updateState(ui)
                }
        }
        serviceScope.launch {
            coordinator.popupEvents.collect {
                when (it) {
                    is PopupEvent.Show -> overlay?.show(coordinator.uiState.value)
                    is PopupEvent.Dismiss -> overlay?.dismiss()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        // These are protected platform broadcasts from the Bluetooth stack; that
        // stack does not always run as the system UID. Do not export any custom action.
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_EXPORTED)
        else registerReceiver(receiver, filter)
        registered = true
        bluetoothChanged(adapter?.isEnabled == true)
    }

    private val receiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(context: Context, intent: Intent) {
            if (!hasRequiredBluetoothPermissions(context)) {
                issue.value = MISSING_PERMISSION
                stopSelf()
                return
            }
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                    BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> bluetoothChanged(false)
                    BluetoothAdapter.STATE_ON -> bluetoothChanged(true)
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                    val watch = profiles ?: return
                    if (intent.action == BluetoothDevice.ACTION_ACL_DISCONNECTED) {
                        watch.links.lostDevice(device)
                    } else {
                        val profile = if (intent.action == BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                            BluetoothProfile.A2DP else BluetoothProfile.HEADSET
                        when (intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)) {
                            BluetoothProfile.STATE_CONNECTED -> watch.links.event(profile, device, true)
                            BluetoothProfile.STATE_DISCONNECTED -> watch.links.event(profile, device, false)
                            else -> return
                        }
                    }
                    watch.reconcile()
                }
            }
        }
    }

    private fun bluetoothChanged(enabled: Boolean) {
        if (!enabled) {
            monitor?.stopScanning()
            profiles?.close()
            profiles = null
            coordinator.onBluetoothStateChanged(false)
        } else if (profiles == null) {
            coordinator.onBluetoothStateChanged(true)
            monitor?.startScanning()
            adapter?.let { bt ->
                val watch = ProfileWatch(bt)
                // Record identity before registering for asynchronous callbacks.
                profiles = watch
                watch.open()
            }
        }
    }

    /** Read-only profile proxies: do not connect/disconnect devices or change audio routing. */
    private inner class ProfileWatch(private val bt: BluetoothAdapter) : BluetoothProfile.ServiceListener {
        val links = AudioLinkTracker<BluetoothDevice>()
        private val proxies = mutableMapOf<Int, BluetoothProfile>()
        private var selected: BluetoothDevice? = null
        fun open() {
            listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET).forEach {
                bt.getProfileProxy(this@AirPodsForegroundService, this, it)
            }
        }
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profiles !== this) {
                bt.closeProfileProxy(profile, proxy)
                return
            }
            proxies[profile] = proxy
            val devices = runCatching { proxy.connectedDevices.toSet() }.getOrNull() ?: return
            links.snapshot(profile, devices)
            reconcile()
        }
        override fun onServiceDisconnected(profile: Int) {
            if (profiles !== this) return
            links.snapshot(profile, emptySet())
            reconcile()
        }
        fun reconcile() {
            val candidates = links.devices
            if (selected in candidates) return
            selected?.let { coordinator.onAppleDeviceDisconnected(it.address) }
            val known = app.keyStore.allKeys().keys
            selected = candidates.firstOrNull { device ->
                runCatching { device.bondState == BluetoothDevice.BOND_BONDED && AppleDeviceDetector.isAppleHeadset(device, known) }
                    .getOrDefault(false)
            }
            selected?.let { coordinator.onAppleDeviceConnected(it, showPopup = true) }
        }
        fun close() {
            proxies.forEach { (id, proxy) -> runCatching { bt.closeProfileProxy(id, proxy) } }
            proxies.clear()
        }
    }

    override fun onDestroy() {
        if (registered) unregisterReceiver(receiver)
        val oldProfiles = profiles
        profiles = null
        oldProfiles?.close()
        monitor?.stopScanning()
        overlay?.dismissNow()
        serviceScope.cancel()
        coordinator.onMonitorStopped()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_MODULE_BOOT = "com.airpodsksu.action.MODULE_BOOT"
        const val ACTION_SWITCH_NOISE_MODE = "com.airpodsksu.action.SWITCH_NOISE_MODE"
        const val EXTRA_NOISE_MODE_WIRE = "noise_mode_wire"
        private const val TAG = "AirPodsKsuService"
        private const val MODULE_INACTIVE = "模块未在本次开机激活；请在 KernelSU 中启用模块并重启。"
        private const val MISSING_PERMISSION = "尚未开始监听。请在设置中授予蓝牙权限（Android 11 需要定位权限）。"
        private val issue = MutableStateFlow<String?>(null)
        val startIssue = issue.asStateFlow()

        fun hasRequiredBluetoothPermissions(context: Context): Boolean {
            fun granted(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
            return requiredPermissionsGranted(Build.VERSION.SDK_INT,
                granted(Manifest.permission.BLUETOOTH_CONNECT), granted(Manifest.permission.BLUETOOTH_SCAN),
                granted(Manifest.permission.ACCESS_FINE_LOCATION))
        }
        internal fun requiredPermissionsGranted(sdk: Int, connect: Boolean, scan: Boolean, fine: Boolean) =
            if (sdk >= 31) connect && scan else fine

        /** Called from the visible activity, never from BOOT or Bluetooth manifest receivers. */
        fun ensureRunning(context: Context) {
            issue.value = when {
                ModuleRuntimeGuard.isDisabledByKernelSu(context) -> MODULE_INACTIVE
                !hasRequiredBluetoothPermissions(context) -> MISSING_PERMISSION
                else -> try {
                    context.startForegroundService(Intent(context, AirPodsForegroundService::class.java))
                    null
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Foreground service request rejected", e)
                    "系统未允许启动监听：${e.javaClass.simpleName}。请检查权限后重新打开应用。"
                }
            }
        }
    }
}
