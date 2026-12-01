package com.airpodsksu.protocol.aap

sealed class AapFrame(val raw: ByteArray) {
    class Connect(
        raw: ByteArray,
        val service: Int,
        val major: Int,
        val minor: Int,
        val features: Long,
    ) : AapFrame(raw)

    class ConnectResponse(
        raw: ByteArray,
        val service: Int,
        val status: Int,
        val major: Int,
        val minor: Int,
        val features: Long,
    ) : AapFrame(raw)

    class Disconnect(raw: ByteArray, val service: Int, val status: Int) : AapFrame(raw)

    class DisconnectResponse(raw: ByteArray, val service: Int) : AapFrame(raw)

    class Message(
        raw: ByteArray,
        val commandType: Int,
        val payload: ByteArray,
    ) : AapFrame(raw)

    class Unknown(raw: ByteArray, val packetType: Int) : AapFrame(raw)
}

sealed interface DecodedAapEvent {
    data class Batteries(
        val readings: Map<BatteryComponent, BatteryReading>,
        val disconnected: Set<BatteryComponent> = emptySet(),
    ) : DecodedAapEvent
    data class EarDetection(val primary: PodPlacement, val secondary: PodPlacement) : DecodedAapEvent
    data class PrimaryPod(val side: BudSide) : DecodedAapEvent
    data class Metadata(val info: DeviceMetadata) : DecodedAapEvent
    data class Keys(val keys: PrivateKeys) : DecodedAapEvent
    data class NoiseControl(val mode: NoiseControlMode) : DecodedAapEvent
    data class ListeningModeCycle(val mask: Int) : DecodedAapEvent
    data class EarDetectionToggle(val enabled: Boolean) : DecodedAapEvent
    data class OneBudAnc(val enabled: Boolean) : DecodedAapEvent
    data class ConversationDetectToggle(val enabled: Boolean) : DecodedAapEvent
    data class PersonalizedVolumeToggle(val enabled: Boolean) : DecodedAapEvent
    data class AdaptiveAncStrength(val level: Int) : DecodedAapEvent
    data class AllowOffOption(val enabled: Boolean) : DecodedAapEvent
    data class ConversationAwarenessActivity(val speaking: Boolean, val rawStatus: Int) : DecodedAapEvent
    data class AdaptiveVolumeEvent(val rawPayload: ByteArray) : DecodedAapEvent {
        override fun equals(other: Any?): Boolean =
            other is AdaptiveVolumeEvent && rawPayload.contentEquals(other.rawPayload)
        override fun hashCode(): Int = rawPayload.contentHashCode()
    }
    data class UnknownControl(val controlId: Int, val rawValue: Int) : DecodedAapEvent
}

object AapCodec {

    const val AAP_PSM = 0x1001

    /**
     * Mandatory L2CAP handshake packet (PacketType=0x0000, Service=0x0004).
     * Never send 0x0001 message mid-session or newer AirPods firmware closes the socket.
     */
    fun encodeHandshake(): ByteArray = byteArrayOf(
        0x00, 0x00, 0x04, 0x00,
        0x01, 0x00, 0x02, 0x00,
        0x00, 0x00, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00,
    )

