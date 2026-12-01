package com.airpodsksu.xposed

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.net.Uri
import android.os.SystemClock
import com.airpodsksu.bluetooth.AirPodsUiState
import com.airpodsksu.bluetooth.BatteryDisplay
import com.airpodsksu.protocol.aap.BatteryLayout
import com.airpodsksu.protocol.aap.ConnectionState
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * 把左耳/右耳/充电盒电量与部件图标写入系统蓝牙设备元数据。系统设置的设备详情页
 * （AdvancedBluetoothDetailsHeaderController）读取这些元数据显示原生三栏电量，
 * 已连接设备列表和蓝牙面板的摘要也会显示左右耳电量。setMetadata 为 @SystemApi，
 * 需要 BLUETOOTH_PRIVILEGED，因此必须在 SystemUI 这类特权进程中调用。
 *
 * 部分蓝牙栈可能在值未变化时返回 false；因此返回 false 时会读回比对，
 * 一致就视为成功，不再当成错误。
 */
@SuppressLint("MissingPermission")
internal class BatteryMetadataWriter(private val adapter: BluetoothAdapter, prepareArtwork: (Boolean) -> Boolean) {
    private val artwork = ArtworkGrantGate { dark ->
        runCatching { check(prepareArtwork(dark)) { "图标提供者未确认授权" } }
            .onFailure { XLog.e("未发布部件图标：无法预先授予设置页持久读取权限", it) }
            .isSuccess
    }
    private val setMetadata: Method?
    private val getMetadata: Method?

    init {
        runCatching { HiddenApiBypass.addHiddenApiExemptions("Landroid/bluetooth/BluetoothDevice;") }
        setMetadata = try {
            BluetoothDevice::class.java.getMethod("setMetadata", Int::class.javaPrimitiveType, ByteArray::class.java)
        } catch (t: Throwable) {
            XLog.e("找不到 BluetoothDevice.setMetadata，原生三栏电量不可用", t)
            null
        }
        getMetadata = runCatching {
            BluetoothDevice::class.java.getMethod("getMetadata", Int::class.javaPrimitiveType)
        }.getOrNull()
    }

    private val keyMainIcon = key("METADATA_MAIN_ICON", 5)
    private val keyUntethered = key("METADATA_IS_UNTETHERED_HEADSET", 6)
    private val keyLeftIcon = key("METADATA_UNTETHERED_LEFT_ICON", 7)
    private val keyRightIcon = key("METADATA_UNTETHERED_RIGHT_ICON", 8)
    private val keyCaseIcon = key("METADATA_UNTETHERED_CASE_ICON", 9)
    private val keyLeftBattery = key("METADATA_UNTETHERED_LEFT_BATTERY", 10)
    private val keyRightBattery = key("METADATA_UNTETHERED_RIGHT_BATTERY", 11)
    private val keyCaseBattery = key("METADATA_UNTETHERED_CASE_BATTERY", 12)
    private val keyLeftCharging = key("METADATA_UNTETHERED_LEFT_CHARGING", 13)
    private val keyRightCharging = key("METADATA_UNTETHERED_RIGHT_CHARGING", 14)
    private val keyCaseCharging = key("METADATA_UNTETHERED_CASE_CHARGING", 15)
    private val keySettings = key("METADATA_ENHANCED_SETTINGS_UI_URI", 16)
    private val keyDeviceType = key("METADATA_DEVICE_TYPE", 17)
    private val typeUntethered = runCatching {
        BluetoothDevice::class.java.getField("DEVICE_TYPE_UNTETHERED_HEADSET").get(null) as String
    }.getOrDefault("Untethered Headset")

    private var currentAddress: String? = null
    private var checkedSettingsUri = false
    private val written = HashMap<Int, String>()
    private val loggedFailures = HashSet<Int>()
    private var disabled = false
    private var darkTheme = false
    private var lastState: AirPodsUiState? = null

    /** 深浅色切换时调用：图标 URI 带主题参数，改写后设置页会重新加载。 */
    @Synchronized
    fun setDarkTheme(dark: Boolean) {
        if (dark == darkTheme) return
        darkTheme = dark
        lastState?.let { update(it) }
    }

