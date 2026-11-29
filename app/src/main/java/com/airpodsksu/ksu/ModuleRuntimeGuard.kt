package com.airpodsksu.ksu

import android.content.Context
import android.provider.Settings

/**
 * service.sh explicitly starts our non-exported service on every enabled boot.
 * A /data/app companion can outlive the mount: only a managed install needs a
 * fresh boot stamp. A clean, manually installed APK remains usable from its UI.
 * No su prompt, global setting writes, or /data/adb access from the application.
 */
object ModuleRuntimeGuard {
    private const val PREFS = "airpods_ksu_runtime"
    private const val BOOT = "managed_boot"
    @Volatile private var markedInThisProcess = false

    private fun boot(context: Context): Int = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }.getOrDefault(-1)

    /** Non-exported service: only the app itself or the module's root process can enroll. */
    fun markModuleBoot(context: Context): Boolean {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(BOOT, boot(context)).commit()
        markedInThisProcess = stored
        return stored
    }

    fun isDisabledByKernelSu(context: Context): Boolean = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        disabled(
            managedBoot = if (prefs.contains(BOOT)) prefs.getInt(BOOT, -1) else null,
            currentBoot = boot(context),
            markedInProcess = markedInThisProcess,
        )
    }.getOrDefault(true)

    internal fun disabled(managedBoot: Int?, currentBoot: Int, markedInProcess: Boolean): Boolean =
        managedBoot != null && !markedInProcess && (currentBoot < 0 || managedBoot != currentBoot)
}
