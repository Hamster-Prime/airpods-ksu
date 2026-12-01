package com.airpodsksu.protocol.aap

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AapCodecTest {

    private fun hex(s: String): ByteArray =
        s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun encodeHandshakeAndInitPacketsMatchVerifiedBytes() {
        assertArrayEquals(
            hex("00 00 04 00 01 00 02 00 00 00 00 00 00 00 00 00"),
            AapCodec.encodeHandshake(),
        )
        val notif = AapCodec.encodeNotificationEnable()
        assertEquals(2, notif.size)
        assertArrayEquals(hex("04 00 04 00 0F 00 FF FF EF FF"), notif[0])
        assertArrayEquals(hex("04 00 04 00 0F 00 FF FF FF FF"), notif[1])
        assertArrayEquals(
            hex("04 00 04 00 4D 00 D7 00 00 00 00 00 00 00"),
            AapCodec.encodeInitExt(),
        )
        assertArrayEquals(
            hex("04 00 04 00 30 00 05 00"),
            AapCodec.encodePrivateKeyRequest(),
        )
    }

    @Test
    fun encodeControlCommandsAndDirectAutoAncStrength() {
        assertArrayEquals(
            hex("04 00 04 00 09 00 0D 02 00 00 00"),
            AapCodec.encodeCommand(AapCommand.SetNoiseControl(NoiseControlMode.ANC)),
        )
        assertArrayEquals(
            hex("04 00 04 00 09 00 0D 04 00 00 00"),
            AapCodec.encodeCommand(AapCommand.SetNoiseControl(NoiseControlMode.ADAPTIVE)),
        )
        assertArrayEquals(
            hex("04 00 04 00 09 00 28 01 00 00 00"),
            AapCodec.encodeCommand(AapCommand.SetConversationDetect(true)),
        )
        // Direct mapping: UI 0 -> Wire 0 (more ambient), UI 80 -> Wire 80 (0x50), UI 100 -> Wire 100 (0x64, max ANC)
        assertArrayEquals(
            hex("04 00 04 00 09 00 2E 50 00 00 00"),
            AapCodec.encodeCommand(AapCommand.SetAdaptiveAncStrength(80)),
        )
        assertArrayEquals(
            hex("04 00 04 00 09 00 2E 00 00 00 00"),
            AapCodec.encodeCommand(AapCommand.SetAdaptiveAncStrength(0)),
        )
        assertArrayEquals(
            hex("04 00 04 00 09 00 2E 64 00 00 00"),
            AapCodec.encodeCommand(AapCommand.SetAdaptiveAncStrength(100)),
        )
        val decoded = AapCodec.decodeMessage(
            AapCodec.parseFrame(hex("04 00 04 00 09 00 2E 50 00 00 00")) as AapFrame.Message,
        ) as DecodedAapEvent.AdaptiveAncStrength
        assertEquals(80, decoded.level)
    }

    @Test
    fun decodeBatteryFromRealPro2CaptureAndFilterInvalidValues() {
        // Real AirPods Pro 2 packet from LibrePods docs:
        // Right(0x02)=100% discharging(02), Left(0x04)=99% charging(01), Case(0x08)=17% discharging(02)
        val raw = hex("04 00 04 00 04 00 03 02 01 64 02 01 04 01 63 01 01 08 01 11 02 01")
        val msg = AapCodec.parseFrame(raw) as AapFrame.Message
        val decoded = AapCodec.decodeMessage(msg) as DecodedAapEvent.Batteries

        assertEquals(3, decoded.readings.size)
        assertEquals(100, decoded.readings[BatteryComponent.RIGHT]?.percent)
        assertEquals(ChargingState.DISCHARGING, decoded.readings[BatteryComponent.RIGHT]?.charging)
        assertEquals(99, decoded.readings[BatteryComponent.LEFT]?.percent)
        assertEquals(ChargingState.CHARGING, decoded.readings[BatteryComponent.LEFT]?.charging)
        assertEquals(17, decoded.readings[BatteryComponent.CASE]?.percent)

        // Filter 0x7F (127) and 0xFF (255), preserve CHARGING_OPTIMIZED (0x05)
        val edge = hex("04 00 04 00 04 00 03 04 01 7F 02 01 02 01 FF 04 01 08 01 50 05 01")
        val edgeDecoded = AapCodec.decodeMessage(AapCodec.parseFrame(edge) as AapFrame.Message) as DecodedAapEvent.Batteries
        assertEquals(1, edgeDecoded.readings.size)
        assertEquals(setOf(BatteryComponent.RIGHT), edgeDecoded.disconnected)
        assertEquals(80, edgeDecoded.readings[BatteryComponent.CASE]?.percent)
        assertTrue(edgeDecoded.readings[BatteryComponent.CASE]?.charging?.isCharging == true)
    }

    @Test
    fun decodeDeviceInfoPacket() {
        val raw = hex(
            "040004001d0002d5000400416972506f64732050726f004133303438004170706c6520496e632e00" +
                "51584e524848595850360036312e313836383034303030323030303030302e3237313300" +
                "36312e313836383034303030323030303030302e3237313300312e302e3000" +
                "636f6d2e6170706c652e6163636573736f72792e757064617465722e6170702e373100" +
                "4859394c5432454632364a59004833504c5748444a32364b30003633353735333600",
        )
        val decoded = AapCodec.decodeMessage(AapCodec.parseFrame(raw) as AapFrame.Message) as DecodedAapEvent.Metadata
        assertEquals("AirPods Pro", decoded.info.name)
        assertEquals("A3048", decoded.info.modelNumber)
        assertEquals("Apple Inc.", decoded.info.manufacturer)
        assertEquals("QXNRHHYXP6", decoded.info.serialNumber)
        assertEquals("61.1868040002000000.2713", decoded.info.firmwareVersion)
        assertNull(decoded.info.firmwareVersionPending)
        assertEquals("HY9LT2EF26JY", decoded.info.leftEarbudSerial)
        assertEquals("H3PLWHDJ26K0", decoded.info.rightEarbudSerial)
    }

    @Test
    fun decodeEarDetectionBudRoleKeysAndConversationalAwareness() {
        val ear = AapCodec.decodeMessage(AapCodec.parseFrame(hex("04 00 04 00 06 00 00 02")) as AapFrame.Message)
            as DecodedAapEvent.EarDetection
        assertEquals(PodPlacement.IN_EAR, ear.primary)
        assertEquals(PodPlacement.IN_CASE, ear.secondary)

        val role = AapCodec.decodeMessage(AapCodec.parseFrame(hex("04 00 04 00 08 00 02 00 01 00")) as AapFrame.Message)
            as DecodedAapEvent.PrimaryPod
        assertEquals(BudSide.RIGHT, role.side)

        val ca = AapCodec.decodeMessage(AapCodec.parseFrame(hex("04 00 04 00 4B 00 02 00 01 02")) as AapFrame.Message)
            as DecodedAapEvent.ConversationAwarenessActivity
        assertTrue(ca.speaking)

        val irkHex = "00112233445566778899AABBCCDDEEFF"
        val encHex = "FFEEDDCCBBAA99887766554433221100"
        val keysPkt = hex("04 00 04 00 31 00 02 01 00 10 00 $irkHex 04 00 10 00 $encHex")
        val keys = (AapCodec.decodeMessage(AapCodec.parseFrame(keysPkt) as AapFrame.Message) as DecodedAapEvent.Keys).keys
        assertNotNull(keys.irk)
        assertNotNull(keys.encKey)
        assertArrayEquals(hex(irkHex), keys.irk)
        assertArrayEquals(hex(encHex), keys.encKey)

        val connectResp = AapCodec.parseFrame(hex("01 00 04 00 00 00 01 00 02 00 FF 00 00 00 00 00 00 00")) as AapFrame.ConnectResponse
        assertEquals(0, connectResp.status)
        assertEquals(0xFFL, connectResp.features)
    }
}
