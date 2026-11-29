package com.airpodsksu.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class UserPreferences(
    val popupEnabled: Boolean = true,
    val bleLidPopupEnabled: Boolean = true,
    val popupAutoDismissSec: Int = 10,
    val ongoingNotificationEnabled: Boolean = true,
)

class AppPreferences(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.getSharedPreferences("airpods_ksu_prefs", Context.MODE_PRIVATE),
    )

    private val _state = MutableStateFlow(readSnapshot())
    val state: StateFlow<UserPreferences> = _state.asStateFlow()

    private fun readSnapshot(): UserPreferences = UserPreferences(
        popupEnabled = prefs.getBoolean(KEY_POPUP_ENABLED, true),
        bleLidPopupEnabled = prefs.getBoolean(KEY_BLE_LID_POPUP, true),
        popupAutoDismissSec = prefs.getInt(KEY_POPUP_DISMISS_SEC, 10),
        ongoingNotificationEnabled = prefs.getBoolean(KEY_ONGOING_NOTIF, true),
    )

    fun setPopupEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_POPUP_ENABLED, enabled).apply()
        _state.value = readSnapshot()
    }

    fun setBleLidPopupEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BLE_LID_POPUP, enabled).apply()
        _state.value = readSnapshot()
    }

    fun setPopupAutoDismissSec(seconds: Int) {
        prefs.edit().putInt(KEY_POPUP_DISMISS_SEC, seconds).apply()
        _state.value = readSnapshot()
    }

    fun setOngoingNotificationEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ONGOING_NOTIF, enabled).apply()
        _state.value = readSnapshot()
    }

    companion object {
        private const val KEY_POPUP_ENABLED = "popup_enabled"
        private const val KEY_BLE_LID_POPUP = "ble_lid_popup_enabled"
        private const val KEY_POPUP_DISMISS_SEC = "popup_auto_dismiss_sec"
        private const val KEY_ONGOING_NOTIF = "ongoing_notification_enabled"
    }
}
