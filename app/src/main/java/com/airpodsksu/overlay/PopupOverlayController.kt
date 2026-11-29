package com.airpodsksu.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import com.airpodsksu.bluetooth.AirPodsUiState
import com.airpodsksu.data.AppPreferences
import com.airpodsksu.protocol.aap.NoiseControlMode

class PopupOverlayController(
    private val context: Context,
    private val preferences: AppPreferences,
    private val onModeSelected: (NoiseControlMode) -> Unit,
) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var popupView: ApplePopupView? = null
    private var dismissingView: ApplePopupView? = null
    private val dismissRunnable = Runnable { dismiss() }

    fun show(state: AirPodsUiState) {
        handler.post {
            if (!preferences.state.value.popupEnabled) {
                dismissImmediate()
                return@post
            }
            if (!Settings.canDrawOverlays(context)) {
                return@post
            }

            val existing = popupView
            if (existing != null) {
                existing.render(state)
                rescheduleAutoDismiss()
                return@post
            }

            // If an old view is still mid-exit animation, detach it before adding the new one.
            dismissingView?.let { old ->
                dismissingView = null
                runCatching { wm.removeViewImmediate(old) }
            }

            val view = ApplePopupView(
                context = context,
                onDismissRequested = { dismiss() },
                onInteraction = { rescheduleAutoDismiss() },
                onModeSelected = onModeSelected,
            )
            view.render(state)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.BOTTOM
            }

            runCatching {
                wm.addView(view, params)
                popupView = view
                view.playEntranceAnimation()
                rescheduleAutoDismiss()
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
        handler.removeCallbacks(dismissRunnable)
        val v = popupView ?: return
        popupView = null
        dismissingView = v
        v.playExitAnimation {
            if (dismissingView === v) {
                dismissingView = null
            }
            runCatching { wm.removeViewImmediate(v) }
        }
    }

    private fun dismissImmediate() {
        handler.removeCallbacks(dismissRunnable)
        popupView?.let { v ->
            popupView = null
            runCatching { wm.removeViewImmediate(v) }
        }
        dismissingView?.let { v ->
            dismissingView = null
            runCatching { wm.removeViewImmediate(v) }
        }
    }

    private fun rescheduleAutoDismiss() {
        handler.removeCallbacks(dismissRunnable)
        val seconds = preferences.state.value.popupAutoDismissSec
        if (seconds > 0 && popupView != null) {
            handler.postDelayed(dismissRunnable, seconds * 1000L)
        }
    }
}
