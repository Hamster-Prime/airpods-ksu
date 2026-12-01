package com.airpodsksu.xposed

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import android.view.WindowManager
import android.widget.Toast
import com.airpodsksu.bluetooth.AirPodsCoordinator
import com.airpodsksu.bluetooth.BleMonitor
import com.airpodsksu.bluetooth.PopupEvent
import com.airpodsksu.data.AppPreferences
import com.airpodsksu.data.DeviceKeyStore
import com.airpodsksu.overlay.PopupOverlayController
import com.airpodsksu.protocol.aap.AapCommand
import com.airpodsksu.protocol.aap.ConnectionState
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** 运行在 SystemUI 进程中的 AirPods 后台：连接弹窗 + 原生三栏电量。 */
internal object SystemUiBackend {
    @Volatile private var started = false

    fun startOnce(app: Application) {
        if (started) return
        started = true
        try {
            start(app)
        } catch (t: Throwable) {
            XLog.e("启动 AirPods 后台失败（SystemUI 不受影响）", t)
        }
    }

    private fun start(app: Application) {
        // SystemUI 在首次解锁前就会启动：只能使用设备加密存储。
        val storage = app.createDeviceProtectedStorageContext()
        val guard = CrashLoopGuard(storage.getSharedPreferences("airpods_xposed_guard", Context.MODE_PRIVATE))
        if (!guard.allowStart()) {
            XLog.e("SystemUI 在 5 分钟内已启动 ${CrashLoopGuard.MAX_STARTS_IN_WINDOW} 次以上，本次不启动 AirPods 后台")
            return
        }

        logPermissions(app)
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null) {
            XLog.e("设备没有蓝牙适配器")
            return
        }

        val handler = CoroutineExceptionHandler { _, t -> XLog.e("后台协程异常（已忽略）", t) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + handler)
        val preferences = AppPreferences(storage)
        val keyStore = DeviceKeyStore(storage)
        val coordinator = AirPodsCoordinator(preferences, keyStore, scope = scope)
        val main = Handler(Looper.getMainLooper())

