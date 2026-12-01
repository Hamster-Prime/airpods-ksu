package com.airpodsksu.xposed

import android.content.SharedPreferences

/**
 * SystemUI 是常驻进程，反复崩溃可能触发 Android Rescue Party。
 * 若短时间内 SystemUI 启动次数过多，假定可能是本模块导致，在窗口期内保持休眠。
 */
internal class CrashLoopGuard(
    private val prefs: SharedPreferences,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** 返回是否允许启动；无论结果都会记录本次启动。 */
    fun allowStart(): Boolean {
        val t = now()
        val recent = prefs.getString(KEY, "").orEmpty()
            .split(',')
            .mapNotNull { it.toLongOrNull() }
            .filter { t - it in 0 until WINDOW_MS }
        val allowed = recent.size < MAX_STARTS_IN_WINDOW
        // 用 commit()：进程可能紧接着就崩溃。
        prefs.edit()
            .putString(KEY, (recent + t).takeLast(MAX_STARTS_IN_WINDOW + 1).joinToString(","))
            .commit()
        return allowed
    }

    companion object {
        private const val KEY = "systemui_start_times"
        const val WINDOW_MS = 5 * 60_000L
        const val MAX_STARTS_IN_WINDOW = 3
    }
}
