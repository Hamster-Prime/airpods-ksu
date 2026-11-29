# AirPods 助手 v1.1.0 交付报告

**目标环境：Pixel 7 Pro / Android 17 / KernelSU 32680-5，机主用户（user 0）。此组合与实物 AirPods 5 尚未验收。** 本报告区分代码实现、公开广播样本、模拟测试和物理设备验证。不要把安装请求当成已运行，不要把套接字写入成功当成硬件切换成功。

## 1. 交付物和升级范围

- [KernelSU 模块包](dist/airpods-ksu-v1.1.0.zip) · [完整性校验文件](dist/airpods-ksu-v1.1.0.zip.sha256) · [源码](app/src/main/) · [构建说明](BUILD.md) · [用户操作说明](README.md)。
- 模块仅打包版本描述、安装/启动/清理/操作/卸载脚本、签名 APK、系统特权许可 XML。不再运行或打包 v1.0 的原生补丁器，也不替换 Bluetooth APEX、重启蓝牙进程或改写配对配置。
- v1.0 仅等候特权 APK 出现，在 KernelSU 没挂载 system 时没有安装后备路径；未获蓝牙权限即启动前台服务也是一项可定位的冷启动风险。v1.1.0 分别修复这两条路径。**用户的原始 crash 栈未取得**，不能断言所有闪退均为同一成因。

## 2. 用户可见的实现

| 功能 | 何时生效 | 何时降级或不显示 |
|---|---|---|
| 桌面应用与连接监听 | 首页和设置可在没有蓝牙权限时打开；授权后启动前台服务，按 A2DP/HFP 实际已连接设备识别耳机，即使服务晚于音频连接启动也会查询。 | 机主未解锁、附近设备/定位未授权或系统限制时提示，不将其他音频设备的连接当成 AirPods。 |
| 连接/开盖弹窗 | 连接目标耳机，或收到经已配对地址/IRK 关联的有效开盖报告；需要悬浮窗许可及用户打开弹窗设置。 | 禁用弹窗则不弹。未关联的附近广播不弹；无法证明归属的电量不混进已连接设备。 |
| 电量/入耳 | 解析 AAP 电量组件、就绪的配对 BLE 报告及其充电/佩戴状态，供应首页、弹窗和通知。 | 公共 BLE 电量是分档估算；未报告的部件及不能验证的数据不填零、不猜值。 |
| 噪声控制 | 按本会话可证实的模式展示；发送后等待读回匹配的耳机状态，才把该模式标为当前。 | 不佩戴、权限/通道不可用、无模式证据或回执超时不会冒充成功。超时不作为“硬件不支持”的证据。 |
| 其他辅助功能 | 对话感知、个性化音量、单耳降噪、强度等按各自的实际报文展示。 | 上述任何独立报告都不会凭空解锁“自适应”听觉模式。强度写入也遵循读回值。 |
| 隐私 | App 不申请互联网或网络状态权限；配对材料存应用私有目录。诊断隐藏密钥及原始元数据报文。 | 未经用户操作不向外发送数据。手动提交诊断时也应先隐去身份信息。 |

## 3. 按代际列出的适配路径（不是实机通过表）

下表是运行时规则的应用示例，不是程序中写死的机型能力表。**以下每一行都没有本次实物验收记录。** 耳机若不上报某项证据，界面宁可不提供该项。产品码用于识别广播变体，不能作为降噪或自适应能力证据。

| 代际 / 变体 | 电量路径 | 噪声模式处理 |
|---|---|---|
| AirPods 1 / 2 / 3 | 可识别的配对公开广播或 AAP 组件 | 未回报监听模式则不显示控制。 |
| AirPods 4 基础版 / 主动降噪版 | 同上；按实际组件显示 | 两版共用证据判定，不按“AirPods 4”名称推断 ANC。 |
| AirPods 5 标准 USB‑C 盒 | 已适配公共样本 `07 19 01 36 20`，双耳布局（单耳也不误判成头戴）。 | 产品码不解锁任何控制；须通过同样的 AAP 模式证据。 |
| AirPods 5 无线充电盒 | 已适配公共样本 `07 19 01 30 20`，未知/缺席盒电不当作 0%。 | 同上；无线盒不意味着支持其他噪声模式。 |
| AirPods Pro 1 / 2 / 3 | 配对广播及 AAP 各自实际报告的组件 | 按当前模式或监听循环掩码对每个选项分别判定；第二/三代名称也不自动解锁自适应。 |
| AirPods Max（Lightning / USB‑C） | 若收到单设备电量组件则呈现单槽，不假设有左右耳/盒值。 | 同一套监听证据与状态确认，不按外形默认自适应。 |

