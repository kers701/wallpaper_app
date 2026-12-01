package com.kers.killove.jhsy.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.kers.killove.jhsy.domain.CardStyle
import com.kers.killove.jhsy.ui.screens.BlacklistScreen
import com.kers.killove.jhsy.ui.screens.GlassCard
import com.kers.killove.jhsy.ui.screens.HistoryScreen
import com.kers.killove.jhsy.ui.screens.HelpGuideScreen
import com.kers.killove.jhsy.ui.screens.CloudSyncScreen
import com.kers.killove.jhsy.ui.screens.DestinyScheduleScreen
import com.kers.killove.jhsy.ui.screens.HomeScreen
import com.kers.killove.jhsy.ui.screens.DestinyDreamScreen
import com.kers.killove.jhsy.ui.screens.LocationAvoidListScreen
import com.kers.killove.jhsy.ui.screens.LocationAvoidScreen
import com.kers.killove.jhsy.ui.screens.BlacklistSelectedScreen
import com.kers.killove.jhsy.ui.screens.OverviewScreen
import com.kers.killove.jhsy.ui.screens.PermissionOnboardingScreen
import com.kers.killove.jhsy.ui.screens.SettingsScreen
import com.kers.killove.jhsy.ui.screens.ProcessesScreen
import com.kers.killove.jhsy.ui.screens.ProxyNodesScreen
import com.kers.killove.jhsy.ui.screens.RunLogScreen
import com.kers.killove.jhsy.ui.screens.AiProvidersScreen
import com.kers.killove.jhsy.ui.screens.AiModelGroupScreen
import com.kers.killove.jhsy.ui.screens.AiProjectGroupsScreen
import com.kers.killove.jhsy.ui.screens.DiagnosticsScreen
import com.kers.killove.jhsy.ui.screens.ApiKeysScreen
import com.kers.killove.jhsy.ui.screens.FallbackUrlsScreen

val LocalUiTextColor = compositionLocalOf { Color.White }
val LocalUiControlTextColor = compositionLocalOf { Color.White }
val LocalCardAlpha = compositionLocalOf { 0.28f }
val LocalCardStyle = compositionLocalOf { CardStyle.None }

