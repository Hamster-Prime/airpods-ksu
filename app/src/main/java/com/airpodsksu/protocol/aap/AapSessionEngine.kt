package com.airpodsksu.protocol.aap

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AapSessionState(
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val batteries: Map<BatteryComponent, BatteryReading> = emptyMap(),
    val earDetection: EarDetectionState? = null,
    val metadata: DeviceMetadata? = null,
    val confirmedNoiseControl: NoiseControlMode? = null,
    val pendingNoiseControl: NoiseControlMode? = null,
    val capabilities: ObservedCapabilities = ObservedCapabilities(),
    val conversationDetectEnabled: Boolean? = null,
    val oneBudAncEnabled: Boolean? = null,
    val personalizedVolumeEnabled: Boolean? = null,
    val adaptiveAncStrength: Int? = null,
    val earDetectionEnabled: Boolean? = null,
    val speakingDetected: Boolean = false,
    val negotiatedFeaturesHex: String? = null,
    val lastMessageAtMs: Long = 0L,
)

sealed interface AapSessionFeedback {
    data object NotWorn : AapSessionFeedback
    data object UnsupportedMode : AapSessionFeedback
    data class ModeConfirmed(val mode: NoiseControlMode) : AapSessionFeedback
    data class CommandRejected(val command: AapCommand, val reasonZh: String) : AapSessionFeedback
}

/**
 * Deterministic AAP session state machine.
 * Enforces hardware-confirmed noise control switching (never shows an unconfirmed mode as active).
 */
