package com.airpodsksu.protocol.aap

object AapPacketType {
    const val CONNECT = 0x0000
    const val CONNECT_RESPONSE = 0x0001
    const val DISCONNECT = 0x0002
    const val DISCONNECT_RESPONSE = 0x0003
    const val MESSAGE = 0x0004
}

/**
 * AAP (Apple Accessory Protocol / AACP) 16-bit little-endian opcodes.
 * Sources: pabloaul/apple-wireshark (aacp.lua), librepods-org/librepods, d4rken-org/capod.
 */
enum class AapMessageType(val value: Int) {
    CAPABILITIES_REQUEST(0x0001),
    CAPABILITIES(0x0002),
    BATTERY_INFO_REQUEST(0x0003),
    BATTERY_INFO(0x0004),
    EAR_DETECTION_REQUEST(0x0005),
    EAR_DETECTION(0x0006),
    BUD_ROLE_REQUEST(0x0007),
    BUD_ROLE(0x0008),
    CONTROL(0x0009),
    AUDIO_SOURCE(0x000E),
    SET_NOTIFICATION_FILTER(0x000F),
    STEM_PRESS(0x0019),
    RENAME(0x001A),
    INFORMATION(0x001D),
    CASE_INFO_REQUEST(0x0022),
    CASE_INFO(0x0023),
    CONNECTED_DEVICES(0x002E),
    MAGIC_KEYS_REQUEST(0x0030),
    MAGIC_KEYS(0x0031),
    CONVERSATIONAL_AWARENESS(0x004B),
    ADAPTIVE_VOLUME_MESSAGE(0x004C),
    SOURCE_FEATURE_CAPABILITIES(0x004D);

    companion object {
        private val byValue = entries.associateBy { it.value }
        fun byValue(value: Int): AapMessageType? = byValue[value]
    }
}

/**
 * AAP Control Identifiers (opcode 0x0009, payload[0]).
 * Sources: librepods docs/control_commands.md & CAPod AapControlId.kt.
 */
enum class AapControlId(val value: Int) {
    MIC_MODE(0x01),
    OWNERSHIP_STATE(0x06),
    IN_EAR_DETECTION(0x0A),
    LISTEN_MODE(0x0D),
    DOUBLE_CLICK_INTERVAL(0x17),
    CLICK_AND_HOLD_INTERVAL(0x18),
    LISTENING_MODE_CONFIGS(0x1A),
    ONE_BUD_ANC_MODE(0x1B),
    CHIME_VOLUME(0x1F),
    VOLUME_SWIPE_INTERVAL(0x23),
    CALL_MANAGEMENT_CONFIG(0x24),
    VOLUME_SWIPE_MODE(0x25),
    ADAPTIVE_VOLUME(0x26),
    CONVERSATION_DETECT(0x28),
    AUTO_ANC_STRENGTH(0x2E),
    ALLOW_OFF_OPTION(0x34),
    SLEEP_DETECTION(0x35),
    DYNAMIC_END_OF_CHARGE(0x3B);

    companion object {
        private val byValue = entries.associateBy { it.value }
        fun byValue(value: Int): AapControlId? = byValue[value]
    }
}
