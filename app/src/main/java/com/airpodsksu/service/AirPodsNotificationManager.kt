package com.airpodsksu.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.airpodsksu.R
import com.airpodsksu.bluetooth.AirPodsUiState
import com.airpodsksu.protocol.aap.BatteryLayout
import com.airpodsksu.protocol.aap.ConnectionState
import com.airpodsksu.protocol.aap.NoiseControlMode
import com.airpodsksu.ui.MainActivity

class AirPodsNotificationManager(private val context: Context) {

    private val nm = context.getSystemService(NotificationManager::class.java)

    fun ensureChannels() {
        val serviceChannel = NotificationChannel(
            CHANNEL_SERVICE,
            "AirPods 后台连接服务",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "显示已连接 AirPods 电量与降噪模式状态"
            setShowBadge(false)
        }
        nm.createNotificationChannel(serviceChannel)
    }

    fun buildNotification(state: AirPodsUiState, showDetails: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = when {
            !state.bluetoothEnabled -> "AirPods 助手（蓝牙已关闭）"
            state.deviceName != null -> state.deviceName
            else -> "AirPods 助手待机中"
        }

        val text = if (!showDetails) {
            "常驻电量通知已隐藏，点击打开控制面板"
        } else {
            buildSummaryLine(state)
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_airpods_tile)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openIntent)

        if (showDetails && state.aapState == ConnectionState.READY) {
            val activeMode = state.pendingNoiseControl ?: state.confirmedNoiseControl
            val actionModes = selectNotificationActionModes(
                available = state.capabilities.availableNoiseControlModes,
                active = activeMode,
            )
            actionModes.forEach { mode ->
                val label = when {
                    state.pendingNoiseControl == mode -> "⏳ ${mode.labelZh}"
                    activeMode == mode -> "✓ ${mode.labelZh}"
                    else -> mode.labelZh
                }
                val intent = Intent(context, AirPodsForegroundService::class.java).apply {
                    action = AirPodsForegroundService.ACTION_SWITCH_NOISE_MODE
                    putExtra(AirPodsForegroundService.EXTRA_NOISE_MODE_WIRE, mode.wireValue)
                }
                val pi = PendingIntent.getService(
                    context,
                    REQ_MODE_BASE + mode.wireValue,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                builder.addAction(0, label, pi)
            }
        }

        return builder.build()
    }

    fun update(state: AirPodsUiState, showDetails: Boolean) {
        nm.notify(NOTIFICATION_ID, buildNotification(state, showDetails))
    }

    private fun buildSummaryLine(state: AirPodsUiState): String {
        if (!state.bluetoothEnabled) return "请开启系统蓝牙以连接 AirPods"
        if (!state.isConnected && !state.hasAnyBattery) return "等待 AirPods 开盖或蓝牙连接"

        val parts = mutableListOf<String>()
        if (state.batteryLayout == BatteryLayout.SINGLE_HEADSET) {
            state.singleBattery?.let {
                val bolt = if (it.isCharging) "⚡" else ""
                parts += "电量 ${it.percent}%$bolt"
            }
        } else {
            state.leftBattery?.let {
                val bolt = if (it.isCharging) "⚡" else ""
                parts += "左耳 ${it.percent}%$bolt"
            }
            state.rightBattery?.let {
                val bolt = if (it.isCharging) "⚡" else ""
                parts += "右耳 ${it.percent}%$bolt"
            }
            state.caseBattery?.let {
                val bolt = if (it.isCharging) "⚡" else ""
                parts += "盒 ${it.percent}%$bolt"
            }
        }

        if (state.capabilities.supportsNoiseControl) {
            val modeLabel = state.pendingNoiseControl?.let { "切换中(${it.labelZh})" }
                ?: state.confirmedNoiseControl?.labelZh
            if (modeLabel != null) {
                parts += "模式: $modeLabel"
            }
        }

        if (state.aapState != ConnectionState.READY && parts.isEmpty()) {
            parts += "已连接音频（等待 AAP 状态）"
        }
        return parts.joinToString(" · ")
    }

    companion object {
        const val CHANNEL_SERVICE = "airpods_service_channel"
        const val NOTIFICATION_ID = 1001
        private const val REQ_MODE_BASE = 2000

        /**
         * Android notification bars render up to 3 action buttons cleanly.
         * - <= 3 modes (e.g. OFF / ANC / TRANSPARENCY): show all of them directly.
         * - 4 modes (OFF / ANC / TRANSPARENCY / ADAPTIVE): show the 3 primary active modes
         *   (ANC / TRANSPARENCY / ADAPTIVE), or if the user is not in OFF and wants quick access
         *   to OFF, keep ANC / TRANSPARENCY / ADAPTIVE when OFF is active, and when one of the
         *   4 modes is active prioritize showing the other switch targets cleanly.
         *   Specifically: prioritize [ANC, TRANSPARENCY, ADAPTIVE], and if OFF is currently active
         *   or only 3 slots exist, always include the current mode (so status is visible) plus the
         *   most useful switch targets.
         */
        internal fun selectNotificationActionModes(
            available: List<NoiseControlMode>,
            active: NoiseControlMode?,
        ): List<NoiseControlMode> {
            if (available.size <= 3) return available
            // Priority order for 4-mode headsets (OFF, ANC, TRANSPARENCY, ADAPTIVE):
            // Keep the 3 most used modes; if currently OFF, replace the least-urgent third slot
            // or show ANC / TRANSPARENCY / ADAPTIVE so one tap enters any listening mode.
            // Better yet: if currently ANC -> [通透, 自适应, 关闭]; if currently TRANSPARENCY -> [降噪, 自适应, 关闭];
            // if currently ADAPTIVE -> [降噪, 通透, 关闭]; if currently OFF -> [降噪, 通透, 自适应].
            // That way EVERY mode is always 1 tap away from the notification bar!
            val others = when (active) {
                NoiseControlMode.OFF -> listOf(NoiseControlMode.ANC, NoiseControlMode.TRANSPARENCY, NoiseControlMode.ADAPTIVE)
                NoiseControlMode.ANC -> listOf(NoiseControlMode.TRANSPARENCY, NoiseControlMode.ADAPTIVE, NoiseControlMode.OFF)
                NoiseControlMode.TRANSPARENCY -> listOf(NoiseControlMode.ANC, NoiseControlMode.ADAPTIVE, NoiseControlMode.OFF)
                NoiseControlMode.ADAPTIVE -> listOf(NoiseControlMode.ANC, NoiseControlMode.TRANSPARENCY, NoiseControlMode.OFF)
                null -> listOf(NoiseControlMode.ANC, NoiseControlMode.TRANSPARENCY, NoiseControlMode.ADAPTIVE)
            }
            return others.filter { it in available }.take(3)
        }
    }
}