    /**
     * Enables asynchronous notifications. Sends both 0xFFFFEFFF and 0xFFFFFFFF masks for
     * firmware compatibility across AirPods Pro 1/2/3 and AirPods 2/3/4/Max.
     */
    fun encodeNotificationEnable(): List<ByteArray> = listOf(
        byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x0F, 0x00, 0xFF.toByte(), 0xFF.toByte(), 0xEF.toByte(), 0xFF.toByte()),
        byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x0F, 0x00, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()),
    )

    /**
     * Source Feature Capabilities (0x004D). Enables Adaptive Audio & Conversational Awareness
     * reporting on H2+ devices; harmlessly ignored on older generations.
     */
    fun encodeInitExt(): ByteArray = byteArrayOf(
        0x04, 0x00, 0x04, 0x00,
        0x4D, 0x00, 0xD7.toByte(), 0x00,
        0x00, 0x00, 0x00, 0x00,
        0x00, 0x00,
    )

    /** Requests BLE IRK (0x01) + ENC (0x04) keys for RPA resolution and encrypted BLE battery. */
    fun encodePrivateKeyRequest(): ByteArray = byteArrayOf(
        0x04, 0x00, 0x04, 0x00, 0x30, 0x00, 0x05, 0x00,
    )

    fun encodeCommand(command: AapCommand): ByteArray = when (command) {
        is AapCommand.SetNoiseControl -> buildControlMessage(AapControlId.LISTEN_MODE.value, command.mode.wireValue)
        is AapCommand.SetConversationDetect -> buildControlMessage(AapControlId.CONVERSATION_DETECT.value, encodeAppleBool(command.enabled))
        is AapCommand.SetOneBudAnc -> buildControlMessage(AapControlId.ONE_BUD_ANC_MODE.value, encodeAppleBool(command.enabled))
        is AapCommand.SetPersonalizedVolume -> buildControlMessage(AapControlId.ADAPTIVE_VOLUME.value, encodeAppleBool(command.enabled))
        // Direct wire semantics verified on AirPods 5 / H2 firmware:
        // wire 0 (0x00) = more ambient sound (min noise reduction), wire 100 (0x64) = max noise reduction.
        is AapCommand.SetAdaptiveAncStrength -> buildControlMessage(
            AapControlId.AUTO_ANC_STRENGTH.value,
            command.level.coerceIn(0, 100),
        )
        is AapCommand.SetEarDetectionEnabled -> buildControlMessage(AapControlId.IN_EAR_DETECTION.value, encodeAppleBool(command.enabled))
        is AapCommand.SetAllowOffOption -> buildControlMessage(AapControlId.ALLOW_OFF_OPTION.value, encodeAppleBool(command.enabled))
    }

    private fun buildControlMessage(controlId: Int, value: Int): ByteArray = byteArrayOf(
        0x04, 0x00, 0x04, 0x00,
        0x09, 0x00,
        controlId.toByte(),
        value.toByte(),
        0x00, 0x00, 0x00,
    )

    private fun encodeAppleBool(enabled: Boolean): Int = if (enabled) 0x01 else 0x02

    private fun decodeAppleBool(value: Int): Boolean? = when (value) {
        0x01 -> true
        0x02 -> false
        else -> null
    }

    fun parseFrame(raw: ByteArray): AapFrame? {
        if (raw.size < 4) return null
        val packetType = readLe16(raw, 0)
        val service = readLe16(raw, 2)
        return when (packetType) {
            AapPacketType.CONNECT -> {
                if (raw.size < 16) return null
                AapFrame.Connect(
                    raw = raw.copyOf(),
                    service = service,
                    major = readLe16(raw, 4),
                    minor = readLe16(raw, 6),
                    features = readLe64(raw, 8),
                )
            }
            AapPacketType.CONNECT_RESPONSE -> {
                if (raw.size < 18) return null
                AapFrame.ConnectResponse(
                    raw = raw.copyOf(),
                    service = service,
                    status = readLe16(raw, 4),
                    major = readLe16(raw, 6),
                    minor = readLe16(raw, 8),
                    features = readLe64(raw, 10),
                )
            }
            AapPacketType.DISCONNECT -> {
                if (raw.size < 6) return null
                AapFrame.Disconnect(raw.copyOf(), service, readLe16(raw, 4))
            }
            AapPacketType.DISCONNECT_RESPONSE -> AapFrame.DisconnectResponse(raw.copyOf(), service)
            AapPacketType.MESSAGE -> {
                if (raw.size < 6) return null
                val cmdType = readLe16(raw, 4)
                val payload = if (raw.size > 6) raw.copyOfRange(6, raw.size) else ByteArray(0)
                AapFrame.Message(raw.copyOf(), cmdType, payload)
            }
            else -> AapFrame.Unknown(raw.copyOf(), packetType)
        }
    }

    fun decodeMessage(message: AapFrame.Message): DecodedAapEvent? {
        return when (message.commandType) {
            AapMessageType.BATTERY_INFO.value -> decodeBattery(message.payload)
            AapMessageType.EAR_DETECTION.value -> decodeEarDetection(message.payload)
            AapMessageType.BUD_ROLE.value -> decodeBudRole(message.payload)
            AapMessageType.INFORMATION.value -> decodeDeviceInfo(message.payload)?.let { DecodedAapEvent.Metadata(it) }
            AapMessageType.MAGIC_KEYS.value -> decodePrivateKeys(message.payload)?.let { DecodedAapEvent.Keys(it) }
            AapMessageType.CONVERSATIONAL_AWARENESS.value -> decodeConversationalAwareness(message.payload)
            AapMessageType.ADAPTIVE_VOLUME_MESSAGE.value -> DecodedAapEvent.AdaptiveVolumeEvent(message.payload.copyOf())
            AapMessageType.CONTROL.value -> decodeControl(message.payload)
            else -> null
        }
    }

    private fun decodeBattery(payload: ByteArray): DecodedAapEvent.Batteries? {
        if (payload.isEmpty()) return null
        val count = payload[0].toInt() and 0xFF
        val result = linkedMapOf<BatteryComponent, BatteryReading>()
        val disconnected = mutableSetOf<BatteryComponent>()
        var offset = 1
        for (i in 0 until count) {
            if (offset + 5 > payload.size) break
            val component = BatteryComponent.fromWire(payload[offset].toInt() and 0xFF)
            val percent = payload[offset + 2].toInt() and 0xFF
            val charging = ChargingState.fromWire(payload[offset + 3].toInt() and 0xFF)
            offset += 5

            if (component == null) continue
            // An invalid percentage does not invalidate the separate disconnect flag.
            if (charging == ChargingState.DISCONNECTED) {
                disconnected += component
                continue
            }
            // 127 (0x7F) = stale/fake reading on case close; 255 (0xFF) = disconnected
            if (percent > 100) continue
            result[component] = BatteryReading(component, percent, charging)
        }
        return DecodedAapEvent.Batteries(result, disconnected)
    }

    private fun decodeEarDetection(payload: ByteArray): DecodedAapEvent.EarDetection? {
        if (payload.size < 2) return null
        return DecodedAapEvent.EarDetection(
            primary = PodPlacement.fromWire(payload[0].toInt() and 0xFF),
            secondary = PodPlacement.fromWire(payload[1].toInt() and 0xFF),
        )
    }

    private fun decodeBudRole(payload: ByteArray): DecodedAapEvent.PrimaryPod? {
        if (payload.size < 4) return null
        if ((payload[1].toInt() and 0xFF) != 0x00) return null
        val b2 = payload[2].toInt() and 0xFF
        if (b2 != 0x00 && b2 != 0x01) return null
        val side = BudSide.fromWire(payload[0].toInt() and 0xFF) ?: return null
        return DecodedAapEvent.PrimaryPod(side)
    }

    private fun decodeControl(payload: ByteArray): DecodedAapEvent? {
        if (payload.size < 2) return null
        val id = payload[0].toInt() and 0xFF
        val value = payload[1].toInt() and 0xFF

        return when (id) {
            AapControlId.LISTEN_MODE.value ->
                NoiseControlMode.fromWire(value)?.let { DecodedAapEvent.NoiseControl(it) }
            AapControlId.LISTENING_MODE_CONFIGS.value ->
                DecodedAapEvent.ListeningModeCycle(value and 0x0F)
            AapControlId.IN_EAR_DETECTION.value ->
                decodeAppleBool(value)?.let { DecodedAapEvent.EarDetectionToggle(it) }
            AapControlId.ONE_BUD_ANC_MODE.value ->
                decodeAppleBool(value)?.let { DecodedAapEvent.OneBudAnc(it) }
            AapControlId.CONVERSATION_DETECT.value ->
                decodeAppleBool(value)?.let { DecodedAapEvent.ConversationDetectToggle(it) }
            AapControlId.ADAPTIVE_VOLUME.value ->
                decodeAppleBool(value)?.let { DecodedAapEvent.PersonalizedVolumeToggle(it) }
            AapControlId.AUTO_ANC_STRENGTH.value ->
                value.takeIf { it in 0..100 }?.let { DecodedAapEvent.AdaptiveAncStrength(it) }
            AapControlId.ALLOW_OFF_OPTION.value ->
                decodeAppleBool(value)?.let { DecodedAapEvent.AllowOffOption(it) }
            else -> DecodedAapEvent.UnknownControl(id, value)
        }
    }

    private fun decodeConversationalAwareness(payload: ByteArray): DecodedAapEvent.ConversationAwarenessActivity? {
        val status = when {
            payload.size == 1 -> payload[0].toInt() and 0xFF
            payload.size == 4 &&
                payload[0] == 0x02.toByte() &&
                payload[1] == 0x00.toByte() &&
                payload[2] == 0x01.toByte() -> payload[3].toInt() and 0xFF
            else -> return null
        }
        val speaking = status == 0x01 || status == 0x02 || status == 0x05
        return DecodedAapEvent.ConversationAwarenessActivity(speaking, status)
    }

    private fun decodePrivateKeys(payload: ByteArray): PrivateKeys? {
        if (payload.isEmpty()) return null
        val count = payload[0].toInt() and 0xFF
        var irk: ByteArray? = null
        var enc: ByteArray? = null
        var offset = 1
        for (i in 0 until count) {
            if (offset + 4 > payload.size) break
            val keyType = payload[offset].toInt() and 0xFF
            val keyLen = payload[offset + 2].toInt() and 0xFF
            offset += 4
            if (offset + keyLen > payload.size) break
            val data = payload.copyOfRange(offset, offset + keyLen)
            offset += keyLen
            when (keyType) {
                0x01 -> if (keyLen == 16) irk = data
                0x04 -> if (keyLen == 16) enc = data
            }
        }
        return if (irk != null || enc != null) PrivateKeys(irk, enc) else null
    }

    private fun decodeDeviceInfo(payload: ByteArray): DeviceMetadata? {
        if (payload.size < 10) return null
        var offset = 0
        while (offset < payload.size) {
            val b = payload[offset].toInt() and 0xFF
            if (b in 0x20..0x7E) break
            offset++
        }
        if (offset >= payload.size) return null

        val strings = mutableListOf<String>()
        while (strings.size < 11 && offset < payload.size) {
            while (offset < payload.size && payload[offset] == 0x00.toByte()) offset++
            if (offset >= payload.size) break
            val start = offset
            while (offset < payload.size && payload[offset] != 0x00.toByte()) offset++
            strings.add(String(payload, start, offset - start, Charsets.UTF_8))
        }
        if (strings.size < 4) return null

        val fw = strings.getOrElse(4) { "" }
        val pendingFw = strings.getOrNull(5)?.takeIf { it.isNotBlank() && it != fw }
        return DeviceMetadata(
            name = strings.getOrElse(0) { "" },
            modelNumber = strings.getOrElse(1) { "" },
            manufacturer = strings.getOrElse(2) { "" },
            serialNumber = strings.getOrElse(3) { "" },
            firmwareVersion = fw,
            firmwareVersionPending = pendingFw,
            hardwareVersion = strings.getOrNull(6)?.takeIf { it.isNotBlank() },
            eaProtocolName = strings.getOrNull(7)?.takeIf { it.isNotBlank() },
            leftEarbudSerial = strings.getOrNull(8)?.takeIf { it.isNotBlank() },
            rightEarbudSerial = strings.getOrNull(9)?.takeIf { it.isNotBlank() },
            marketingVersion = strings.getOrNull(10)?.takeIf { it.isNotBlank() },
        )
    }

    private fun readLe16(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)

    private fun readLe64(data: ByteArray, offset: Int): Long {
        var result = 0L
        for (i in 0 until 8) {
            result = result or ((data[offset + i].toLong() and 0xFFL) shl (i * 8))
        }
        return result
    }
}
