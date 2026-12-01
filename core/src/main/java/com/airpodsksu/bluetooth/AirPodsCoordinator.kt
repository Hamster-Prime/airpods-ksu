package com.airpodsksu.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import com.airpodsksu.data.AppPreferences
import com.airpodsksu.data.DeviceKeyStore
import com.airpodsksu.protocol.aap.AapCommand
import com.airpodsksu.protocol.aap.AapSessionEngine
import com.airpodsksu.protocol.aap.AapSessionFeedback
import com.airpodsksu.protocol.aap.AapSessionState
import com.airpodsksu.protocol.aap.BatteryComponent
import com.airpodsksu.protocol.aap.BatteryLayout
import com.airpodsksu.protocol.aap.BudSide
import com.airpodsksu.protocol.aap.ConnectionState
import com.airpodsksu.protocol.aap.DeviceMetadata
import com.airpodsksu.protocol.aap.EarDetectionState
import com.airpodsksu.protocol.aap.NoiseControlMode
import com.airpodsksu.protocol.aap.ObservedCapabilities
import com.airpodsksu.protocol.aap.PodPlacement
import com.airpodsksu.protocol.aap.ProtocolLogEntry
import com.airpodsksu.protocol.ble.BleLidState
import com.airpodsksu.protocol.ble.BleProximitySnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class BatteryDisplay(
    val percent: Int,
    val isCharging: Boolean,
    val isExact: Boolean,
)

data class AirPodsUiState(
    val bluetoothEnabled: Boolean = true,
    val deviceName: String? = null,
    val deviceAddress: String? = null,
    /** May refer to a verified BLE-only pair. Never use this as a command target. */
    val batteryAddress: String? = null,
    val aapState: ConnectionState = ConnectionState.DISCONNECTED,
    val batteryLayout: BatteryLayout = BatteryLayout.UNKNOWN,
    val leftBattery: BatteryDisplay? = null,
    val rightBattery: BatteryDisplay? = null,
    val caseBattery: BatteryDisplay? = null,
    val singleBattery: BatteryDisplay? = null,
    val earDetection: EarDetectionState? = null,
    val capabilities: ObservedCapabilities = ObservedCapabilities(),
    val confirmedNoiseControl: NoiseControlMode? = null,
    val pendingNoiseControl: NoiseControlMode? = null,
    val conversationDetectEnabled: Boolean? = null,
    val oneBudAncEnabled: Boolean? = null,
    val personalizedVolumeEnabled: Boolean? = null,
    val adaptiveAncStrength: Int? = null,
    val earDetectionEnabled: Boolean? = null,
    val speakingDetected: Boolean = false,
    val metadata: DeviceMetadata? = null,
    val negotiatedFeaturesHex: String? = null,
    val lastL2capFailure: L2capFailureReason? = null,
    val lastL2capDetail: String? = null,
    val lastBleSnapshotAtMs: Long = 0L,
    val lidState: BleLidState = BleLidState.UNKNOWN,
    // Never fused into the connected headset's controls, battery or popup.
    val nearbyPreview: BleProximitySnapshot? = null,
    val observedModelLabel: String? = null,
) {
    val isConnected: Boolean
        get() = aapState == ConnectionState.READY ||
            aapState == ConnectionState.HANDSHAKING ||
            aapState == ConnectionState.CONNECTING ||
            deviceAddress != null

    val hasAnyBattery: Boolean
        get() = leftBattery != null || rightBattery != null || caseBattery != null || singleBattery != null
}

/** `matchedMac` is non-null only after an IRK or exact OS bonded address match. */
private data class BleObservation(val matchedMac: String?, val snapshot: BleProximitySnapshot)

private fun PodPlacement?.isOutOfCase() = this == PodPlacement.IN_EAR || this == PodPlacement.NOT_IN_EAR

sealed interface PopupEvent {
    data class Show(val triggerReason: String) : PopupEvent
    data class Dismiss(val reason: String) : PopupEvent
}

