package com.airpodsksu.xposed

import android.app.Activity
import android.os.Bundle
import com.airpodsksu.protocol.aap.NoiseControlMode

/**
 * Pixel Settings extracts the activity intent from a Slice action instead of sending its
 * PendingIntent. Handle the deliberate tap without opening a panel. SystemUI validates the
 * address, live connection, pending command and capability immediately before dispatch.
 */
class ModeActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            if (savedInstanceState != null || intent.action != ACTION) return
            val address = DeviceControlsSlice.addressOf(intent.data) ?: return
            val raw = intent.getStringExtra(EXTRA_MODE)
            val mode = NoiseControlMode.entries.firstOrNull { it.name == raw } ?: return
            selectDeviceMode(address, mode)
        } finally {
            finish() // Theme.NoDisplay requires the activity to finish before resuming.
        }
    }

    internal companion object {
        const val ACTION = "com.airpodsksu.xposed.controls.APPLY_MODE"
        const val EXTRA_MODE = "noiseMode"
    }
}
