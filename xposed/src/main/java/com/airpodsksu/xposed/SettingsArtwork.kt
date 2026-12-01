package com.airpodsksu.xposed

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.function.Consumer

internal object SettingsArtwork {
    fun install(module: XposedModule, loader: ClassLoader) {
        runCatching {
            val controller = loader.loadClass("com.android.settings.bluetooth.AdvancedBluetoothDetailsHeaderController")
            val loadIcon = controller.getDeclaredMethod(
                "loadIcon", Int::class.javaPrimitiveType, String::class.java, Consumer::class.java,
            )
            module.hook(loadIcon).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                // For these three slots, null selects the Settings theme's built-in TWS
                // drawable and completes its normal setImage + setAlpha(1f) callback.
                if (useBuiltInPart(chain.getArg(0) as Int, chain.getArg(1) as? String)) {
                    chain.proceed(arrayOf(chain.getArg(0), null, chain.getArg(2)))
                } else chain.proceed()
            }
            XLog.i("已接入设备详情页原生部件图标")
        }.onFailure { XLog.i("设置页无兼容部件图标接口，使用蓝牙元数据") }
    }

}

internal fun useBuiltInPart(slot: Int, uri: String?): Boolean =
    slot in 1..3 && uri?.startsWith(ArtProvider.URI_PREFIX) == true
