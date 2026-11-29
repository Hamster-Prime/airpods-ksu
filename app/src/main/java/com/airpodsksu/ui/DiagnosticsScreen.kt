package com.airpodsksu.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airpodsksu.bluetooth.AirPodsUiState
import com.airpodsksu.protocol.aap.ProtocolLogEntry
import com.airpodsksu.protocol.ble.BleLidState
import com.airpodsksu.ui.components.MiuixStatusPill
import com.airpodsksu.ui.theme.MiuixMetrics
import com.airpodsksu.ui.theme.MiuixMotion
import com.airpodsksu.ui.theme.accentBlue
import com.airpodsksu.ui.theme.accentPurple
import com.airpodsksu.ui.theme.accentTeal
import com.airpodsksu.ui.theme.batteryCritical
import com.airpodsksu.ui.theme.batteryHealthy
import com.airpodsksu.ui.theme.onSuccessContainer
import com.airpodsksu.ui.theme.onWarningContainer
import com.airpodsksu.ui.theme.successContainer
import com.airpodsksu.ui.theme.warningContainer
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val logFilters = listOf("全部", "RX", "TX", "BLE", "SYS")

@Composable
fun DiagnosticsScreen(
    uiState: AirPodsUiState,
    logs: List<ProtocolLogEntry>,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
) {
    val colors = MiuixTheme.colorScheme
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.CHINA) }
    var selectedFilter by remember { mutableIntStateOf(0) }

    val filteredLogs = remember(logs, selectedFilter) {
        when (selectedFilter) {
            1 -> logs.filter { it.direction == "RX" }
            2 -> logs.filter { it.direction == "TX" }
            3 -> logs.filter { it.direction == "BLE" }
            4 -> logs.filter { it.direction == "SYS" || it.direction == "ERR" }
            else -> logs
        }
    }

    val lidLabel = when (uiState.lidState) {
        BleLidState.OPEN -> "开盖"
        BleLidState.CLOSED -> "合盖"
        BleLidState.NOT_IN_CASE -> "耳机不在盒内"
        BleLidState.UNKNOWN -> "未知"
    }
    val modesSummary = uiState.capabilities.availableNoiseControlModes
        .joinToString(" · ") { it.labelZh }
        .ifEmpty { "无" }
    val evidence = uiState.capabilities.evidence.toList()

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
        item(key = "capability_summary") {
            Column {
                SmallTitle(text = "动态能力探测依据")
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = MiuixMetrics.CardRadius,
                ) {
                    BasicComponent(
                        title = "可用噪声模式",
                        summary = modesSummary,
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    BasicComponent(
                        title = "盒盖状态",
                        endActions = {
                            MiuixStatusPill(
                                text = lidLabel,
                                containerColor = colors.secondaryContainer,
                                contentColor = colors.onSecondaryContainer,
                            )
                        },
                    )
                    uiState.negotiatedFeaturesHex?.let { hex ->
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        BasicComponent(
                            title = "ConnectResponse Features",
                            summary = hex,
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "协议报文证据（零型号硬编码）",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                        )
                        if (evidence.isEmpty()) {
                            Text(
                                text = "尚未收到任何能力报文，连接耳机后将在此展示每条协议依据。",
                                fontSize = 12.5.sp,
                                color = colors.onSurfaceSecondary,
                            )
                        } else {
                            evidence.forEach { item ->
                                Text(
                                    text = "• $item",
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

        item(key = "log_header") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SmallTitle(
                        text = "实时协议日志 (AAP / BLE)",
                        insideMargin = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    )
                    MiuixStatusPill(
                        text = "${filteredLogs.size} 条",
                        containerColor = colors.secondaryContainer,
                        contentColor = colors.onSurfaceSecondary,
                    )
                }
                TabRowWithContour(
                    tabs = logFilters,
                    selectedTabIndex = selectedFilter,
                    onTabSelected = { selectedFilter = it },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (filteredLogs.isEmpty()) {
            item(key = "empty_logs") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = MiuixMetrics.CardRadius,
                    insideMargin = PaddingValues(18.dp),
                ) {
                    Text(
                        text = "暂无符合条件的协议记录。授权并连接 AirPods 后可在此区分 BLE 扫描、音频连接和 AAP 握手；密钥和设备身份帧不会显示原始内容。",
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                        color = colors.onSurfaceSecondary,
                    )
                }
            }
        } else {
            itemsIndexed(
                items = filteredLogs,
                key = { idx, entry -> "${entry.timestampMs}_${entry.direction}_${entry.summary.hashCode()}_$idx" },
            ) { _, entry ->
                LogEntryCard(
                    entry = entry,
                    timeText = timeFormatter.format(Date(entry.timestampMs)),
                    modifier = Modifier.animateItem(
                        fadeInSpec = MiuixMotion.snappy(),
                        placementSpec = MiuixMotion.smooth(),
                        fadeOutSpec = MiuixMotion.snappy(),
                    ),
                )
            }
        }
    }
}

@Composable
private fun LogEntryCard(
    entry: ProtocolLogEntry,
    timeText: String,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val (badgeBg, badgeFg, dotColor) = when (entry.direction) {
        "RX" -> Triple(colors.successContainer, colors.onSuccessContainer, colors.batteryHealthy)
        "TX" -> Triple(colors.primaryContainer, colors.onPrimaryContainer, colors.accentBlue)
        "BLE" -> Triple(colors.secondaryContainer, colors.accentPurple, colors.accentPurple)
        "ERR" -> Triple(colors.errorContainer, colors.onErrorContainer, colors.batteryCritical)
        else -> Triple(colors.warningContainer, colors.onWarningContainer, colors.accentTeal)
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = MiuixMetrics.InnerRadius,
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MiuixStatusPill(
                    text = entry.direction,
                    containerColor = badgeBg,
                    contentColor = badgeFg,
                    dotColor = dotColor,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = entry.summary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = timeText,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = colors.onSurfaceSecondary,
                )
            }
            if (entry.hex.isNotBlank()) {
                Spacer(Modifier.height(1.dp))
                Text(
                    text = entry.hex,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = colors.onSurfaceSecondary,
                )
            }
        }
    }
}
