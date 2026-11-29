package com.airpodsksu.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NoiseAware
import androidx.compose.material.icons.rounded.NoiseControlOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.Canvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airpodsksu.bluetooth.AirPodsUiState
import com.airpodsksu.bluetooth.BatteryDisplay
import com.airpodsksu.data.UserPreferences
import com.airpodsksu.protocol.aap.AapCommand
import com.airpodsksu.protocol.aap.BatteryLayout
import com.airpodsksu.protocol.aap.ConnectionState
import com.airpodsksu.protocol.aap.DeviceMetadata
import com.airpodsksu.protocol.aap.NoiseControlMode
import com.airpodsksu.protocol.aap.PodPlacement
import com.airpodsksu.ui.components.AirPodsHeroIllustration
import com.airpodsksu.ui.components.AnimatedBatteryRing
import com.airpodsksu.ui.components.MiuixStatusPill
import com.airpodsksu.ui.theme.MiuixMetrics
import com.airpodsksu.ui.theme.MiuixMotion
import com.airpodsksu.ui.theme.accentBlue
import com.airpodsksu.ui.theme.accentPurple
import com.airpodsksu.ui.theme.accentTeal
import com.airpodsksu.ui.theme.batteryCritical
import com.airpodsksu.ui.theme.batteryHealthy
import com.airpodsksu.ui.theme.batteryWarning
import com.airpodsksu.ui.theme.isLightSurface
import com.airpodsksu.ui.theme.onSuccessContainer
import com.airpodsksu.ui.theme.onWarningContainer
import com.airpodsksu.ui.theme.successContainer
import com.airpodsksu.ui.theme.warningContainer
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import kotlin.math.roundToInt

