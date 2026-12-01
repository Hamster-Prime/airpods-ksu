package com.airpodsksu.bluetooth

import com.airpodsksu.protocol.ble.BleLidState

/** Shared by the profile and BLE callbacks (both delivered on the main looper). */
internal class CasePopupCycle {
    private data class PairState(
        var consumed: Boolean = false,
        var lastLid: BleLidState? = null,
        var disconnectedAtMs: Long? = null,
        var showOnConnection: Boolean = false,
    )
    private val pairs = mutableMapOf<String, PairState>()

    fun connected(mac: String, nowMs: Long): Boolean {
        val pair = pairs.getOrPut(mac) { PairState() }
        val disconnectedAt = pair.disconnectedAtMs
        pair.disconnectedAtMs = null
        if (pair.showOnConnection) {
            pair.showOnConnection = false
            return true
        }
        // Profile transitions are not lid transitions. Only use the first connection as a
        // fallback when no case/placement information exists. Do not count a flapping
        // A2DP/HFP link while putting the buds away as a fresh session.
        if (pair.lastLid == null && disconnectedAt != null && nowMs - disconnectedAt >= 15_000L) {
            pair.consumed = false
        }
        if (pair.consumed || pair.lastLid != null) return false
        pair.consumed = true
        return true
    }

    fun observe(mac: String, lid: BleLidState, budIsOut: Boolean, showOnOpen: Boolean): PopupEvent? {
        val pair = pairs.getOrPut(mac) { PairState() }
        val before = pair.lastLid
        return when (lid) {
            BleLidState.CLOSED -> {
                pair.showOnConnection = false
                pair.lastLid = lid
                pair.consumed = false
                if (before != lid) PopupEvent.Dismiss("充电盒已合盖") else null
            }
            BleLidState.OPEN -> {
                val show = !pair.consumed && (before == BleLidState.CLOSED || !budIsOut)
                if (show) pair.showOnConnection = !showOnOpen
                pair.lastLid = lid
                pair.consumed = true
                if (show && showOnOpen) PopupEvent.Show("检测到充电盒开盖") else null
            }
            BleLidState.NOT_IN_CASE, BleLidState.UNKNOWN -> {
                // Out-of-case -> OPEN usually means putting the buds back, not opening the
                // lid. Do not expire this observation when battery data ages out.
                if (lid == BleLidState.NOT_IN_CASE || budIsOut) {
                    pair.showOnConnection = false
                    pair.consumed = true
                    if (pair.lastLid == null) pair.lastLid = BleLidState.NOT_IN_CASE
                }
                null
            }
        }
    }

    fun disconnected(mac: String, nowMs: Long): Boolean {
        val pair = pairs[mac] ?: return false
        // Never discard the consumed flag here: a last OPEN packet often arrives *after*
        // A2DP disconnects as the earbuds are placed in their case.
        pair.disconnectedAtMs = nowMs
        return pair.consumed && pair.lastLid != BleLidState.CLOSED
    }

    fun reset() = pairs.clear()
}
