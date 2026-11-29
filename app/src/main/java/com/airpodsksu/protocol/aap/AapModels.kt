package com.airpodsksu.protocol.aap

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    HANDSHAKING,
    READY,
}

enum class BatteryComponent(val wireValue: Int, val labelZh: String) {
    SINGLE(0x01, "耳机"),
    RIGHT(0x02, "右耳"),
    LEFT(0x04, "左耳"),
    CASE(0x08, "充电盒");

    companion object {
        fun fromWire(value: Int): BatteryComponent? = entries.firstOrNull { it.wireValue == value }
    }
}

enum class ChargingState(val wireValue: Int) {
    UNDEFINED(0x00),
    CHARGING(0x01),
    DISCHARGING(0x02),
    DISCONNECTED(0x04),
    CHARGING_OPTIMIZED(0x05);

    val isCharging: Boolean
        get() = this == CHARGING || this == CHARGING_OPTIMIZED

    companion object {
        fun fromWire(value: Int): ChargingState =
            entries.firstOrNull { it.wireValue == value } ?: UNDEFINED
    }
}

data class BatteryReading(
    val component: BatteryComponent,
    val percent: Int,
    val charging: ChargingState,
)

enum class PodPlacement(val wireValue: Int, val labelZh: String) {
    IN_EAR(0x00, "已入耳"),
    NOT_IN_EAR(0x01, "未入耳"),
    IN_CASE(0x02, "盒内"),
    DISCONNECTED(0xFF, "未连接");

    companion object {
        fun fromWire(value: Int): PodPlacement = when (value) {
            0x00 -> IN_EAR
            0x01 -> NOT_IN_EAR
            0x02 -> IN_CASE
            else -> DISCONNECTED
        }
    }
}

enum class BudSide(val wireValue: Int) {
    LEFT(0x01),
    RIGHT(0x02);

    companion object {
        fun fromWire(value: Int): BudSide? = entries.firstOrNull { it.wireValue == value }
    }
}

data class EarDetectionState(
    val primaryPlacement: PodPlacement,
    val secondaryPlacement: PodPlacement,
    val primarySide: BudSide? = null,
) {
    val leftPlacement: PodPlacement?
        get() = when (primarySide) {
            BudSide.LEFT -> primaryPlacement
            BudSide.RIGHT -> secondaryPlacement
            null -> if (primaryPlacement == secondaryPlacement) primaryPlacement else null
        }

    val rightPlacement: PodPlacement?
        get() = when (primarySide) {
            BudSide.RIGHT -> primaryPlacement
            BudSide.LEFT -> secondaryPlacement
            null -> if (primaryPlacement == secondaryPlacement) primaryPlacement else null
        }

    val isEitherInEar: Boolean
        get() = primaryPlacement == PodPlacement.IN_EAR || secondaryPlacement == PodPlacement.IN_EAR
}

enum class NoiseControlMode(
    val wireValue: Int,
    val cycleBitmask: Int,
    val labelZh: String,
) {
    OFF(0x01, 0x01, "关闭"),
    ANC(0x02, 0x02, "降噪"),
    TRANSPARENCY(0x03, 0x04, "通透"),
    ADAPTIVE(0x04, 0x08, "自适应");

    companion object {
        fun fromWire(value: Int): NoiseControlMode? = entries.firstOrNull { it.wireValue == value }
    }
}

data class DeviceMetadata(
    val name: String = "",
    val modelNumber: String = "",
    val manufacturer: String = "",
    val serialNumber: String = "",
    val firmwareVersion: String = "",
    val firmwareVersionPending: String? = null,
    val hardwareVersion: String? = null,
    val eaProtocolName: String? = null,
    val leftEarbudSerial: String? = null,
    val rightEarbudSerial: String? = null,
    val marketingVersion: String? = null,
)

data class PrivateKeys(
    val irk: ByteArray? = null,
    val encKey: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PrivateKeys) return false
        return irk.contentEquals(other.irk) && encKey.contentEquals(other.encKey)
    }

    override fun hashCode(): Int = 31 * irk.contentHashCode() + encKey.contentHashCode()
}

sealed interface AapCommand {
    data class SetNoiseControl(val mode: NoiseControlMode) : AapCommand
    data class SetConversationDetect(val enabled: Boolean) : AapCommand
    data class SetOneBudAnc(val enabled: Boolean) : AapCommand
    data class SetPersonalizedVolume(val enabled: Boolean) : AapCommand
    data class SetAdaptiveAncStrength(val level: Int) : AapCommand
    data class SetEarDetectionEnabled(val enabled: Boolean) : AapCommand
    data class SetAllowOffOption(val enabled: Boolean) : AapCommand
}

data class ProtocolLogEntry(
    val timestampMs: Long,
    val direction: String,
    val summary: String,
    val hex: String,
)
