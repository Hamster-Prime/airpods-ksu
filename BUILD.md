# 构建与校验：LSPosed v0.5.0 / KernelSU v1.1.0

## 所需工具

- Linux、JDK 17 或 21（本工作区使用 21）、Bash、zip/unzip、GNU coreutils。使用仓库自带的 Gradle 9.3.1 Wrapper。
- 当前源码的 `:core`、`:app`、`:xposed` 均编译到 Android 17（API 37），最低 API 30。安装 SDK 包 `platforms;android-37.0`、`build-tools;36.0.0`（供 AGP 使用）及 `build-tools;37.0.0`（下列审计使用 aapt2、apksigner、dexdump）。设置 `ANDROID_HOME`。能安装 APK 不等于框架、ROM 或耳机支持全部功能。
- 本版构建不需要 Go/NDK；不构建、不刷入旧版可选 L2CAP 原生补丁。首次获取 Gradle/SDK/依赖可能需要网络，这与手机端运行时零网络权限无关。

## 签名：可原位更新的必要条件

正式分发及后续更新请始终使用同一受控 keystore。在项目根目录创建（不要提交）`keystore.properties`：

```properties
storeFile=/absolute/path/airpods-release.jks
storePassword=本机保管的密码
keyAlias=你的密钥别名
keyPassword=本机保管的密码
```

对 **Xposed v0.3.0（versionCode 3）及以后版本**，正式发布不再回退到 debug 签名。缺少受控密钥时，仍可运行单元测试，无需构建 debug APK；不要把 debug 签名产物放到 `dist/`。KernelSU v1.1.0 的旧伴侣 APK 构建仍保留本地 debug 签名回退，仅供测试。

## LSPosed APK

**没有正式密钥也可验证：**

```bash
export ANDROID_HOME=/path/to/android-sdk
./gradlew :core:testDebugUnitTest :xposed:testDebugUnitTest
```

**正式发布由密钥持有人在受信任环境执行：**

1. 使用 **AirPods 项目专用**、由发布者掌控并有离线备份的签名密钥。若尚无专用密钥，先在发布者的受控环境建立和备份；不要借用别的应用的密钥。不要把 keystore、密码、`keystore.properties` 或其内容发到聊天、日志或版本库。配置文件仅允许密钥持有人读取。
2. 按上文在构建机器根项目目录配置 `keystore.properties`。从发布者**独立保存的正式公开证书**核对 SHA-256 指纹；例如运行 `keytool -printcert -file airpods-release.cer` 读取公开证书。将确认的指纹（64 位十六进制，可以带冒号）设为 `AIRPODS_RELEASE_CERT_SHA256`。不要从正在验收的 APK 临时提取一个指纹来“满足”检查。
3. 执行下列命令；完整证书指纹与 APK 文件摘要应随正式交付一起记录。

```bash
export ANDROID_HOME=/path/to/android-sdk
export AIRPODS_RELEASE_CERT_SHA256='<可信的正式证书 SHA-256>'
./scripts/build-xposed.sh
(cd dist && sha256sum -c airpods-xposed-v0.5.0.apk.sha256)
```

缓存齐全时可设 `GRADLE_OFFLINE=1`。脚本运行 core 与 xposed 单元测试、构建 **R8 release**，再独立验证 APK 签名、包名，拒绝 Android Debug 证书、指纹不符或多签名的包；核对 APK 内的现代 libxposed 入口清单、静态 SystemUI + Settings 作用域及目标 API，并确认引用的入口类在优化后的 DEX 中。通过才从 `xposed/build/outputs/apk/release/xposed-release.apk` 复制到 `dist/airpods-xposed-v0.5.0.apk`，并生成同名 `.sha256` 文件。

v0.5.0（versionCode 6）与 v0.3.x、v0.4.0 同签名，可直接覆盖。更新后需检查「系统界面」和「设置」两个作用域并重启。

**旧测试版迁移**：此前的 v0.1.0 与 v0.2.0 测试 APK 使用 Android debug 证书；版本号升高不能跨签名原位覆盖。要换到正式证书，先停用模块、重启，再由机主决定是否卸载旧模块 APK 后安装正式版、重新启用。不要卸载蓝牙组件，也无需清除蓝牙配对或 SystemUI 数据。后续正式更新继续核对同一发布者的证书。安装、兼容条件和设备端验收见 [LSPosed 说明](xposed/README.md)。

## KernelSU ZIP

```bash
export ANDROID_HOME=/path/to/android-sdk
export BUILD_TOOLS_DIR="$ANDROID_HOME/build-tools/37.0.0"
./scripts/build-module.sh
(cd dist && sha256sum -c airpods-ksu-v1.1.0.zip.sha256)
```

如果 Gradle 发行包和依赖已全部缓存可用 `GRADLE_OFFLINE=1 ./scripts/build-module.sh`。脚本只运行 `:core:testDebugUnitTest :app:testDebugUnitTest :app:assembleRelease`，生成 `app/build/outputs/apk/release/app-release.apk`，再以明示清单打包：`module.prop`、5 个脚本（`customize`、`service`、`cleanup`、`action`、`uninstall`）、`system/priv-app/AirPodsKsu/AirPodsKsu.apk`、`system/etc/permissions/privapp-permissions-com.airpodsksu.xml`。通过审计后才写入 `dist/airpods-ksu-v1.1.0.zip` 及 `.zip.sha256`。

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
