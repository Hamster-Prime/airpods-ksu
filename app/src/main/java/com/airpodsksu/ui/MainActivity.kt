package com.airpodsksu.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.airpodsksu.AirPodsApp
import com.airpodsksu.ksu.KsuBridge
import com.airpodsksu.ksu.KsuEnvironmentStatus
import com.airpodsksu.service.AirPodsForegroundService
import com.airpodsksu.ui.theme.AirPodsKsuTheme
import com.airpodsksu.ui.theme.MiuixMetrics
import com.airpodsksu.ui.theme.MiuixMotion
import com.airpodsksu.ui.theme.onWarningContainer
import com.airpodsksu.ui.theme.warningContainer
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as AirPodsApp

        setContent {
            val darkTheme = isSystemInDarkTheme()
            val view = LocalView.current
            SideEffect {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                    ) { darkTheme },
                    navigationBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                    ) { darkTheme },
                )
                val window = (view.context as? Activity)?.window
                if (window != null) {
                    WindowCompat.getInsetsController(window, view).apply {
                        isAppearanceLightStatusBars = !darkTheme
                        isAppearanceLightNavigationBars = !darkTheme
                    }
                }
            }

            AirPodsKsuTheme {
                MainRootScreen(
                    app = app,
                    onOpenOverlaySettings = {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName"),
                        )
                        runCatching { startActivity(intent) }.onFailure {
                            android.widget.Toast.makeText(
                                this,
                                "请在系统设置中手动允许悬浮窗",
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                        }
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AirPodsForegroundService.ensureRunning(this)
    }
}

@Composable
private fun MainRootScreen(
    app: AirPodsApp,
    onOpenOverlaySettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val colors = MiuixTheme.colorScheme

    val uiState by app.coordinator.uiState.collectAsState()
    val prefs by app.preferences.state.collectAsState()
    val logs by app.coordinator.protocolLogs.collectAsState()
    val startIssue by AirPodsForegroundService.startIssue.collectAsState()

    var didAskPermissions by rememberSaveable { mutableStateOf(false) }
    var ksuStatus by remember { mutableStateOf(KsuEnvironmentStatus()) }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 3 })
    val homeScrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    val settingsScrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    val diagScrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())

    val activeScrollBehavior = when (pagerState.currentPage) {
        0 -> homeScrollBehavior
        1 -> settingsScrollBehavior
        else -> diagScrollBehavior
    }

    val requiredPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        AirPodsForegroundService.ensureRunning(context)
        scope.launch {
            ksuStatus = KsuBridge.inspect(context)
        }
    }

    LaunchedEffect(Unit) {
        ksuStatus = KsuBridge.inspect(context)
        if (!didAskPermissions &&
            !com.airpodsksu.ksu.ModuleRuntimeGuard.isDisabledByKernelSu(context) &&
            (!ksuStatus.hasBluetoothConnect || !ksuStatus.hasBluetoothScan)
        ) {
            didAskPermissions = true
            permissionLauncher.launch(requiredPermissions)
        }
    }

    LaunchedEffect(pagerState.currentPage) {
        if (pagerState.currentPage == 1) {
            ksuStatus = KsuBridge.inspect(context)
        }
    }

    LaunchedEffect(Unit) {
        app.coordinator.toastMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val pageTitle = when (pagerState.currentPage) {
        0 -> "AirPods 助手"
        1 -> "设置"
        else -> "协议诊断"
    }
    val pageSubtitle = when (pagerState.currentPage) {
        0 -> uiState.deviceName ?: if (uiState.bluetoothEnabled) "等待连接" else "蓝牙已关闭"
        1 -> "弹窗、通知与 KernelSU 环境"
        else -> "实时 AAP / BLE 报文与能力探测"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = pageTitle,
                largeTitle = pageTitle,
                subtitle = pageSubtitle,
                scrollBehavior = activeScrollBehavior,
                actions = {
                    AnimatedContent(
                        targetState = Triple(
                            pagerState.currentPage,
                            uiState.isConnected || uiState.hasAnyBattery,
                            prefs.popupEnabled,
                        ),
                        transitionSpec = {
                            fadeIn(MiuixMotion.snappy()) togetherWith fadeOut(MiuixMotion.snappy())
                        },
                        label = "topbar_actions",
                    ) { (page, hasDevice, popupOn) ->
                        if (page == 0 && hasDevice && popupOn) {
                            IconButton(
                                onClick = { app.coordinator.requestPopupManually() },
                                modifier = Modifier.padding(end = 6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Bluetooth,
                                    contentDescription = "显示连接弹窗",
                                    tint = colors.onSurface,
                                )
                            }
                        } else if (page == 1) {
                            IconButton(
                                onClick = {
                                    scope.launch { ksuStatus = KsuBridge.inspect(context) }
                                },
                                modifier = Modifier.padding(end = 6.dp),
                            ) {
                                Icon(
                                    imageVector = MiuixIcons.Refresh,
                                    contentDescription = "刷新环境状态",
                                    tint = colors.onSurface,
                                )
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = {
            SnackbarHost(state = snackbarHostState)
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = pagerState.currentPage == 0,
                    onClick = {
                        scope.launch {
                            pagerState.animateScrollToPage(0, animationSpec = MiuixMotion.smooth())
                        }
                    },
                    icon = Icons.Rounded.Headphones,
                    label = "设备",
                )
                NavigationBarItem(
                    selected = pagerState.currentPage == 1,
                    onClick = {
                        scope.launch {
                            pagerState.animateScrollToPage(1, animationSpec = MiuixMotion.smooth())
                        }
                    },
                    icon = Icons.Rounded.Settings,
                    label = "设置",
                )
                NavigationBarItem(
                    selected = pagerState.currentPage == 2,
                    onClick = {
                        scope.launch {
                            pagerState.animateScrollToPage(2, animationSpec = MiuixMotion.smooth())
                        }
                    },
                    icon = Icons.Rounded.BugReport,
                    label = "诊断",
                )
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 2,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                when (page) {
                    0 -> HomeScreen(
                        uiState = uiState,
                        prefs = prefs,
                        startIssue = startIssue,
                        contentPadding = innerPadding,
                        scrollBehavior = homeScrollBehavior,
                        onSelectNoiseControl = { app.coordinator.switchNoiseControl(it) },
                        onSendSetting = { app.coordinator.sendSettingCommand(it) },
                        onPreviewPopup = { app.coordinator.requestPopupManually() },
                        onRetryAap = { app.coordinator.retryAapConnection() },
                        onOpenSettingsTab = {
                            scope.launch {
                                pagerState.animateScrollToPage(1, animationSpec = MiuixMotion.smooth())
                            }
                        },
                    )
                    1 -> SettingsScreen(
                        prefs = prefs,
                        ksuStatus = ksuStatus,
                        contentPadding = innerPadding,
                        scrollBehavior = settingsScrollBehavior,
                        onPopupEnabledChange = { app.preferences.setPopupEnabled(it) },
                        onBleLidPopupChange = { app.preferences.setBleLidPopupEnabled(it) },
                        onAutoDismissSecChange = { app.preferences.setPopupAutoDismissSec(it) },
                        onOngoingNotifChange = { app.preferences.setOngoingNotificationEnabled(it) },
                        onRequestOverlayPermission = onOpenOverlaySettings,
                        onRequestRuntimePermissions = { permissionLauncher.launch(requiredPermissions) },
                        onRefreshKsu = {
                            scope.launch { ksuStatus = KsuBridge.inspect(context) }
                        },
                    )
                    else -> DiagnosticsScreen(
                        uiState = uiState,
                        logs = logs,
                        contentPadding = innerPadding,
                        scrollBehavior = diagScrollBehavior,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ServiceIssueBanner(
    issue: String?,
    onOpenSettings: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    AnimatedVisibility(
        visible = !issue.isNullOrBlank(),
        enter = fadeIn(MiuixMotion.snappy()) + expandVertically(MiuixMotion.smooth()),
        exit = fadeOut(MiuixMotion.snappy()) + shrinkVertically(MiuixMotion.smooth()),
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = MiuixMetrics.CardRadius,
            colors = CardDefaults.defaultColors(color = colors.warningContainer),
            pressFeedbackType = PressFeedbackType.Sink,
            onClick = onOpenSettings,
            insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = colors.onWarningContainer,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = issue.orEmpty(),
                    color = colors.onWarningContainer,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