@SuppressLint("MissingPermission")
class AirPodsCoordinator(
    private val preferences: AppPreferences,
    private val keyStore: DeviceKeyStore? = null,
    private val timeProvider: () -> Long = { System.currentTimeMillis() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val sessionEngine = AapSessionEngine(timeProvider = timeProvider)
    private val transportMutex = Mutex()

    private var activeTransport: AapTransport? = null
    private var activeDevice: BluetoothDevice? = null
    private var reconnectJob: Job? = null
    private var reconnectAttempt = 0
    @Volatile private var audioDevice: BluetoothDevice? = null

    private val _bluetoothEnabled = MutableStateFlow(true)
    private val _bondedName = MutableStateFlow<String?>(null)
    private val _bondedAddress = MutableStateFlow<String?>(null)
    private val _bleSnapshot = MutableStateFlow<BleObservation?>(null)
    @Volatile private var lastBleOnAudioLink: BleObservation? = null
    private val _l2capFailure = MutableStateFlow<Pair<L2capFailureReason?, String?>>(null to null)

    private val _uiState = MutableStateFlow(AirPodsUiState())
    val uiState: StateFlow<AirPodsUiState> = _uiState.asStateFlow()
    val currentState: AirPodsUiState get() = uiState.value

    private val _popupEvents = MutableSharedFlow<PopupEvent>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val popupEvents: SharedFlow<PopupEvent> = _popupEvents.asSharedFlow()

    private val _toastMessages = MutableSharedFlow<String>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val toastMessages: SharedFlow<String> = _toastMessages.asSharedFlow()

    private val _protocolLogs = MutableStateFlow<List<ProtocolLogEntry>>(emptyList())
    val protocolLogs: StateFlow<List<ProtocolLogEntry>> = _protocolLogs.asStateFlow()

    private val popupCycle = CasePopupCycle()

    init {
        scope.launch {
            combine(
                _bluetoothEnabled,
                _bondedName,
                _bondedAddress,
                sessionEngine.state,
                _bleSnapshot,
                _l2capFailure,
            ) { values ->
                val btOn = values[0] as Boolean
                val bondedName = values[1] as String?
                val bondedMac = values[2] as String?
                val aap = values[3] as AapSessionState
                val ble = values[4] as BleObservation?
                val failure = values[5] as Pair<*, *>
                fuseState(
                    btEnabled = btOn,
                    bondedName = bondedName,
                    bondedMac = bondedMac,
                    aap = aap.takeIf { bondedMac != null && it.deviceAddress == bondedMac } ?: AapSessionState(),
                    ble = ble,
                    failureReason = failure.first as L2capFailureReason?,
                    failureDetail = failure.second as String?,
                )
            }.collect { fused ->
                _uiState.value = fused
            }
        }

        // fuseState's age check alone never rerenders after the last advertisement.
        scope.launch {
            _bleSnapshot.collectLatest { observation ->
                if (observation != null) {
                    delay(BLE_STALE_MS)
                    _bleSnapshot.compareAndSet(observation, null)
                }
            }
        }

        scope.launch {
            sessionEngine.keysReceived.collect { keys ->
                val mac = _bondedAddress.value
                if (mac != null) {
                    keyStore?.saveKeys(mac, keys)
                    appendLog("SYS", "已保存设备私钥 (IRK=${keys.irk != null}, ENC=${keys.encKey != null})", "")
                }
            }
        }

        scope.launch {
            sessionEngine.feedback.collect { fb ->
                when (fb) {
                    AapSessionFeedback.NotWorn ->
                        _toastMessages.tryEmit("请先佩戴至少一只耳机再切换降噪模式")
                    AapSessionFeedback.UnsupportedMode ->
                        _toastMessages.tryEmit("当前连接的耳机不支持该噪声控制模式")
                    is AapSessionFeedback.CommandRejected ->
                        _toastMessages.tryEmit(fb.reasonZh)
                    is AapSessionFeedback.ModeConfirmed -> Unit
                }
            }
        }

        scope.launch {
            sessionEngine.logs.collect { entry ->
                appendEntry(entry)
            }
        }

        scope.launch {
            var prevPopupEnabled = preferences.state.value.popupEnabled
            preferences.state.collect { prefs ->
                if (prevPopupEnabled && !prefs.popupEnabled) {
                    _popupEvents.tryEmit(PopupEvent.Dismiss("连接弹窗设置已关闭"))
                }
                prevPopupEnabled = prefs.popupEnabled
            }
        }
    }

    fun onBluetoothStateChanged(enabled: Boolean) {
        _bluetoothEnabled.value = enabled
        if (!enabled) {
            appendLog("SYS", "系统蓝牙已关闭，清理连接与弹窗", "")
            disconnectAndClear("蓝牙已关闭")
        } else {
            appendLog("SYS", "系统蓝牙已开启", "")
        }
    }

    fun onMonitorStopped() = disconnectAndClear("后台监听已停止")

    fun onAppleDeviceConnected(device: BluetoothDevice, showPopup: Boolean = true) {
        val name = runCatching { device.name }.getOrNull() ?: "AirPods"
        val address = device.address
        audioDevice = device
        _bluetoothEnabled.value = true
        _bondedName.value = name
        _bondedAddress.value = address

        if (popupCycle.connected(address, timeProvider()) && showPopup && preferences.state.value.popupEnabled) {
            _popupEvents.tryEmit(PopupEvent.Show("蓝牙已连接: $name"))
        }

        scope.launch {
            connectAap(device)
        }
    }

    fun onAppleDeviceDisconnected(address: String?) {
        if (address != null && _bondedAddress.value != null && address != _bondedAddress.value) {
            return
        }
        appendLog("SYS", "蓝牙连接已断开 (${address ?: "unknown"})", "")
        val mac = address ?: _bondedAddress.value
        val keepOpen = mac != null && popupCycle.disconnected(mac, timeProvider())
        disconnectAndClear("耳机已断开", resetPopupCycles = false, preserveOpenCase = keepOpen)
    }

    fun onBleSnapshotReceived(matchedMac: String?, snapshot: BleProximitySnapshot) {
        if (!_bluetoothEnabled.value) return
        val activeMac = _bondedAddress.value
        if (activeMac != null && matchedMac != null && activeMac != matchedMac) return
        val now = timeProvider()
        val previous = _bleSnapshot.value?.takeIf { now - it.snapshot.timestampMs < BLE_STALE_MS }
        // Do not replace a fresh identified pair with a nearby unverified advertisement.
        if (previous?.matchedMac != null && matchedMac == null) return
        val observation = BleObservation(matchedMac, snapshot)
        if (matchedMac != null && matchedMac == activeMac) lastBleOnAudioLink = observation
        _bleSnapshot.value = observation
        // Never set the connected device or open a popup using only a nearby signal.
        if (matchedMac == null || snapshot.layout == BatteryLayout.SINGLE_HEADSET) return

        val ear = if (matchedMac == activeMac) sessionEngine.state.value.earDetection else null
        val out = snapshot.isLeftInEar || snapshot.isRightInEar ||
            ear?.primaryPlacement.isOutOfCase() || ear?.secondaryPlacement.isOutOfCase()
        val prefs = preferences.state.value
        val event = popupCycle.observe(matchedMac, snapshot.lidState, out, prefs.bleLidPopupEnabled) ?: return
        if (event is PopupEvent.Dismiss || prefs.popupEnabled) {
            _popupEvents.tryEmit(event)
        }
    }

    fun onScanLog(summary: String, hex: String) {
        appendLog("BLE", summary, hex)
    }

    fun requestPopupManually() {
        if (!preferences.state.value.popupEnabled) {
            _toastMessages.tryEmit("连接弹窗已在设置中关闭")
            return
        }
        if (!_uiState.value.isConnected && !_uiState.value.hasAnyBattery) {
            _toastMessages.tryEmit("当前未检测到已连接或广播中的 AirPods")
            return
        }
        _popupEvents.tryEmit(PopupEvent.Show("手动预览连接弹窗"))
    }

    fun switchNoiseControl(mode: NoiseControlMode) {
        sendSettingCommand(AapCommand.SetNoiseControl(mode))
    }

    fun sendSettingCommand(command: AapCommand) {
        val address = _bondedAddress.value ?: return
        sendSettingForDevice(address, command)
    }

    /** Admit taps in caller order; the engine validates its concrete socket's address under lock. */
    fun sendSettingForDevice(address: String, command: AapCommand): Boolean {
        if (!_bluetoothEnabled.value || !address.equals(_bondedAddress.value, ignoreCase = true) ||
            !address.equals(audioDevice?.address, ignoreCase = true)) return false
        return sessionEngine.sendSettingCommand(command, targetAddress = address)
    }

    fun retryAapConnection() {
        val dev = audioDevice ?: return
        scope.launch {
            reconnectAttempt = 0
            connectAap(dev)
        }
    }

    private suspend fun connectAap(device: BluetoothDevice) {
        transportMutex.withLock {
            if (audioDevice != device) return
            if (activeDevice?.address == device.address && activeTransport != null &&
                sessionEngine.state.value.connectionState != ConnectionState.DISCONNECTED
            ) {
                return
            }
            // A scheduled retry may itself be executing this method: never cancel its own job.
            reconnectJob = null
            activeTransport?.disconnect()
            activeTransport = null
            activeDevice = device

            val transport = AapTransport(device, sessionEngine)
            activeTransport = transport
            _l2capFailure.value = null to null

            appendLog("SYS", "尝试建立 AAP L2CAP 连接 (PSM 0x1001) -> ${device.address}", "")
            val result = transport.connect(scope) { wasEverReady, reason, detail ->
                handleTransportClosed(transport, device, wasEverReady, reason, detail)
            }

            if (audioDevice != device) {
                transport.disconnect()
                activeTransport = null
                return
            }
            if (result.socket == null) {
                activeTransport = null
                _l2capFailure.value = result.failureReason to result.errorDetail
                appendLog("ERR", "L2CAP 连接失败 [${result.strategyName}]: ${result.failureReason.messageZh} (${result.errorDetail ?: ""})", "")
                scheduleReconnectIfStillConnected(device, wasEverReady = false, reason = result.failureReason)
            } else {
                appendLog("SYS", "L2CAP Socket 已连接 (${result.strategyName})，等待握手回应", "")
            }
        }
    }

    private fun handleTransportClosed(
        source: AapTransport,
        device: BluetoothDevice,
        wasEverReady: Boolean,
        reason: L2capFailureReason,
        detail: String?,
    ) {
        scope.launch {
            transportMutex.withLock {
                if (activeTransport !== source || audioDevice != device) return@launch
                activeTransport = null
            }
            if (!wasEverReady) {
                _l2capFailure.value = reason to detail
            }
            appendLog("SYS", "AAP 通道已关闭 (wasReady=$wasEverReady, reason=$reason, detail=${detail ?: ""})", "")
            scheduleReconnectIfStillConnected(device, wasEverReady = wasEverReady, reason = reason)
        }
    }

    private fun scheduleReconnectIfStillConnected(
        device: BluetoothDevice,
        wasEverReady: Boolean,
        reason: L2capFailureReason,
    ) {
        if (audioDevice != device || !_bluetoothEnabled.value) return
        if (reason == L2capFailureReason.PERMISSION_DENIED || reason == L2capFailureReason.REFLECTION_UNAVAILABLE) return

        if (wasEverReady) reconnectAttempt = 0 else reconnectAttempt++
        val delayMs = when {
            wasEverReady -> 1_500L
            reconnectAttempt <= 1 -> 2_500L
            reconnectAttempt == 2 -> 5_000L
            reconnectAttempt == 3 -> 10_000L
            else -> 20_000L
        }

        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(delayMs)
            if (audioDevice == device && _bluetoothEnabled.value) {
                connectAap(device)
            }
        }
    }

    private fun disconnectAndClear(
        dismissReason: String,
        resetPopupCycles: Boolean = true,
        preserveOpenCase: Boolean = false,
    ) {
        audioDevice = null
        lastBleOnAudioLink = null
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempt = 0
        if (resetPopupCycles) popupCycle.reset()

        scope.launch {
            transportMutex.withLock {
                // A new same-device link may already be active after a rapid reconnect.
                if (audioDevice != null && audioDevice == activeDevice) return@withLock
                activeTransport?.disconnect()
                activeTransport = null
                activeDevice = null
                sessionEngine.reset()
            }
        }

        _bondedName.value = null
        _bondedAddress.value = null
        if (!preserveOpenCase) _bleSnapshot.value = null
        _l2capFailure.value = null to null
        if (!preserveOpenCase) _popupEvents.tryEmit(PopupEvent.Dismiss(dismissReason))
    }

    private fun fuseState(
        btEnabled: Boolean,
        bondedName: String?,
        bondedMac: String?,
        aap: AapSessionState,
        ble: BleObservation?,
        failureReason: L2capFailureReason?,
        failureDetail: String?,
    ): AirPodsUiState {
        if (!btEnabled) {
            return AirPodsUiState(bluetoothEnabled = false)
        }

        val freshBle = ble?.takeIf { it.matchedMac != null && (bondedMac == null || it.matchedMac == bondedMac) }
            ?.snapshot?.takeIf { timeProvider() - it.timestampMs < BLE_STALE_MS }
        val aapReady = aap.connectionState == ConnectionState.READY

        val effectiveLayout = when {
            freshBle?.layout == BatteryLayout.DUAL_WITH_CASE -> BatteryLayout.DUAL_WITH_CASE
            aap.capabilities.batteryLayout != BatteryLayout.UNKNOWN -> aap.capabilities.batteryLayout
            freshBle != null -> freshBle.layout
            else -> BatteryLayout.UNKNOWN
        }

        // Side of AAP's primary/secondary placements; BLE knows which bud is primary when
        // the headset has not sent its own primary-bud report.
        val aapEar = aap.earDetection?.let { ear ->
            if (ear.primarySide == null && freshBle != null) {
                ear.copy(primarySide = if (freshBle.primaryIsLeft) BudSide.LEFT else BudSide.RIGHT)
            } else {
                ear
            }
        }
        // A bud that is in an ear or lying outside the case cannot be charging, whatever an
        // older battery report said.
        fun batteryFor(component: BatteryComponent): BatteryDisplay? {
            val reading = aap.batteries[component]
            val batteryAt = aap.batteryReportedAt[component] ?: 0
            // Expiring the BLE percentage must not resurrect an older AAP charging flag.
            // Retain only the evidence which disqualifies that old reading on this audio link.
            val left = component == BatteryComponent.LEFT
            val placementEvidence = freshBle ?: lastBleOnAudioLink?.takeIf { it.matchedMac == bondedMac }?.snapshot
            // BLE battery/charging flags expire with the advertisement, but its last physical
            // placement remains authoritative until a newer placement (AAP or BLE) contradicts
            // it. This prevents Pro 1 from reverting to "charging" after a quiet scan period.
            val batteryEvidence = freshBle
            return budBattery(reading, batteryAt, if (left) aapEar?.leftPlacement else aapEar?.rightPlacement,
                aap.earReportedAt, if (left) batteryEvidence?.left else batteryEvidence?.right,
                batteryEvidence?.timestampMs ?: 0,
                if (left) placementEvidence?.leftInCase else placementEvidence?.rightInCase,
                (if (left) placementEvidence?.isLeftInEar else placementEvidence?.isRightInEar) == true,
                placementEvidence?.timestampMs ?: 0)
        }
        val left = batteryFor(BatteryComponent.LEFT)
        val right = batteryFor(BatteryComponent.RIGHT)

        val caseBat = aap.batteries[BatteryComponent.CASE]?.let {
            BatteryDisplay(it.percent, it.charging.isCharging, isExact = true)
        } ?: freshBle?.caseBattery?.let {
            it.percent?.let { p -> BatteryDisplay(p, it.isCharging, isExact = it.isExact) }
        }

        val singleBat = aap.batteries[BatteryComponent.SINGLE]?.let {
            BatteryDisplay(it.percent, it.charging.isCharging, isExact = true)
        } ?: freshBle?.singleBattery?.let {
            it.percent?.let { p -> BatteryDisplay(p, it.isCharging, isExact = it.isExact) }
        }

        val earDetection = aapEar ?: freshBle?.takeIf { effectiveLayout == BatteryLayout.DUAL_WITH_CASE }?.let {
            EarDetectionState(
                primaryPlacement = if (it.isLeftInEar) PodPlacement.IN_EAR else PodPlacement.NOT_IN_EAR,
                secondaryPlacement = if (it.isRightInEar) PodPlacement.IN_EAR else PodPlacement.NOT_IN_EAR,
                primarySide = BudSide.LEFT,
            )
        }

        val pairedName = aap.metadata?.name?.takeIf { it.isNotBlank() } ?: bondedName
        val modelLabel = freshBle?.airPods5Variant?.labelZh
        val displayName = when {
            modelLabel != null && (pairedName.isNullOrBlank() || pairedName.equals("AirPods", ignoreCase = true)) -> modelLabel
            else -> pairedName ?: modelLabel
        }
        val effectiveCaps = aap.capabilities.copy(batteryLayout = effectiveLayout)

        return AirPodsUiState(
            bluetoothEnabled = true,
            deviceName = displayName,
            observedModelLabel = modelLabel,
            deviceAddress = bondedMac,
            batteryAddress = bondedMac ?: ble?.matchedMac?.takeIf { freshBle != null },
            aapState = aap.connectionState,
            batteryLayout = effectiveLayout,
            leftBattery = left,
            rightBattery = right,
            caseBattery = caseBat,
            singleBattery = singleBat,
            earDetection = earDetection,
            capabilities = effectiveCaps,
            confirmedNoiseControl = aap.confirmedNoiseControl,
            pendingNoiseControl = aap.pendingNoiseControl,
            conversationDetectEnabled = aap.pending<AapCommand.SetConversationDetect>()?.enabled ?: aap.conversationDetectEnabled,
            oneBudAncEnabled = aap.pending<AapCommand.SetOneBudAnc>()?.enabled ?: aap.oneBudAncEnabled,
            personalizedVolumeEnabled = aap.pending<AapCommand.SetPersonalizedVolume>()?.enabled ?: aap.personalizedVolumeEnabled,
            adaptiveAncStrength = aap.pending<AapCommand.SetAdaptiveAncStrength>()?.level ?: aap.adaptiveAncStrength,
            earDetectionEnabled = aap.pending<AapCommand.SetEarDetectionEnabled>()?.enabled ?: aap.earDetectionEnabled,
            speakingDetected = aap.speakingDetected,
            metadata = aap.metadata,
            negotiatedFeaturesHex = aap.negotiatedFeaturesHex,
            lastL2capFailure = if (aapReady) null else failureReason,
            lastL2capDetail = if (aapReady) null else failureDetail,
            lastBleSnapshotAtMs = freshBle?.timestampMs ?: 0L,
            lidState = freshBle?.lidState ?: BleLidState.UNKNOWN,
            nearbyPreview = ble?.takeIf { it.matchedMac == null }
                ?.snapshot?.takeIf { timeProvider() - it.timestampMs < BLE_STALE_MS },
        )
    }

    private fun appendLog(dir: String, summary: String, hex: String) {
        appendEntry(ProtocolLogEntry(timeProvider(), dir, summary, hex))
    }

    private fun appendEntry(entry: ProtocolLogEntry) {
        val current = _protocolLogs.value
        val next = (listOf(entry) + current).take(MAX_LOG_ENTRIES)
        _protocolLogs.value = next
    }

    companion object {
        private const val BLE_STALE_MS = 30_000L
        private const val MAX_LOG_ENTRIES = 120
    }
}
