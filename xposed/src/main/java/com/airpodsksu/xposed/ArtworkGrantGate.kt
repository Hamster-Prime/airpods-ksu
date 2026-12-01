package com.airpodsksu.xposed

/**
 * A URI may be put into metadata only after the provider has prepared that exact theme.
 * Battery refreshes can arrive in bursts; rate-limit failures but retry on a later update.
 * All calls are serialized by BatteryMetadataWriter.
 */
internal class ArtworkGrantGate(private val prepare: (dark: Boolean) -> Boolean) {
    private var lastTheme: Boolean? = null
    private var prepared = false
    private var retryAt = 0L

    fun reset() { lastTheme = null }

    fun ready(dark: Boolean, now: Long): Boolean {
        if (lastTheme != dark) {
            lastTheme = dark
            prepared = false
            retryAt = 0L
        }
        if (!prepared && now >= retryAt) {
            prepared = prepare(dark)
            retryAt = now + 5_000L
        }
        return prepared
    }
}
