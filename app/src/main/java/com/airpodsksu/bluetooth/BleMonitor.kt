package com.airpodsksu.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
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
    private var scanning = false
    private var lastLogAtMs = 0L

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handleIfScanning(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            for (r in results) {
                handleIfScanning(r)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            scanning = false
            onScanLog("BLE 扫描失败 code=$errorCode", "")
        }
    }

    fun startScanning() {
        val bt = adapter ?: return
        if (!bt.isEnabled || scanning) return
        val leScanner = bt.bluetoothLeScanner ?: return
        val filters = ContinuityDecoder.buildScanFilters()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .setReportDelay(0L)
            .build()

        runCatching {
            leScanner.startScan(filters, settings, callback)
            scanner = leScanner
            scanning = true
            onScanLog("已启动 BLE 广播监听 (0x004C/0x07)", "")
        }.onFailure {
            scanning = false
            onScanLog("启动 BLE 扫描异常: ${it.message}", "")
        }
    }

    fun stopScanning() {
        if (!scanning) return
        runCatching {
            scanner?.stopScan(callback)
        }
        scanner = null
        scanning = false
    }

    private fun handleIfScanning(result: ScanResult) {
        if (!scanning) return
        try {
            handleResult(result)
        } catch (_: SecurityException) {
            // Permission may be revoked between a scan callback and a bonded-device read.
            stopScanning()
            onScanLog("已停止 BLE 扫描，请检查附近设备权限", "")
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
        private const val NEARBY_FALLBACK_RSSI = -68
    }
}
