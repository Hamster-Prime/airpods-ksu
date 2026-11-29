package com.airpodsksu.service

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.airpodsksu.AirPodsApp
import com.airpodsksu.protocol.aap.ConnectionState
import com.airpodsksu.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class AirPodsQsTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val app = application as AirPodsApp
        collectJob?.cancel()
        collectJob = tileScope.launch {
            app.coordinator.uiState.collect { ui ->
                val tile = qsTile ?: return@collect
                val modes = ui.capabilities.availableNoiseControlModes
                if (ui.aapState != ConnectionState.READY || modes.isEmpty()) {
                    tile.state = if (ui.isConnected) Tile.STATE_INACTIVE else Tile.STATE_UNAVAILABLE
                    tile.label = ui.deviceName ?: "AirPods 降噪"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        tile.subtitle = if (ui.isConnected) "未支持或待连接" else "未连接"
                    }
                } else {
                    val active = ui.confirmedNoiseControl
                    tile.state = Tile.STATE_ACTIVE
                    tile.label = active?.labelZh ?: "噪声控制"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val bat = listOfNotNull(
                            ui.leftBattery?.let { "左${it.percent}%" },
                            ui.rightBattery?.let { "右${it.percent}%" },
                            ui.singleBattery?.let { "${it.percent}%" },
                        ).joinToString(" ")
                        tile.subtitle = ui.pendingNoiseControl?.let { "等待耳机确认：${it.labelZh}" } ?: bat.ifEmpty { ui.deviceName ?: "已连接" }
                    }
                }
                tile.updateTile()
            }
        }
    }

    override fun onStopListening() {
        collectJob?.cancel()
        collectJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val app = application as AirPodsApp
        val ui = app.coordinator.uiState.value
        val modes = ui.capabilities.availableNoiseControlModes
        if (ui.aapState == ConnectionState.READY && modes.isNotEmpty()) {
            val current = ui.confirmedNoiseControl
            val nextIdx = if (current == null) 0 else (modes.indexOf(current) + 1) % modes.size
            app.coordinator.switchNoiseControl(modes[nextIdx])
        } else {
            val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = android.app.PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }
}