    /** 在后台线程调用（Binder IPC）。 */
    @Synchronized
    fun update(state: AirPodsUiState) {
        lastState = state
        if (disabled || setMetadata == null) return
        val address = state.batteryAddress
        if (address != currentAddress) {
            if (keyUntethered in written) currentAddress?.let { clearBatteries(it) }
            currentAddress = address
            written.clear()
            checkedSettingsUri = false
            artwork.reset()
        }
        if (address == null) return
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: return
        // Either a live AAP session or Apple-format per-bud battery data for this address
        // identifies a supported device; a bare name match is not enough. Do not wait for AAP
        // alone: if the control channel fails, Settings should still show the entry and its status.
        if (!checkedSettingsUri &&
            (state.aapState == ConnectionState.READY || state.batteryLayout == BatteryLayout.DUAL_WITH_CASE)) {
            checkedSettingsUri = true
            installSettingsLink(device)
        }
        if (state.batteryLayout != BatteryLayout.DUAL_WITH_CASE) {
            // BLE can expire before AAP supplies a reading. Don't keep advertising old percentages.
            if (keyUntethered in written) clearBatteries(address)
            return
        }
        put(device, keyUntethered, "true")
        put(device, keyDeviceType, typeUntethered)
        // A provider may be unavailable before user unlock. Don't install unreadable URIs
        // (Settings has its own default icon if absent); battery writes remain independent.
        if (artwork.ready(darkTheme, SystemClock.elapsedRealtime())) {
            val iconUri = ArtProvider.uri("left", darkTheme)
            val first = written[keyLeftIcon] != iconUri
            put(device, keyMainIcon, ArtProvider.uri("main", darkTheme))
            put(device, keyLeftIcon, iconUri)
            put(device, keyRightIcon, ArtProvider.uri("right", darkTheme))
            put(device, keyCaseIcon, ArtProvider.uri("case", darkTheme))
            if (first && written[keyLeftIcon] == iconUri) XLog.i("已发布部件图标（${if (darkTheme) "深色" else "浅色"}，v${ArtProvider.ART_VERSION}）")
        }
        putBattery(device, keyLeftBattery, keyLeftCharging, state.leftBattery)
        putBattery(device, keyRightBattery, keyRightCharging, state.rightBattery)
        putBattery(device, keyCaseBattery, keyCaseCharging, state.caseBattery)
    }

    private fun installSettingsLink(device: BluetoothDevice) {
        // An unreadable field isn't the same as an empty field. Fail closed and preserve
        // any OEM/Fast Pair link, even if we don't recognize its scheme. Our own older
        // links (same authority, any format) are replaced.
        val getter = getMetadata ?: return
        val existing = runCatching { getter.invoke(device, keySettings) as ByteArray? }
            .onFailure { XLog.e("无法读取设备设置入口，本次连接不改写", it) }
            .getOrElse { return }
        val wanted = DeviceControlsSlice.uri(device.address).toString()
        val current = existing?.let { String(it) }.orEmpty()
        when {
            current == wanted -> { written[keySettings] = wanted; XLog.i("设备详情页控件入口已存在") }
            current.isEmpty() || current.startsWith(DeviceControlsSlice.URI_PREFIX) -> {
                put(device, keySettings, wanted)
                if (written[keySettings] == wanted) XLog.i("已写入设备详情页控件入口")
            }
            else -> XLog.i("设备已有其他设置入口（${Uri.parse(current).scheme}://${Uri.parse(current).authority}），不覆盖")
        }
    }

    private fun putBattery(device: BluetoothDevice, levelKey: Int, chargingKey: Int, b: BatteryDisplay?) {
        put(device, levelKey, (b?.percent ?: UNKNOWN).toString())
        put(device, chargingKey, (b?.isCharging == true).toString())
    }

    /** 断开后把电量标记为未知，避免设置页显示过期数值。 */
    private fun clearBatteries(address: String) {
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: return
        for (k in listOf(keyLeftBattery, keyRightBattery, keyCaseBattery)) put(device, k, UNKNOWN.toString())
        for (k in listOf(keyLeftCharging, keyRightCharging, keyCaseCharging)) put(device, k, "false")
    }

    private fun put(device: BluetoothDevice, key: Int, value: String) {
        if (disabled || written[key] == value) return
        try {
            val ok = setMetadata!!.invoke(device, key, value.toByteArray()) as? Boolean ?: false
            if (ok || readBack(device, key) == value) {
                written[key] = value
                loggedFailures.remove(key)
            } else if (loggedFailures.add(key)) {
                XLog.e("写入蓝牙元数据被拒绝 key=$key value=$value")
            }
        } catch (t: Throwable) {
            val cause = (t as? InvocationTargetException)?.targetException ?: t
            if (cause is SecurityException) {
                disabled = true
                XLog.e("SystemUI 没有写入蓝牙元数据的权限，已停用原生三栏电量", cause)
            } else if (loggedFailures.add(key)) {
                XLog.e("写入蓝牙元数据失败 key=$key", cause)
            }
        }
    }

    private fun readBack(device: BluetoothDevice, key: Int): String? = runCatching {
        (getMetadata?.invoke(device, key) as? ByteArray)?.let { String(it) }
    }.getOrNull()

    private companion object {
        const val UNKNOWN = -1

        fun key(name: String, fallback: Int): Int =
            runCatching { BluetoothDevice::class.java.getField(name).getInt(null) }.getOrDefault(fallback)
    }
}
