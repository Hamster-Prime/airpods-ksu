package com.airpodsksu.protocol.ble

import com.airpodsksu.protocol.aap.BatteryLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class BleContinuityTest {

    @Test
    fun parsesNonFlippedDualPodsWithOpenLidAndDecileBattery() {
        // Manufacturer 0x004C payload:
        // [0]=0x07, [1]=0x19 (25 bytes)
        // data[0]=0x01, [1..2]=model 0x0E 0x20,
        // data[3] (pubStatus): bit5=1 (not flipped), bit6=1 (this pod in case), bit2=1 (both in case), bit1=0, bit3=0 => 0x64
        // data[4] (pubPodsBattery): lower(left)=8 (80%), upper(right)=9 (90%) => 0x98
        // data[5] (flags|case): flags=0x5 (left charging bit0 + case charging bit2), case=7 (70%) => 0x57
        // data[6] (lid): bit3=0 => OPEN (0x01)
        // data[7] (color): 0x00
        val raw = ByteArray(27).apply {
            this[0] = 0x07
            this[1] = 25
            this[2] = 0x01
            this[3] = 0x0E
            this[4] = 0x20
            this[5] = 0x64
            this[6] = 0x98.toByte()
            this[7] = 0x57
            this[8] = 0x01
        }

        val snap = ProximityPairingParser.parse("AA:BB:CC:DD:EE:FF", -45, raw)
        assertNotNull(snap)
        snap!!
        assertEquals(BatteryLayout.DUAL_WITH_CASE, snap.layout)
        assertEquals(80, snap.left?.percent)
        assertTrue(snap.left?.isCharging == true)
        assertFalse(snap.left?.isExact == true)
        assertEquals(90, snap.right?.percent)
        assertFalse(snap.right?.isCharging == true)
        assertEquals(70, snap.caseBattery?.percent)
        assertTrue(snap.caseBattery?.isCharging == true)
        assertEquals(BleLidState.OPEN, snap.lidState)
    }

    @Test
    fun suppressesPhantomOpenWhenOnlyOnePodInCaseAndOutOfCaseBroadcasts() {
        // bit5=1, bit4=1 (one pod in case), bit6=0 (broadcaster NOT in case), bit2=0 => 0x30
        val raw = ByteArray(27).apply {
            this[0] = 0x07
            this[1] = 25
            this[2] = 0x01
            this[3] = 0x14
            this[4] = 0x20
            this[5] = 0x30
            this[6] = 0x88.toByte()
            this[7] = 0x06
            this[8] = 0x00 // would look like OPEN if unreliable wasn't gated
        }
        val snap = ProximityPairingParser.parse("AA:BB:CC:DD:EE:FF", -50, raw)!!
        assertEquals(BleLidState.UNKNOWN, snap.lidState)
    }

    @Test
    fun flippedStatusAndEncryptedPrivatePayloadYieldsExactBattery() {
        val encKey = ByteArray(16) { (it + 1).toByte() }
        val plainPrivate = ByteArray(16).apply {
            // flipped => left at index 2, right at index 1, case at index 3
            this[1] = (43 or 0x80).toByte() // right 43% charging
            this[2] = 87.toByte()            // left 87% discharging
            this[3] = (62 or 0x80).toByte() // case 62% charging
        }
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(encKey, "AES"))
        val encryptedTail = cipher.doFinal(plainPrivate)

        val raw = ByteArray(27).apply {
            this[0] = 0x07
            this[1] = 25
            this[2] = 0x01
            this[3] = 0x14
            this[4] = 0x20
            // flipped => bit5=0; bit6=1 (in case), bit2=1 => 0x44; earFlip = true xor true = false -> bit1 left in ear
            this[5] = 0x46
            this[6] = 0xFF.toByte()
            this[7] = 0x0F
            this[8] = 0x08 // bit3=1 => CLOSED
            System.arraycopy(encryptedTail, 0, this, 11, 16)
        }

        val snap = ProximityPairingParser.parse("AA:BB:CC:DD:EE:FF", -40, raw, encKey = encKey, isIrkMatch = true)!!
        assertEquals(87, snap.left?.percent)
        assertTrue(snap.left?.isExact == true)
        assertFalse(snap.left?.isCharging == true)
        assertEquals(43, snap.right?.percent)
        assertTrue(snap.right?.isCharging == true)
        assertEquals(62, snap.caseBattery?.percent)
        assertTrue(snap.isLeftInEar)
        assertFalse(snap.isRightInEar)
        assertEquals(BleLidState.CLOSED, snap.lidState)
    }

    @Test
    fun singleHeadsetBleInfersSingleLayout() {
        val raw = ByteArray(27).apply {
            this[0] = 0x07
            this[1] = 25
            this[2] = 0x01
            this[3] = 0x0A
            this[4] = 0x20
            this[5] = 0x20 // bit5=1, no case bits
            this[6] = 0xF8.toByte() // upper=15, lower=8 (80%)
            this[7] = 0x0F // case=15
        }
        val snap = ProximityPairingParser.parse("AA:BB:CC:DD:EE:FF", -48, raw)!!
        assertEquals(BatteryLayout.SINGLE_HEADSET, snap.layout)
        assertEquals(80, snap.singleBattery?.percent)
        assertNull(snap.caseBattery)
    }

    @Test
    fun rpaCheckerMatchesGeneratedResolvablePrivateAddress() {
        val irk = ByteArray(16) { (0x10 + it).toByte() }
        // Build valid RPA: prand (3 bytes, top 2 bits = 01 -> 0x42)
        val prand = byteArrayOf(0x11, 0x22, 0x42)
        val padded = ByteArray(16).apply { prand.copyInto(this, 0, 0, 3) }
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(irk.reversedArray(), "AES"))
        val hash = cipher.doFinal(padded.reversedArray()).reversedArray().copyOfRange(0, 3)

        val rpaLe = hash + prand
        val mac = rpaLe.reversedArray().joinToString(":") { "%02X".format(it) }
        assertTrue(RpaChecker.verify(mac, irk))
        assertFalse(RpaChecker.verify("00:11:22:33:44:55", irk))
    }
}
