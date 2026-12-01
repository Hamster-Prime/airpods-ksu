package com.airpodsksu.xposed

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import com.airpodsksu.bluetooth.AirPodsCoordinator
import com.airpodsksu.bluetooth.AppleDeviceDetector
import com.airpodsksu.bluetooth.AudioLinkTracker
import com.airpodsksu.bluetooth.BleMonitor
import com.airpodsksu.data.DeviceKeyStore

/**
 * 与 KSU 版前台服务相同的只读监听逻辑：A2DP/HFP 连接状态 + 蓝牙开关 + BLE 广播。
 * 不连接/断开设备，不改变音频路由。所有回调都在主线程，并全部兜底异常。
 */
@SuppressLint("MissingPermission")
internal class AudioDeviceWatcher(
    private val context: Context,
    private val adapter: BluetoothAdapter,
    private val coordinator: AirPodsCoordinator,
    private val keyStore: DeviceKeyStore,
    private val bleMonitor: BleMonitor,
) {
    private val main = Handler(Looper.getMainLooper())
    private var profiles: ProfileWatch? = null

    fun start() {
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        // 这些是蓝牙栈发出的受保护广播；不导出任何自定义 action。
        context.registerReceiver(receiver, filter, null, main, Context.RECEIVER_EXPORTED)
        guarded("初始蓝牙状态") { bluetoothChanged(adapter.isEnabled) }
    }

    private val receiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(ctx: Context, intent: Intent) = guarded("处理广播 ${intent.action}") {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                    BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> bluetoothChanged(false)
                    BluetoothAdapter.STATE_ON -> bluetoothChanged(true)
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return@guarded
                    val watch = profiles ?: return@guarded
                    if (intent.action == BluetoothDevice.ACTION_ACL_DISCONNECTED) {
                        watch.links.lostDevice(device)
                    } else {
                        val profile = if (intent.action == BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                            BluetoothProfile.A2DP else BluetoothProfile.HEADSET
                        when (intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)) {
                            BluetoothProfile.STATE_CONNECTED -> watch.links.event(profile, device, true)
                            BluetoothProfile.STATE_DISCONNECTED -> watch.links.event(profile, device, false)
                            else -> return@guarded
                        }
                    }
                    watch.reconcile()
                }
            }
        }
    }

    private fun bluetoothChanged(enabled: Boolean) {
        if (!enabled) {
            bleMonitor.stopScanning()
            profiles?.close()
            profiles = null
            coordinator.onBluetoothStateChanged(false)
        } else if (profiles == null) {
            coordinator.onBluetoothStateChanged(true)
            bleMonitor.startScanning()
            val watch = ProfileWatch()
            profiles = watch
            watch.open()
        }
    }

    private inner class ProfileWatch : BluetoothProfile.ServiceListener {
        val links = AudioLinkTracker<BluetoothDevice>()
        private val proxies = mutableMapOf<Int, BluetoothProfile>()
        private var selected: BluetoothDevice? = null

        fun open() {
            listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET).forEach {
                adapter.getProfileProxy(context, this, it)
            }
        }

        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) = guarded("profile 连接") {
            if (profiles !== this) {
                adapter.closeProfileProxy(profile, proxy)
                return@guarded
            }
            proxies[profile] = proxy
            val devices = runCatching { proxy.connectedDevices.toSet() }.getOrNull() ?: return@guarded
            links.snapshot(profile, devices)
            reconcile()
        }

        override fun onServiceDisconnected(profile: Int) = guarded("profile 断开") {
            if (profiles !== this) return@guarded
            links.snapshot(profile, emptySet())
            reconcile()
        }

        fun reconcile() {
            val candidates = links.devices
            if (selected in candidates) return
            selected?.let { coordinator.onAppleDeviceDisconnected(it.address) }
            val known = keyStore.allKeys().keys
            selected = candidates.firstOrNull { device ->
                runCatching {
                    device.bondState == BluetoothDevice.BOND_BONDED && AppleDeviceDetector.isAppleHeadset(device, known)
                }.getOrDefault(false)
            }
            selected?.let {
                XLog.i("检测到 Apple 耳机已连接: ${it.address}")
                coordinator.onAppleDeviceConnected(it, showPopup = true)
            }
        }

        fun close() {
            proxies.forEach { (id, proxy) -> runCatching { adapter.closeProfileProxy(id, proxy) } }
            proxies.clear()
        }
    }

    private inline fun guarded(what: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            XLog.e("$what 时出错（已忽略）", t)
        }
    }
}
