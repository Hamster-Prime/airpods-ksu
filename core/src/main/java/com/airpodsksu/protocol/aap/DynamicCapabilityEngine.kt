package com.airpodsksu.protocol.aap

enum class BatteryLayout {
    UNKNOWN,
    DUAL_WITH_CASE,
    SINGLE_HEADSET,
}

/**
 * Pure protocol-driven capability state.
 *
 * ZERO hardcoded model-number or model-ID tables: every capability starts false/unknown and
 * unlocks solely from actual AAP frames pushed by the connected headset.
 */
data class ObservedCapabilities(
    val batteryLayout: BatteryLayout = BatteryLayout.UNKNOWN,
    val allowOffOptionKnown: Boolean = false,
    val allowOffEnabled: Boolean = true,
    val listeningCycleMask: Int? = null,
    /** Modes actually observed in a current-mode report or an advertised cycle mask. */
    val observedNoiseModes: Set<NoiseControlMode> = emptySet(),
    val supportsEarDetection: Boolean = false,
    val supportsEarDetectionToggle: Boolean = false,
    val supportsOneBudAnc: Boolean = false,
    val supportsConversationAwareness: Boolean = false,
    val supportsPersonalizedVolume: Boolean = false,
    val supportsAdaptiveNoiseStrength: Boolean = false,
    val evidence: Set<String> = emptySet(),
) {
    /**
     * True once the headset reports any listening-mode signal (current mode, stem cycle mask,
     * allow-off toggle) or any ANC-family setting (one-bud ANC / adaptive strength).
     */
    val supportsNoiseControl: Boolean
        get() = observedNoiseModes.isNotEmpty() || supportsOneBudAnc || supportsAdaptiveNoiseStrength

    /**
     * Adaptive Audio is supported when reported directly in 0x0D/0x1A or when the headset
     * advertises Adaptive ANC Strength (0x2E).
     */
    val supportsAdaptive: Boolean
        get() = NoiseControlMode.ADAPTIVE in observedNoiseModes || supportsAdaptiveNoiseStrength

    /**
     * Complete list of selectable listening modes for a noise-control-capable headset.
     *
     * Note: AAP 0x09/0x1A (`LISTENING_MODE_CONFIGS`) only encodes the user's stem long-press
     * cycle subset (for example, default cycle on AirPods Pro 2 / AirPods 4 ANC / AirPods 5
     * may omit Transparency or ANC or Off), NOT the full set of hardware-supported modes.
     * Every ANC-capable AirPods/Beats headset supports ANC + Transparency, plus OFF (unless
     * explicitly disabled by 0x09/0x34), plus ADAPTIVE whenever adaptive evidence is present.
     */
    val availableNoiseControlModes: List<NoiseControlMode>
        get() {
            if (!supportsNoiseControl) return emptyList()
            val includeOff = if (allowOffOptionKnown) allowOffEnabled else true
            return buildList {
                if (includeOff) add(NoiseControlMode.OFF)
                add(NoiseControlMode.ANC)
                add(NoiseControlMode.TRANSPARENCY)
                if (supportsAdaptive) add(NoiseControlMode.ADAPTIVE)
            }
        }

}

object DynamicCapabilityEngine {

    fun reduce(current: ObservedCapabilities, event: DecodedAapEvent): ObservedCapabilities {
        return when (event) {
            is DecodedAapEvent.Batteries -> {
                val keys = event.readings.keys + event.disconnected
                val layout = when {
                    BatteryComponent.LEFT in keys ||
                        BatteryComponent.RIGHT in keys ||
                        BatteryComponent.CASE in keys -> BatteryLayout.DUAL_WITH_CASE
                    BatteryComponent.SINGLE in keys -> BatteryLayout.SINGLE_HEADSET
                    else -> current.batteryLayout
                }
                val proof = when (layout) {
                    BatteryLayout.DUAL_WITH_CASE -> "0x0004 电量包报告双耳/充电盒槽位"
                    BatteryLayout.SINGLE_HEADSET -> "0x0004 电量包报告头戴式单槽位 (0x01)"
                    BatteryLayout.UNKNOWN -> null
                }
                current.copy(
                    // A preliminary aggregate level cannot overrule explicit L/R/case slots.
                    batteryLayout = if (current.batteryLayout == BatteryLayout.DUAL_WITH_CASE) current.batteryLayout else layout,
                    evidence = if (proof != null) current.evidence + proof else current.evidence,
                )
            }

            is DecodedAapEvent.NoiseControl -> {
                val adaptiveProof = event.mode == NoiseControlMode.ADAPTIVE
                current.copy(
                    observedNoiseModes = current.observedNoiseModes + event.mode,
                    evidence = current.evidence + buildList {
                        add("0x09/0x0D 噪声控制模式通知 (0x${"%02X".format(event.mode.wireValue)})")
                        if (adaptiveProof) add("0x09/0x0D 报告自适应模式 (0x04)")
                    },
                )
            }

            is DecodedAapEvent.ListeningModeCycle -> {
                val hasAdaptiveBit = (event.mask and NoiseControlMode.ADAPTIVE.cycleBitmask) != 0
                current.copy(
                    listeningCycleMask = event.mask,
                    observedNoiseModes = current.observedNoiseModes + NoiseControlMode.entries.filter {
                        (event.mask and it.cycleBitmask) != 0
                    },
                    evidence = current.evidence + buildList {
                        add("0x09/0x1A 监听切换掩码 (0x${"%02X".format(event.mask)})")
                        if (hasAdaptiveBit) add("0x09/0x1A 掩码含自适应位 (0x08)")
                    },
                )
            }

            is DecodedAapEvent.AllowOffOption -> current.copy(
                allowOffOptionKnown = true,
                allowOffEnabled = event.enabled,
                evidence = current.evidence + "0x09/0x34 允许关闭降噪选项=${event.enabled}",
            )

            is DecodedAapEvent.EarDetection -> current.copy(
                supportsEarDetection = true,
                evidence = current.evidence + "0x0006 入耳检测通知",
            )

            is DecodedAapEvent.EarDetectionToggle -> current.copy(
                supportsEarDetection = true,
                supportsEarDetectionToggle = true,
                evidence = current.evidence + "0x09/0x0A 自动入耳检测开关",
            )

            is DecodedAapEvent.OneBudAnc -> current.copy(
                supportsOneBudAnc = true,
                evidence = current.evidence + "0x09/0x1B 单耳降噪配置",
            )

            is DecodedAapEvent.ConversationDetectToggle -> current.copy(
                supportsConversationAwareness = true,
                evidence = current.evidence + "0x09/0x28 对话感知配置",
            )

            is DecodedAapEvent.PersonalizedVolumeToggle -> current.copy(
                supportsPersonalizedVolume = true,
                evidence = current.evidence + "0x09/0x26 个性化音量配置",
            )

            is DecodedAapEvent.AdaptiveAncStrength -> current.copy(
                supportsAdaptiveNoiseStrength = true,
                evidence = current.evidence + "0x09/0x2E 自适应降噪强度配置（含自适应听觉能力）",
            )

            // Runtime speech activity is an event, not a capability advertisement.
            is DecodedAapEvent.ConversationAwarenessActivity -> current

            // Volume events likewise must not manufacture Adaptive Audio support.
            is DecodedAapEvent.AdaptiveVolumeEvent -> current

            else -> current
        }
    }
}
