package com.airpodsksu.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airpodsksu.data.UserPreferences
import com.airpodsksu.ksu.KsuEnvironmentStatus
import com.airpodsksu.ui.components.MiuixStatusPill
import com.airpodsksu.ui.theme.MiuixMetrics
import com.airpodsksu.ui.theme.MiuixMotion
import com.airpodsksu.ui.theme.batteryHealthy
import com.airpodsksu.ui.theme.batteryWarning
import com.airpodsksu.ui.theme.onSuccessContainer
import com.airpodsksu.ui.theme.onWarningContainer
import com.airpodsksu.ui.theme.successContainer
import com.airpodsksu.ui.theme.warningContainer
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private val autoDismissOptions = listOf(
    5 to "5 秒",
    10 to "10 秒",
    15 to "15 秒",
    0 to "不自动关闭",
)

@Composable
fun SettingsScreen(
    prefs: UserPreferences,
    ksuStatus: KsuEnvironmentStatus,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onPopupEnabledChange: (Boolean) -> Unit,
    onBleLidPopupChange: (Boolean) -> Unit,
    onAutoDismissSecChange: (Int) -> Unit,
    onOngoingNotifChange: (Boolean) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestRuntimePermissions: () -> Unit,
    onRefreshKsu: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val dismissLabels = autoDismissOptions.map { it.second }
    val selectedDismissIndex = autoDismissOptions.indexOfFirst { it.first == prefs.popupAutoDismissSec }
        .let { if (it < 0) 1 else it }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .scrollEndHaptic()
            .overScrollVertical()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentPadding = PaddingValues(
            start = MiuixMetrics.PageHorizontal,
            end = MiuixMetrics.PageHorizontal,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(MiuixMetrics.SectionGap),
    ) {
        item(key = "popup_settings") {
            Column {
                SmallTitle(text = "弹窗与通知")
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = MiuixMetrics.CardRadius,
                ) {
                    SwitchPreference(
                        title = "连接弹窗",
                        summary = "关闭后开盖与连接时完全不显示悬浮弹窗",
                        checked = prefs.popupEnabled,
                        onCheckedChange = onPopupEnabledChange,
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SwitchPreference(
                        title = "开盖 BLE 广播即弹出",
                        summary = "耳机盒开盖瞬间提前弹窗并展示电量（需开启连接弹窗）",
                        checked = prefs.bleLidPopupEnabled && prefs.popupEnabled,
                        enabled = prefs.popupEnabled,
                        onCheckedChange = onBleLidPopupChange,
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    WindowDropdownPreference(
                        items = dismissLabels,
                        selectedIndex = selectedDismissIndex,
                        title = "弹窗自动关闭时长",
                        summary = "无操作后自动收起悬浮弹窗的时间",
                        enabled = prefs.popupEnabled,
                        onSelectedIndexChange = { idx ->
                            autoDismissOptions.getOrNull(idx)?.let { (sec, _) ->
                                onAutoDismissSecChange(sec)
                            }
                        },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SwitchPreference(
                        title = "常驻电量通知",
                        summary = "在通知栏显示左右耳、充电盒电量与降噪模式",
                        checked = prefs.ongoingNotificationEnabled,
                        onCheckedChange = onOngoingNotifChange,
                    )
                }
            }
        }

        item(key = "ksu_status") {
            val needsOverlay = !ksuStatus.hasOverlayPermission
            val needsRuntime = !ksuStatus.hasBluetoothConnect || !ksuStatus.hasBluetoothScan || !ksuStatus.hasNotificationPermission

            Column {
                SmallTitle(text = "KernelSU 与系统权限")
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = MiuixMetrics.CardRadius,
                ) {
                    BasicComponent(
                        title = "当前应用安装方式",
                        endActions = {
                            Text(
                                text = ksuStatus.installMode,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurfaceSecondary,
                            )
                        },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    PermissionStatusRow(
                        title = "BLUETOOTH_PRIVILEGED",
                        granted = ksuStatus.hasBluetoothPrivileged,
                        grantedText = "已授予",
                        deniedText = "未授予",
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    PermissionStatusRow(
                        title = "蓝牙连接与扫描",
                        granted = ksuStatus.hasBluetoothConnect && ksuStatus.hasBluetoothScan,
                        grantedText = "已授予",
                        deniedText = "待授权",
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    PermissionStatusRow(
                        title = "悬浮窗权限",
                        granted = ksuStatus.hasOverlayPermission,
                        grantedText = "已授予",
                        deniedText = "未授予",
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    PermissionStatusRow(
                        title = "通知权限",
                        granted = ksuStatus.hasNotificationPermission,
                        grantedText = "已授予",
                        deniedText = "未授予",
                    )

                    AnimatedVisibility(
                        visible = needsOverlay || needsRuntime,
                        enter = fadeIn(MiuixMotion.snappy()) + expandVertically(MiuixMotion.smooth()),
                        exit = fadeOut(MiuixMotion.snappy()) + shrinkVertically(MiuixMotion.smooth()),
                    ) {
                        Column {
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (needsOverlay) {
                                    TextButton(
                                        text = "授予悬浮窗权限",
                                        onClick = onRequestOverlayPermission,
                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (needsRuntime) {
                                    TextButton(
                                        text = "申请蓝牙/通知权限",
                                        onClick = onRequestRuntimePermissions,
                                        colors = ButtonDefaults.textButtonColors(),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        TextButton(
                            text = "重新检测权限状态",
                            onClick = onRefreshKsu,
                            colors = ButtonDefaults.textButtonColors(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        item(key = "troubleshooting") {
            Column {
                SmallTitle(text = "连接排查说明")
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = MiuixMetrics.CardRadius,
                    insideMargin = PaddingValues(16.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "先在系统蓝牙中配对并连接，再查看设备页和协议诊断。模块安装后需重启并解锁机主用户；应用未出现时，在 KernelSU 管理器点击本模块的“操作”查看安装结果。",
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp,
                            color = colors.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "回退安装不会授予系统蓝牙特权。若 ROM 不允许建立 AAP 控制通道，仍可读取可识别的广播，但不能切换噪声模式。本版本不修改系统蓝牙服务。",
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            color = colors.onSurfaceSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionStatusRow(
    title: String,
    granted: Boolean,
    grantedText: String,
    deniedText: String,
) {
    val colors = MiuixTheme.colorScheme
    BasicComponent(
        title = title,
        endActions = {
            MiuixStatusPill(
                text = if (granted) grantedText else deniedText,
                containerColor = if (granted) colors.successContainer else colors.warningContainer,
                contentColor = if (granted) colors.onSuccessContainer else colors.onWarningContainer,
                dotColor = if (granted) colors.batteryHealthy else colors.batteryWarning,
            )
        },
    )
}
