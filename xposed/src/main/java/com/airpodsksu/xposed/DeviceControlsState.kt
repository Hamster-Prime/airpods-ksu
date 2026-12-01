package com.airpodsksu.xposed

import com.airpodsksu.bluetooth.AirPodsUiState
import com.airpodsksu.protocol.aap.AapCommand
import com.airpodsksu.protocol.aap.ConnectionState
import com.airpodsksu.protocol.aap.NoiseControlMode

internal enum class DeviceToggle(val labelZh: String) {
    EAR_DETECTION("自动入耳检测"),
    ONE_BUD_ANC("单耳降噪"),
    CONVERSATION("对话感知"),
    PERSONALIZED_VOLUME("个性化音量"),
    ALLOW_OFF("允许关闭聆听模式"),
}

internal enum class ModeRowStatus(val subtitle: String) {
    CURRENT("当前模式"),
    AVAILABLE("点按切换"),
}

internal data class ModeRow(val mode: NoiseControlMode, val status: ModeRowStatus)

internal data class DeviceControlsState(
    val name: String? = null,
    val ready: Boolean = false,
    val connected: Boolean = false,
    val modes: List<NoiseControlMode> = emptyList(),
    val confirmed: NoiseControlMode? = null,
    val pending: NoiseControlMode? = null,
    val toggles: Map<DeviceToggle, Boolean> = emptyMap(),
    /** Adaptive noise-cancellation strength 0..100; null unless the headset reports it. */
    val adaptiveStrength: Int? = null,
) {
    // An unconfirmed request never blocks a new one: the newest supersedes it (latest wins).
    private val acceptsWrites: Boolean get() = connected && ready

    /** Shown as selected right away: the newest request, otherwise the headset-confirmed mode. */
    val selectedMode: NoiseControlMode? get() = pending ?: confirmed

    fun modeRows(): List<ModeRow> {
        if (!connected || !ready) return emptyList()
        return modes.distinct().map { mode ->
            ModeRow(mode, if (mode == selectedMode) ModeRowStatus.CURRENT else ModeRowStatus.AVAILABLE)
        }
    }

    fun command(mode: NoiseControlMode): AapCommand? =
        if (acceptsWrites && mode in modes) AapCommand.SetNoiseControl(mode) else null

    fun strengthCommand(level: Int): AapCommand? =
        if (acceptsWrites && adaptiveStrength != null && level in 0..100) AapCommand.SetAdaptiveAncStrength(level) else null

    /** Explicit target value: also sent when equal, so a quick on-then-off is not lost. */
    fun command(toggle: DeviceToggle, enabled: Boolean): AapCommand? {
        if (toggles[toggle] == null || !acceptsWrites) return null
        return when (toggle) {
            DeviceToggle.EAR_DETECTION -> AapCommand.SetEarDetectionEnabled(enabled)
            DeviceToggle.ONE_BUD_ANC -> AapCommand.SetOneBudAnc(enabled)
            DeviceToggle.CONVERSATION -> AapCommand.SetConversationDetect(enabled)
            DeviceToggle.PERSONALIZED_VOLUME -> AapCommand.SetPersonalizedVolume(enabled)
            DeviceToggle.ALLOW_OFF -> AapCommand.SetAllowOffOption(enabled)
        }
    }

    companion object {
        fun from(ui: AirPodsUiState, address: String): DeviceControlsState {
            if (!ui.bluetoothEnabled || address.isBlank() || !address.equals(ui.deviceAddress, ignoreCase = true)) {
                return DeviceControlsState()
            }
            val device = DeviceControlsState(name = ui.deviceName, connected = true)
            if (ui.aapState != ConnectionState.READY) return device
            val caps = ui.capabilities
            return device.copy(
                ready = true,
                modes = caps.availableNoiseControlModes,
                confirmed = ui.confirmedNoiseControl,
                pending = ui.pendingNoiseControl,
                adaptiveStrength = ui.adaptiveAncStrength?.takeIf { caps.supportsAdaptiveNoiseStrength },
                toggles = buildMap {
                    if (caps.supportsEarDetectionToggle) ui.earDetectionEnabled?.let { put(DeviceToggle.EAR_DETECTION, it) }
                    if (caps.supportsOneBudAnc) ui.oneBudAncEnabled?.let { put(DeviceToggle.ONE_BUD_ANC, it) }
                    if (caps.supportsConversationAwareness) ui.conversationDetectEnabled?.let { put(DeviceToggle.CONVERSATION, it) }
                    if (caps.supportsPersonalizedVolume) ui.personalizedVolumeEnabled?.let { put(DeviceToggle.PERSONALIZED_VOLUME, it) }
                    if (caps.allowOffOptionKnown) put(DeviceToggle.ALLOW_OFF, caps.allowOffEnabled)
                },
            )
        }
    }
}