        val overlay = PopupOverlayController(
            context = windowContext(app),
            preferences = preferences,
            windowType = POPUP_WINDOW_TYPE,
            onOpenSettings = { address -> openDeviceDetails(app, address) },
        )
        val metadata = BatteryMetadataWriter(adapter) { dark -> ArtProvider.prepare(app.contentResolver, dark) }
        metadata.setDarkTheme(isDark(app.resources.configuration))
        app.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                val dark = isDark(newConfig)
                scope.launch { metadata.setDarkTheme(dark) }
            }
            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        })
        val notifier = runCatching {
            BatteryNotifier(app, main, { address, mode ->
                coordinator.sendSettingForDevice(address, AapCommand.SetNoiseControl(mode))
            }, ::deviceDetailsIntent).also { it.start() }
        }.onFailure { XLog.e("初始化电量通知失败", it) }.getOrNull()
        runCatching { ControlsBridge(app, coordinator).start(scope) }
            .onFailure { XLog.e("设备详情控件不可用，保留弹窗和电量功能", it) }
        val duty = ScanDutyController(app, main)

        scope.launch {
            coordinator.uiState
                .map { it.aapState to it.capabilities.availableNoiseControlModes }
                .distinctUntilChanged()
                .collect { (aap, modes) -> XLog.i("AAP 控制通道: $aap，可用噪声模式: ${modes.joinToString { it.labelZh }.ifEmpty { "无" }}") }
        }
        scope.launch {
            coordinator.uiState.collect { ui ->
                overlay.updateState(ui)
                metadata.update(ui)
                notifier?.update(ui)
                duty.setAapReady(ui.aapState == ConnectionState.READY)
            }
        }
        scope.launch {
            coordinator.popupEvents.collect {
                when (it) {
                    is PopupEvent.Show -> {
                        XLog.d("显示弹窗: ${it.triggerReason}")
                        overlay.show(coordinator.uiState.value)
                    }
                    is PopupEvent.Dismiss -> overlay.dismiss()
                }
            }
        }
        scope.launch {
            coordinator.toastMessages.collect { msg ->
                main.post { runCatching { Toast.makeText(app, msg, Toast.LENGTH_SHORT).show() } }
            }
        }
        scope.launch {
            coordinator.protocolLogs
                .map { it.firstOrNull() }
                .distinctUntilChanged()
                .collect { e -> if (e != null) XLog.d("[${e.direction}] ${e.summary}") }
        }

        main.post {
            try {
                val ble = BleMonitor(adapter, keyStore, coordinator::onBleSnapshotReceived, coordinator::onScanLog)
                duty.attach(ble)
                AudioDeviceWatcher(app, adapter, coordinator, keyStore, ble).start()
                XLog.i("AirPods 后台已在 SystemUI 中启动")
            } catch (t: Throwable) {
                XLog.e("启动蓝牙监听失败", t)
            }
        }
    }

    private fun isDark(c: Configuration) =
        (c.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** 系统设置里该设备的详情页（与 SystemUI 蓝牙面板的齿轮按钮使用同一个入口）。 */
    private fun deviceDetailsIntent(address: String): Intent =
        Intent("com.android.settings.BLUETOOTH_DEVICE_DETAIL_SETTINGS")
            .setPackage(SETTINGS_PACKAGE)
            .putExtra("device_address", address)
            .putExtra(":settings:show_fragment_args", Bundle().apply { putString("device_address", address) })
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    private fun openDeviceDetails(app: Application, address: String) {
        try {
            app.startActivity(deviceDetailsIntent(address))
        } catch (t: Throwable) {
            XLog.e("打开设备详情页失败，改为打开蓝牙设置", t)
            runCatching {
                app.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    /**
     * 根据亮屏状态与 AAP 连接状态调整 BLE 扫描占空比（见 [BleMonitor.Duty]）。
     * 所有对 BleMonitor 的调用都在主线程。
     */
    private class ScanDutyController(context: Context, private val main: Handler) {
        private var ble: BleMonitor? = null
        private var interactive = context.getSystemService(PowerManager::class.java)?.isInteractive ?: true
        private var aapReady = false

        init {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            context.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    interactive = intent.action == Intent.ACTION_SCREEN_ON
                    apply()
                }
            }, filter, null, main, Context.RECEIVER_EXPORTED)
        }

        fun attach(monitor: BleMonitor) {
            ble = monitor
            apply()
        }

        fun setAapReady(ready: Boolean) {
            main.post {
                if (aapReady != ready) {
                    aapReady = ready
                    apply()
                }
            }
        }

        private fun apply() {
            val target = when {
                !interactive -> BleMonitor.Duty.LOW_POWER
                aapReady -> BleMonitor.Duty.BALANCED
                else -> BleMonitor.Duty.FAST
            }
            runCatching { ble?.setDuty(target) }.onFailure { XLog.e("切换 BLE 扫描模式失败", it) }
        }
    }

    private fun windowContext(app: Application): Context = try {
        val display = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        app.createDisplayContext(display).createWindowContext(POPUP_WINDOW_TYPE, null)
    } catch (t: Throwable) {
        XLog.e("创建窗口 Context 失败，改用应用 Context", t)
        app
    }

    private fun logPermissions(ctx: Context) {
        val perms = listOf(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN,
            "android.permission.BLUETOOTH_PRIVILEGED",
            "android.permission.INTERNAL_SYSTEM_WINDOW",
        )
        val summary = perms.joinToString { p ->
            p.substringAfterLast('.') + "=" + (ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED)
        }
        XLog.i("SystemUI 权限: $summary")
    }

    /** 系统面板窗口：位于应用与通知栏之上，不需要悬浮窗权限（SystemUI 持有 INTERNAL_SYSTEM_WINDOW）。 */
    // TYPE_NAVIGATION_BAR_PANEL = FIRST_SYSTEM_WINDOW + 24，为 @hide 常量。
    private const val SETTINGS_PACKAGE = "com.android.settings"
    private const val POPUP_WINDOW_TYPE = WindowManager.LayoutParams.FIRST_SYSTEM_WINDOW + 24
}
