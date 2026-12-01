package com.airpodsksu.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.airpodsksu.data.DeviceKeyStore
import com.airpodsksu.protocol.ble.BleProximitySnapshot
import com.airpodsksu.protocol.ble.ContinuityDecoder
import com.airpodsksu.protocol.ble.ProximityPairingParser
import com.airpodsksu.protocol.ble.RpaChecker

@SuppressLint("MissingPermission")
class BleMonitor(
    private val adapter: BluetoothAdapter?,
    private val keyStore: DeviceKeyStore,
    private val onSnapshot: (matchedMac: String?, BleProximitySnapshot) -> Unit,
    private val onScanLog: (String, String) -> Unit,
) {
    private var scanner: BluetoothLeScanner? = null
    // Audio profile and scan callbacks run on the main looper in both hosts.
    private val main = Handler(Looper.getMainLooper())
    private var activeCallback: ScanCallback? = null
    private var activeDuty: Duty? = null
    private var requested = false
    private var nextStartAtMs = 0L
    private val reconcileRunnable = Runnable { reconcile() }
    private var lastLogAtMs = 0L
    private var duty = Duty.LOW_POWER

    /**
     * 扫描占空比。实际广播到达时间由耳机、蓝牙栈和系统限流共同决定。
     *  - FAST：亮屏且耳机尚未建立 AAP 控制连接时，连续监听（开盖/电量即时到达）；
     *  - BALANCED：亮屏且已连接（电量主要来自 AAP，BLE 只用于入盒/开盖变化）；
     *  - LOW_POWER：灭屏。
     */
    enum class Duty(val scanMode: Int) {
        FAST(ScanSettings.SCAN_MODE_LOW_LATENCY),
        BALANCED(ScanSettings.SCAN_MODE_BALANCED),
        LOW_POWER(ScanSettings.SCAN_MODE_LOW_POWER),
    }

    /** 保留现有扫描，直到可以切换到最新占空比，避免快速亮灭屏耗尽扫描启动配额。 */
    fun setDuty(newDuty: Duty) {
        if (newDuty == duty) return
        duty = newDuty
        reconcile()
    }

    private fun newCallback() = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (this === activeCallback) handleSafely(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            for (r in results) {
                if (this === activeCallback) handleSafely(r)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            if (this !== activeCallback) return
            activeCallback = null
            activeDuty = null
            scanner = null
            onScanLog("BLE 扫描失败 code=$errorCode", "")
            if (errorCode == SCAN_FAILED_SCANNING_TOO_FREQUENTLY) {
                nextStartAtMs = SystemClock.elapsedRealtime() + QUOTA_RETRY_MS
                reconcile()
            }
        }
    }

    fun startScanning() {
        requested = true
        reconcile()
    }

    private fun reconcile() {
        main.removeCallbacks(reconcileRunnable)
        if (!requested || activeDuty == duty) return
        val remaining = nextStartAtMs - SystemClock.elapsedRealtime()
        if (remaining > 0) {
            main.postDelayed(reconcileRunnable, remaining)
            return
        }
        stopActiveScan()
        runCatching { startActiveScan() }.onFailure {
            onScanLog("启动 BLE 扫描异常: ${it.message}", "")
        }
    }

    private fun startActiveScan() {
        val bt = adapter ?: return
        if (!bt.isEnabled) return
        val leScanner = bt.bluetoothLeScanner ?: return
        val filters = ContinuityDecoder.buildScanFilters()
        val settings = ScanSettings.Builder()
            .setScanMode(duty.scanMode)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .setNumOfMatches(ScanSettings.MATCH_NUM_MAX_ADVERTISEMENT)
            .setReportDelay(0L)
            .build()

        val callback = newCallback()
        nextStartAtMs = SystemClock.elapsedRealtime() + MIN_START_INTERVAL_MS
        leScanner.startScan(filters, settings, callback)
        activeCallback = callback
        scanner = leScanner
        activeDuty = duty
        onScanLog("已启动 BLE 广播监听 (0x004C/0x07, ${duty.name})", "")
    }

    fun stopScanning() {
        requested = false
        main.removeCallbacks(reconcileRunnable)
        stopActiveScan()
    }

    private fun stopActiveScan() {
        val callback = activeCallback ?: return
        activeCallback = null
        activeDuty = null
        runCatching { scanner?.stopScan(callback) }
        scanner = null
    }

    private fun handleSafely(result: ScanResult) {
        try {
            handleResult(result)
        } catch (_: SecurityException) {
            // Permission may be revoked between a scan callback and a bonded-device read.
            stopScanning()
            onScanLog("已停止 BLE 扫描，请检查附近设备权限", "")
        } catch (e: RuntimeException) {
            // A malformed advertisement must never crash the host process (e.g. SystemUI).
            onScanLog("忽略无法解析的 BLE 广播: ${e.javaClass.simpleName}", "")
        }
    }

    private fun handleResult(result: ScanResult) {
        val record = result.scanRecord ?: return
        val mfgData = record.getManufacturerSpecificData(ContinuityDecoder.APPLE_COMPANY_ID) ?: return
        val addr = result.device?.address ?: return
        val rssi = result.rssi

        // Filter non-headset Apple reports before doing any bonded-device/IRK lookups.
        val payload = ContinuityDecoder.extractProximityPayload(mfgData) ?: return
        val bonded = adapter?.bondedDevices.orEmpty().associateBy { it.address }
        val keys = keyStore.allKeys().filterKeys { it in bonded }
        val irkMatch = keys.entries.firstOrNull { (_, saved) ->
            saved.irk?.let { RpaChecker.verify(addr, it) } == true
        }?.key
        val matchedMac = irkMatch ?: bonded[addr]?.address
        if (matchedMac == null) {
            // RSSI alone does not identify a paired accessory. An unverified first-use
            // preview is allowed only if there is exactly one eligible pairing; never
            // label it as that pairing, decrypt it or control it.
            if (rssi < NEARBY_FALLBACK_RSSI) return
            val candidate = bonded.values.singleOrNull { AppleDeviceDetector.isAppleHeadset(it, keys.keys) } ?: return
            if (keys[candidate.address]?.irk != null) return
        }

        val snapshot = ProximityPairingParser.parsePayload(
            address = addr,
            rssi = rssi,
            data = payload,
            encKey = matchedMac?.let { keys[it]?.encKey },
            isIrkMatch = irkMatch != null,
        )

        val now = System.currentTimeMillis()
        if (now - lastLogAtMs >= 5_000L) {
            lastLogAtMs = now
            onScanLog(
                "BLE 广播 rssi=$rssi ${snapshot.airPods5Variant?.labelZh.orEmpty()} 归属=${if (matchedMac == null) "未确认" else "已配对"} lid=${snapshot.lidState} L=${snapshot.left?.percent} R=${snapshot.right?.percent} C=${snapshot.caseBattery?.percent}",
                snapshot.rawHex,
            )
        }
        onSnapshot(matchedMac, snapshot)
    }

    companion object {
        private const val MIN_START_INTERVAL_MS = 8_000L
        private const val QUOTA_RETRY_MS = 32_000L
        private const val NEARBY_FALLBACK_RSSI = -68
    }
}
