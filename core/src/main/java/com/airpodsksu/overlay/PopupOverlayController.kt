package com.airpodsksu.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import com.airpodsksu.bluetooth.AirPodsUiState
import com.airpodsksu.data.AppPreferences

/**
 * iOS-style connection card: it stays until the user dismisses it or the case lid closes (no
 * timeout), and it is never shown while the screen is off (it would appear on AOD).
 */
class PopupOverlayController(
    private val context: Context,
    private val preferences: AppPreferences,
    /** System processes (e.g. SystemUI) may pass a system window type that needs no overlay appop. */
    private val windowType: Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
    /** 点击弹窗「设置」时调用，参数为设备 MAC；为 null 时按钮置灰。 */
    private val onOpenSettings: ((String) -> Unit)? = null,
) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var popupView: PixelPopupView? = null
    private var dismissingView: PixelPopupView? = null
    private val power = context.getSystemService(PowerManager::class.java)
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val displayId = runCatching { context.display.displayId }.getOrDefault(Display.DEFAULT_DISPLAY)
    private var watchingScreen = false

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) dismissImmediate()
        }
    }
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) { if (id == displayId) dismissImmediate() }
        override fun onDisplayChanged(id: Int) {
            if (id == displayId && !canDrawCard()) dismissImmediate()
        }
    }

    private fun canDrawCard() = allowsCard(power?.isInteractive == true, displays?.getDisplay(displayId)?.state)

    private fun watchScreen() {
        if (watchingScreen) return
        watchingScreen = true
        runCatching { displays?.registerDisplayListener(displayListener, handler) }
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(screenOff, filter, null, handler, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(screenOff, filter, null, handler)
            }
        }
    }

    private fun stopWatchingScreen() {
        if (!watchingScreen) return
        watchingScreen = false
        runCatching { displays?.unregisterDisplayListener(displayListener) }
        runCatching { context.unregisterReceiver(screenOff) }
    }

    fun show(state: AirPodsUiState) {
        // Do not replay an off-screen request if the main looper runs it after waking.
        if (!canDrawCard()) return
        handler.post {
            if (!preferences.state.value.popupEnabled || !canDrawCard()) {
                dismissImmediate()
                return@post
            }
            if (windowType == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY &&
                !Settings.canDrawOverlays(context)
            ) {
                return@post
            }

            val existing = popupView
            if (existing != null) {
                existing.render(state)
                return@post
            }

            // If an old view is still mid-exit animation, detach it before adding the new one.
            dismissingView?.let { old ->
                dismissingView = null
                runCatching { wm.removeViewImmediate(old) }
            }

            val view = PixelPopupView(
                context = context,
                onDismissRequested = { dismiss() },
                onOpenSettings = onOpenSettings,
            )
            view.render(state)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                windowType,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.BOTTOM
            }

            runCatching {
                wm.addView(view, params)
                popupView = view
                watchScreen()
                if (!canDrawCard()) {
                    dismissImmediate()
                    return@runCatching
                }
                view.playEntranceAnimation()
            }
        }
    }

    fun updateState(state: AirPodsUiState) {
        handler.post {
            if (!preferences.state.value.popupEnabled) {
                dismissImmediate()
                return@post
            }
            popupView?.render(state)
        }
    }

    fun dismiss() {
        handler.post { dismissAnimated() }
    }

    fun dismissNow() {
        handler.post { dismissImmediate() }
    }

    private fun dismissAnimated() {
        val v = popupView ?: return
        popupView = null
        dismissingView = v
        v.playExitAnimation {
            if (dismissingView === v) {
                dismissingView = null
                if (popupView == null) stopWatchingScreen()
            }
            runCatching { wm.removeViewImmediate(v) }
        }
    }

    private fun dismissImmediate() {
        stopWatchingScreen()
        popupView?.let { v ->
            popupView = null
            runCatching { wm.removeViewImmediate(v) }
        }
        dismissingView?.let { v ->
            dismissingView = null
            runCatching { wm.removeViewImmediate(v) }
        }
    }

    internal companion object {
        // Interactive alone is not sufficient for doze transitions and secondary displays.
        fun allowsCard(interactive: Boolean, displayState: Int?) = interactive && displayState == Display.STATE_ON
    }
}
