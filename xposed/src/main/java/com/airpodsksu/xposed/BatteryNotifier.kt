package com.airpodsksu.xposed

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import com.airpodsksu.bluetooth.AirPodsUiState
import com.airpodsksu.bluetooth.BatteryDisplay
import com.airpodsksu.overlay.AirPodsArt
import com.airpodsksu.overlay.NoiseModeGlyph
import com.airpodsksu.protocol.aap.BatteryLayout
import com.airpodsksu.protocol.aap.ConnectionState
import com.airpodsksu.protocol.aap.NoiseControlMode

/**
 * 连接期间常驻一条静默通知：左耳 / 右耳 / 充电盒电量 + 噪声控制切换按钮，断开后自动消失。
 * 通知以 SystemUI 自身身份发出（独立渠道「AirPods 电量」，可在系统通知设置里单独关闭）。
 *
 * 按钮的不可变 PendingIntent 指向 SystemUI 内的动态接收器；API 33+ 不导出，
 * 较早版本要求发送方持有签名级 STATUS_BAR_SERVICE 权限。过期的设备/模式不处理。
 */
internal class BatteryNotifier(
    private val context: Context,
    private val main: Handler,
    private val onModeSelected: (String, NoiseControlMode) -> Unit,
    private val detailsIntent: (address: String) -> Intent,
) {
    private val nm = context.getSystemService(NotificationManager::class.java)
    private var posted = false
    private var activeAddress: String? = null
    private var allowedModes: List<NoiseControlMode> = emptyList()
    private var lastSignature: String? = null
    private val smallIcon: Icon by lazy { Icon.createWithBitmap(AirPodsArt.renderStatusIcon(96)) }
    private val largeIcon: Icon by lazy { Icon.createWithBitmap(renderLarge()) }
    private val modeIcons = HashMap<NoiseControlMode, Icon>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val address = intent.identifier ?: return
            if (address != activeAddress) return
            val mode = allowedModes.firstOrNull { it.name == intent.getStringExtra(EXTRA_MODE) } ?: return
            XLog.d("通知栏切换噪声控制: $mode")
            onModeSelected(address, mode)
        }
    }

    fun start() {
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "AirPods 电量", NotificationManager.IMPORTANCE_LOW).apply {
                description = "AirPods 连接期间显示左右耳与充电盒电量"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            },
        )
        // Clear a notification left behind by a previous SystemUI process.
        nm.cancel(TAG, NOTIFICATION_ID)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, IntentFilter(ACTION_MODE), null, main, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, IntentFilter(ACTION_MODE), "android.permission.STATUS_BAR_SERVICE", main)
        }
    }

    /** 可在任意线程调用。 */
    fun update(state: AirPodsUiState) {
        main.post {
            try {
                render(state)
            } catch (t: Throwable) {
                XLog.e("更新电量通知失败", t)
            }
        }
    }

    private fun render(state: AirPodsUiState) {
        val address = state.deviceAddress
        activeAddress = address
        // Never block on an unconfirmed switch: the newest tap supersedes it (see AapSessionEngine).
        allowedModes = if (state.aapState == ConnectionState.READY)
            state.capabilities.availableNoiseControlModes else emptyList()
        if (address == null) {
            if (posted) {
                nm.cancel(TAG, NOTIFICATION_ID)
                posted = false
                lastSignature = null
            }
            return
        }

        val text = batteryText(state)
        // Show the newest choice at once; an unconfirmed one falls back with a toast.
        val active = state.pendingNoiseControl ?: state.confirmedNoiseControl
        val modes = allowedModes
        val title = state.deviceName ?: "AirPods"
        val signature = listOf(address, title, text, active, modes).joinToString("|")
        if (signature == lastSignature) return

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(smallIcon)
            .setLargeIcon(largeIcon)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(active?.let { "噪声控制：${it.labelZh}" })
            .setCategory(Notification.CATEGORY_STATUS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setLocalOnly(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 0, detailsIntent(address),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )

        // 通知最多显示 3 个按钮：列出当前模式以外的模式（最多 4 种模式中的 3 种）。
        modes.filter { it != active }.take(3).forEach { mode ->
            val pi = PendingIntent.getBroadcast(
                context, mode.ordinal + 1,
                Intent(ACTION_MODE).setPackage(context.packageName).setIdentifier(address).putExtra(EXTRA_MODE, mode.name),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(Notification.Action.Builder(modeIcon(mode), mode.labelZh, pi).build())
        }

        nm.notify(TAG, NOTIFICATION_ID, builder.build())
        lastSignature = signature
        posted = true
    }

    private fun batteryText(state: AirPodsUiState): String {
        fun fmt(label: String, b: BatteryDisplay?): String? =
            b?.let { "$label ${it.percent}%" + if (it.isCharging) " ⚡" else "" }
        val parts = if (state.batteryLayout == BatteryLayout.SINGLE_HEADSET) {
            listOfNotNull(fmt("电量", state.singleBattery))
        } else {
            listOfNotNull(fmt("左", state.leftBattery), fmt("右", state.rightBattery), fmt("充电盒", state.caseBattery))
        }
        return parts.joinToString("  ·  ").ifEmpty { "已连接 · 暂无电量数据" }
    }

    private fun modeIcon(mode: NoiseControlMode): Icon = modeIcons.getOrPut(mode) {
        val size = 72
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        NoiseModeGlyph(mode).apply {
            color = 0xFFFFFFFF.toInt()
            setBounds(0, 0, size, size)
            draw(Canvas(bmp))
        }
        Icon.createWithBitmap(bmp)
    }

    private fun renderLarge(): Bitmap {
        val w = 192
        val bmp = Bitmap.createBitmap(w, w, Bitmap.Config.ARGB_8888)
        AirPodsArt.drawHero(Canvas(bmp), w.toFloat(), w.toFloat())
        return bmp
    }

    private companion object {
        const val TAG = "com.airpodsksu.xposed"
        const val CHANNEL_ID = "airpods_battery"
        const val NOTIFICATION_ID = 0x41A7
        const val ACTION_MODE = "com.airpodsksu.xposed.action.NOISE_MODE"
        const val EXTRA_MODE = "mode"
    }
}