**判定细节：** `0x09/0x0D` 回报的当前模式、`0x09/0x1A` 列出的监听循环位，是已观察模式的依据；`0x09/0x34` 可进一步约束“关闭”。自适应要求 `0x0D` 明确报出模式 `0x04` 或 `0x1A` 含位 `0x08`。配置掩码可能不含硬件的全部理论能力，这时宁可少显示。`0x1B` 单耳降噪、`0x28` 对话感知、`0x26` 音量和 `0x2E` 强度报文都不是自适应模式证明。对应实现见 [DynamicCapabilityEngine](app/src/main/java/com/airpodsksu/protocol/aap/DynamicCapabilityEngine.kt) 与 [AapSessionEngine](app/src/main/java/com/airpodsksu/protocol/aap/AapSessionEngine.kt)。

## 4. AirPods 5 的依据、电量精度及缺口

- 解析的是 Apple 制造商 ID `0x004C` 下的 Continuity `0x07`、子类型 `01`、25 字节载荷。上述前缀使用**传输顺序**。依据 [CAPod 固定提交及测试样本](https://github.com/d4rken-org/capod/commit/6eb49325a19da171625dfda601237132224aa61c)、[Issue #713](https://github.com/d4rken-org/capod/issues/713)、[PR #715](https://github.com/d4rken-org/capod/pull/715)。独立实现及回归样本见 [BLE 协议代码](app/src/main/java/com/airpodsksu/protocol/ble/) 和 [AirPods5AdvertisementTest](app/src/test/java/com/airpodsksu/protocol/ble/AirPods5AdvertisementTest.kt)。
- 公开电量半字节按约 10 个百分点一档，不等于 iPhone 显示的逐百分点整数。AAP 报文或具备有效配对材料、合法数据的私有 BLE 字段可表达整数百分比；“分辨率 1 个百分点”不是“与 iPhone 最大误差 1 个百分点”。**本次没有测量实际误差**。应在相同的佩戴、开盖和充电状态对照每个部件及时间戳，记录数值、数据源和差值。
- 附近预览与已连接状态隔离。只凭距离/RSSI 无法证明归属；不会作为弹窗、通知或控制依据。只有已配对地址精确关联或 IRK 匹配后才融合。
- [LibrePods #859](https://github.com/librepods-org/librepods/pull/859) 提到了新子类型和独立盒发射地址，但相关路径尚需额外实机样本，不能把未确认的盒广播归给用户。故**不实现新 `04/07` 子类型和独立盒持续上报，不保证关盖后仍有盒电**。其他 AAP 报文对照 [LibrePods 协议资料](https://github.com/librepods-org/librepods/tree/main/docs) 与 [CAPod](https://github.com/d4rken-org/capod)；公开状态位也可参照 [OpenPods](https://github.com/adolfintel/OpenPods)。

## 5. 安装、回退与清理

1. 通过 KernelSU 升级并重启，首次解锁机主。若 PM 注册了本模块的系统特权路径，校验该 APK 内容后使用；无挂载时，通过匿名管道提供内置 APK 给系统 PM，为 user 0 安装普通应用版。普通安装不能得到 `BLUETOOTH_PRIVILEGED`。同签名手装旧版可原位更新且保留其数据/授权；签名不符、需要降级或会替换其他用户的应用代码则停止，不擅自卸载。
2. 管理器“操作”只读显示 `MODE`、`SERVICE_STATUS` 和失败原因。`START_REQUESTED` 不证明服务一直存活，更不证明耳机已连接。冷启动拒绝权限、系统拦截安装和根本没有挂载是三种不同情形；见 [README](README.md)。
3. 系统版随 systemless 挂载撤销；普通版在运行时预置本模块专属 `/data/adb/service.d/airpods_ksu_cleanup.sh` 和路径/摘要所有权记录。禁用或早期卸载后重启，PM 可用时只清除匹配的模块自装包（含其 user 0 数据）；手装包不卸载/清数据，替换后的包不误删。清理后钩子自删。若该 ROM 不执行通用脚本，可能需手动卸载普通版。此钩子是禁用状态无法执行模块自身服务时的项目取舍，并非 KernelSU 推荐在安装器中添加通用脚本。见 [KernelSU 文档](https://kernelsu.org/guide/module.html#boot-scripts)。
4. Android 17 源码中已核对 `pm path --user 0`、指定长度的标准输入安装、`am get-started-user-state 0` 的 `RUNNING_UNLOCKED` 和前台服务命令：[AOSP android-17.0.0_r1](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-17.0.0_r1/services/core/java/com/android/server/)。这是接口核对，不等同于在 Pixel 7 Pro / 32680-5 的刷机结果。

## 6. 其他已知限制

- 已核对 [Android 17 SDK 源码](https://dl.google.com/android/repository/source-37.0_r02.zip)：公共 `BluetoothSocketSettings.Builder` 只接受 RFCOMM 或 LE，LE 的 PSM 限于 128–255；它不能用于 AAP 所需的经典 BR/EDR PSM `0x1001`。只尝试系统提供的经典接口，不用 BLE 通道冒充。ROM 若不允许该控制通道，AAP 可能不可用，仅保留可验证的 BLE/连接功能；不为开通噪声控制而修改系统蓝牙库、重新配对或劫持音频。
- Find My、空间音频头部追踪、助听器配置、多设备无缝切换等不属于此版已实现功能。弹窗外观与苹果设备并排比较也尚未实测。
- 本项目不声称支持所有固件的所有私有功能。当前可能出现“耳机具备能力，但本会话未提供足够证据，界面不显示”的保守结果。

## 7. 真机验收清单（未执行）

1. 在机主用户上通过管理器升级、重启、解锁，核对桌面图标、实际 `pm path`、操作页和权限。对手装入口另测：无蓝牙授权也能打开设置；授权后能启动服务。若仍闪退，记录复现动作及剔除身份信息后的 crash 栈。
2. 两种 AirPods 5 变体分别测试：开盖、连接、手动关闭弹窗、禁止弹窗、合盖、断连。附近有其他耳机时不误弹，不把未验证数据合并到已连接设备。对比同一副耳机的 iPhone 左/右/盒读数并记录原始观察。
3. 对确有模式能力的耳机逐项切换，记录发送前状态、耳机返回状态与实际佩戴听感；没有回执不算通过。基础版不应误显降噪或自适应。
4. 在播放及通话前后进行重复断开/重连、开关蓝牙、重启并解锁；验证设置持久性、悬浮窗消失、服务恢复、音乐和通话。禁用/卸载并重启后，分别检查系统挂载、普通版清理、手装数据保护和原有配对。

## 8. 最终构建与自动化证据

最终离线构建命令为 `GRADLE_OFFLINE=1 ./scripts/build-module.sh`，结果如下：

- Android 单元测试：7 个测试套件、31 项，失败 0、错误 0、跳过 0。
- Release APK：构建成功；包内签名、版本、桌面入口和网络权限审计通过。本次与本工作区已交付的 v1.0.0 APK 使用同一调试证书（SHA-256：`6645296293b4ea52185c29f16e9886b33831675fe68095de62595c1683b7908f`）；其他来源的同名包不能保证可原位更新。APK SHA-256：`8e4c7f9aceeca5ce9d173e8d0b481396735c8f2124216196bbffa6def67e104d`。
- KernelSU ZIP：`dist/airpods-ksu-v1.1.0.zip`，954,384 字节；SHA-256：`9c7c6d725b374c042b14e13a3dc4640340b5c37dbec5edb4c82965cd013a29f3`。归档仅含 13 个预期条目，不含 `post-fs-data.sh` 或原生 L2CAP 补丁器。
- `test-module-lifecycle.sh`、`test-module-scripts.sh`（含 ZIP 完整性、APK 签名、版本、入口、零网络权限检查）通过。模拟覆盖挂载/后备安装、升级、签名/跨用户冲突、禁用和清理所有权保护。
- API 35 模拟器冷启动尝试：宿主机无 KVM，改用纯软件模拟后未能在时限内观察到 `sys.boot_completed=1`。未在模拟器上确认 APK 冷启动，也没有 Pixel / KernelSU 的运行时验证。

可用 [构建脚本](scripts/build-module.sh) 和 [归档及生命周期审计](scripts/test-module-scripts.sh) 复查。以上自动化结果均不能替代第 7 节的 Pixel 7 Pro / KernelSU / 实物 AirPods 5 物理验收。
