package com.airpodsksu.ksu

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class KsuEnvironmentStatus(
    val installMode: String = "检测中",
    val hasBluetoothPrivileged: Boolean = false,
    val hasBluetoothConnect: Boolean = false,
    val hasBluetoothScan: Boolean = false,
    val hasOverlayPermission: Boolean = false,
    val hasNotificationPermission: Boolean = false,
)

/** Inspect only the state visible to this APK. Never request su from a launcher or service. */
object KsuBridge {
    suspend fun inspect(context: Context): KsuEnvironmentStatus = withContext(Dispatchers.IO) {
        fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        KsuEnvironmentStatus(
            installMode = when {
                ModuleRuntimeGuard.isDisabledByKernelSu(context) -> "模块未在本次启动中激活"
                context.applicationInfo.sourceDir.startsWith("/system/priv-app/") -> "系统特权目录"
                else -> "普通安装目录（回退或手装）"
            },
            hasBluetoothPrivileged = granted("android.permission.BLUETOOTH_PRIVILEGED"),
            hasBluetoothConnect = Build.VERSION.SDK_INT < 31 || granted(Manifest.permission.BLUETOOTH_CONNECT),
            hasBluetoothScan = if (Build.VERSION.SDK_INT >= 31) granted(Manifest.permission.BLUETOOTH_SCAN)
                else granted(Manifest.permission.ACCESS_FINE_LOCATION),
            hasNotificationPermission = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS),
            hasOverlayPermission = Settings.canDrawOverlays(context),
        )
    }
}
