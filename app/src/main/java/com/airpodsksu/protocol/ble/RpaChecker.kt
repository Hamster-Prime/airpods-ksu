package com.airpodsksu.protocol.ble

import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Resolves Apple BLE Resolvable Private Addresses (RPA) against an IRK per Bluetooth Core Spec
 * ah(k, r) = e(k, r') mod 2^24. Verified against CAPod RPAChecker.
 */
object RpaChecker {

    fun verify(address: String, irk: ByteArray): Boolean {
        if (irk.size != 16) return false
        val octets = parseMac(address) ?: return false
        if (matchesHash(octets, irk)) return true
        val reversed = octets.reversedArray()
        return isRpaShaped(reversed) && matchesHash(reversed, irk)
    }

    private fun parseMac(address: String): ByteArray? {
        val parts = address.split(":")
        if (parts.size != 6) return null
        val out = ByteArray(6)
        for (i in 0 until 6) {
            val v = parts[i].toIntOrNull(16) ?: return null
            if (v !in 0..255) return null
            out[i] = v.toByte()
        }
        return out
    }

    private fun isRpaShaped(octets: ByteArray): Boolean = (octets[0].toInt() and 0xC0) == 0x40

    private fun matchesHash(octets: ByteArray, irk: ByteArray): Boolean {
        val rpa = octets.reversedArray()
        val prand = rpa.copyOfRange(3, 6)
        val hash = rpa.copyOfRange(0, 3)
        return hash.contentEquals(ah(irk, prand))
    }

    private fun e(key: ByteArray, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.reversedArray(), "AES"))
        return cipher.doFinal(data.reversedArray()).reversedArray()
    }

    private fun ah(k: ByteArray, r: ByteArray): ByteArray {
        val padded = ByteArray(16)
        r.copyInto(padded, 0, 0, 3)
        return e(k, padded).copyOfRange(0, 3)
    }
}
