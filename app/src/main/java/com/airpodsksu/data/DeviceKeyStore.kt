package com.airpodsksu.data

import android.content.Context
import android.content.SharedPreferences
import com.airpodsksu.protocol.aap.PrivateKeys

class DeviceKeyStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("airpods_ksu_keys", Context.MODE_PRIVATE)

    fun saveKeys(macAddress: String, keys: PrivateKeys) {
        val edit = prefs.edit()
        keys.irk?.let { edit.putString("${macAddress}_irk", it.toHex()) }
        keys.encKey?.let { edit.putString("${macAddress}_enc", it.toHex()) }
        edit.apply()
    }

    fun loadKeys(macAddress: String): PrivateKeys? {
        val irk = prefs.getString("${macAddress}_irk", null)?.fromHex()
        val enc = prefs.getString("${macAddress}_enc", null)?.fromHex()
        return if (irk != null || enc != null) PrivateKeys(irk, enc) else null
    }

    fun allKeys(): Map<String, PrivateKeys> {
        val out = mutableMapOf<String, PrivateKeys>()
        val macs = prefs.all.keys
            .mapNotNull { key ->
                when {
                    key.endsWith("_irk") -> key.removeSuffix("_irk")
                    key.endsWith("_enc") -> key.removeSuffix("_enc")
                    else -> null
                }
            }
            .distinct()
        for (mac in macs) {
            loadKeys(mac)?.let { out[mac] = it }
        }
        return out
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02X".format(it) }

    private fun String.fromHex(): ByteArray? {
        if (length % 2 != 0) return null
        return runCatching {
            ByteArray(length / 2) { i ->
                substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }.getOrNull()
    }
}
