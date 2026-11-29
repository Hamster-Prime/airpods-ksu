package com.airpodsksu.protocol.ble

import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

data class DecryptedBatterySlot(
    val percent: Int,
    val isCharging: Boolean,
)

/**
 * Decrypts the trailing 16 bytes of a 25-byte Proximity Pairing payload using the 16-byte ENC key
 * obtained over AAP 0x0031, yielding 1% precision battery readings.
 */
object ProximityDecrypter {

    fun decrypt(proximityPayload: ByteArray, encKey: ByteArray): ByteArray? {
        if (encKey.size != 16) return null
        if (proximityPayload.size < 16) return null
        return runCatching {
            val encrypted = proximityPayload.copyOfRange(proximityPayload.size - 16, proximityPayload.size)
            val cipher = Cipher.getInstance("AES/ECB/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(encKey, "AES"))
            val out = cipher.doFinal(encrypted)
            if (out.size == 16) out else null
        }.getOrNull()
    }

    fun readBatterySlot(decrypted: ByteArray, pos: Int): DecryptedBatterySlot? {
        if (pos !in decrypted.indices) return null
        val raw = decrypted[pos].toInt() and 0xFF
        val level = raw and 0x7F
        if (level > 100) return null
        val charging = (raw and 0x80) != 0
        return DecryptedBatterySlot(percent = level, isCharging = charging)
    }
}
