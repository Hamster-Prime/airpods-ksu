package com.airpodsksu.xposed

import android.app.Application
import android.app.Instrumentation
import android.os.Process
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam

/**
 * libxposed API 102 入口（META-INF/xposed/java_init.list）。
 *
 * 不 Hook 任何 SystemUI 内部类：等框架完成 Application.onCreate 后，用 SystemUI 的
 * Context 启动自己的后台逻辑，从而不依赖 ROM / SystemUI 版本。
 */
class ModuleMain : XposedModule() {
    private var processName: String = ""

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        processName = param.processName
        XLog.attach(this)
    }

    override fun onPackageReady(param: PackageReadyParam) {
        if (param.packageName != processName || !param.isFirstPackage) return
        if (processName != SYSTEMUI && processName != SETTINGS) return
        // 次级用户也有 SystemUI 进程；只在机主（用户 0）运行。
        if (Process.myUid() / PER_USER_RANGE != 0) {
            detach()
            return
        }
        if (processName == SETTINGS) {
            runCatching { SettingsDeviceDetails.install(this, param.classLoader) }
                .onFailure { XLog.e("当前设置不支持原生 AirPods 控件", it) }
            runCatching { SettingsArtwork.install(this, param.classLoader) }
                .onFailure { XLog.e("当前设置不支持部件图标兼容处理", it) }
            return
        }
        try {
            val target = Instrumentation::class.java.getDeclaredMethod("callApplicationOnCreate", Application::class.java)
            hook(target)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    val app = chain.getArg(0) as? Application
                    if (app?.packageName == SYSTEMUI) SystemUiBackend.startOnce(app)
                    result
                }
            XLog.i("已挂钩 SystemUI 启动（${frameworkName} ${frameworkVersion}, API $apiVersion）")
        } catch (t: Throwable) {
            XLog.e("挂钩 SystemUI 失败", t)
        }
    }

    private companion object {
        const val SETTINGS = "com.android.settings"
        const val SYSTEMUI = "com.android.systemui"
        const val PER_USER_RANGE = 100_000
    }
}
