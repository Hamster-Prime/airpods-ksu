package com.airpodsksu.protocol.aap

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class AapSessionState(
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val deviceAddress: String? = null,
    val batteries: Map<BatteryComponent, BatteryReading> = emptyMap(),
    val batteryReportedAt: Map<BatteryComponent, Long> = emptyMap(),
    val earDetection: EarDetectionState? = null,
    val earReportedAt: Long = 0L,
    val metadata: DeviceMetadata? = null,
    val confirmedNoiseControl: NoiseControlMode? = null,
    val pendingWrites: Set<AapCommand> = emptySet(),
    val capabilities: ObservedCapabilities = ObservedCapabilities(),
    val conversationDetectEnabled: Boolean? = null,
    val oneBudAncEnabled: Boolean? = null,
    val personalizedVolumeEnabled: Boolean? = null,
    val adaptiveAncStrength: Int? = null,
    val earDetectionEnabled: Boolean? = null,
    val speakingDetected: Boolean = false,
    val negotiatedFeaturesHex: String? = null,
    val lastMessageAtMs: Long = 0L,
) {
    inline fun <reified T : AapCommand> pending(): T? = pendingWrites.filterIsInstance<T>().firstOrNull()
    val pendingNoiseControl: NoiseControlMode? get() = pending<AapCommand.SetNoiseControl>()?.mode
}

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
    private class Session(val address: String?, val send: suspend (ByteArray) -> Unit) {
        val writes = Mutex()
    }
    private var session: Session? = null
    private class Pending(val command: AapCommand, val session: Session) {
        lateinit var job: Job
        var writingStarted = false
        var writeCompleted = false
        var sawReport = false
    }
    /**
     * At most one unconfirmed write per setting kind. A newer request for the same setting
     * supersedes the older one immediately (latest wins); different settings never block each other.
     */
    private val pendings = HashMap<SettingKind, Pending>()
    private var primarySide: BudSide? = null

    private enum class SettingKind { NOISE, CONVERSATION, ONE_BUD_ANC, PERSONALIZED_VOLUME, EAR_DETECTION, ALLOW_OFF, ADAPTIVE_STRENGTH }

    private fun kindOf(command: AapCommand) = when (command) {
        is AapCommand.SetNoiseControl -> SettingKind.NOISE
        is AapCommand.SetConversationDetect -> SettingKind.CONVERSATION
        is AapCommand.SetOneBudAnc -> SettingKind.ONE_BUD_ANC
        is AapCommand.SetPersonalizedVolume -> SettingKind.PERSONALIZED_VOLUME
        is AapCommand.SetEarDetectionEnabled -> SettingKind.EAR_DETECTION
        is AapCommand.SetAllowOffOption -> SettingKind.ALLOW_OFF
        is AapCommand.SetAdaptiveAncStrength -> SettingKind.ADAPTIVE_STRENGTH
    }

    /** Whether the headset has reported the value [command] asks for. */
    private fun isApplied(command: AapCommand, s: AapSessionState): Boolean = when (command) {
        is AapCommand.SetNoiseControl -> s.confirmedNoiseControl == command.mode
        is AapCommand.SetConversationDetect -> s.conversationDetectEnabled == command.enabled
        is AapCommand.SetOneBudAnc -> s.oneBudAncEnabled == command.enabled
        is AapCommand.SetPersonalizedVolume -> s.personalizedVolumeEnabled == command.enabled
        is AapCommand.SetEarDetectionEnabled -> s.earDetectionEnabled == command.enabled
        is AapCommand.SetAllowOffOption ->
            s.capabilities.allowOffOptionKnown && s.capabilities.allowOffEnabled == command.enabled
        is AapCommand.SetAdaptiveAncStrength -> s.adaptiveAncStrength == command.level
    }

    @Volatile
    var wasEverReady: Boolean = false
        private set

    @Synchronized
    fun start(scope: CoroutineScope, address: String? = null, sender: suspend (ByteArray) -> Unit) {
        reset()
        this.scope = scope
        session = Session(address, sender)
        _state.value = AapSessionState(connectionState = ConnectionState.CONNECTING, deviceAddress = address)
    }

    @Synchronized
    fun onHandshakeSent() {
        _state.value = _state.value.copy(connectionState = ConnectionState.HANDSHAKING)
    }

    @Synchronized
    fun reset() {
        pendings.values.forEach {
            it.job.cancel()
            _feedback.tryEmit(AapSessionFeedback.CommandRejected(it.command, "耳机已断开，未确认设置，请重新连接后重试"))
        }
        pendings.clear()
        primarySide = null
        scope = null
        session = null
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
                // A disconnected component keeps its last level, but its old charging flag is no
                // longer known; never leave a stale "charging" behind (e.g. a bud left the case).
                val merged = cur.batteries.toMutableMap()
                merged.putAll(event.readings)
                for (component in event.disconnected) {
                    merged[component]?.let { merged[component] = it.copy(charging = ChargingState.UNDEFINED) }
                }
                val updated = event.readings.keys + event.disconnected
                cur = cur.copy(batteries = merged, batteryReportedAt = cur.batteryReportedAt + updated.associateWith { now })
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
                    earReportedAt = now,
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

            // An echo of an intermediate (superseded) mode updates the confirmed state but does
            // not finish the latest request; only the target's echo does.
            is DecodedAapEvent.NoiseControl -> cur = cur.copy(confirmedNoiseControl = event.mode)
            is DecodedAapEvent.ConversationDetectToggle -> cur = cur.copy(conversationDetectEnabled = event.enabled)
            is DecodedAapEvent.OneBudAnc -> cur = cur.copy(oneBudAncEnabled = event.enabled)
            is DecodedAapEvent.PersonalizedVolumeToggle -> cur = cur.copy(personalizedVolumeEnabled = event.enabled)
            is DecodedAapEvent.AdaptiveAncStrength -> cur = cur.copy(adaptiveAncStrength = event.level)
            is DecodedAapEvent.EarDetectionToggle -> cur = cur.copy(earDetectionEnabled = event.enabled)

            is DecodedAapEvent.ConversationAwarenessActivity -> {
                cur = cur.copy(speakingDetected = event.speaking)
            }

            else -> Unit
        }

        cur = cur.copy(capabilities = nextCaps, lastMessageAtMs = now)
        // Only the report of the setting itself confirms its pending request.
        val reportedKind = when (event) {
            is DecodedAapEvent.NoiseControl -> SettingKind.NOISE
            is DecodedAapEvent.ConversationDetectToggle -> SettingKind.CONVERSATION
            is DecodedAapEvent.OneBudAnc -> SettingKind.ONE_BUD_ANC
            is DecodedAapEvent.PersonalizedVolumeToggle -> SettingKind.PERSONALIZED_VOLUME
            is DecodedAapEvent.EarDetectionToggle -> SettingKind.EAR_DETECTION
            is DecodedAapEvent.AllowOffOption -> SettingKind.ALLOW_OFF
            is DecodedAapEvent.AdaptiveAncStrength -> SettingKind.ADAPTIVE_STRENGTH
            else -> null
        }
        val attempt = reportedKind?.let { pendings[it] }
        if (attempt != null && attempt.writingStarted) {
            attempt.sawReport = true
            if (attempt.writeCompleted && isApplied(attempt.command, cur)) cur = complete(attempt, cur)
        }
        _state.value = cur
    }

    /** Caller holds the lock. Returns [s] without the pending marker of [attempt]. */
    private fun complete(attempt: Pending, s: AapSessionState): AapSessionState {
        attempt.job.cancel()
        pendings.remove(kindOf(attempt.command))
        val cmd = attempt.command
        if (cmd is AapCommand.SetNoiseControl) {
            _feedback.tryEmit(AapSessionFeedback.ModeConfirmed(cmd.mode))
        }
        return s.copy(pendingWrites = s.pendingWrites - cmd)
    }

    fun requestNoiseControl(mode: NoiseControlMode): Boolean =
        sendSettingCommand(AapCommand.SetNoiseControl(mode))

    /**
     * Sends immediately; never waits for a previous reply. A newer request for the same setting
     * supersedes the older one at once (its retries stop and the new value is sent): requests
     * restart rather than queue. Only the latest request must be confirmed by the headset; if it
     * is not, the headset-reported value stays authoritative and the user is asked to retry.
     * Never holds the state lock across socket I/O.
     */
    @Synchronized
    fun sendSettingCommand(command: AapCommand, targetAddress: String? = null): Boolean {
        val cur = _state.value
        val session = session
        val scope = scope
        if (cur.connectionState != ConnectionState.READY || session == null || scope == null ||
            (targetAddress != null && !targetAddress.equals(session.address, ignoreCase = true))
        ) {
            _feedback.tryEmit(AapSessionFeedback.CommandRejected(command, "耳机控制通道尚未就绪，请重试"))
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

        val kind = kindOf(command)
        val previous = pendings[kind]
        if (previous?.command == command || (previous == null && isApplied(command, cur))) return true
        previous?.job?.cancel()

        val attempt = Pending(command, session)
        attempt.job = scope.launch(start = CoroutineStart.LAZY) {
            // The timer is independent of socket I/O: even a stuck write must not leave the
            // last choice selected indefinitely. A cancelled physical write may already have
            // reached the socket; the next write follows it, not its reply/timeout.
            launch { write(attempt, retry = false) }
            delay(verificationTimeoutMs)
            if (synchronized(this@AapSessionEngine) { pendings[kind] !== attempt }) return@launch
            launch { write(attempt, retry = true) }
            delay(verificationTimeoutMs)
            synchronized(this@AapSessionEngine) {
                if (pendings[kind] === attempt) fail(attempt, failureText(command))
            }
        }
        pendings[kind] = attempt
        _state.value = cur.copy(pendingWrites = pendings.values.mapTo(mutableSetOf()) { it.command })
        attempt.job.start()
        return true
    }

    private suspend fun write(attempt: Pending, retry: Boolean) {
        val cmd = attempt.command
        val bytes = AapCodec.encodeCommand(cmd)
        try {
            attempt.session.writes.withLock {
                synchronized(this) {
                    if (pendings[kindOf(cmd)] !== attempt) return
                    // The receive path may observe the reply before the write call returns.
                    attempt.writingStarted = true
                }
                emitLog("TX", if (retry) "未收到回执，重试命令 $cmd" else "发送控制命令 $cmd", bytes)
                attempt.session.send(bytes)
                synchronized(this) {
                    if (pendings[kindOf(cmd)] !== attempt) return
                    attempt.writeCompleted = true
                    val s = _state.value
                    if (attempt.sawReport && isApplied(cmd, s)) _state.value = complete(attempt, s)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            synchronized(this) {
                if (pendings[kindOf(cmd)] === attempt) {
                    fail(attempt, "蓝牙写入失败，" + failureText(cmd))
                }
            }
        }
    }

    private fun failureText(cmd: AapCommand): String = when (cmd) {
        is AapCommand.SetNoiseControl -> {
            val back = _state.value.confirmedNoiseControl?.let { "，已恢复显示「${it.labelZh}」" }.orEmpty()
            "耳机未确认「${cmd.mode.labelZh}」$back，请重试"
        }
        else -> "耳机未确认设置，请重试"
    }

    private fun fail(attempt: Pending, reasonZh: String) {
        attempt.job.cancel()
        pendings.remove(kindOf(attempt.command))
        val state = _state.value
        _state.value = state.copy(pendingWrites = state.pendingWrites - attempt.command)
        emitLog("SYS", reasonZh, byteArrayOf())
        _feedback.tryEmit(AapSessionFeedback.CommandRejected(attempt.command, reasonZh))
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