@Composable
fun HomeScreen(
    uiState: AirPodsUiState,
    prefs: UserPreferences,
    startIssue: String?,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onSelectNoiseControl: (NoiseControlMode) -> Unit,
    onSendSetting: (AapCommand) -> Unit,
    onPreviewPopup: () -> Unit,
    onRetryAap: () -> Unit,
    onOpenSettingsTab: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme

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
        if (!startIssue.isNullOrBlank()) {
            item(key = "service_issue") {
                ServiceIssueBanner(issue = startIssue, onOpenSettings = onOpenSettingsTab)
            }
        }

        item(key = "hero") {
            DeviceHeroCard(
                uiState = uiState,
                popupEnabled = prefs.popupEnabled,
                onPreviewPopup = onPreviewPopup,
                onRetryAap = onRetryAap,
            )
        }

        item(key = "l2cap_warning") {
            AnimatedVisibility(
                visible = uiState.lastL2capFailure != null && uiState.aapState != ConnectionState.READY,
                enter = fadeIn(MiuixMotion.snappy()) + expandVertically(MiuixMotion.smooth()),
                exit = fadeOut(MiuixMotion.snappy()) + shrinkVertically(MiuixMotion.smooth()),
            ) {
                uiState.lastL2capFailure?.let { failure ->
                    L2capWarningCard(
                        message = failure.messageZh,
                        detail = uiState.lastL2capDetail,
                        onOpenSettingsTab = onOpenSettingsTab,
                    )
                }
            }
        }

        item(key = "battery") {
            AnimatedVisibility(
                visible = uiState.hasAnyBattery,
                enter = fadeIn(MiuixMotion.smooth()) + expandVertically(MiuixMotion.smooth()),
                exit = fadeOut(MiuixMotion.snappy()) + shrinkVertically(MiuixMotion.smooth()),
            ) {
                BatterySectionCard(uiState)
            }
        }

        item(key = "nearby_preview") {
            val nearby = uiState.nearbyPreview
            val levels = remember(nearby) {
                if (nearby == null) emptyList()
                else listOf(
                    "左耳" to nearby.left,
                    "右耳" to nearby.right,
                    "充电盒" to nearby.caseBattery,
                    "耳机" to nearby.singleBattery,
                ).mapNotNull { (part, slot) -> slot?.percent?.let { "$part 约 $it%" } }
            }
            AnimatedVisibility(
                visible = nearby != null && levels.isNotEmpty(),
                enter = fadeIn(MiuixMotion.snappy()) + expandVertically(MiuixMotion.smooth()),
                exit = fadeOut(MiuixMotion.snappy()) + shrinkVertically(MiuixMotion.smooth()),
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = MiuixMetrics.CardRadius,
                ) {
                    BasicComponent(
                        title = "附近广播 · ${nearby?.airPods5Variant?.labelZh ?: "AirPods"}",
                        summary = "${levels.joinToString(" · ")}\n未完成配对地址或 IRK 校验，仅作预览",
                        startAction = {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = null,
                                tint = colors.primary,
                                modifier = Modifier
                                    .padding(end = 12.dp)
                                    .size(22.dp),
                            )
                        },
                    )
                }
            }
        }

        item(key = "noise_control") {
            val modes = uiState.capabilities.availableNoiseControlModes
            val activeMode = uiState.pendingNoiseControl ?: uiState.confirmedNoiseControl
            val showAdaptiveAudioSlider = uiState.aapState == ConnectionState.READY &&
                activeMode == NoiseControlMode.ADAPTIVE &&
                uiState.adaptiveAncStrength != null
            AnimatedVisibility(
                visible = uiState.aapState == ConnectionState.READY,
                enter = fadeIn(MiuixMotion.smooth()) + expandVertically(MiuixMotion.smooth()),
                exit = fadeOut(MiuixMotion.snappy()) + shrinkVertically(MiuixMotion.smooth()),
            ) {
                if (modes.isNotEmpty()) {
                    NoiseControlCard(
                        modes = modes,
                        confirmed = uiState.confirmedNoiseControl,
                        pending = uiState.pendingNoiseControl,
                        showAdaptiveSlider = showAdaptiveAudioSlider,
                        adaptiveStrength = uiState.adaptiveAncStrength ?: 50,
                        onSelect = onSelectNoiseControl,
                        onChangeAdaptiveStrength = { level ->
                            onSendSetting(AapCommand.SetAdaptiveAncStrength(level))
                        },
                    )
                } else {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = MiuixMetrics.CardRadius,
                    ) {
                        BasicComponent(
                            title = "噪声控制",
                            summary = "当前耳机未报告噪声控制能力（无降噪/通透协议字段），已自动隐藏控制面板。",
                            startAction = {
                                Icon(
                                    imageVector = Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = colors.onSurfaceSecondary,
                                    modifier = Modifier
                                        .padding(end = 12.dp)
                                        .size(22.dp),
                                )
                            },
                        )
                    }
                }
            }
        }

        item(key = "extra_capabilities") {
            val hasExtraControls = uiState.aapState == ConnectionState.READY && (
                uiState.conversationDetectEnabled != null ||
                    uiState.oneBudAncEnabled != null ||
                    uiState.personalizedVolumeEnabled != null ||
                    uiState.earDetectionEnabled != null ||
                    uiState.capabilities.allowOffOptionKnown
                )
            AnimatedVisibility(
                visible = hasExtraControls,
                enter = fadeIn(MiuixMotion.smooth()) + expandVertically(MiuixMotion.smooth()),
                exit = fadeOut(MiuixMotion.snappy()) + shrinkVertically(MiuixMotion.smooth()),
            ) {
                ExtraCapabilitiesSection(uiState = uiState, onSendSetting = onSendSetting)
            }
        }

        item(key = "metadata") {
            AnimatedVisibility(
                visible = uiState.metadata != null,
                enter = fadeIn(MiuixMotion.smooth()) + expandVertically(MiuixMotion.smooth()),
                exit = fadeOut(MiuixMotion.snappy()) + shrinkVertically(MiuixMotion.smooth()),
            ) {
                uiState.metadata?.let { meta ->
                    MetadataSection(meta)
                }
            }
        }
    }
}