class AapSessionEngine(
    private val timeProvider: () -> Long = { System.currentTimeMillis() },
    private val verificationTimeoutMs: Long = 2000L,
) {
    private val _state = MutableStateFlow(AapSessionState())
    val state: StateFlow<AapSessionState> = _state.asStateFlow()

    private val _keysReceived = MutableSharedFlow<PrivateKeys>(extraBufferCapacity = 2)
    val keysReceived: SharedFlow<PrivateKeys> = _keysReceived.asSharedFlow()

    private val _feedback = MutableSharedFlow<AapSessionFeedback>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val feedback: SharedFlow<AapSessionFeedback> = _feedback.asSharedFlow()

    private val _logs = MutableSharedFlow<ProtocolLogEntry>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val logs: SharedFlow<ProtocolLogEntry> = _logs.asSharedFlow()

    private var scope: CoroutineScope? = null
    private var sendBytes: (suspend (ByteArray) -> Unit)? = null
    private var verificationJob: Job? = null
    private class Pending(
        val command: AapCommand,
        val sender: suspend (ByteArray) -> Unit,
        val previousAdaptiveStrength: Int? = null,
    )
    private var pending: Pending? = null
    private var primarySide: BudSide? = null

    @Volatile
    var wasEverReady: Boolean = false
        private set

    @Synchronized
    fun start(scope: CoroutineScope, sender: suspend (ByteArray) -> Unit) {
        reset()
        this.scope = scope
        this.sendBytes = sender
        _state.value = AapSessionState(connectionState = ConnectionState.CONNECTING)
    }

    @Synchronized
    fun onHandshakeSent() {
        _state.value = _state.value.copy(connectionState = ConnectionState.HANDSHAKING)
    }

    @Synchronized
    fun reset() {
        verificationJob?.cancel()
        verificationJob = null
        pending = null
        primarySide = null
        scope = null
        sendBytes = null
        _state.value = AapSessionState(connectionState = ConnectionState.DISCONNECTED)
    }

    fun resetEverReadyFlag() {
        wasEverReady = false
    }

    @Synchronized
    fun onFrameReceived(frame: AapFrame): Boolean {
        val now = timeProvider()
        when (frame) {
            is AapFrame.ConnectResponse -> {
                if (frame.status != 0) {
                    emitLog("RX", "ConnectResponse 拒绝 status=0x${"%04X".format(frame.status)}", frame.raw)
                    return false
                }
                val featHex = "0x%016X".format(frame.features)
                emitLog("RX", "ConnectResponse 成功 features=$featHex", frame.raw)
                _state.value = _state.value.copy(
                    negotiatedFeaturesHex = featHex,
                    lastMessageAtMs = now,
                )
            }

            is AapFrame.Message -> {
                val decoded = AapCodec.decodeMessage(frame)
                if (_state.value.connectionState == ConnectionState.HANDSHAKING &&
                    decoded != null && decoded !is DecodedAapEvent.UnknownControl
                ) {
                    wasEverReady = true
                    _state.value = _state.value.copy(connectionState = ConnectionState.READY)
                    emitLog("SYS", "AAP 会话就绪 (READY)", byteArrayOf())
                }

                // Log only known, nonsensitive message types. Malformed metadata/key
                // replies must be redacted even when they cannot be decoded.
                val logBytes = when (decoded) {
                    null, is DecodedAapEvent.Metadata, is DecodedAapEvent.Keys,
                    is DecodedAapEvent.AdaptiveVolumeEvent, is DecodedAapEvent.UnknownControl -> byteArrayOf()
                    else -> frame.raw
                }
                if (decoded != null) {
                    applyDecodedEvent(decoded, now)
                    emitLog("RX", describeDecoded(decoded), logBytes)
                } else {
                    emitLog(
                        "RX",
                        "未映射消息 cmd=0x${"%04X".format(frame.commandType)} (${frame.payload.size}B)",
                        logBytes,
                    )
                }
            }

            is AapFrame.Disconnect -> {
                emitLog("RX", "远端断开通知 status=0x${"%04X".format(frame.status)}", frame.raw)
            }

            else -> Unit
        }
        return true
    }

    private fun applyDecodedEvent(event: DecodedAapEvent, now: Long) {
        var cur = _state.value
        val nextCaps = DynamicCapabilityEngine.reduce(cur.capabilities, event)

        when (event) {
            is DecodedAapEvent.Batteries -> {
                val active = event.readings.filterValues { it.charging != ChargingState.DISCONNECTED }
                cur = cur.copy(batteries = cur.batteries + active)
            }

            is DecodedAapEvent.EarDetection -> {
                val prev = cur.earDetection
                val isSwap = prev != null &&
                    prev.primaryPlacement != prev.secondaryPlacement &&
                    prev.primaryPlacement == event.secondary &&
                    prev.secondaryPlacement == event.primary
                if (isSwap) {
                    primarySide = null
                }
                cur = cur.copy(
                    earDetection = EarDetectionState(
                        primaryPlacement = event.primary,
                        secondaryPlacement = event.secondary,
                        primarySide = primarySide,
                    ),
                )
            }

            is DecodedAapEvent.PrimaryPod -> {
                primarySide = event.side
                val ear = cur.earDetection
                if (ear != null) {
                    cur = cur.copy(earDetection = ear.copy(primarySide = event.side))
                }
            }

            is DecodedAapEvent.Metadata -> {
                cur = cur.copy(metadata = event.info)
            }

            is DecodedAapEvent.Keys -> {
                _keysReceived.tryEmit(event.keys)
            }

            is DecodedAapEvent.NoiseControl -> {
                val pending = cur.pendingNoiseControl
                cur = cur.copy(confirmedNoiseControl = event.mode)
                if (pending != null && pending == event.mode && this.pending?.command is AapCommand.SetNoiseControl) {
                    verificationJob?.cancel()
                    verificationJob = null
                    this.pending = null
                    cur = cur.copy(pendingNoiseControl = null)
                    _feedback.tryEmit(AapSessionFeedback.ModeConfirmed(event.mode))
                }
            }

            is DecodedAapEvent.ConversationDetectToggle -> {
                cur = cur.copy(conversationDetectEnabled = event.enabled)
                reconcileSettingVerification<AapCommand.SetConversationDetect> { it.enabled == event.enabled }
            }

            is DecodedAapEvent.OneBudAnc -> {
                cur = cur.copy(oneBudAncEnabled = event.enabled)
                reconcileSettingVerification<AapCommand.SetOneBudAnc> { it.enabled == event.enabled }
            }

            is DecodedAapEvent.PersonalizedVolumeToggle -> {
                cur = cur.copy(personalizedVolumeEnabled = event.enabled)
                reconcileSettingVerification<AapCommand.SetPersonalizedVolume> { it.enabled == event.enabled }
            }

            is DecodedAapEvent.AdaptiveAncStrength -> {
                cur = cur.copy(adaptiveAncStrength = event.level)
                reconcileSettingVerification<AapCommand.SetAdaptiveAncStrength> { it.level == event.level }
            }

            is DecodedAapEvent.EarDetectionToggle -> {
                cur = cur.copy(earDetectionEnabled = event.enabled)
                reconcileSettingVerification<AapCommand.SetEarDetectionEnabled> { it.enabled == event.enabled }
            }

            is DecodedAapEvent.AllowOffOption -> {
                reconcileSettingVerification<AapCommand.SetAllowOffOption> { it.enabled == event.enabled }
            }

            is DecodedAapEvent.ConversationAwarenessActivity -> {
                cur = cur.copy(speakingDetected = event.speaking)
            }

            else -> Unit
        }

        _state.value = cur.copy(capabilities = nextCaps, lastMessageAtMs = now)
    }

    private inline fun <reified T : AapCommand> reconcileSettingVerification(predicate: (T) -> Boolean) {
        val cmd = pending?.command as? T ?: return
        if (predicate(cmd)) {
            verificationJob?.cancel()
            verificationJob = null
            pending = null
        }
    }

    suspend fun requestNoiseControl(mode: NoiseControlMode): Boolean =
        sendSettingCommand(AapCommand.SetNoiseControl(mode))

    /** Exactly one unconfirmed write at a time. Never hold the state lock across socket I/O. */
    suspend fun sendSettingCommand(command: AapCommand): Boolean {
        val (attempt, owner) = synchronized(this) {
            val cur = _state.value
            val sender = sendBytes
            val owner = scope
            if (cur.connectionState != ConnectionState.READY || sender == null || owner == null) {
                _feedback.tryEmit(AapSessionFeedback.CommandRejected(command, "AAP 连接尚未就绪"))
                return false
            }
            val caps = cur.capabilities
            val supported = when (command) {
                is AapCommand.SetNoiseControl -> command.mode in caps.availableNoiseControlModes
                is AapCommand.SetAdaptiveAncStrength -> caps.supportsAdaptiveNoiseStrength && command.level in 0..100
                is AapCommand.SetConversationDetect -> caps.supportsConversationAwareness
                is AapCommand.SetPersonalizedVolume -> caps.supportsPersonalizedVolume
                is AapCommand.SetOneBudAnc -> caps.supportsOneBudAnc
                is AapCommand.SetEarDetectionEnabled -> caps.supportsEarDetectionToggle
                is AapCommand.SetAllowOffOption -> caps.allowOffOptionKnown
            }
            if (!supported) {
                if (command is AapCommand.SetNoiseControl) _feedback.tryEmit(AapSessionFeedback.UnsupportedMode)
                else _feedback.tryEmit(AapSessionFeedback.CommandRejected(command, "耳机尚未报告该设置"))
                return false
            }
            if (command is AapCommand.SetNoiseControl && cur.earDetection?.isEitherInEar == false) {
                _feedback.tryEmit(AapSessionFeedback.NotWorn)
                return false
            }
            // SetAdaptiveAncStrength (0x09/0x2E) is a fire-and-apply slider parameter on many
            // AirPods firmware builds (e.g. AirPods 4 ANC / AirPods 5 / Pro 2): the headset applies
            // the new strength immediately without echoing a 0x09/0x2E notification back.
            // Allow smooth slider/preset updates without blocking on a missing echo or rolling back.
            // Remember the previous value only to restore if the socket write itself throws.
            if (command is AapCommand.SetAdaptiveAncStrength) {
                _state.value = cur.copy(adaptiveAncStrength = command.level)
                Pending(command, sender, previousAdaptiveStrength = cur.adaptiveAncStrength) to owner
            } else {
                if (pending != null) {
                    _feedback.tryEmit(AapSessionFeedback.CommandRejected(command, "请等待上一次设置的耳机回执"))
                    return false
                }
                if (command is AapCommand.SetNoiseControl) _state.value = cur.copy(pendingNoiseControl = command.mode)
                Pending(command, sender).also { pending = it } to owner
            }
        }
        val bytes = AapCodec.encodeCommand(command)
        val isAdaptiveStrength = command is AapCommand.SetAdaptiveAncStrength
        try {
            emitLog("TX", "发送控制命令 $command", bytes)
            attempt.sender(bytes)
        } catch (e: CancellationException) {
            if (isAdaptiveStrength) {
                synchronized(this) {
                    if (_state.value.adaptiveAncStrength == command.level) {
                        _state.value = _state.value.copy(adaptiveAncStrength = attempt.previousAdaptiveStrength)
                    }
                }
            } else {
                synchronized(this) { if (pending === attempt) clearPending() }
            }
            throw e
        } catch (e: Exception) {
            if (isAdaptiveStrength) {
                synchronized(this) {
                    if (_state.value.adaptiveAncStrength == command.level) {
                        _state.value = _state.value.copy(adaptiveAncStrength = attempt.previousAdaptiveStrength)
                    }
                }
                emitLog("SYS", "蓝牙写入失败", byteArrayOf())
                _feedback.tryEmit(AapSessionFeedback.CommandRejected(command, "蓝牙写入失败"))
            } else {
                synchronized(this) { if (pending === attempt) reject(command, "蓝牙写入失败") }
            }
            return false
        }
        if (!isAdaptiveStrength) {
            synchronized(this) {
                // A fast device may already have replied synchronously.
                if (pending === attempt) verificationJob = owner.launch { verify(attempt, bytes) }
            }
        }
        return true
    }

    private suspend fun verify(attempt: Pending, bytes: ByteArray) {
        val cmd = attempt.command
        repeat(2) { step ->
            delay(verificationTimeoutMs)
            synchronized(this) {
                if (pending !== attempt) return
                if (cmd is AapCommand.SetNoiseControl && _state.value.earDetection?.isEitherInEar == false) {
                    clearPending()
                    _feedback.tryEmit(AapSessionFeedback.NotWorn)
                    return
                }
                if (step == 1) {
                    reject(cmd, "未收到匹配的耳机回执，保留耳机上报的状态")
                    return
                }
            }
            try {
                emitLog("TX", "未收到硬件回执，重试命令 $cmd", bytes)
                attempt.sender(bytes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                synchronized(this) { if (pending === attempt) reject(cmd, "蓝牙重试写入失败") }
                return
            }
        }
    }

    // Caller holds the state lock. A timeout is NOT negative capability evidence.
    private fun clearPending() {
        pending = null
        verificationJob = null
        _state.value = _state.value.copy(pendingNoiseControl = null)
    }

    private fun reject(command: AapCommand, reason: String) {
        clearPending()
        emitLog("SYS", reason, byteArrayOf())
        _feedback.tryEmit(AapSessionFeedback.CommandRejected(command, reason))
    }

    private fun describeDecoded(event: DecodedAapEvent): String = when (event) {
        is DecodedAapEvent.Batteries -> "电量: " + event.readings.entries.joinToString { (k, v) ->
            "${k.labelZh}=${v.percent}%${if (v.charging.isCharging) "(充)" else ""}"
        }
        is DecodedAapEvent.EarDetection -> "入耳状态: 主=${event.primary.labelZh}, 副=${event.secondary.labelZh}"
        is DecodedAapEvent.PrimaryPod -> "主麦克风耳: ${event.side.name}"
        is DecodedAapEvent.NoiseControl -> "当前噪声控制: ${event.mode.labelZh} (0x${"%02X".format(event.mode.wireValue)})"
        is DecodedAapEvent.ListeningModeCycle -> "监听切换循环掩码: 0x${"%02X".format(event.mask)}"
        is DecodedAapEvent.Metadata -> "已收到设备信息（原始内容已隐藏）"
        is DecodedAapEvent.Keys -> "密钥响应: IRK=${event.keys.irk != null}, ENC=${event.keys.encKey != null}"
        is DecodedAapEvent.AllowOffOption -> "允许关闭模式=${event.enabled}"
        is DecodedAapEvent.ConversationDetectToggle -> "对话感知开关=${event.enabled}"
        is DecodedAapEvent.OneBudAnc -> "单耳降噪开关=${event.enabled}"
        is DecodedAapEvent.PersonalizedVolumeToggle -> "个性化音量开关=${event.enabled}"
        is DecodedAapEvent.AdaptiveAncStrength -> "自适应降噪强度=${event.level}"
        is DecodedAapEvent.EarDetectionToggle -> "自动入耳检测开关=${event.enabled}"
        is DecodedAapEvent.ConversationAwarenessActivity -> "对话感知说话=${event.speaking} (0x${"%02X".format(event.rawStatus)})"
        is DecodedAapEvent.AdaptiveVolumeEvent -> "自适应音量事件 (${event.rawPayload.size}B)"
        is DecodedAapEvent.UnknownControl -> "未建模控制项 id=0x${"%02X".format(event.controlId)} val=0x${"%02X".format(event.rawValue)}"
    }

    private fun emitLog(direction: String, summary: String, raw: ByteArray) {
        val hex = if (raw.isEmpty()) "" else raw.joinToString(" ") { "%02X".format(it) }
        _logs.tryEmit(ProtocolLogEntry(timeProvider(), direction, summary, hex))
    }
}
