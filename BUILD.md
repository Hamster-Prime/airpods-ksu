# v1.1.0 构建与校验

## 所需工具

- Linux、JDK 17、Bash、zip/unzip、GNU coreutils。使用仓库自带的 Gradle Wrapper。
- Android SDK：`platforms;android-35` 和 `build-tools;35.0.0`（含 aapt2、apksigner），设置 `ANDROID_HOME`，或在不提交的 `local.properties` 写入 `sdk.dir=/绝对路径`。编译 SDK 35 不等于最高运行版本；最低运行版本为 API 30。
- 本版构建不需要 Go/NDK；不构建、不刷入旧版可选 L2CAP 原生补丁。首次获取 Gradle/SDK/依赖可能需要网络，这与手机端运行时零网络权限无关。

## 签名：可原位更新的必要条件

正式分发及后续更新请始终使用同一受控 keystore。在项目根目录创建（不要提交）`keystore.properties`：

```properties
storeFile=/absolute/path/airpods-release.jks
storePassword=本机保管的密码
keyAlias=你的密钥别名
keyPassword=本机保管的密码
```

没有这个文件时会回退到本机 Android debug keystore，仅供测试。不同机器/被重置的 debug keystore 通常签名不同，不能覆盖已有 APK；请妥善保存原密钥。不要为了解决签名冲突而在脚本中自动卸载用户安装。

## 构建命令与产物

```bash
export ANDROID_HOME=/path/to/android-sdk
./scripts/build-module.sh
(cd dist && sha256sum -c airpods-ksu-v1.1.0.zip.sha256)
```

如果 Gradle 发行包和依赖已全部缓存可用 `GRADLE_OFFLINE=1 ./scripts/build-module.sh`。脚本运行 `testDebugUnitTest assembleRelease`，生成 `app/build/outputs/apk/release/app-release.apk`，再以明示清单打包：`module.prop`、5 个脚本（`customize`、`service`、`cleanup`、`action`、`uninstall`）、`system/priv-app/AirPodsKsu/AirPodsKsu.apk`、`system/etc/permissions/privapp-permissions-com.airpodsksu.xml`。通过审计后才写入 `dist/airpods-ksu-v1.1.0.zip` 及 `.zip.sha256`。

```bash
# 仅模拟生命周期，不要求 SDK 或连接手机（Linux）
./scripts/test-module-lifecycle.sh
# 重新审计已构建的 ZIP（需要 SDK）
./scripts/test-module-scripts.sh dist/airpods-ksu-v1.1.0.zip
```

审计核对归档条目和脚本内容、APK 签名、包名、版本、桌面入口、无网络权限和申请的系统蓝牙特权；这些检查**不证明**该特权已在手机上授予。脚本模拟分别覆盖普通安装/系统挂载、签名冲突、跨用户保护、未授权手装副本、启动失败、禁用、早期卸载和所有权校验。

## 目标设备复测

按 [README](README.md) 通过 KernelSU 安装并重启，首次解锁后测试。若仍无图标或闪退，优先提供管理器“操作”页的 `MODE`、`SERVICE_STATUS` 和同次启动的错误。以下是可选的只读机主侧检查：

```bash
adb shell pm path --user 0 com.airpodsksu
adb shell am get-started-user-state 0
adb shell dumpsys activity services com.airpodsksu
adb logcat -b crash -d
```

只需分享与 `com.airpodsksu` 相关的崩溃栈，先隐去设备标识。对于 Pixel 7 Pro / Android 17 / KernelSU 32680-5，已源码核对 `pm path --user 0`、`pm install --user 0 -S` 标准输入、`am get-started-user-state 0` 的 `RUNNING_UNLOCKED` 和 `am start-foreground-service`：[AOSP android-17.0.0_r1](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-17.0.0_r1/services/core/java/com/android/server/)。本项目未实测该设备组合，不应将命令/模拟兼容当作真实佩戴验收。