@Composable
private fun DeviceHeroCard(
    uiState: AirPodsUiState,
    popupEnabled: Boolean,
    onPreviewPopup: () -> Unit,
    onRetryAap: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val isReady = uiState.aapState == ConnectionState.READY
    val isHandshaking = uiState.aapState == ConnectionState.CONNECTING || uiState.aapState == ConnectionState.HANDSHAKING

    val pillBg by animateColorAsState(
        targetValue = when {
            !uiState.bluetoothEnabled -> colors.errorContainer
            isReady -> colors.successContainer
            isHandshaking -> colors.warningContainer
            uiState.isConnected -> colors.primaryContainer
            else -> colors.secondaryContainer
        },
        animationSpec = MiuixMotion.gentle(),
        label = "hero_pill_bg",
    )
    val pillFg by animateColorAsState(
        targetValue = when {
            !uiState.bluetoothEnabled -> colors.onErrorContainer
            isReady -> colors.onSuccessContainer
            isHandshaking -> colors.onWarningContainer
            uiState.isConnected -> colors.onPrimaryContainer
            else -> colors.onSecondaryContainer
        },
        animationSpec = MiuixMotion.gentle(),
        label = "hero_pill_fg",
    )
    val dotColor by animateColorAsState(
        targetValue = when {
            !uiState.bluetoothEnabled -> colors.batteryCritical
            isReady -> colors.batteryHealthy
            isHandshaking -> colors.batteryWarning
            uiState.isConnected -> colors.primary
            else -> colors.onSurfaceSecondary
        },
        animationSpec = MiuixMotion.gentle(),
        label = "hero_dot",
    )

    val statusBadge = when {
        !uiState.bluetoothEnabled -> "蓝牙已关闭"
        isReady -> "AAP 已就绪"
        isHandshaking -> "正在握手…"
        uiState.isConnected -> "音频已连接"
        uiState.hasAnyBattery -> "BLE 广播"
        else -> "待机中"
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = MiuixMotion.smooth()),
        cornerRadius = MiuixMetrics.HeroRadius,
        insideMargin = PaddingValues(18.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MiuixStatusPill(
                    text = statusBadge,
                    containerColor = pillBg,
                    contentColor = pillFg,
                    dotColor = dotColor,
                    pulsing = isHandshaking || isReady,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AnimatedVisibility(
                        visible = uiState.speakingDetected,
                        enter = fadeIn(MiuixMotion.snappy()) + scaleIn(MiuixMotion.bouncy(), initialScale = 0.85f),
                        exit = fadeOut(MiuixMotion.snappy()) + scaleOut(MiuixMotion.snappy(), targetScale = 0.85f),
                    ) {
                        MiuixStatusPill(
                            text = "对话感知中",
                            containerColor = colors.primaryContainer,
                            contentColor = colors.onPrimaryContainer,
                            dotColor = colors.primary,
                            pulsing = true,
                        )
                    }
                    uiState.earDetection?.let { ear ->
                        MiuixStatusPill(
                            text = if (ear.isEitherInEar) "已佩戴" else "未佩戴",
                            containerColor = colors.secondaryContainer,
                            contentColor = colors.onSecondaryContainer,
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            AirPodsHeroIllustration(
                layout = uiState.batteryLayout,
                isConnected = uiState.isConnected || uiState.hasAnyBattery,
                isCaseCharging = uiState.caseBattery?.isCharging == true,
                aapState = uiState.aapState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp),
            )

            Spacer(Modifier.height(6.dp))

            val title = when {
                !uiState.bluetoothEnabled -> "系统蓝牙未开启"
                uiState.deviceName != null -> uiState.deviceName
                else -> "等待 AirPods 连接"
            }
            AnimatedContent(
                targetState = title,
                transitionSpec = {
                    fadeIn(MiuixMotion.snappy()) togetherWith fadeOut(MiuixMotion.snappy())
                },
                label = "device_title",
            ) { text ->
                Text(
                    text = text,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            uiState.observedModelLabel?.takeIf { it != uiState.deviceName }?.let { model ->
                Spacer(Modifier.height(2.dp))
                Text(
                    text = model,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.primary,
                )
            }

            Spacer(Modifier.height(4.dp))
            val statusDetail = when {
                !uiState.bluetoothEnabled -> "请打开系统蓝牙并连接 AirPods"
                isReady -> "私有 AAP 控制通道已建立 · 支持实时状态与降噪切换"
                isHandshaking -> "正在与耳机建立 AAP 私有协议通道…"
                uiState.isConnected -> "蓝牙音频已连接，等待建立 AAP 控制通道"
                uiState.hasAnyBattery -> "通过 BLE 附近广播同步电量状态"
                else -> "开盖或连接已配对 AirPods 后将自动识别"
            }
            Text(
                text = statusDetail,
                fontSize = 13.sp,
                color = colors.onSurfaceSecondary,
            )

            uiState.deviceAddress?.let { mac ->
                Spacer(Modifier.height(8.dp))
                MiuixStatusPill(
                    text = mac,
                    containerColor = colors.secondaryContainer,
                    contentColor = colors.onSurfaceSecondary,
                )
            }

            AnimatedVisibility(
                visible = uiState.isConnected || uiState.hasAnyBattery,
                enter = fadeIn(MiuixMotion.snappy()) + expandVertically(MiuixMotion.smooth()),
                exit = fadeOut(MiuixMotion.snappy()) + shrinkVertically(MiuixMotion.smooth()),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (popupEnabled) {
                        Button(
                            onClick = onPreviewPopup,
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bluetooth,
                                contentDescription = null,
                                tint = colors.onPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "显示连接弹窗",
                                color = colors.onPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                            )
                        }
                    }
                    if (!isReady && uiState.deviceAddress != null) {
                        Button(
                            onClick = onRetryAap,
                            colors = ButtonDefaults.buttonColors(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = colors.onSecondaryContainer,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "重试通道",
                                color = colors.onSecondaryContainer,
                                fontWeight = FontWeight.Medium,
                                fontSize = 14.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun L2capWarningCard(
    message: String,
    detail: String?,
    onOpenSettingsTab: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = MiuixMetrics.CardRadius,
        colors = CardDefaults.defaultColors(color = colors.errorContainer),
        insideMargin = PaddingValues(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = colors.onErrorContainer,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "AAP 控制通道连接受限",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onErrorContainer,
                )
            }
            Text(
                text = message,
                fontSize = 13.5.sp,
                color = colors.onErrorContainer,
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    text = "详情：$detail",
                    fontSize = 12.sp,
                    color = colors.onErrorContainer.copy(alpha = 0.8f),
                )
            }
            TextButton(
                text = "前往设置检查权限",
                onClick = onOpenSettingsTab,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun BatterySectionCard(uiState: AirPodsUiState) {
    val colors = MiuixTheme.colorScheme
    val exactAny = listOfNotNull(
        uiState.leftBattery,
        uiState.rightBattery,
        uiState.caseBattery,
        uiState.singleBattery,
    ).any { it.isExact }

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SmallTitle(
                text = "电量状态",
                insideMargin = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            )
            MiuixStatusPill(
                text = if (exactAny) "1% 精确读数" else "BLE 10% 估算",
                containerColor = colors.secondaryContainer,
                contentColor = colors.onSurfaceSecondary,
            )
        }

        if (uiState.batteryLayout == BatteryLayout.SINGLE_HEADSET) {
            uiState.singleBattery?.let {
                BatteryRingCard(
                    title = "头戴式耳机",
                    battery = it,
                    placement = null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                uiState.leftBattery?.let {
                    BatteryRingCard(
                        title = "左耳",
                        battery = it,
                        placement = uiState.earDetection?.leftPlacement,
                        modifier = Modifier.weight(1f),
                    )
                }
                uiState.rightBattery?.let {
                    BatteryRingCard(
                        title = "右耳",
                        battery = it,
                        placement = uiState.earDetection?.rightPlacement,
                        modifier = Modifier.weight(1f),
                    )
                }
                uiState.caseBattery?.let {
                    BatteryRingCard(
                        title = "充电盒",
                        battery = it,
                        placement = null,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun BatteryRingCard(
    title: String,
    battery: BatteryDisplay,
    placement: PodPlacement?,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    Card(
        modifier = modifier,
        cornerRadius = MiuixMetrics.CardRadius,
        pressFeedbackType = PressFeedbackType.Sink,
        insideMargin = PaddingValues(horizontal = 10.dp, vertical = 14.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedBatteryRing(
                percent = battery.percent,
                isCharging = battery.isCharging,
                size = 64.dp,
                strokeWidth = 6.dp,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (battery.isExact) "${battery.percent}%" else "~${battery.percent}%",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                    )
                    if (battery.isCharging) {
                        Icon(
                            imageVector = Icons.Rounded.BatteryChargingFull,
                            contentDescription = "充电中",
                            tint = colors.batteryHealthy,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                val subText = when {
                    placement != null && placement != PodPlacement.DISCONNECTED -> placement.labelZh
                    battery.isCharging -> "充电中"
                    else -> "正常"
                }
                val subColor = when {
                    battery.isCharging -> colors.batteryHealthy
                    placement == PodPlacement.IN_EAR -> colors.primary
                    else -> colors.onSurfaceSecondary
                }
                Text(
                    text = subText,
                    fontSize = 11.5.sp,
                    color = subColor,
                )
            }
        }
    }
}

@Composable
private fun NoiseControlCard(
    modes: List<NoiseControlMode>,
    confirmed: NoiseControlMode?,
    pending: NoiseControlMode?,
    showAdaptiveSlider: Boolean,
    adaptiveStrength: Int,
    onSelect: (NoiseControlMode) -> Unit,
    onChangeAdaptiveStrength: (Int) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val activeMode = pending ?: confirmed
    val activeIndex = modes.indexOf(activeMode)

    val badgeText = pending?.let { "正在切换至 ${it.labelZh}…" }
        ?: confirmed?.let { "当前：${it.labelZh}" }
        ?: "等待同步"

    val activeTint by animateColorAsState(
        targetValue = when (activeMode) {
            NoiseControlMode.ANC -> colors.accentBlue
            NoiseControlMode.TRANSPARENCY -> colors.accentTeal
            NoiseControlMode.ADAPTIVE -> colors.accentPurple
            NoiseControlMode.OFF, null -> colors.onSurface
        },
        animationSpec = MiuixMotion.snappy(),
        label = "nc_tint",
    )

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SmallTitle(
                text = "噪声控制",
                insideMargin = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            )
            MiuixStatusPill(
                text = badgeText,
                containerColor = if (pending != null) colors.warningContainer else colors.secondaryContainer,
                contentColor = if (pending != null) colors.onWarningContainer else colors.onSurfaceSecondary,
                dotColor = if (pending != null) colors.batteryWarning else activeTint,
                pulsing = pending != null,
            )
        }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = MiuixMotion.smooth()),
            cornerRadius = MiuixMetrics.CardRadius,
            insideMargin = PaddingValues(12.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(62.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(colors.secondaryContainer)
                        .padding(4.dp),
                ) {
                val count = modes.size.coerceAtLeast(1)
                val segmentWidth = maxWidth / count
                val hasSelection = activeIndex >= 0

                val indicatorOffset by animateDpAsState(
                    targetValue = if (hasSelection) segmentWidth * activeIndex else 0.dp,
                    animationSpec = MiuixMotion.snappy(),
                    label = "nc_indicator_x",
                )
                val indicatorAlpha by animateFloatAsState(
                    targetValue = if (hasSelection) 1f else 0f,
                    animationSpec = MiuixMotion.snappy(),
                    label = "nc_indicator_alpha",
                )

                if (hasSelection) {
                    Box(
                        modifier = Modifier
                            .offset(x = indicatorOffset)
                            .width(segmentWidth)
                            .fillMaxHeight()
                            .graphicsLayer { alpha = indicatorAlpha }
                            .shadow(
                                elevation = if (colors.isLightSurface) 3.dp else 0.dp,
                                shape = RoundedCornerShape(12.dp),
                                ambientColor = Color.Black.copy(alpha = 0.14f),
                                spotColor = Color.Black.copy(alpha = 0.14f),
                            )
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceContainer),
                    )
                }

                Row(modifier = Modifier.fillMaxSize()) {
                    modes.forEach { mode ->
                        val isConfirmed = confirmed == mode && pending == null
                        val isPending = pending == mode
                        val isSelected = isConfirmed || isPending
                        val modeAccent = when (mode) {
                            NoiseControlMode.ANC -> colors.accentBlue
                            NoiseControlMode.TRANSPARENCY -> colors.accentTeal
                            NoiseControlMode.ADAPTIVE -> colors.accentPurple
                            NoiseControlMode.OFF -> colors.onSurface
                        }
                        val contentColor by animateColorAsState(
                            targetValue = if (isSelected) modeAccent else colors.onSurfaceSecondary,
                            animationSpec = MiuixMotion.snappy(),
                            label = "nc_item_color_${mode.name}",
                        )
                        val itemScale by animateFloatAsState(
                            targetValue = if (isSelected) 1.03f else 0.96f,
                            animationSpec = MiuixMotion.bouncy(),
                            label = "nc_item_scale_${mode.name}",
                        )
                        val interactionSource = remember { MutableInteractionSource() }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(mode)
                                }
                                .graphicsLayer {
                                    scaleX = itemScale
                                    scaleY = itemScale
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            if (isPending) {
                                InfiniteProgressIndicator(
                                    color = contentColor,
                                    size = 18.dp,
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = mode.iconVector(),
                                    contentDescription = null,
                                    tint = contentColor,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = mode.labelZh,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = contentColor,
                                maxLines = 1,
                            )
                        }
                    }
                }
                }

                // iOS-style Adaptive Audio slider nested directly under Noise Control,
                // smoothly revealed only when Adaptive mode is selected.
                AnimatedVisibility(
                    visible = showAdaptiveSlider,
                    enter = fadeIn(MiuixMotion.smooth()) + expandVertically(MiuixMotion.smooth()),
                    exit = fadeOut(MiuixMotion.snappy()) + shrinkVertically(MiuixMotion.smooth()),
                ) {
                    AdaptiveAudioControlSection(
                        strength = adaptiveStrength,
                        onStrengthCommitted = onChangeAdaptiveStrength,
                    )
                }
            }
        }
    }
}

/**
 * iOS-inspired Adaptive Audio customization panel placed directly beneath Noise Control
 * when Adaptive mode is active. Matches iPhone Settings layout and tick-notched thumb slider:
 * left (0) = 保留更多环境声, center (50) = 默认, right (100) = 最大降噪.
 */
@Composable
private fun AdaptiveAudioControlSection(
    strength: Int,
    onStrengthCommitted: (Int) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    var sliderVal by remember(strength) { mutableFloatStateOf(strength.toFloat()) }
    var lastNotch by remember(strength) { mutableIntStateOf((strength / 25).coerceIn(0, 4)) }
    val shownPercent = sliderVal.roundToInt().coerceIn(0, 100)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
    ) {
        HorizontalDivider(modifier = Modifier.padding(bottom = 12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "自定义自适应音频",
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
            MiuixStatusPill(
                text = when {
                    shownPercent <= 20 -> "保留环境声 · $shownPercent%"
                    shownPercent >= 80 -> "最大降噪 · $shownPercent%"
                    else -> "均衡 · $shownPercent%"
                },
                containerColor = colors.secondaryContainer,
                contentColor = colors.accentPurple,
            )
        }

        Spacer(Modifier.height(10.dp))

        IosAdaptiveSlider(
            value = sliderVal,
            accentColor = colors.accentPurple,
            onValueChange = { next ->
                sliderVal = next
                val notch = (next / 25f).roundToInt().coerceIn(0, 4)
                if (notch != lastNotch) {
                    lastNotch = notch
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            },
            onValueChangeFinished = {
                val snapped = sliderVal.roundToInt().coerceIn(0, 100)
                onStrengthCommitted(snapped)
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
        )

        Spacer(Modifier.height(4.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "保留更多环境声",
                fontSize = 12.sp,
                color = if (shownPercent <= 25) colors.onSurface else colors.onSurfaceSecondary,
                fontWeight = if (shownPercent <= 25) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        sliderVal = 0f
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onStrengthCommitted(0)
                    }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            )
            Text(
                text = "默认",
                fontSize = 12.sp,
                color = if (shownPercent in 40..60) colors.onSurface else colors.onSurfaceSecondary,
                fontWeight = if (shownPercent in 40..60) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        sliderVal = 50f
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onStrengthCommitted(50)
                    }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
            Text(
                text = "最大降噪",
                fontSize = 12.sp,
                color = if (shownPercent >= 75) colors.onSurface else colors.onSurfaceSecondary,
                fontWeight = if (shownPercent >= 75) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        sliderVal = 100f
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onStrengthCommitted(100)
                    }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "自适应音频会随周围环境动态调整降噪强度；向左允许更多环境声，向右增强降噪。",
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            color = colors.onSurfaceSecondary,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/**
 * Sleek iPhone Settings-style slider: slim track with center & endpoint tick notches,
 * elevated crisp circular white thumb, smooth spring response on tap and direct 1:1 drag.
 */
@Composable
private fun IosAdaptiveSlider(
    value: Float,
    accentColor: Color,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val density = LocalDensity.current
    val thumbRadiusDp = 13.dp
    val thumbRadiusPx = with(density) { thumbRadiusDp.toPx() }
    var trackWidthPx by remember { mutableFloatStateOf(0f) }

    val fraction = (value / 100f).coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = fraction,
        animationSpec = MiuixMotion.snappy(),
        label = "ios_slider_frac",
    )

    val trackColor = if (colors.isLightSurface) Color(0xFFE3E6EC) else Color(0xFF3A3D46)
    val tickColor = if (colors.isLightSurface) Color(0xFFC5CAD4) else Color(0xFF565A66)

    fun xToValue(x: Float): Float {
        val usable = (trackWidthPx - thumbRadiusPx * 2f).coerceAtLeast(1f)
        val f = ((x - thumbRadiusPx) / usable).coerceIn(0f, 1f)
        // Gentle magnetic snap near 0, 50, 100 like iOS Settings
        val raw = f * 100f
        return when {
            raw < 3f -> 0f
            raw > 97f -> 100f
            raw in 47.5f..52.5f -> 50f
            else -> raw
        }
    }

    Box(
        modifier = modifier
            .height(38.dp)
            .onSizeChanged { trackWidthPx = it.width.toFloat() }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    onValueChange(xToValue(offset.x))
                    onValueChangeFinished()
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        onValueChange(xToValue(offset.x))
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        onValueChange(xToValue(change.position.x))
                    },
                    onDragEnd = { onValueChangeFinished() },
                    onDragCancel = { onValueChangeFinished() },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp),
        ) {
            val cy = size.height / 2f
            val startX = thumbRadiusPx
            val endX = (size.width - thumbRadiusPx).coerceAtLeast(startX + 1f)
            val trackHeight = 4.dp.toPx()
            val thumbX = startX + (endX - startX) * animatedFraction

            // Base slim track
            drawLine(
                color = trackColor,
                start = Offset(startX, cy),
                end = Offset(endX, cy),
                strokeWidth = trackHeight,
                cap = StrokeCap.Round,
            )

            // Vertical tick notches at 0%, 50%, 100% (iOS Settings signature look)
            val tickHalf = 5.5.dp.toPx()
            for (t in listOf(0f, 0.5f, 1f)) {
                val tx = startX + (endX - startX) * t
                val isFilled = tx <= thumbX
                drawLine(
                    color = if (isFilled) accentColor.copy(alpha = 0.75f) else tickColor,
                    start = Offset(tx, cy - tickHalf),
                    end = Offset(tx, cy + tickHalf),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            // Active filled track segment
            if (thumbX > startX + 1f) {
                drawLine(
                    color = accentColor,
                    start = Offset(startX, cy),
                    end = Offset(thumbX, cy),
                    strokeWidth = trackHeight,
                    cap = StrokeCap.Round,
                )
            }

            // Soft ambient shadow under circular thumb
            drawCircle(
                color = Color.Black.copy(alpha = if (colors.isLightSurface) 0.16f else 0.36f),
                radius = thumbRadiusPx + 1.5.dp.toPx(),
                center = Offset(thumbX, cy + 1.5.dp.toPx()),
            )
            // Crisp iOS circular white thumb
            drawCircle(
                color = Color.White,
                radius = thumbRadiusPx,
                center = Offset(thumbX, cy),
            )
            // Hairline border on thumb for light surfaces
            if (colors.isLightSurface) {
                drawCircle(
                    color = Color.Black.copy(alpha = 0.08f),
                    radius = thumbRadiusPx,
                    center = Offset(thumbX, cy),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 0.8.dp.toPx()),
                )
            }
        }
    }
}

private fun NoiseControlMode.iconVector(): ImageVector = when (this) {
    NoiseControlMode.OFF -> Icons.Rounded.NoiseControlOff
    NoiseControlMode.ANC -> Icons.Rounded.NoiseAware
    NoiseControlMode.TRANSPARENCY -> Icons.Rounded.Hearing
    NoiseControlMode.ADAPTIVE -> Icons.Rounded.AutoAwesome
}

@Composable
private fun ExtraCapabilitiesSection(
    uiState: AirPodsUiState,
    onSendSetting: (AapCommand) -> Unit,
) {
    val colors = MiuixTheme.colorScheme

    Column {
        SmallTitle(text = "耳机功能与增强")
        Card(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = MiuixMetrics.CardRadius,
        ) {
            var hasPrev = false

            uiState.earDetectionEnabled?.let { enabled ->
                SwitchPreference(
                    title = "自动入耳检测",
                    summary = "摘下耳机时向系统上报离开耳道状态",
                    checked = enabled,
                    onCheckedChange = { onSendSetting(AapCommand.SetEarDetectionEnabled(it)) },
                )
                hasPrev = true
            }

            uiState.oneBudAncEnabled?.let { enabled ->
                if (hasPrev) HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                SwitchPreference(
                    title = "单只 AirPod 使用降噪",
                    summary = "仅佩戴一只耳机时仍允许开启主动降噪",
                    checked = enabled,
                    onCheckedChange = { onSendSetting(AapCommand.SetOneBudAnc(it)) },
                )
                hasPrev = true
            }

            uiState.conversationDetectEnabled?.let { enabled ->
                if (hasPrev) HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                SwitchPreference(
                    title = "对话感知",
                    summary = "检测到开口说话时自动切换并降低人声干扰",
                    checked = enabled,
                    onCheckedChange = { onSendSetting(AapCommand.SetConversationDetect(it)) },
                )
                hasPrev = true
            }

            uiState.personalizedVolumeEnabled?.let { enabled ->
                if (hasPrev) HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                SwitchPreference(
                    title = "个性化音量",
                    summary = "根据环境噪声自动调整媒体音量偏好",
                    checked = enabled,
                    onCheckedChange = { onSendSetting(AapCommand.SetPersonalizedVolume(it)) },
                )
                hasPrev = true
            }

            if (uiState.capabilities.allowOffOptionKnown) {
                if (hasPrev) HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                SwitchPreference(
                    title = "允许切换至“关闭”模式",
                    summary = "允许在降噪面板中关闭降噪与通透",
                    checked = uiState.capabilities.allowOffEnabled,
                    onCheckedChange = { onSendSetting(AapCommand.SetAllowOffOption(it)) },
                )
                hasPrev = true
            }
        }
    }
}

@Composable
private fun MetadataSection(meta: DeviceMetadata) {
    val colors = MiuixTheme.colorScheme
    val entries = buildList {
        if (meta.modelNumber.isNotBlank()) add("型号标识" to meta.modelNumber)
        if (meta.firmwareVersion.isNotBlank()) add("固件版本" to meta.firmwareVersion)
        if (meta.serialNumber.isNotBlank()) add("序列号" to meta.serialNumber)
        meta.leftEarbudSerial?.let { add("左耳序列号" to it) }
        meta.rightEarbudSerial?.let { add("右耳序列号" to it) }
    }
    if (entries.isEmpty()) return

    Column {
        SmallTitle(text = "硬件信息 (AAP 0x001D)")
        Card(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = MiuixMetrics.CardRadius,
        ) {
            entries.forEachIndexed { index, (label, value) ->
                if (index > 0) {
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
                BasicComponent(
                    title = label,
                    endActions = {
                        Text(
                            text = value,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurfaceSecondary,
                        )
                    },
                )
            }
        }
    }
}
