package com.airpodsksu

import android.app.Application
import com.airpodsksu.bluetooth.AirPodsCoordinator
import com.airpodsksu.data.AppPreferences
import com.airpodsksu.data.DeviceKeyStore

class AirPodsApp : Application() {
    lateinit var preferences: AppPreferences
        private set
    lateinit var keyStore: DeviceKeyStore
        private set
    lateinit var coordinator: AirPodsCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        preferences = AppPreferences(this)
        keyStore = DeviceKeyStore(this)
        coordinator = AirPodsCoordinator(
            preferences = preferences,
            keyStore = keyStore,
        )
    }
}