@Composable
fun WallpapercAppRoot(vm: MainViewModel = viewModel()) {
    val onboardingDone by vm.onboardingDone.collectAsState()
    if (!onboardingDone) {
        PermissionOnboardingScreen(onFinished = { vm.finishOnboarding() })
        return
    }
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route ?: "core"
    val settings by vm.settings.collectAsState()
    val textColor = runCatching {
        if (settings.uiTextColorHex.isNotBlank()) {
            Color(android.graphics.Color.parseColor(settings.uiTextColorHex))
        } else {
            Color(settings.uiTextColor.argb)
        }
    }.getOrElse { Color(settings.uiTextColor.argb) }
    val controlTextColor = runCatching {
        if (settings.uiControlTextColorHex.isNotBlank()) {
            Color(android.graphics.Color.parseColor(settings.uiControlTextColorHex))
        } else {
            textColor
        }
    }.getOrElse { textColor }
    val cardAlpha = settings.uiCardAlpha
    val cardStyle = settings.cardStyle
    val minimal = settings.overviewMinimalMode

    var updateDialog by remember { mutableStateOf<com.kers.killove.jhsy.util.AppUpdateChecker.ReleaseInfo?>(null) }
    var updateChecked by remember { mutableStateOf(false) }
    var updateDownloading by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableFloatStateOf(0f) }
    var updateMsg by remember { mutableStateOf("") }
    val appContext = androidx.compose.ui.platform.LocalContext.current
    val appScope = rememberCoroutineScope()
    var statusPopup by remember { mutableStateOf<String?>(null) }

    // 手动检查：设置页「关于与更新」里的按钮会调用
    fun runManualUpdateCheck() {
        statusPopup = "正在检查更新…"
        appScope.launch {
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { com.kers.killove.jhsy.util.AppUpdateChecker.checkLatest() }.getOrNull()
            }
            when (result) {
                is com.kers.killove.jhsy.util.AppUpdateChecker.CheckResult.UpdateAvailable -> {
                    com.kers.killove.jhsy.util.AppUpdateChecker.markChecked(appContext)
                    statusPopup = null
                    updateDialog = result.info
                }
                is com.kers.killove.jhsy.util.AppUpdateChecker.CheckResult.UpToDate -> {
                    com.kers.killove.jhsy.util.AppUpdateChecker.markChecked(appContext)
                    statusPopup = "已是最新版本 ${result.latest}"
                }
                is com.kers.killove.jhsy.util.AppUpdateChecker.CheckResult.Failed ->
                    statusPopup = "检查更新失败：${result.message}"
                null -> statusPopup = "检查更新失败：网络异常"
            }
        }
    }

    LaunchedEffect(Unit) {
        if (updateChecked) return@LaunchedEffect
        updateChecked = true
        // 关闭了自动检查、或距上次检查不足 6 小时 → 不打扰
        if (!com.kers.killove.jhsy.util.AppUpdateChecker.shouldAutoCheck(appContext)) return@LaunchedEffect
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                when (val r = com.kers.killove.jhsy.util.AppUpdateChecker.checkLatest()) {
                    is com.kers.killove.jhsy.util.AppUpdateChecker.CheckResult.UpdateAvailable -> {
                        com.kers.killove.jhsy.util.AppUpdateChecker.markChecked(appContext)
                        // 用户点过「忽略此版」就不再弹
                        if (r.info.tag != com.kers.killove.jhsy.util.AppUpdateChecker.ignoredTag(appContext)) {
                            updateDialog = r.info
                        }
                    }
                    is com.kers.killove.jhsy.util.AppUpdateChecker.CheckResult.UpToDate -> {
                        com.kers.killove.jhsy.util.AppUpdateChecker.markChecked(appContext)
                    }
                    else -> Unit
                }
            }
        }
    }

    // 仅用户点击/改配置触发的 statusAlert 才弹窗
    LaunchedEffect(Unit) {
        vm.statusAlert.collect { msg: String ->
            if (msg.isNotBlank()) statusPopup = msg
        }
    }

    updateDialog?.let { info ->
        val sizeMb = if (info.apkSize > 0)
            String.format("%.1f MB", info.apkSize / (1024.0 * 1024.0))
        else "未知大小"
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {
                if (!updateDownloading) updateDialog = null
            },
            title = {
                androidx.compose.material3.Text(
                    "发现新版本 ${info.tag}",
                    color = textColor
                )
            },
            text = {
                androidx.compose.foundation.layout.Column(
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                ) {
                    androidx.compose.material3.Text(
                        listOf(info.name, info.versionName, "大小 $sizeMb", info.body.take(280))
                            .filter { it.isNotBlank() }
                            .joinToString("\n"),
                        color = textColor.copy(alpha = 0.92f)
                    )
                    if (updateDownloading) {
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { updateProgress },
                            modifier = Modifier.fillMaxWidth()
                        )
                        androidx.compose.material3.Text(
                            if (updateMsg.isNotBlank()) updateMsg
                            else "下载中 ${(updateProgress * 100).toInt()}%",
                            color = textColor.copy(alpha = 0.9f)
                        )
                    } else if (updateMsg.isNotBlank()) {
                        androidx.compose.material3.Text(
                            updateMsg,
                            color = textColor.copy(alpha = 0.9f)
                        )
                    }
                }
            },
            confirmButton = {
                com.kers.killove.jhsy.ui.screens.ThemeOutlinedButton(
                    onClick = {
                        if (updateDownloading) return@ThemeOutlinedButton
                        val ctx = appContext
                        if (!com.kers.killove.jhsy.util.AppUpdateChecker.canInstallPackages(ctx)) {
                            updateMsg = "需要允许安装未知应用，已打开系统设置"
                            com.kers.killove.jhsy.util.AppUpdateChecker.openInstallPermissionSettings(ctx)
                            return@ThemeOutlinedButton
                        }
                        updateDownloading = true
                        updateProgress = 0f
                        updateMsg = "正在下载…"
                        appScope.launch {
                            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                com.kers.killove.jhsy.util.AppUpdateChecker.downloadApk(ctx, info) { p ->
                                    updateProgress = p
                                }
                            }
                            updateDownloading = false
                            when (result) {
                                is com.kers.killove.jhsy.util.AppUpdateChecker.DownloadResult.Ok -> {
                                    updateMsg = "下载完成，正在调起安装…"
                                    val ok = com.kers.killove.jhsy.util.AppUpdateChecker.installApk(ctx, result.file)
                                    if (!ok) {
                                        updateMsg = "无法调起安装，可打开发布页手动下载"
                                    } else {
                                        updateDialog = null
                                    }
                                }
                                is com.kers.killove.jhsy.util.AppUpdateChecker.DownloadResult.Failed -> {
                                    updateMsg = "下载失败：${result.message}"
                                }
                            }
                        }
                    },
                    enabled = !updateDownloading
                ) { androidx.compose.material3.Text(if (updateDownloading) "下载中…" else "下载并安装", color = textColor) }
            },
            dismissButton = {
                androidx.compose.foundation.layout.Row(
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                ) {
                    com.kers.killove.jhsy.ui.screens.ThemeOutlinedButton(
                        onClick = {
                            com.kers.killove.jhsy.util.AppUpdateChecker.openReleasePage(appContext, info.htmlUrl)
                        },
                        enabled = !updateDownloading
                    ) { androidx.compose.material3.Text("浏览器", color = textColor) }
                    com.kers.killove.jhsy.ui.screens.ThemeOutlinedButton(
                        onClick = {
                            if (!updateDownloading) {
                                com.kers.killove.jhsy.util.AppUpdateChecker.setIgnoredTag(appContext, info.tag)
                                updateDialog = null
                            }
                        },
                        enabled = !updateDownloading
                    ) { androidx.compose.material3.Text("忽略此版", color = textColor) }
                    com.kers.killove.jhsy.ui.screens.ThemeOutlinedButton(
                        onClick = { if (!updateDownloading) updateDialog = null },
                        enabled = !updateDownloading
                    ) { androidx.compose.material3.Text("稍后", color = textColor) }
                }
            },
            containerColor = androidx.compose.ui.graphics.Color.Black.copy(
                alpha = (0.55f + cardAlpha * 0.35f).coerceIn(0.45f, 0.88f)
            ),
            titleContentColor = textColor,
            textContentColor = textColor
        )
    }

    statusPopup?.let { msg ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { statusPopup = null },
            title = {
                androidx.compose.material3.Text(
                    "状态更新",
                    color = textColor
                )
            },
            text = {
                androidx.compose.material3.Text(
                    msg,
                    color = textColor.copy(alpha = 0.92f)
                )
            },
            confirmButton = {
                com.kers.killove.jhsy.ui.screens.ThemeOutlinedButton(
                    onClick = { statusPopup = null }
                ) {
                    androidx.compose.material3.Text("知道了")
                }
            },
            containerColor = androidx.compose.ui.graphics.Color.Black.copy(
                alpha = (0.55f + cardAlpha * 0.35f).coerceIn(0.45f, 0.88f)
            ),
            titleContentColor = textColor,
            textContentColor = textColor
        )
    }

    LaunchedEffect(minimal) {
        if (minimal && route != "overview") {
            nav.navigate("overview") {
                popUpTo(0) { inclusive = false }
                launchSingleTop = true
            }
        }
    }

    CompositionLocalProvider(
        LocalUiTextColor provides textColor,
        LocalUiControlTextColor provides controlTextColor,
        LocalCardAlpha provides cardAlpha,
        LocalCardStyle provides cardStyle
    ) {
        WallpaperBackground(settings = settings, scrimAlpha = settings.uiScrimAlpha) {
            Scaffold(
                containerColor = Color.Transparent,
                contentColor = textColor,
                bottomBar = { }
            ) { padding ->
                Box(Modifier.fillMaxSize()) {
                    NavHost(
                        navController = nav,
                        startDestination = "core",
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(bottom = if (minimal || route !in listOf("core", "home", "overview", "settings")) 0.dp else 88.dp)
                    ) {
                        composable("core") {
                            HomeScreen(
                                vm,
                                onOpenHelp = { nav.navigate("help") },
                                onOpenHistory = { nav.navigate("history") },
                                onOpenDestinyDream = { nav.navigate("destiny_dream") },
                                onOpenRunLog = { nav.navigate("run_log") }
                            )
                        }
                        // 兼容旧路由 → 同一核心页
                        composable("overview") {
                            HomeScreen(
                                vm,
                                onOpenHelp = { nav.navigate("help") },
                                onOpenHistory = { nav.navigate("history") },
                                onOpenDestinyDream = { nav.navigate("destiny_dream") },
                                onOpenRunLog = { nav.navigate("run_log") }
                            )
                        }
                        composable("home") {
                            HomeScreen(
                                vm,
                                onOpenHelp = { nav.navigate("help") },
                                onOpenHistory = { nav.navigate("history") },
                                onOpenDestinyDream = { nav.navigate("destiny_dream") },
                                onOpenRunLog = { nav.navigate("run_log") }
                            )
                        }
                        composable("settings") {
                            SettingsScreen(
                                vm,
                                onOpenBlacklist = { nav.navigate("blacklist") },
                                onOpenLocationAvoid = { nav.navigate("location_avoid") },
                                onOpenProxyNodes = { nav.navigate("proxy_nodes") },
                                onOpenDestiny = { nav.navigate("destiny") },
                                onOpenCloudSync = { nav.navigate("cloud_sync") },
                                onOpenAiProviders = { nav.navigate("ai_providers") },
                                onOpenAiModels = { nav.navigate("ai_models") },
                                onOpenAiProjectGroups = { nav.navigate("ai_projects") },
                                onOpenDiagnostics = { nav.navigate("diagnostics") },
                                onOpenRunLog = { nav.navigate("run_log") },
                                onOpenApiKeys = { nav.navigate("api_keys") },
                                onOpenFallbackUrls = { nav.navigate("fallback_urls") },
                                onCheckUpdate = { runManualUpdateCheck() }
                            )
                        }
                        composable("history") { HistoryScreen(vm, onBack = { nav.popBackStack() }) }
                        composable("destiny_dream") {
                            DestinyDreamScreen(vm, onBack = { nav.popBackStack() })
                        }
                        composable("blacklist") {
                            BlacklistScreen(
                                vm,
                                onBack = { nav.popBackStack() },
                                onOpenSelected = { nav.navigate("blacklist_selected") }
                            )
                        }
                        composable("blacklist_selected") {
                            BlacklistSelectedScreen(vm, onBack = { nav.popBackStack() })
                        }
                        composable("location_avoid") {
                            LocationAvoidScreen(
                                vm,
                                onBack = { nav.popBackStack() },
                                onOpenList = { nav.navigate("location_avoid_list") }
                            )
                        }
                        composable("location_avoid_list") {
                            LocationAvoidListScreen(vm, onBack = { nav.popBackStack() })
                        }
                        composable("cloud_sync") {
                            CloudSyncScreen(vm, onBack = { nav.popBackStack() })
                        }
                        composable("help") {
                            HelpGuideScreen(onBack = { nav.popBackStack() })
                        }
                        composable("destiny") {
                            DestinyScheduleScreen(vm, onBack = { nav.popBackStack() })
                        }
                        composable("proxy_nodes") {
                            ProxyNodesScreen(vm, onBack = { nav.popBackStack() })
                        }
                        composable("ai_providers") {
                            AiProvidersScreen(
                                vm,
                                onBack = { nav.popBackStack() },
                                onOpenModelGroup = { nav.navigate("ai_models") }
                            )
                        }
                        composable("ai_models") {
                            AiModelGroupScreen(vm, onBack = { nav.popBackStack() })
                        }
                        composable("ai_projects") {
                            AiProjectGroupsScreen(vm, onBack = { nav.popBackStack() })
                        }
                        composable("diagnostics") {
                            DiagnosticsScreen(
                                vm,
                                onBack = { nav.popBackStack() },
                                onOpenSettings = { key ->
                                    vm.requestSettingsSection(key)
                                    if (!nav.popBackStack("settings", false)) nav.navigate("settings")
                                },
                                onOpenProcesses = { nav.navigate("processes") }
                            )
                        }
                        composable("processes") {
                            ProcessesScreen(onBack = { nav.popBackStack() })
                        }
                        composable("run_log") {
                            RunLogScreen(onBack = { nav.popBackStack() })
                        }
                        composable("api_keys") {
                            ApiKeysScreen(vm, onBack = { nav.popBackStack() })
                        }
                        composable("fallback_urls") {
                            FallbackUrlsScreen(vm, onBack = { nav.popBackStack() })
                        }
                    }

                    // 悬浮底栏：GlassCard 追随主题美化
                    if (!minimal && route in listOf("core", "home", "overview", "settings")) {
                        Box(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                                .fillMaxWidth()
                        ) {
                            GlassCard {
                                NavigationBar(
                                    containerColor = Color.Transparent,
                                    contentColor = textColor,
                                    tonalElevation = 0.dp
                                ) {
                                    val colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = textColor,
                                        selectedTextColor = textColor,
                                        unselectedIconColor = textColor.copy(alpha = 0.55f),
                                        unselectedTextColor = textColor.copy(alpha = 0.55f),
                                        indicatorColor = textColor.copy(alpha = 0.18f)
                                    )
                                    NavigationBarItem(
                                        selected = route == "core" || route == "home" || route == "overview",
                                        onClick = { nav.navigate("core") { launchSingleTop = true } },
                                        icon = { Icon(Icons.Default.Home, contentDescription = null) },
                                        label = { Text("核心") },
                                        colors = colors
                                    )
                                    NavigationBarItem(
                                        selected = route == "settings",
                                        onClick = { nav.navigate("settings") { launchSingleTop = true } },
                                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                        label = { Text("配置") },
                                        colors = colors
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
