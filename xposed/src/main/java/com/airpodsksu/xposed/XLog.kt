package com.airpodsksu.xposed

import android.util.Log
import io.github.libxposed.api.XposedInterface

/** 输出到 logcat（标签 AirPodsXposed），重要信息同时写入 LSPosed 日志。 */
internal object XLog {
    private const val TAG = "AirPodsXposed"
    @Volatile private var framework: XposedInterface? = null

    fun attach(xposed: XposedInterface) {
        framework = xposed
    }

    fun i(msg: String) {
        Log.i(TAG, msg)
        runCatching { framework?.log(Log.INFO, TAG, msg) }
    }

    fun d(msg: String) {
        Log.d(TAG, msg)
    }

    fun e(msg: String, t: Throwable? = null) {
        Log.e(TAG, msg, t)
        runCatching { framework?.log(Log.ERROR, TAG, msg, t) }
    }
}
