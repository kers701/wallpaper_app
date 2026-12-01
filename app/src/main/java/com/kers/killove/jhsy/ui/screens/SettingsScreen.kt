package com.kers.killove.jhsy.ui.screens

import android.content.Intent
import androidx.fragment.app.FragmentActivity
import com.kers.killove.jhsy.util.BiometricUnlock
import com.kers.killove.jhsy.util.RunLog
import com.kers.killove.jhsy.util.SafPaths
import com.kers.killove.jhsy.util.TranslationQuota
import com.kers.killove.jhsy.util.TranslationTrace
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import kotlinx.coroutines.launch
import com.kers.killove.jhsy.ui.LocalUiTextColor
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.kers.killove.jhsy.data.prefs.SettingsRepository
import com.kers.killove.jhsy.domain.BgMode
import com.kers.killove.jhsy.domain.CategoryMode
import com.kers.killove.jhsy.domain.SearchSorting
import com.kers.killove.jhsy.domain.Purity
import com.kers.killove.jhsy.domain.ResolutionMode
import com.kers.killove.jhsy.domain.UiTextColor
import com.kers.killove.jhsy.domain.TranslateProvider
import com.kers.killove.jhsy.domain.aiModelConfigured
import com.kers.killove.jhsy.domain.WallpaperFitMode
import com.kers.killove.jhsy.domain.CacheRetention
import com.kers.killove.jhsy.domain.OrientationFilter
import com.kers.killove.jhsy.domain.WallpaperTarget
import com.kers.killove.jhsy.domain.CardStyle
import com.kers.killove.jhsy.domain.ProxyType
import com.kers.killove.jhsy.domain.ProxySelectMode
import com.kers.killove.jhsy.ui.LocalUiTextColor
import com.kers.killove.jhsy.util.BatteryHelper
import com.kers.killove.jhsy.util.SuperServiceController
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import android.graphics.Color as AndroidColor
import com.kers.killove.jhsy.BuildConfig
import com.kers.killove.jhsy.util.AppUpdateChecker
import com.kers.killove.jhsy.util.ProcessBridgePrefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.kers.killove.jhsy.ui.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    vm: MainViewModel,
    onOpenBlacklist: () -> Unit = {},
    onOpenLocationAvoid: () -> Unit = {},
    onOpenProxyNodes: () -> Unit = {},
    onOpenDestiny: () -> Unit = {},
    onOpenCloudSync: () -> Unit = {},
    onOpenAiProviders: () -> Unit = {},
    onOpenAiModels: () -> Unit = {},
    onOpenAiProjectGroups: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onOpenRunLog: () -> Unit = {},
    onOpenApiKeys: () -> Unit = {},
    onOpenFallbackUrls: () -> Unit = {},
    onCheckUpdate: () -> Unit = {}
) {
    var cacheConfirm by remember { mutableStateOf<String?>(null) }
    var showPinDialog by remember { mutableStateOf(false) }
    var showWallhavenApiSetup by remember { mutableStateOf(false) }
    var pinTempInput by remember { mutableStateOf("") }
    var settingsSearch by remember { mutableStateOf("") }
    var showSettingsSearch by remember { mutableStateOf(false) }
    val settingsScroll = rememberScrollState()
    val sectionOffsets = remember { mutableStateMapOf<String, Int>() }
    val settingsScope = rememberCoroutineScope()
    val createDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) vm.backupConfigToUri(uri)
    }
    val openDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.restoreConfigFromUri(uri)
    }
    // 必须在 composable 顶层注册，不能放进 if (hasRoot) / if (proxyOn)
    val pickSuperBinLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importSuperProxyBin(uri)
    }
    val pickSuperCfgLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importSuperProxyConfig(uri)
    }

    val settings by vm.settings.collectAsState()
    val dumpHijack = settings.brainDumpMode
    val superProxyStatus by vm.status.collectAsState()
    val hasRoot = remember { com.kers.killove.jhsy.util.RootKeepAlive.hasRoot() }
    val context = LocalContext.current
    val textColor = LocalUiTextColor.current
    val unlocked by vm.unlocked.collectAsState()
    val pinMessage by vm.pinMessage.collectAsState()
    val keysVisible = vm.keysVisible(settings)

    var interval by remember(settings.intervalMinutes) {
        mutableFloatStateOf(settings.intervalMinutes.toFloat())
    }
    var cacheRetention by remember(settings.cacheRetention) {
        mutableStateOf(settings.cacheRetention)
    }
    var purity by remember(settings.purity) { mutableStateOf(settings.purity) }
    var purityFilterOn by remember(settings.purityFilterEnabled) { mutableStateOf(settings.purityFilterEnabled) }
    var puritySfw by remember(settings.purity) { mutableStateOf(settings.purity.sfw) }
    var puritySketchy by remember(settings.purity) { mutableStateOf(settings.purity.sketchy) }
    var purityNsfw by remember(settings.purity) { mutableStateOf(settings.purity.nsfw) }
    var category by remember(settings.categoryMode) { mutableStateOf(settings.categoryMode) }
    var sorting by remember(settings.sorting) { mutableStateOf(settings.sorting) }
    var target by remember(settings.target) { mutableStateOf(settings.target) }
    var resMode by remember(settings.resolutionMode) { mutableStateOf(settings.resolutionMode) }
    var fgs by remember(settings.useForegroundService) { mutableStateOf(settings.useForegroundService) }
    var skipOff by remember(settings.skipWhenScreenOff) { mutableStateOf(settings.skipWhenScreenOff) }
    var orientFilter by remember(settings.orientationFilter) { mutableStateOf(settings.orientationFilter) }
    var aspectRatioOn by remember(settings.aspectRatioFilterEnabled) {
        mutableStateOf(settings.aspectRatioFilterEnabled)
    }
    var aspectRatioMinText by remember(settings.aspectRatioMin) {
        mutableStateOf(if (settings.aspectRatioMin > 0f) settings.aspectRatioMin.toString() else "")
    }
    var aspectRatioMaxText by remember(settings.aspectRatioMax) {
        mutableStateOf(if (settings.aspectRatioMax > 0f) settings.aspectRatioMax.toString() else "")
    }
    var fitMode by remember(settings.fitMode) { mutableStateOf(settings.fitMode) }
    var isolate by remember(settings.isolateHomeLock) { mutableStateOf(settings.isolateHomeLock) }
    var showWallpaperPreview by remember(settings.showWallpaperPreview) { mutableStateOf(settings.showWallpaperPreview) }
    var powerSave by remember(settings.powerSaveEnabled) { mutableStateOf(settings.powerSaveEnabled) }
    var dataSaver by remember(settings.dataSaverEnabled) { mutableStateOf(settings.dataSaverEnabled) }
    var superSvc by remember(settings.superServiceEnabled) { mutableStateOf(settings.superServiceEnabled) }
    var restoreJson by remember { mutableStateOf("") }
    var remoteConfigUrl by remember { mutableStateOf("") }
    var showRemoteConfig by remember { mutableStateOf(false) }
    var showRestoreField by remember { mutableStateOf(false) }
    // 配置页各板块折叠：默认只显示标题
    // 手风琴：同时只展开一个区块
    var openSection by remember { mutableStateOf("") }
    fun toggleSection(id: String) {
        openSection = if (openSection == id) "" else id
    }
    fun jumpToSection(key: String) {
        openSection = key
        showSettingsSearch = false
        settingsScope.launch {
            kotlinx.coroutines.delay(80)
            settingsScroll.animateScrollTo((sectionOffsets[key] ?: 0).coerceAtLeast(0))
        }
    }

    // 从「检测与修复」点「去修复」跳回来：展开并滚动到对应分区
    val pendingJumpSection by vm.settingsJumpSection.collectAsState()
    LaunchedEffect(pendingJumpSection) {
        val key = pendingJumpSection ?: return@LaunchedEffect
        vm.consumeSettingsJumpSection()
        openSection = key
        showSettingsSearch = false
        repeat(10) {
            kotlinx.coroutines.delay(80)
            val y = sectionOffsets[key]
            if (y != null) {
                settingsScroll.animateScrollTo(y.coerceAtLeast(0))
                return@LaunchedEffect
            }
        }
    }
    var powerTh by remember(settings.powerSaveBatteryThreshold) { mutableIntStateOf(settings.powerSaveBatteryThreshold) }
    var transProv by remember(settings.translateProvider) { mutableStateOf(settings.translateProvider) }
    var pastLife by remember(settings.pastLifeEnabled) { mutableStateOf(settings.pastLifeEnabled) }
    var pastLifeDeep by remember(settings.pastLifeDeepExplore) { mutableStateOf(settings.pastLifeDeepExplore) }
    var pastLifeSplit by remember(settings.pastLifeIsolateSplit) { mutableStateOf(settings.pastLifeIsolateSplit) }
    var aiOn by remember(settings.aiEnabled) { mutableStateOf(settings.aiEnabled) }
    var transAiMode by remember(settings.translateAiMode) { mutableStateOf(settings.translateAiMode) }
    var dualTrans by remember(settings.dualChannelTranslate) { mutableStateOf(settings.dualChannelTranslate) }
    var quotaUsed by remember(dualTrans, settings.modelTranslateDailyLimit) {
        mutableIntStateOf(TranslationQuota.usedToday())
    }
    var modelTransLimit by remember(settings.modelTranslateDailyLimit) {
        mutableStateOf(if (settings.modelTranslateDailyLimit > 0) settings.modelTranslateDailyLimit.toString() else "")
    }
    var transAiKey by remember(settings.translateAiApiKey, keysVisible) {
        mutableStateOf(if (keysVisible) settings.translateAiApiKey else "")
    }
    var transAiBase by remember(settings.translateAiBaseUrl) {
        mutableStateOf(settings.translateAiBaseUrl.ifBlank { "https://api.openai.com/v1" })
    }
    var transAiModel by remember(settings.translateAiModel) {
        mutableStateOf(settings.translateAiModel.ifBlank { "gpt-4o-mini" })
    }
    var transKey by remember(settings.translateApiKey, keysVisible) {
        mutableStateOf(if (keysVisible) settings.translateApiKey else "")
    }
    var transSecret by remember(settings.translateSecret, keysVisible) {
        mutableStateOf(if (keysVisible) settings.translateSecret else "")
    }
    var transRegion by remember(settings.translateRegion) { mutableStateOf(settings.translateRegion) }
    var scrim by remember(settings.uiScrimAlpha) { mutableFloatStateOf(settings.uiScrimAlpha) }
    var cardA by remember(settings.uiCardAlpha) { mutableFloatStateOf(settings.uiCardAlpha) }
    var textColorHsv by remember(settings.uiTextColorHex, settings.uiTextColor) {
        mutableStateOf(hsvFromHex(settings.uiTextColorHex.ifBlank { "#%08X".format(settings.uiTextColor.argb) }))
    }
    var controlTextColorHsv by remember(settings.uiControlTextColorHex, settings.uiTextColorHex) {
        mutableStateOf(
            hsvFromHex(
                settings.uiControlTextColorHex.ifBlank {
                    settings.uiTextColorHex.ifBlank { "#%08X".format(settings.uiTextColor.argb) }
                }
            )
        )
    }
    var colorPickerTarget by remember { mutableStateOf<String?>(null) }
    var minW by remember(settings.minWidth) { mutableStateOf(settings.minWidth.toString()) }
    var minH by remember(settings.minHeight) { mutableStateOf(settings.minHeight.toString()) }

    var keywordsZhText by remember(settings.keywordsChinese, keysVisible) {
        mutableStateOf(if (keysVisible) settings.keywordsChinese.joinToString("\n") else "••••")
    }
    var keywordsText by remember(settings.keywords, keysVisible) {
        mutableStateOf(if (keysVisible) settings.keywords.joinToString("\n") else "")
    }
    var keywordFiltersText by remember(settings.keywordFilters, keysVisible) {
        mutableStateOf(if (keysVisible) settings.keywordFilters.joinToString("\n") else "")
    }
    var keywordsUrl by remember(settings.keywordsRemoteUrl, keysVisible) {
        mutableStateOf(if (keysVisible) settings.keywordsRemoteUrl else "")
    }
    var useKeywords by remember(settings.useKeywords) { mutableStateOf(settings.useKeywords) }
    var jumpMode by remember(settings.jumpModeEnabled) { mutableStateOf(settings.jumpModeEnabled) }
    var naturalLaw by remember(settings.naturalLawEnabled) { mutableStateOf(settings.naturalLawEnabled) }
    var annihilMode by remember(settings.annihilationModeEnabled) { mutableStateOf(settings.annihilationModeEnabled) }
    var illusionMode by remember(settings.illusionModeEnabled) { mutableStateOf(settings.illusionModeEnabled) }

    var netFb by remember(settings.networkFallbackEnabled) {
        mutableStateOf(settings.networkFallbackEnabled)
    }
    var proxyOn by remember(settings.proxyEnabled) { mutableStateOf(settings.proxyEnabled) }
    var accelOn by remember(settings.accelModeEnabled) { mutableStateOf(settings.accelModeEnabled) }
    var accelPrivacy by remember(settings.accelPrivacyAccepted) { mutableStateOf(settings.accelPrivacyAccepted) }
    var accelNodesUrl by remember(settings.accelNodesRemoteUrl) { mutableStateOf(settings.accelNodesRemoteUrl) }
    var showAccelDialog by remember { mutableStateOf(false) }
    var accelCountdown by remember { mutableStateOf(10) }
    var proxyHost by remember(settings.proxyHost, keysVisible) {
        mutableStateOf(if (keysVisible) settings.proxyHost else "")
    }
    var proxyPort by remember(settings.proxyPort, keysVisible) {
        mutableStateOf(if (keysVisible) settings.proxyPort.let { if (it > 0) it.toString() else "" } else "")
    }
    var proxyUser by remember(settings.proxyUser, keysVisible) {
        mutableStateOf(if (keysVisible) settings.proxyUser else "")
    }
    var proxyPass by remember(settings.proxyPassword, keysVisible) {
        mutableStateOf(if (keysVisible) settings.proxyPassword else "")
    }
    var proxyType by remember(settings.proxyType) { mutableStateOf(settings.proxyType) }
    var proxySub by remember(settings.proxySubUrl, keysVisible) {
        mutableStateOf(if (keysVisible) settings.proxySubUrl else "")
    }
    var superProxyOn by remember(settings.superProxyEnabled) { mutableStateOf(settings.superProxyEnabled) }
    var superBin by remember(settings.superProxyBinPath, keysVisible) {
        mutableStateOf(if (keysVisible) settings.superProxyBinPath else "")
    }
    var superCfg by remember(settings.superProxyConfigPath, keysVisible) {
        mutableStateOf(if (keysVisible) settings.superProxyConfigPath else "")
    }
    var superSub by remember(settings.superProxySubUrl, keysVisible) {
        mutableStateOf(if (keysVisible) settings.superProxySubUrl else "")
    }
    var superArgs by remember(settings.superProxyArgs, keysVisible) {
        mutableStateOf(if (keysVisible) settings.superProxyArgs else "")
    }
    var superPort by remember(settings.superProxyLocalPort) {
        mutableStateOf(settings.superProxyLocalPort.toString())
    }
    var localFb by remember(settings.localFallbackEnabled) {
        mutableStateOf(settings.localFallbackEnabled)
    }
    var forceLocal by remember(settings.forceLocalMode) {
        mutableStateOf(settings.forceLocalMode)
    }
    var localDir by remember(settings.localFallbackDir) {
        mutableStateOf(settings.localFallbackDir)
    }
    var localDirUri by remember(settings.localFallbackDirUri) {
        mutableStateOf(settings.localFallbackDirUri)
    }
    var localDirMsg by remember { mutableStateOf<String?>(null) }
    var showDirChoice by remember { mutableStateOf(false) }

    // 「选择目录」：系统文件夹选择器 → 转成路径 + 持久化 SAF 读写授权（供「上传壁纸」写入）
    val pickLocalDirLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            val path = SafPaths.treeUriToPath(uri)
            if (path.isNullOrBlank()) {
                localDirMsg = "无法识别该目录的路径，请选择设备存储里的文件夹（如 Pictures）"
            } else {
                localDir = path
                localDirUri = uri.toString()
                vm.saveSettings(settings.copy(localFallbackDir = path, localFallbackDirUri = uri.toString()))
                localDirMsg = "已选择目录：$path"
            }
        }
    }
    // 「上传壁纸」：相册多选后复制到当前本地兜底目录
    val pickWallpapersLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) {
            localDirMsg = null
            vm.importLocalWallpaperUris(uris, localDir, localDirUri)
        }
    }
    var runLogOn by remember { mutableStateOf(RunLog.isLogEnabled(context)) }
    var runLogLevel by remember { mutableStateOf(RunLog.level(context)) }
    var runLogMaxText by remember { mutableStateOf(RunLog.maxLines(context).toString()) }
    var localFbCache by remember(settings.localFallbackUseCache) { mutableStateOf(settings.localFallbackUseCache) }
    var localFbSkip by remember(settings.localFallbackCacheSkipNewest) { mutableIntStateOf(settings.localFallbackCacheSkipNewest) }
    var locAvoid by remember(settings.locationAvoidEnabled) { mutableStateOf(settings.locationAvoidEnabled) }
    var amapKey by remember(settings.amapApiKey, keysVisible) { mutableStateOf(if (keysVisible) settings.amapApiKey else "") }
    var locFb by remember(settings.locationFallbackEnabled) { mutableStateOf(settings.locationFallbackEnabled) }
    var locExtreme by remember(settings.locationExtremeFallbackEnabled) { mutableStateOf(settings.locationExtremeFallbackEnabled) }
    var cardStyleOpt by remember(settings.cardStyle) { mutableStateOf(settings.cardStyle) }

    var bgApi by remember(settings.bgApiUrl) { mutableStateOf(settings.bgApiUrl) }
    var bgLocal by remember(settings.bgLocalPath) { mutableStateOf(settings.bgLocalPath) }
    var bgMode by remember(settings.bgMode) { mutableStateOf(settings.bgMode) }

    var pinInput by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }

    // 注意：这里原先是「离开设置页就 lockNow()」，会导致从「设置」进入「云同步」时
    // 刚解锁的状态立刻被清掉，云同步的令牌/仓库永远打不开。现在改为临时解锁 5 分钟后自动锁定。

    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部固定：左搜索 右保存（同款圆角描边，美化一致）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ThemeOutlinedButton(
                onClick = { showSettingsSearch = true },
                modifier = Modifier.weight(1f)
            ) { Text("搜索") }
            ThemeOutlinedButton(
                onClick = {
                                    val keys = settings.apiKeys
                                    val kws = if (keysVisible) SettingsRepository.splitLines(keywordsText) else settings.keywords
                                    val kwsZh = if (keysVisible) SettingsRepository.splitLines(keywordsZhText) else settings.keywordsChinese
                                    val kwFilters = if (keysVisible) SettingsRepository.splitLines(keywordFiltersText) else settings.keywordFilters
                                    val kwUrl = if (keysVisible) keywordsUrl.trim() else settings.keywordsRemoteUrl
                                    val fbUrl = settings.fallbackApiUrl
                                    vm.saveSettings(
                                        settings.copy(
                                            intervalMinutes = interval.toInt().coerceIn(5, 180),
                                            cacheRetention = cacheRetention,
                                            purity = if (purityFilterOn) {
                                                Purity.fromFlags(puritySfw, puritySketchy, purityNsfw) ?: purity
                                            } else purity,
                                            purityFilterEnabled = purityFilterOn,
                                            destinyEnabled = settings.destinyEnabled,
                                            destinyRulesJson = settings.destinyRulesJson,
                                            categoryMode = category,
                                            sorting = sorting,
                                            target = target,
                                            resolutionMode = resMode,
                                            useForegroundService = fgs,
                                            skipWhenScreenOff = skipOff,
                                            orientationFilter = orientFilter,
                                            aspectRatioMin = aspectRatioMinText.trim().toFloatOrNull()?.takeIf { it > 0f } ?: 0f,
                                            aspectRatioMax = aspectRatioMaxText.trim().toFloatOrNull()?.takeIf { it > 0f } ?: 0f,
                                            aspectRatioFilterEnabled = run {
                                                val lo = aspectRatioMinText.trim().toFloatOrNull()?.takeIf { it > 0f }
                                                val hi = aspectRatioMaxText.trim().toFloatOrNull()?.takeIf { it > 0f }
                                                val on = aspectRatioOn && (lo != null || hi != null)
                                                on
                                            },
                                            fitMode = fitMode,
                                            isolateHomeLock = isolate,
                                            showWallpaperPreview = showWallpaperPreview,
                                            powerSaveEnabled = powerSave,
                                            dataSaverEnabled = dataSaver,
                                            powerSaveBatteryThreshold = powerTh.coerceIn(5, 50),
                                            superServiceEnabled = superSvc,
                                            translateProvider = transProv,
                                            translateApiKey = if (keysVisible) transKey.trim() else settings.translateApiKey,
                                            aiEnabled = aiOn,
                                            translateAiMode = transAiMode,
                                            dualChannelTranslate = dualTrans,
                                            modelTranslateDailyLimit = modelTransLimit.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                                            pastLifeEnabled = pastLife,
                                            pastLifeDeepExplore = pastLifeDeep,
                                            pastLifeIsolateSplit = pastLifeSplit && isolate,
                                            translateAiApiKey = if (keysVisible) transAiKey.trim() else settings.translateAiApiKey,
                                            translateAiBaseUrl = transAiBase.trim().ifBlank { "https://api.openai.com/v1" },
                                            translateAiModel = transAiModel.trim().ifBlank { "gpt-4o-mini" },
                                            translateSecret = if (keysVisible) transSecret.trim() else settings.translateSecret,
                                            translateRegion = transRegion.trim().ifBlank { "global" },
                                            uiScrimAlpha = scrim,
                                            uiCardAlpha = cardA,
                                            uiTextColor = settings.uiTextColor,
                                            uiTextColorHex = hsvToHex(textColorHsv),
                                            uiControlTextColorHex = hsvToHex(controlTextColorHsv),
                                            cardStyle = cardStyleOpt,
                                            minWidth = minW.toIntOrNull() ?: settings.minWidth,
                                            minHeight = minH.toIntOrNull() ?: settings.minHeight,
                                            apiKeys = keys,
                                            keywords = kws,
                                            keywordsChinese = kwsZh,
                                            keywordFilters = kwFilters,
                                            keywordsRemoteUrl = kwUrl,
                                            useKeywords = useKeywords,
                                            jumpModeEnabled = jumpMode,
                                            naturalLawEnabled = naturalLaw && jumpMode && aiOn &&
                                                (if (keysVisible) transAiKey else settings.translateAiApiKey).trim().isNotBlank() &&
                                                transAiModel.trim().isNotBlank(),
                                            annihilationModeEnabled = annihilMode && jumpMode,
                                            illusionModeEnabled = illusionMode && annihilMode && jumpMode,
                                            annihilationEpoch = settings.annihilationEpoch,
                                            networkFallbackEnabled = netFb,
                                            fallbackApiUrl = fbUrl,
                                            localFallbackEnabled = localFb,
                                            forceLocalMode = forceLocal,
                                            localFallbackDir = localDir.trim(),
                                            localFallbackDirUri = localDirUri,
                                            localFallbackUseCache = localFbCache,
                                            localFallbackCacheSkipNewest = localFbSkip,
                                            locationAvoidEnabled = locAvoid,
                                            amapApiKey = if (keysVisible) amapKey.trim() else settings.amapApiKey,
                                            locationFallbackEnabled = locFb,
                                            locationExtremeFallbackEnabled = locExtreme,
                                            bgApiUrl = bgApi.trim(),
                                            bgLocalPath = bgLocal.trim(),
                                            bgMode = bgMode,
                                            accelModeEnabled = accelOn && !proxyOn,
                                            accelPrivacyAccepted = accelPrivacy,
                                            accelNodesRemoteUrl = accelNodesUrl.trim(),
                                            proxyEnabled = proxyOn && !accelOn,
                                            proxyType = if (keysVisible) proxyType else settings.proxyType,
                                            proxyHost = if (keysVisible) proxyHost.trim() else settings.proxyHost,
                                            proxyPort = if (keysVisible) (proxyPort.toIntOrNull() ?: 0) else settings.proxyPort,
                                            proxyUser = if (keysVisible) proxyUser.trim() else settings.proxyUser,
                                            proxyPassword = if (keysVisible) proxyPass else settings.proxyPassword,
                                            proxySubUrl = if (keysVisible) proxySub.trim() else settings.proxySubUrl,
                                            superProxyEnabled = superProxyOn,
                                            superProxyBinPath = if (keysVisible) superBin.trim() else settings.superProxyBinPath,
                                            superProxyConfigPath = if (keysVisible) superCfg.trim() else settings.superProxyConfigPath,
                                            superProxySubUrl = if (keysVisible) superSub.trim() else settings.superProxySubUrl,
                                            superProxyArgs = if (keysVisible) superArgs.trim() else settings.superProxyArgs,
                                            superProxyLocalPort = superPort.toIntOrNull()?.coerceIn(1025, 65535)
                                                ?: settings.superProxyLocalPort
                                        )
                                    )
                },
                modifier = Modifier.weight(1f)
            ) { Text("保存") }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(settingsScroll)
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {

        if (settings.brainDumpMode) {
            Text(
                "呆瓜模式已开启：下列被标注「已被呆瓜模式劫持」的选项已置灰不可改；关闭概览中的呆瓜模式后还原原配置。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }

        // —— 常用：调度与来源 ——
        Box(Modifier.onGloballyPositioned { c -> sectionOffsets["basic"] = c.positionInParent().y.toInt(); sectionOffsets["super"] = c.positionInParent().y.toInt() }) { }
        CollapsibleSection(
            title = "系统核心",
            expanded = openSection == "basic" || openSection == "super",
            onToggle = { toggleSection("basic") }
        ) {
        Text("更换间隔：${interval.toInt()} 分钟" + if (dumpHijack) " · 已被呆瓜模式劫持" else "")
        ThemeSlider(
            value = interval,
            onValueChange = { if (!dumpHijack) interval = it },
            valueRange = 5f..60f,
            steps = 10,
            enabled = !dumpHijack
        )
        Text(
            if (dumpHijack) "已被呆瓜模式劫持（固定 15 分钟）" else "小于 15 分钟将自动使用前台服务",
            style = MaterialTheme.typography.bodySmall,
            color = if (dumpHijack) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
        RowSwitch(
            title = "概览页显示当前壁纸预览",
            checked = showWallpaperPreview,
            enabled = !dumpHijack,
            onChecked = { if (!dumpHijack) showWallpaperPreview = it }
        )
        Text(
            if (dumpHijack) "已被呆瓜模式劫持（强制开启）" else "关闭后概览页不再加载或显示壁纸预览",
            style = MaterialTheme.typography.bodySmall,
            color = if (dumpHijack) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )

        // 运行模式接管：健康 / 心跳 / 绿色 时纯度只读
        val modeNow = ProcessBridgePrefs.purityMode(context)
        val greenActive = settings.locationInAvoidZone && settings.locationFallbackEnabled
        val destinyActive = com.kers.killove.jhsy.util.DestinyHelper.resolveActive(settings)
        val modeLocked = destinyActive != null ||
            modeNow == ProcessBridgePrefs.MODE_HEALTH ||
            modeNow == ProcessBridgePrefs.MODE_HEARTBEAT ||
            greenActive
        val lockedPurity: Purity? = when {
            destinyActive != null -> when (destinyActive.mode) {
                com.kers.killove.jhsy.domain.DestinyMode.Health -> Purity.SketchyOnly
                com.kers.killove.jhsy.domain.DestinyMode.Heartbeat -> Purity.SketchyNsfw
                com.kers.killove.jhsy.domain.DestinyMode.Custom -> destinyActive.customPurity()
                com.kers.killove.jhsy.domain.DestinyMode.User -> settings.purity
            }
            greenActive -> Purity.SfwSketchy
            modeNow == ProcessBridgePrefs.MODE_HEALTH -> Purity.SketchyOnly
            modeNow == ProcessBridgePrefs.MODE_HEARTBEAT -> Purity.SketchyNsfw
            else -> null
        }
        val modeName = when {
            destinyActive != null -> "命运劫持"
            greenActive -> "绿色模式"
            modeNow == ProcessBridgePrefs.MODE_HEALTH -> "健康模式"
            modeNow == ProcessBridgePrefs.MODE_HEARTBEAT -> "心跳模式"
            else -> "普通模式"
        }
        val lockedLabel = when (lockedPurity) {
            Purity.SketchyOnly -> "模糊级"
            Purity.SketchyNsfw -> "模糊级+限制级"
            Purity.SfwSketchy -> "保守级+模糊级"
            null -> ""
            else -> lockedPurity.label
        }
        val hasApiKey = settings.apiKeys.any { it.isNotBlank() }

        if (modeLocked && lockedPurity != null) {
            val lp = lockedPurity
            Text(
                text = if (destinyActive != null) "纯度选择已被命运劫持-${destinyActive.name}-（$lockedLabel）" else "纯度选择已被${modeName}接管（$lockedLabel）",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = if (destinyActive != null)
                    "当前锁定 ${lp.code} · 离开命运先机时段后恢复原模式"
                else
                    "当前锁定 ${lp.code} · 切回普通模式后可改",
                style = MaterialTheme.typography.bodySmall
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PurityChip(
                    label = "保守级",
                    selected = lp.sfw,
                    modifier = Modifier.weight(1f),
                    enabled = false,
                    onClick = {}
                )
                PurityChip(
                    label = "模糊级",
                    selected = lp.sketchy,
                    modifier = Modifier.weight(1f),
                    enabled = false,
                    onClick = {}
                )
                PurityChip(
                    label = "限制级",
                    selected = lp.nsfw,
                    modifier = Modifier.weight(1f),
                    enabled = false,
                    onClick = {}
                )
            }
        } else {
            RowSwitch("启用纯度筛选", purityFilterOn) { on ->
                purityFilterOn = on
                if (on && !puritySfw && !puritySketchy && !purityNsfw) {
                    puritySfw = true
                    puritySketchy = true
                    purityNsfw = false
                    purity = Purity.SfwSketchy
                }
            }
            if (!purityFilterOn) {
                Text(
                    text = "未启用时每次更换在全部级别中完全随机",
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                Text(
                    text = "点击选中，再点取消；可多选组合",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PurityChip(
                        label = "保守级",
                        selected = puritySfw,
                        modifier = Modifier.weight(1f),
                        enabled = true,
                        onClick = {
                            puritySfw = !puritySfw
                            Purity.fromFlags(puritySfw, puritySketchy, purityNsfw)?.let { purity = it }
                        }
                    )
                    PurityChip(
                        label = "模糊级",
                        selected = puritySketchy,
                        modifier = Modifier.weight(1f),
                        enabled = true,
                        onClick = {
                            puritySketchy = !puritySketchy
                            Purity.fromFlags(puritySfw, puritySketchy, purityNsfw)?.let { purity = it }
                        }
                    )
                    PurityChip(
                        label = "限制级",
                        selected = purityNsfw,
                        modifier = Modifier.weight(1f),
                        enabled = hasApiKey,
                        onDisabledClick = {
                            Toast.makeText(
                                context,
                                "请先配置 Wallhaven API 密钥",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        onClick = {
                            purityNsfw = !purityNsfw
                            Purity.fromFlags(puritySfw, puritySketchy, purityNsfw)?.let { purity = it }
                        }
                    )
                }
                if (!hasApiKey) {
                    Text(
                        text = "限制级需配置 API 密钥后可用（灰色不可选）",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                val combo = Purity.fromFlags(puritySfw, puritySketchy, purityNsfw)
                Text(
                    text = if (combo != null) "当前组合：${combo.label}（${combo.code}）"
                    else "请至少选择一个级别",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        EnumDropdown("类别", CategoryMode.entries, category) { category = it }
        EnumDropdown("排序方式", SearchSorting.entries, sorting, enabled = !dumpHijack) { if (!dumpHijack) sorting = it }
        EnumDropdown("设置目标", WallpaperTarget.entries, target) { target = it }
        EnumDropdown("缓存与记录", CacheRetention.entries, cacheRetention, enabled = !dumpHijack) { if (!dumpHijack) cacheRetention = it }
        Text(
            "图片缓存与更换记录同步按此时长保留。关闭=随用随清；六小时/一天/三天/七天=删除更早的记录与图片文件。",
            style = MaterialTheme.typography.bodySmall
        )
        EnumDropdown("分辨率", ResolutionMode.entries, resMode) { resMode = it }

        if (resMode == ResolutionMode.Custom) {
            OutlinedTextField(
                value = minW,
                onValueChange = { minW = it.filter(Char::isDigit) },
                label = { Text("最低宽度") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = minH,
                onValueChange = { minH = it.filter(Char::isDigit) },
                label = { Text("最低高度") },
                modifier = Modifier.fillMaxWidth()
            )
        }

        RowSwitch("强制前台服务（通知栏常驻，划掉可自启）", fgs) { fgs = it }
        RowSwitch("息屏时跳过", skipOff) { skipOff = it }
        val ignoring = BatteryHelper.isIgnoringBatteryOptimizations(context)
        Text(
            if (ignoring) "电池优化：已忽略（有利于后台保活）"
            else "电池优化：未忽略（划掉/息屏易被系统杀进程）",
            style = MaterialTheme.typography.bodySmall
        )
        ThemeOutlinedButton(
            onClick = { BatteryHelper.requestIgnoreBatteryOptimizations(context) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (ignoring) "打开应用详情（可再检查）" else "申请忽略电池优化（推荐）")
        }
        Text(
            "三星建议：设置 → 电池 → 本应用 → 不受限制；允许自启动",
            style = MaterialTheme.typography.bodySmall
        )

        Text("加速模式（与「网络代理」互斥）", style = MaterialTheme.typography.titleSmall)
        Text(
            "从内置/配置的中转节点随机下载。开启前须阅读安全与隐私声明。",
            style = MaterialTheme.typography.bodySmall
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "启用加速模式",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
                color = LocalUiTextColor.current.copy(alpha = if (!proxyOn) 1f else 0.45f)
            )
            ThemeSwitch(
                checked = accelOn,
                enabled = !proxyOn,
                onCheckedChange = { want ->
                    if (!proxyOn) {
                        if (want) {
                            showAccelDialog = true
                            accelCountdown = 10
                        } else {
                            accelOn = false
                        }
                    }
                }
            )
        }
        if (proxyOn) {
            Text(
                "网络代理已启用，加速模式已禁用",
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (accelOn) {
            Text(
                "已启用 · 可用节点约 ${com.kers.killove.jhsy.data.remote.BuiltinAccelNodes.all(context).size} 个",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = accelNodesUrl,
                onValueChange = { accelNodesUrl = it },
                label = { Text("远程节点列表 URL（可选）") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
        }
        val superSt = SuperServiceController.status(context)
        Text(superSt.message, style = MaterialTheme.typography.bodySmall)
        Text(
            "Root: ${if (superSt.hasRoot) "可用" else "无"} · 无障碍: ${if (superSt.hasAccessibility) "已开" else "未开"}",
            style = MaterialTheme.typography.bodySmall
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ThemeOutlinedButton(
                onClick = { SuperServiceController.openAccessibilitySettings(context) },
                modifier = Modifier.weight(1f)
            ) { Text("申请无障碍") }
            ThemeOutlinedButton(
                onClick = {
                    if (!superSt.canEnable) {
                        SuperServiceController.openAccessibilitySettings(context)
                        return@ThemeOutlinedButton
                    }
                    val err = SuperServiceController.enable(context)
                    if (err == null) {
                        superSvc = true
                    }
                },
                modifier = Modifier.weight(1f),
                enabled = true
            ) { Text(if (superSvc) "已开启" else "开启超级服务") }
        }
        if (superSvc) {
            ThemeOutlinedButton(
                onClick = {
                    SuperServiceController.disable(context)
                    superSvc = false
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("关闭超级服务") }
        }
        Text(
            "说明：更换服务运行在独立进程 :svc；UI 划掉后服务进程仍可继续。无 Root/无障碍时无法开启超级服务。",
            style = MaterialTheme.typography.bodySmall
        )
        EnumDropdown("方向过滤", OrientationFilter.entries, orientFilter) { orientFilter = it }
        RowSwitch("宽高比过滤（宽÷高）", aspectRatioOn) { aspectRatioOn = it }
        if (aspectRatioOn) {
            Text(
                "写入最低/最高宽高比；任一端留空表示该端不限制。两端都空则保存时自动关闭。例：竖屏约 0.45～0.7，横屏约 1.4～2.0。",
                style = MaterialTheme.typography.bodySmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = aspectRatioMinText,
                    onValueChange = { aspectRatioMinText = it },
                    label = { Text("最低宽高比") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("不限制") }
                )
                OutlinedTextField(
                    value = aspectRatioMaxText,
                    onValueChange = { aspectRatioMaxText = it },
                    label = { Text("最高宽高比") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("不限制") }
                )
            }
        }
        EnumDropdown("壁纸铺满方式", WallpaperFitMode.entries, fitMode) { fitMode = it }
        Text("填充=等比铺满裁边；适应=完整显示留边；拉伸=强制变形铺满；平铺=按原图大小重复；居中=原图居中；跨区=在整个壁纸画布显示一张连续图片。修改后保存会用当前壁纸重设（不重新下载）", style = MaterialTheme.typography.bodySmall)
        RowSwitch("桌面锁屏隔离（两次下载，可用不同关键词）", isolate) {
            isolate = it
            if (!it) pastLifeSplit = false
        }
        RowSwitch("省电模式", powerSave) { powerSave = it }
        RowSwitch("省流量模式", dataSaver) { dataSaver = it }
        if (dataSaver) {
            Text(
                "当日写入缓存：≥1GB 间隔+5 分钟；≥10GB 再+5；≥20GB 今日停换。手动更换不受限。",
                style = MaterialTheme.typography.bodySmall,
                color = textColor.copy(alpha = 0.75f)
            )
        }
        if (powerSave) {
            Text("电量低于 ${powerTh}% 时休眠，充电忽略，恢复后继续", style = MaterialTheme.typography.bodySmall)
            ThemeSlider(
                value = powerTh.toFloat(),
                onValueChange = { powerTh = it.toInt().coerceIn(5, 50) },
                valueRange = 5f..50f,
                steps = 8
            )
        }

        
        }


        Box(Modifier.onGloballyPositioned { c -> sectionOffsets["keys"] = c.positionInParent().y.toInt(); sectionOffsets["kw"] = c.positionInParent().y.toInt() }) { }
        CollapsibleSection(
            title = "密钥与索引",
            expanded = openSection == "keys" || openSection == "kw",
            onToggle = { toggleSection("keys") }
        ) {
        if (keysVisible) {
            val n = settings.apiKeys.count { it.isNotBlank() }
            Text(
                if (n > 0) "已配置 $n 个密钥（失败自动轮换）" else "尚未配置密钥",
                style = MaterialTheme.typography.bodySmall
            )
            ThemeOutlinedButton(
                onClick = onOpenApiKeys,
                modifier = Modifier.fillMaxWidth()
            ) { Text("管理 API 密钥…") }
        } else {
            LockedField("Wallhaven API Keys", onRequestUnlock = { showPinDialog = true })
        }
        RowSwitch("启用关键词搜索", useKeywords) { useKeywords = it }
        if (useKeywords) {
        RowSwitch(
            title = "跃迁模式（用上次成功标签覆盖跃迁列表）",
            checked = jumpMode,
            enabled = !dumpHijack,
            onChecked = {
                if (dumpHijack) return@RowSwitch
                jumpMode = it
                if (!it) {
                    naturalLaw = false
                    annihilMode = false
                    illusionMode = false
                    pastLife = false
                    pastLifeDeep = false
                }
            }
        )
        Text(
            if (dumpHijack) "已被呆瓜模式劫持（强制开启）"
            else "Wallhaven 成功后会用该壁纸标签覆盖跃迁列表；开启且列表非空时优先用跃迁词搜索",
            style = MaterialTheme.typography.bodySmall,
            color = if (dumpHijack) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
        run {
            val draftAiOk = aiOn && com.kers.killove.jhsy.domain.AiRouter.hasAnyConfigured(settings.copy(aiEnabled = true))
            if (jumpMode && draftAiOk) {
                RowSwitch("自然法则（AI 推荐词替换一半跃迁词）", naturalLaw) {
                    naturalLaw = it
                }
                Text(
                    "提取跃迁标签后交给 AI 推荐约一半关键词，并随机替换原列表中的一半；AI 失败时保留原标签。跟随「AI 模型」配置。",
                    style = MaterialTheme.typography.bodySmall
                )
            } else if (jumpMode) {
                Text(
                    "自然法则：请先在「AI 模型」中开启 AI 并配置 Key / 模型",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        if (jumpMode) {
            RowSwitch(
                title = "湮灭模式（选中即整词入缓存；全命中则新纪元）",
                checked = annihilMode,
                enabled = !dumpHijack,
                onChecked = {
                    if (dumpHijack) return@RowSwitch
                    annihilMode = it
                    if (!it) illusionMode = false
                }
            )
            if (dumpHijack) {
                Text("已被呆瓜模式劫持（强制开启）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (annihilMode) {
                Text(
                    "正在湮灭 · 第 ${settings.annihilationEpoch} 纪元 · 缓存 ${com.kers.killove.jhsy.util.AnnihilationStore.size(context)} 条（满 777 强制清空）",
                    style = MaterialTheme.typography.bodySmall
                )
                RowSwitch(
                    title = "虚妄模式（含本次搜索词的标签进虚妄，其余才跃迁）",
                    checked = illusionMode,
                    enabled = !dumpHijack,
                    onChecked = { if (!dumpHijack) illusionMode = it }
                )
                if (dumpHijack) {
                    Text("已被呆瓜模式劫持（强制开启）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (illusionMode) {
                    Text(
                        "身前虚妄，身后亦是虚妄——清洗后先虚妄（含本次用词者），再湮灭；湮灭为最后节点。",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        if (settings.jumpKeywords.isEmpty()) {
            Text(
                "跃迁列表：空（将使用本地关键词；Wallhaven 成功后重新写入跃迁列表）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Text(
                "跃迁列表（${settings.jumpKeywords.size}）：",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = settings.jumpKeywords.joinToString("\n"),
                onValueChange = {},
                readOnly = true,
                label = { Text("跃迁关键词（只读，由系统覆盖写入）") },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 80.dp),
                minLines = 2,
                maxLines = 10
            )
        }
        if (jumpMode) {
            ThemeOutlinedButton(
                onClick = { vm.clearJumpKeywords() },
                modifier = Modifier.fillMaxWidth(),
                enabled = settings.jumpKeywords.isNotEmpty()
            ) { Text("清空跃迁列表（从本地关键词重新跃迁）") }
        }
        if (keysVisible) {
            OutlinedTextField(
                value = keywordsText,
                onValueChange = { keywordsText = it },
                label = { Text("本地关键词（每行一个，英文）") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                minLines = 4,
                maxLines = 12
            )
            OutlinedTextField(
                value = keywordFiltersText,
                onValueChange = { keywordFiltersText = it },
                label = { Text("关键词过滤列表（每行一个，支持词组）") },
                supportingText = {
                    Text("搜索时自动附加 -关键词；提取跃迁标签时也会忽略这些词。例如：watermark 或 red hair")
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp),
                minLines = 3,
                maxLines = 10
            )
            OutlinedTextField(
                value = keywordsZhText,
                onValueChange = { keywordsZhText = it },
                label = { Text("中文关键词列表（每行一个）") },
                supportingText = { Text("点击下方同步：翻译为英文并追加到本地关键词") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp),
                minLines = 3,
                maxLines = 10
            )
            ThemeOutlinedButton(
                onClick = {
                    val zh = SettingsRepository.splitLines(keywordsZhText)
                    val en = SettingsRepository.splitLines(keywordsText)
                    vm.saveSettings(settings.copy(keywordsChinese = zh, keywords = en))
                    vm.syncChineseKeywordsToLocal()
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("同步中文关键词 → 英文追加到本地列表") }
            OutlinedTextField(
                value = keywordsUrl,
                onValueChange = { keywordsUrl = it },
                label = { Text("远程关键词 txt 地址") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("https://example.com/keywords.txt") }
            )
            ThemeOutlinedButton(
                onClick = { vm.importKeywordsFromUrl(keywordsUrl, replace = true) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("从远程导入并覆盖本地列表") }
            ThemeOutlinedButton(
                onClick = { vm.importKeywordsFromUrl(keywordsUrl, replace = false) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("从远程导入并合并到本地") }
        } else {
            LockedField("本地关键词 / 远程地址", onRequestUnlock = { showPinDialog = true })
        }
        } // end if (useKeywords)

        
        }


        Box(Modifier.onGloballyPositioned { c -> sectionOffsets["fb"] = c.positionInParent().y.toInt(); sectionOffsets["proxy"] = c.positionInParent().y.toInt() }) { }
        CollapsibleSection(
            title = "代理与回退",
            expanded = openSection == "fb" || openSection == "proxy",
            onToggle = { toggleSection("fb") }
        ) {
        RowSwitch(
            title = "网络兜底（Wallhaven 失败 → 备用 API）",
            checked = netFb,
            enabled = !dumpHijack,
            onChecked = { if (!dumpHijack) netFb = it }
        )
        if (dumpHijack) {
            Text("已被呆瓜模式劫持（强制开启 + 指定兜底 API）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (netFb) {
        if (keysVisible) {
            val n = settings.fallbackApiUrls().size
            Text(
                if (n > 0) "已配置 $n 条兜底 URL（失败自动试下一条）" else "尚未配置兜底 URL",
                style = MaterialTheme.typography.bodySmall
            )
            ThemeOutlinedButton(
                onClick = onOpenFallbackUrls,
                modifier = Modifier.fillMaxWidth(),
                enabled = !dumpHijack
            ) { Text("管理兜底 URL…") }
            if (dumpHijack) {
                Text("呆瓜模式下兜底 API 被强制接管", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        } else {
            LockedField("兜底 API URL", onRequestUnlock = { showPinDialog = true })
        }
        }

        RowSwitch(
            title = "本地兜底（无网/失败时从目录随机）",
            checked = localFb,
            enabled = !dumpHijack,
            onChecked = { if (!dumpHijack) localFb = it }
        )
        if (dumpHijack) {
            Text("已被呆瓜模式劫持（强制开启）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (localFb) {
        RowSwitch(
            title = "强制本地模式（不访问网络）",
            checked = forceLocal,
            enabled = !dumpHijack,
            onChecked = { if (!dumpHijack) forceLocal = it }
        )
        if (dumpHijack) {
            Text("已被呆瓜模式劫持（强制关闭）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Text(
            "本地兜底目录：" + localDir.ifBlank { "App 私有目录（默认）" },
            style = MaterialTheme.typography.bodySmall
        )
        if (localDir.isNotBlank() && localDirUri.isBlank()) {
            Text(
                "该目录还没有写入授权：点「选择目录」重新选一次，否则无法上传壁纸。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeOutlinedButton(
                onClick = { if (!dumpHijack) showDirChoice = true },
                modifier = Modifier.weight(1f),
                enabled = !dumpHijack
            ) { Text("选择目录") }
            ThemeOutlinedButton(
                onClick = {
                    if (dumpHijack) return@ThemeOutlinedButton
                    if (localDir.isNotBlank() && localDirUri.isBlank()) {
                        localDirMsg = "该目录未授权写入，请先点「选择目录」重新授权"
                    } else {
                        pickWallpapersLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                },
                modifier = Modifier.weight(1f),
                enabled = !dumpHijack
            ) { Text("上传壁纸") }
        }
        localDirMsg?.let { msg ->
            Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        val fbRev by vm.localFallbackRevision.collectAsState()
        Text(
            "当前：${remember(settings.localFallbackDir, fbRev) { vm.localFallbackInfo() }}",
            style = MaterialTheme.typography.bodySmall
        )
        RowSwitch(
            title = "本地兜底也使用下载缓存（跳过最新图）",
            checked = localFbCache,
            enabled = !dumpHijack,
            onChecked = { if (!dumpHijack) localFbCache = it }
        )
        if (dumpHijack) {
            Text("已被呆瓜模式劫持（强制开启 · 跳过 7 张）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (localFbCache) {
            Text("跳过最新 ${localFbSkip} 张缓存", style = MaterialTheme.typography.bodySmall)
            ThemeSlider(
                value = localFbSkip.toFloat(),
                onValueChange = { if (!dumpHijack) localFbSkip = it.toInt().coerceIn(0, 20) },
                valueRange = 0f..20f,
                steps = 19,
                enabled = !dumpHijack
            )
        }
        }
        if (keysVisible) {
            if (accelOn) {
                Text(
                    "加速模式已启用，网络代理已禁用，无法操作",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "启用代理（不可用自动回退系统网络）",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    color = LocalUiTextColor.current.copy(alpha = if (!accelOn) 1f else 0.45f)
                )
                ThemeSwitch(
                    checked = proxyOn && !accelOn && !dumpHijack,
                    enabled = !accelOn && !dumpHijack,
                    onCheckedChange = { on ->
                        if (!accelOn && !dumpHijack) {
                            proxyOn = on
                            if (!on) {
                                superProxyOn = false
                                vm.stopSuperProxy()
                            }
                        }
                    }
                )
            }
            if (dumpHijack) {
                Text("已被呆瓜模式劫持（网络代理强制关闭）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (proxyOn && !accelOn && !dumpHijack) {
            Text(
                "链路：超级代理（可用）→ 普通代理 → 系统网络。须先开代理才能开超级代理。",
                style = MaterialTheme.typography.bodySmall
            )
            EnumDropdown("代理类型", ProxyType.entries, proxyType) { proxyType = it }
            Text(
                "支持 HTTP 与 SOCKS5。SOCKS5 带认证在部分机型上可能不稳定，优先无认证节点。",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = proxyHost,
                onValueChange = { proxyHost = it },
                label = { Text("服务器地址（手动单节点）") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = proxyPort,
                onValueChange = { proxyPort = it.filter { c -> c.isDigit() }.take(5) },
                label = { Text("端口号") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = proxyUser,
                onValueChange = { proxyUser = it },
                label = { Text("用户名（可空）") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = proxyPass,
                onValueChange = { proxyPass = it },
                label = { Text("密码（可空）") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = proxySub,
                onValueChange = { proxySub = it },
                label = { Text("订阅链接或节点列表（可粘贴）") },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("https://… 或 socks5://host:port#名") },
                minLines = 2,
                maxLines = 5
            )
            Text(
                "支持：订阅 URL / Base64 列表 / 每行 socks5://、http://、host:port；不支持 ss/vmess/trojan。",
                style = MaterialTheme.typography.bodySmall
            )
            ThemeOutlinedButton(
                onClick = { vm.importProxySubscription(proxySub) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("导入订阅 / 解析节点") }
            val nodeCount = settings.proxyNodes().size
            if (nodeCount > 0) {
                Text(
                    "已导入 $nodeCount 个节点 · 当前模式：${settings.proxySelectMode.label}" +
                        (settings.selectedProxyNode()?.let { " · 选用 ${it.name}" } ?: ""),
                    style = MaterialTheme.typography.bodySmall
                )
                ThemeOutlinedButton(
                    onClick = onOpenProxyNodes,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("节点选择（手动 / 自动测速）…") }
            }

            // —— 超级代理：仅 Root 设备显示 ——
            if (hasRoot) {
                Text("超级代理（Root）", style = MaterialTheme.typography.titleSmall)
                Text(
                    "用 Root 启动自定义内核（推荐 mihomo / Clash Meta），只监听 127.0.0.1，仅本应用走代理。\n" +
                        "请用「选择文件」导入内核/配置到应用私有目录（无需所有文件访问权限）。\n" +
                        "配置优先级：① 已导入配置 → ② 订阅链接自动生成。",
                    style = MaterialTheme.typography.bodySmall
                )
                val spSt = com.kers.killove.jhsy.util.SuperProxyController.status(
                    context,
                    settings.copy(
                        superProxyEnabled = superProxyOn && proxyOn,
                        superProxyBinPath = superBin.ifBlank { settings.superProxyBinPath },
                        superProxyConfigPath = superCfg.ifBlank { settings.superProxyConfigPath },
                        superProxySubUrl = superSub,
                        superProxyLocalPort = superPort.toIntOrNull() ?: 17890
                    )
                )
                Text(spSt.message, style = MaterialTheme.typography.bodySmall)
                if (!proxyOn) {
                    Text(
                        "请先启用上方「代理」，超级代理才能开启。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                RowSwitch(
                    "启用超级代理（仅本应用）",
                    superProxyOn && proxyOn
                ) {
                    if (proxyOn) {
                        superProxyOn = it
                        if (!it) vm.stopSuperProxy()
                    } else {
                        superProxyOn = false
                        vm.stopSuperProxy()
                    }
                }
                if (superProxyOn && proxyOn) {

                Text(
                    "内核：${if (settings.superProxyBinPath.isNotBlank()) settings.superProxyBinPath else "未导入"}",
                    style = MaterialTheme.typography.bodySmall
                )
                ThemeOutlinedButton(
                    onClick = { pickSuperBinLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = (superProxyOn && proxyOn)
                ) { Text("选择内核文件并导入…") }

                OutlinedTextField(
                    value = superSub,
                    onValueChange = { superSub = it },
                    label = { Text("订阅链接（可选，无自备配置时用）") },
                    placeholder = { Text("https://…") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = (superProxyOn && proxyOn)
                )
                Text(
                    "配置：${if (settings.superProxyConfigPath.isNotBlank()) settings.superProxyConfigPath else "未导入（可用订阅自动生成）"}",
                    style = MaterialTheme.typography.bodySmall
                )
                ThemeOutlinedButton(
                    onClick = { pickSuperCfgLauncher.launch(arrayOf("application/*", "text/*", "*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = (superProxyOn && proxyOn)
                ) { Text("选择配置文件并导入…") }

                OutlinedTextField(
                    value = superArgs,
                    onValueChange = { superArgs = it },
                    label = { Text("启动参数（可空=自动猜测）") },
                    placeholder = { Text("-f {config} -d {workdir}") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = (superProxyOn && proxyOn)
                )
                OutlinedTextField(
                    value = superPort,
                    onValueChange = { superPort = it.filter { c -> c.isDigit() }.take(5) },
                    label = { Text("本地 SOCKS 端口（默认 17890）") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = (superProxyOn && proxyOn)
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeOutlinedButton(
                        onClick = {
                            vm.startSuperProxy(
                                settings.copy(
                                    superProxyEnabled = true,
                                    superProxyBinPath = settings.superProxyBinPath.ifBlank { superBin.trim() },
                                    superProxyConfigPath = settings.superProxyConfigPath.ifBlank { superCfg.trim() },
                                    superProxySubUrl = superSub.trim(),
                                    superProxyArgs = superArgs.trim(),
                                    superProxyLocalPort = superPort.toIntOrNull()?.coerceIn(1025, 65535)
                                        ?: 17890
                                )
                            )
                        },
                        modifier = Modifier.weight(1f),
                        enabled = (superProxyOn && proxyOn)
                    ) { Text("启动内核") }
                    ThemeOutlinedButton(
                        onClick = { vm.stopSuperProxy() },
                        modifier = Modifier.weight(1f)
                    ) { Text("停止内核") }
                }
                if (superProxyStatus.isNotBlank() && (
                        superProxyStatus.contains("超级代理") ||
                            superProxyStatus.contains("内核") ||
                            superProxyStatus.contains("导入") ||
                            superProxyStatus.contains("Root") ||
                            superProxyStatus.contains("配置")
                        )
                ) {
                    Text(
                        superProxyStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                } // end if (superProxyOn && proxyOn)
            }
            } // end if (proxyOn)
        } else {
            LockedField("网络代理（请先解锁 PIN）", onRequestUnlock = { showPinDialog = true })
        }
        
        }


        Box(Modifier.onGloballyPositioned { c ->
            sectionOffsets["bl"] = c.positionInParent().y.toInt()
            sectionOffsets["destiny"] = c.positionInParent().y.toInt()
            sectionOffsets["loc"] = c.positionInParent().y.toInt()
        }) { }
        CollapsibleSection(
            title = "环境异常感知",
            expanded = openSection == "bl" || openSection == "destiny" || openSection == "loc",
            onToggle = { toggleSection("bl") }
        ) {
        Text(
            "已选 ${settings.blacklistPackages.size} 个 · 前台休眠不换壁纸",
            style = MaterialTheme.typography.bodySmall
        )
        ThemeOutlinedButton(
            onClick = onOpenBlacklist,
            modifier = Modifier.fillMaxWidth()
        ) { Text("管理黑名单（名单在次级页）…") }
            Text("按星期与时段自动劫持纯度搜索策略。详见应用内说明。", style = MaterialTheme.typography.bodySmall)
            RowSwitch(title = "启用命运先机", checked = settings.destinyEnabled, enabled = !dumpHijack) { on ->
                if (dumpHijack) return@RowSwitch
                vm.setDestinyEnabled(on)
            }
            if (dumpHijack) {
                Text("已被呆瓜模式劫持（强制开启）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (settings.destinyEnabled) {
                val n = com.kers.killove.jhsy.util.DestinyHelper.parseRules(settings.destinyRulesJson).size
                Text("已配置 $n 条规则", style = MaterialTheme.typography.bodySmall)
                ThemeOutlinedButton(onClick = onOpenDestiny, modifier = Modifier.fillMaxWidth()) {
                    Text("命运先机配置…")
                }
            }
        RowSwitch(
            title = "启用定位避让",
            checked = locAvoid,
            enabled = !dumpHijack,
            onChecked = { if (!dumpHijack) locAvoid = it }
        )
        if (dumpHijack) {
            Text("已被呆瓜模式劫持（强制关闭）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (locAvoid) {
            if (keysVisible) {
                OutlinedTextField(value = amapKey, onValueChange = { amapKey = it }, label = { Text("高德 Web 服务 Key") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            } else {
                LockedField("高德 Key", onRequestUnlock = { showPinDialog = true })
            }
            RowSwitch("绿色模式（区内锁定保守+模糊，关限制级）", locFb) { locFb = it }
            RowSwitch("定位极限回退（区内仅本地换壁纸）", locExtreme) { locExtreme = it }
            Text(
                "已选 ${settings.avoidanceLocations().size} 个点 · 半径 ${settings.locationAvoidRadiusMeters} 米 · 区内: ${if (settings.locationInAvoidZone) "生效中" else "未触发"} · 后台需「始终允许」定位",
                style = MaterialTheme.typography.bodySmall
            )
            ThemeOutlinedButton(onClick = onOpenLocationAvoid, modifier = Modifier.fillMaxWidth()) {
                Text("管理避让地点（名单在次级页）…")
            }
        }

        
        }



        // —— 外观与展示 ——
        Box(Modifier.onGloballyPositioned { c -> sectionOffsets["ui"] = c.positionInParent().y.toInt(); sectionOffsets["bg"] = c.positionInParent().y.toInt() }) { }
        CollapsibleSection(
            title = "系统美化",
            expanded = openSection == "ui" || openSection == "bg",
            onToggle = { toggleSection("ui") }
        ) {
        Text("主题遮罩透明度：${"%.0f".format(scrim * 100)}%", style = MaterialTheme.typography.bodySmall)
        ThemeSlider(value = scrim, onValueChange = { scrim = it }, valueRange = 0.15f..0.85f)
        Text("卡片透明度：${"%.0f".format(cardA * 100)}%（越高越实）", style = MaterialTheme.typography.bodySmall)
        ThemeSlider(value = cardA, onValueChange = { cardA = it }, valueRange = 0.05f..0.65f)
        ColorPickerEntry(
            title = "普通文字颜色",
            value = textColorHsv,
            hint = "作用于页面标题、说明、状态和其他普通文字",
            onClick = { colorPickerTarget = "text" }
        )
        ColorPickerEntry(
            title = "控件文字颜色",
            value = controlTextColorHsv,
            hint = "仅作用于按钮与开关；不影响其他普通文字",
            onClick = { colorPickerTarget = "control" }
        )
        EnumDropdown("板块美化（全局）", CardStyle.entries, cardStyleOpt) { cardStyleOpt = it }
        Text("颜色可连续调节，不限于预设；保存后全局生效", style = MaterialTheme.typography.bodySmall)
        Text(
            "自动：本地 → API → 系统壁纸 → 莫奈；API：仅 API；本地：仅本地路径；莫奈：仅渐变取色",
            style = MaterialTheme.typography.bodySmall
        )
        EnumDropdown("背景模式", BgMode.entries, bgMode) { bgMode = it }
        OutlinedTextField(
            value = bgApi,
            onValueChange = { bgApi = it },
            label = { Text("背景 API 链接（打开自动获取）") },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("https://… 返回图片或 JSON") },
            maxLines = 2
        )
        OutlinedTextField(
            value = bgLocal,
            onValueChange = { bgLocal = it },
            label = { Text("背景本地路径") },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("/storage/emulated/0/Pictures/bg.jpg") },
            singleLine = true
        )

        
        }


        // 超级智能体：AI 模型 → 前世今生 → 翻译
        Box(Modifier.onGloballyPositioned { c -> sectionOffsets["ai"] = c.positionInParent().y.toInt(); sectionOffsets["pastlife"] = c.positionInParent().y.toInt(); sectionOffsets["trans"] = c.positionInParent().y.toInt() }) { }
        CollapsibleSection(
            title = "超级智能体",
            expanded = openSection == "pastlife" || openSection == "ai" || openSection == "trans",
            onToggle = { toggleSection("ai") }
        ) {
            val jumpOk = settings.jumpModeEnabled || jumpMode
            val modelOk = com.kers.killove.jhsy.domain.AiRouter.hasAnyConfigured(
                settings.copy(
                    aiEnabled = true,
                    translateAiApiKey = if (keysVisible) transAiKey.trim() else settings.translateAiApiKey,
                    translateAiModel = transAiModel.trim()
                )
            )
            val aiOk = aiOn && modelOk
            val canPast = jumpOk && aiOk
            RowSwitch(
                title = "启用 AI",
                checked = aiOn,
                onChecked = { on ->
                    aiOn = on
                    if (!on) {
                        // 关闭 AI 不影响「智能翻译」开关本身，但前世今生/自然法则不可用
                    }
                }
            )
            Text(
                "总开关：前世今生、自然法则等。关键词「AI 智能翻译」在翻译板块单独控制。",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "支持多个提供商配置；拉取后的模型进入「模型组」（只负责拉取/存放）。" +
                    "哪个功能用哪个模型在「项目组」里配置：每项选默认生效模型 + 兜底模型（按顺序回退）。",
                style = MaterialTheme.typography.bodySmall
            )
            if (keysVisible) {
                val pCount = try {
                    org.json.JSONArray(settings.aiProvidersJson.ifBlank { "[]" }).length()
                } catch (_: Exception) { 0 }
                val mCount = try {
                    org.json.JSONArray(settings.aiModelsJson.ifBlank { "[]" }).length()
                } catch (_: Exception) { 0 }
                Text(
                    "提供商 $pCount 条 · 模型组 $mCount 条" +
                        if (settings.translateAiApiKey.isNotBlank() && pCount == 0) " · 仍兼容旧单配置" else "",
                    style = MaterialTheme.typography.bodySmall
                )
                ThemeOutlinedButton(
                    onClick = onOpenAiProviders,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("AI 提供商配置…") }
                ThemeOutlinedButton(
                    onClick = onOpenAiModels,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("模型组…") }
                ThemeOutlinedButton(
                    onClick = onOpenAiProjectGroups,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("项目组…（默认 / 兜底模型）") }
                ThemeOutlinedButton(
                    onClick = {
                        vm.saveSettings(settings.copy(aiEnabled = aiOn))
                        vm.testAiModelAvailability()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = aiOn
                ) { Text("检查 AI 可用性（按项目组回退顺序）") }
            } else {
                LockedField("AI 提供商 / 模型组 / 项目组", onRequestUnlock = { showPinDialog = true })
            }

            Text(
                "需开启「跃迁模式」并配置「AI 模型」后可用。换壁纸成功后描述主词与前后词关系。",
                style = MaterialTheme.typography.bodySmall
            )
            RowSwitch(
                title = "启用前世今生",
                checked = pastLife && canPast && !dumpHijack,
                enabled = canPast && !dumpHijack,
                onChecked = { v ->
                    if (canPast && !dumpHijack) {
                        pastLife = v
                        if (!v) {
                            pastLifeDeep = false
                            pastLifeSplit = false
                        }
                    }
                }
            )
            if (dumpHijack) {
                Text("已被呆瓜模式劫持（强制关闭）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            RowSwitch(
                title = "深入探索",
                checked = pastLifeDeep && pastLife && canPast,
                enabled = pastLife && canPast,
                onChecked = { v -> if (pastLife && canPast) pastLifeDeep = v }
            )
            Text(
                "深入探索：以主词为主，本图/上图提取标签为辅助词（来世仅有主词）；每段 200～300 字。关闭时每段 100～200 字。",
                style = MaterialTheme.typography.bodySmall
            )
            val isolateOn = settings.isolateHomeLock || isolate
            if (isolateOn) {
                RowSwitch(
                    title = "桌面锁屏分栏",
                    checked = pastLifeSplit && pastLife && canPast && isolateOn,
                    enabled = pastLife && canPast && isolateOn,
                    onChecked = { v -> if (pastLife && canPast && isolateOn) pastLifeSplit = v }
                )
                Text(
                    "开启后左右两栏：左桌面、右锁屏，各前尘/今生/来世共六段。仅桌面锁屏隔离模式下可用。",
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                Text(
                    "桌面锁屏分栏：请先开启「桌面锁屏隔离」",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (!jumpOk) {
                Text("请先开启跃迁模式", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            } else if (!aiOk) {
                Text(
                    if (!aiOn) "请先在「AI 模型」中开启 AI"
                    else "请先在「AI 模型」中配置 API Key 与模型名",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            val draftAiOk = com.kers.killove.jhsy.domain.AiRouter.hasAnyConfigured(settings.copy(aiEnabled = true))
            RowSwitch(
                title = "AI 智能翻译",
                checked = transAiMode && draftAiOk && !dumpHijack,
                enabled = draftAiOk && !dumpHijack,
                onChecked = { v -> if (draftAiOk && !dumpHijack) transAiMode = v }
            )
            if (dumpHijack) {
                Text("已被呆瓜模式劫持（强制关闭）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Text(
                if (!draftAiOk) "请先在「AI 模型」中配置 API Key 与模型名（与是否开启 AI 总开关无关）"
                else if (transAiMode) "已开启：仅关键词展示走 AI 翻译；不影响前世今生等"
                else "已关闭：使用下方翻译引擎 API",
                style = MaterialTheme.typography.bodySmall
            )
            if (transAiMode && draftAiOk) {
                RowSwitch(
                    title = "双通道翻译（普通翻译优先）",
                    checked = dualTrans && !dumpHijack,
                    enabled = !dumpHijack,
                    onChecked = { if (!dumpHijack) dualTrans = it }
                )
                if (dualTrans) {
                    Text(
                        "链路：普通翻译 → 失败后用项目组「智能翻译」的默认模型 → 仍失败/被拒绝/答非所问则按兜底模型顺序重试，全部不可用才算失败。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = modelTransLimit,
                        onValueChange = { modelTransLimit = it.filter { c -> c.isDigit() }.take(5) },
                        label = { Text("每日模型翻译上限（词条，留空=无限）") },
                        supportingText = {
                            Text(
                                "今日已用 ${quotaUsed} 条" +
                                    if ((modelTransLimit.toIntOrNull() ?: 0) > 0) {
                                        " / ${modelTransLimit}"
                                    } else {
                                        "（不限额）"
                                    }
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "到达上限后：普通翻译失败也不进入模型链路，直接按翻译失败处理。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                    )
                    Text(
                        TranslationTrace.summary(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                    )
                    ThemeOutlinedButton(
                        onClick = {
                            TranslationQuota.reset()
                            quotaUsed = 0
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("重置今日模型翻译额度") }
                }
            }
            if (!transAiMode || !draftAiOk) {
                EnumDropdown("翻译引擎", TranslateProvider.entries, transProv, enabled = !dumpHijack) { if (!dumpHijack) transProv = it }
                if (keysVisible) {
                    OutlinedTextField(
                        value = transKey,
                        onValueChange = { transKey = it },
                        label = { Text("API Key / SecretId") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    if (transProv == TranslateProvider.Tencent) {
                        OutlinedTextField(
                            value = transSecret,
                            onValueChange = { transSecret = it },
                            label = { Text("腾讯 SecretKey") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }
                    if (transProv == TranslateProvider.Microsoft) {
                        OutlinedTextField(
                            value = transRegion,
                            onValueChange = { transRegion = it },
                            label = { Text("微软 Region（如 global / eastasia）") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }
                } else {
                    LockedField("翻译 API 密钥", onRequestUnlock = { showPinDialog = true })
                }
            }
            Text("翻译结果只显示在首页跃迁列表与状态；中文关键词同步会改写本地关键词", style = MaterialTheme.typography.bodySmall)

        }



        // —— 安全与备份 ——
        Box(Modifier.onGloballyPositioned { c -> sectionOffsets["pin"] = c.positionInParent().y.toInt() }) { }
        CollapsibleSection(
            title = "应用锁",
            expanded = openSection == "pin",
            onToggle = { toggleSection("pin") }
        ) {
        Text(
            if (settings.pinEnabled) {
                if (unlocked) "状态：已临时解锁（敏感项与云同步凭证可见，5 分钟后自动重新锁定）" else "状态：已锁定（密钥/关键词/兜底 API / 云同步凭证已隐藏）"
            } else {
                "状态：未启用应用锁"
            },
            style = MaterialTheme.typography.bodySmall
        )
        if (pinMessage != null) {
            Text(pinMessage!!, color = MaterialTheme.colorScheme.primary)
        }

        if (settings.pinEnabled && !unlocked) {
            val bioPreferred = settings.biometricUnlockEnabled && BiometricUnlock.canAuthenticate(context)
            if (bioPreferred) {
                LaunchedEffect(Unit) {
                    val act = context as? FragmentActivity ?: return@LaunchedEffect
                    BiometricUnlock.prompt(
                        activity = act,
                        onSuccess = { vm.unlockWithBiometric() },
                        onError = { },
                        onCancel = { }
                    )
                }
                Text("优先使用指纹 / 面容解锁", style = MaterialTheme.typography.titleSmall)
                ThemeButton(
                    onClick = {
                        val act = context as? FragmentActivity
                        if (act == null) {
                            android.widget.Toast.makeText(context, "无法调起生物识别", android.widget.Toast.LENGTH_SHORT).show()
                            return@ThemeButton
                        }
                        BiometricUnlock.prompt(
                            activity = act,
                            onSuccess = { vm.unlockWithBiometric() },
                            onError = { msg ->
                                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("指纹 / 面容解锁") }
            }
            if (settings.pinHash.isNotBlank()) {
                if (bioPreferred) {
                    Text("备用：数字 PIN", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("数字 PIN 解锁", style = MaterialTheme.typography.titleSmall)
                }
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { pinInput = it.filter(Char::isDigit).take(8) },
                    label = { Text("输入 PIN") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                )
                ThemeButton(
                    onClick = { vm.unlock(pinInput); pinInput = "" },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("PIN 解锁") }
            } else if (!bioPreferred) {
                Text("请开启指纹后使用生物识别解锁，或先设置 PIN", style = MaterialTheme.typography.bodySmall)
            }
        } else {
            if (settings.pinEnabled) {
                ThemeOutlinedButton(
                    onClick = { vm.lockNow() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("立即锁定") }
            }

            Text("数字 PIN（可选，4～8 位）", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = newPin,
                onValueChange = { newPin = it.filter(Char::isDigit).take(8) },
                label = { Text(if (settings.pinHash.isNotBlank()) "新 PIN" else "设置 PIN（可留空，仅用指纹）") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
            )
            OutlinedTextField(
                value = confirmPin,
                onValueChange = { confirmPin = it.filter(Char::isDigit).take(8) },
                label = { Text("确认 PIN") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeButton(
                    onClick = {
                        vm.setPinWithConfirm(newPin, confirmPin)
                        if (newPin.isNotEmpty() && newPin == confirmPin) {
                            newPin = ""
                            confirmPin = ""
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text(if (settings.pinHash.isNotBlank()) "修改 PIN" else "启用 PIN") }
                if (settings.pinEnabled) {
                    ThemeOutlinedButton(
                        onClick = { vm.setPin("", enable = false) },
                        modifier = Modifier.weight(1f)
                    ) { Text("关闭应用锁") }
                }
            }

            Text("生物识别", style = MaterialTheme.typography.titleSmall)
            val bioOk = BiometricUnlock.canAuthenticate(context)
            Text("本机状态：${BiometricUnlock.availabilityLabel(context)}", style = MaterialTheme.typography.bodySmall)
            RowSwitch(
                title = "指纹 / 面容解锁",
                checked = settings.biometricUnlockEnabled && bioOk,
                enabled = bioOk,
                onChecked = { on -> if (bioOk) vm.setBiometricUnlock(on) }
            )
            Text(
                if (!bioOk) "设备不支持或未录入指纹时不可开启"
                else "可无 PIN 直接开启；开启后解锁优先指纹，有 PIN 时作备用",
                style = MaterialTheme.typography.bodySmall
            )
            Text("凭证仅存哈希；临时解锁 5 分钟后自动重新锁定，进程重启后需重新解锁", style = MaterialTheme.typography.bodySmall)
        }

        }

        Box(Modifier.onGloballyPositioned { c -> sectionOffsets["diag"] = c.positionInParent().y.toInt() }) { }
        CollapsibleSection(
            title = "检测与修复",
            expanded = openSection == "diag",
            onToggle = { toggleSection("diag") }
        ) {
            Text(
                "逐项检测基础设定 / 权限 / 网络 / API / 兜底 / 密钥令牌 / 智能翻译链路等；" +
                    "异常项可一键跳转到对应设置，也可把检测报告交给 AI（项目组「异常修复」）给出建议与修复方案。",
                style = MaterialTheme.typography.bodySmall
            )
            ThemeOutlinedButton(
                onClick = onOpenDiagnostics,
                modifier = Modifier.fillMaxWidth()
            ) { Text("打开检测与修复…") }
        }

        Box(Modifier.onGloballyPositioned { c -> sectionOffsets["log"] = c.positionInParent().y.toInt() }) { }
        CollapsibleSection(
            title = "运行日志",
            expanded = openSection == "log",
            onToggle = { toggleSection("log") }
        ) {
            Text(
                "记录换图 / 网络 / 翻译 / 服务等运行过程，格式参考 wallpaperc：时间 | [级别] 内容。\n" +
                    "日志保存在 App 私有目录 run.log，可按等级过滤、限制最多保留行数。",
                style = MaterialTheme.typography.bodySmall
            )
            RowSwitch(
                title = "记录运行日志",
                checked = runLogOn,
                onChecked = {
                    runLogOn = it
                    RunLog.setLogEnabled(context, it)
                }
            )
            Text("日志输出等级（越高越详细）", style = MaterialTheme.typography.bodySmall)
            EnumDropdown(
                label = "日志级别",
                items = RunLog.Level.entries,
                selected = runLogLevel,
                itemLabel = { it.label },
                enabled = runLogOn,
                onSelect = { lv ->
                    runLogLevel = lv
                    RunLog.setLevel(context, lv)
                }
            )
            OutlinedTextField(
                value = runLogMaxText,
                onValueChange = { v ->
                    val digits = v.filter { it.isDigit() }.take(5)
                    runLogMaxText = digits
                    val n = digits.toIntOrNull()
                    if (n != null && n in 100..20000 && n != RunLog.maxLines(context)) {
                        RunLog.setMaxLines(context, n)
                    }
                },
                label = { Text("最大保留行数（100–20000，默认 2000）") },
                supportingText = { Text("超出后自动裁掉最旧日志，只保留最近 N 行") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeOutlinedButton(onClick = onOpenRunLog, modifier = Modifier.weight(1f)) { Text("查看日志…") }
                ThemeOutlinedButton(onClick = {
                    RunLog.clear(context)
                    runLogMaxText = RunLog.maxLines(context).toString()
                }, modifier = Modifier.weight(1f)) { Text("清空日志") }
            }
        }

        Box(Modifier.onGloballyPositioned { c -> sectionOffsets["backup"] = c.positionInParent().y.toInt(); sectionOffsets["cache"] = c.positionInParent().y.toInt() }) { }
        CollapsibleSection(
            title = "数据与缓存",
            expanded = openSection == "backup" || openSection == "cache",
            onToggle = { toggleSection("backup") }
        ) {
            Text(
                "通过 GitHub 仓库同步配置（可选同步密钥等敏感项）。不再使用本地文件/剪贴板恢复。",
                style = MaterialTheme.typography.bodySmall
            )
            val syncHint = buildString {
                append(if (settings.gitSyncEnabled) "已启用" else "未启用")
                if (settings.gitRepo.isNotBlank()) append(" · ${settings.gitRepo}")
                if (settings.gitLastUploadAt > 0L) append(" · 有上传记录")
            }
            Text(syncHint, style = MaterialTheme.typography.bodySmall)
            ThemeOutlinedButton(
                onClick = onOpenCloudSync,
                modifier = Modifier.fillMaxWidth()
            ) { Text("打开云同步配置") }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeOutlinedButton(onClick = { cacheConfirm = "cache" }, modifier = Modifier.weight(1f)) { Text("清空缓存文件") }
            ThemeOutlinedButton(onClick = { cacheConfirm = "logs" }, modifier = Modifier.weight(1f)) { Text("清空更换记录") }
        }

        
        }


        Box(Modifier.onGloballyPositioned { c -> sectionOffsets["about"] = c.positionInParent().y.toInt() }) { }
        CollapsibleSection(
            title = "关于与更新",
            expanded = openSection == "about",
            onToggle = { toggleSection("about") }
        ) {
            Text(
                "当前版本 ${BuildConfig.VERSION_NAME.removeSuffix("-debug")}（${BuildConfig.VERSION_CODE}）",
                style = MaterialTheme.typography.bodySmall
            )
            var autoCheck by remember { mutableStateOf(AppUpdateChecker.autoCheckEnabled(context)) }
            var ignoredTag by remember { mutableStateOf(AppUpdateChecker.ignoredTag(context)) }
            var lastCheck by remember { mutableStateOf(AppUpdateChecker.lastCheckAt(context)) }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text("启动时自动检查更新")
                    Text(
                        "最多 6 小时请求一次 GitHub Releases",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Switch(
                    checked = autoCheck,
                    onCheckedChange = {
                        autoCheck = it
                        AppUpdateChecker.setAutoCheckEnabled(context, it)
                    }
                )
            }
            if (lastCheck > 0L) {
                val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
                Text(
                    "上次检查：${fmt.format(Date(lastCheck))}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            ThemeOutlinedButton(
                onClick = {
                    lastCheck = System.currentTimeMillis()
                    onCheckUpdate()
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("立即检查更新") }
            if (ignoredTag.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "已忽略版本 $ignoredTag",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        AppUpdateChecker.clearIgnoredTag(context)
                        ignoredTag = ""
                    }) { Text("恢复提示") }
                }
            }
        }

        } // scroll Column

    } // root Column

    LaunchedEffect(unlocked) {
        if (unlocked && showPinDialog) {
            showPinDialog = false
            pinTempInput = ""
        }
    }

    if (showDirChoice) {
        AlertDialog(
            onDismissRequest = { showDirChoice = false },
            title = { Text("本地兜底目录") },
            text = {
                Text(
                    "当前：" + localDir.ifBlank { "App 私有目录（默认）" } + "\n\n" +
                        "「选择目录」打开系统文件夹选择器，并记住该目录的读写授权；之后「上传壁纸」会把选中的图片复制进去。\n" +
                        "「使用默认目录」恢复为 App 私有目录（其他应用看不到）。"
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        showDirChoice = false
                        pickLocalDirLauncher.launch(null)
                    }) { Text("选择目录…") }
                    TextButton(onClick = {
                        showDirChoice = false
                        localDir = ""
                        localDirUri = ""
                        vm.saveSettings(settings.copy(localFallbackDir = "", localFallbackDirUri = ""))
                        localDirMsg = "已使用默认目录（App 私有目录）"
                    }) { Text("使用默认目录") }
                }
            },
            dismissButton = {
                TextButton(onClick = { showDirChoice = false }) { Text("取消") }
            }
        )
    }

    if (showPinDialog) {
        AlertDialog(
            onDismissRequest = { showPinDialog = false; pinTempInput = "" },
            title = { Text("临时解锁") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("解锁后可查看/编辑敏感配置（含云同步令牌、仓库），5 分钟后自动重新锁定，也可点「立即锁定」")
                    val bioOk = settings.biometricUnlockEnabled && BiometricUnlock.canAuthenticate(context)
                    if (bioOk) {
                        ThemeButton(
                            onClick = {
                                val act = context as? FragmentActivity ?: return@ThemeButton
                                BiometricUnlock.prompt(
                                    activity = act,
                                    onSuccess = { vm.unlockWithBiometric() }
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("指纹 / 面容（优先）") }
                        LaunchedEffect(Unit) {
                            val act = context as? FragmentActivity ?: return@LaunchedEffect
                            BiometricUnlock.prompt(
                                activity = act,
                                onSuccess = { vm.unlockWithBiometric() }
                            )
                        }
                    }
                    if (settings.pinHash.isNotBlank()) {
                        OutlinedTextField(
                            value = pinTempInput,
                            onValueChange = { pinTempInput = it.filter(Char::isDigit).take(8) },
                            label = { Text(if (bioOk) "备用 PIN" else "PIN") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else if (!bioOk) {
                        Text("未设置 PIN，请使用指纹 / 面容解锁", style = MaterialTheme.typography.bodySmall)
                    }
                    pinMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                        Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                if (settings.pinHash.isNotBlank()) {
                    ThemeButton(onClick = { vm.unlock(pinTempInput) }) { Text("PIN 解锁") }
                }
            },
            dismissButton = {
                ThemeOutlinedButton(onClick = { showPinDialog = false; pinTempInput = "" }) { Text("取消") }
            }
        )
    }

    colorPickerTarget?.let { target ->
        val isControl = target == "control"
        val title = if (isControl) "控件文字颜色" else "普通文字颜色"
        val value = if (isControl) controlTextColorHsv else textColorHsv
        AlertDialog(
            onDismissRequest = { colorPickerTarget = null },
            title = { Text("选择$title") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (isControl) "仅作用于按钮与开关，不影响其他普通文字"
                        else "作用于页面标题、说明、状态和其他普通文字",
                        style = MaterialTheme.typography.bodySmall
                    )
                    HsvColorPicker(
                        title = title,
                        value = value,
                        onValueChange = {
                            if (isControl) controlTextColorHsv = it else textColorHsv = it
                        },
                        hint = "拖动色彩区域选择饱和度/明度，下方滑条选择色相"
                    )
                }
            },
            confirmButton = {
                ThemeButton(onClick = { colorPickerTarget = null }) { Text("完成") }
            },
            dismissButton = {
                ThemeOutlinedButton(onClick = { colorPickerTarget = null }) { Text("取消") }
            }
        )
    }

    if (showSettingsSearch) {
        AlertDialog(
            onDismissRequest = { showSettingsSearch = false },
            title = { Text("搜索配置") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = settingsSearch,
                        onValueChange = { settingsSearch = it },
                        label = { Text("板块关键词") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    val q = settingsSearch.trim()
                    val catalog = listOf(
                        "系统核心" to "basic",
                        "超级服务" to "super",
                        "纯度 / 类别" to "basic",
                        "密钥与索引" to "keys",
                        "API Keys" to "keys",
                        "关键词" to "kw",
                        "代理与回退" to "fb",
                        "兜底" to "fb",
                        "网络代理" to "proxy",
                        "环境异常感知" to "bl",
                        "黑名单" to "bl",
                        "命运先机" to "destiny",
                        "定位避让" to "loc",
                        "系统美化" to "ui",
                        "外观" to "ui",
                        "背景" to "bg",
                        "超级智能体" to "ai",
                        "前世今生" to "pastlife",
                        "AI 模型" to "ai",
                        "关键词翻译" to "trans",
                        "应用锁" to "pin",
                        "PIN" to "pin",
                        "数据与缓存" to "backup",
                        "云同步" to "backup",
                        "缓存与日志" to "cache",
                        "运行日志" to "log",
                        "日志" to "log",
                        "关于" to "about",
                        "版本" to "about",
                        "检查更新" to "about",
                        "更新" to "about"
                    )
                    catalog.filter { q.isBlank() || it.first.contains(q, ignoreCase = true) }.forEach { (name, key) ->
                        Text(
                            "· $name",
                            modifier = Modifier.fillMaxWidth().clickable { jumpToSection(key) }
                        )
                    }
                }
            },
            confirmButton = {
                ThemeOutlinedButton(onClick = { showSettingsSearch = false }) { Text("关闭") }
            }
        )
    }

    if (showAccelDialog) {
        AccelPrivacyDialog(
            countdown = accelCountdown,
            onCountdown = { accelCountdown = it },
            onAgree = {
                accelPrivacy = true
                accelOn = true
                proxyOn = false
                superProxyOn = false
                vm.stopSuperProxy()
                showAccelDialog = false
                vm.refreshAccelNodes(accelNodesUrl)
            },
            onDismiss = {
                showAccelDialog = false
                accelOn = false
            }
        )
    }

    if (showWallhavenApiSetup) {
        WallhavenApiSetupDialog(
            onDismiss = { showWallhavenApiSetup = false },
            onSaveKey = { vm.addWallhavenApiKey(it) }
        )
    }

    if (cacheConfirm != null) {
        val isCache = cacheConfirm == "cache"
        AlertDialog(
            onDismissRequest = { cacheConfirm = null },
            title = { Text(if (isCache) "清空缓存文件？" else "清空更换记录？") },
            text = {
                Text(
                    if (isCache) "将删除已下载的壁纸缓存，此操作不可撤销。"
                    else "将删除全部更换历史记录，此操作不可撤销。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (isCache) vm.clearWallpaperCache() else vm.clearLogs()
                    cacheConfirm = null
                }) { Text("确认清空") }
            },
            dismissButton = {
                TextButton(onClick = { cacheConfirm = null }) { Text("取消") }
            }
        )
    }
}




@Composable
private fun PurityChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onDisabledClick: (() -> Unit)? = null,
    onClick: () -> Unit = {}
) {
    fun handleClick() {
        if (enabled) {
            onClick()
        } else {
            onDisabledClick?.invoke()
        }
    }
    if (!enabled) {
        ThemeOutlinedButton(
            onClick = { handleClick() },
            modifier = modifier,
            enabled = false
        ) { Text(label) }
    } else if (selected) {
        ThemeButton(
            onClick = { handleClick() },
            modifier = modifier
        ) { Text(label) }
    } else {
        ThemeOutlinedButton(
            onClick = { handleClick() },
            modifier = modifier
        ) { Text(label) }
    }
}

@Composable
private fun LockedField(label: String, onRequestUnlock: () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().clickable { onRequestUnlock() },
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        OutlinedTextField(
            value = "••••••••\n（已锁定，点击输入 PIN 临时解锁）",
            onValueChange = {},
            enabled = false,
            label = { Text(label) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp),
            minLines = 2,
            maxLines = 4
        )
        Text(
            "点击输入 PIN 临时解锁；解锁 5 分钟内有效，到期或点「立即锁定」后重新锁定",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> EnumDropdown(
    label: String,
    items: List<T>,
    selected: T,
    itemLabel: (T) -> String = {
        when (it) {
            is Purity -> it.label
            is CategoryMode -> it.label
            is SearchSorting -> it.label
            is WallpaperTarget -> it.label
            is ResolutionMode -> it.label
            is BgMode -> it.label
            is UiTextColor -> it.label
            is OrientationFilter -> it.label
            is CacheRetention -> it.label
            is WallpaperFitMode -> it.label
            is TranslateProvider -> it.label
            is CardStyle -> it.label
            is ProxyType -> it.label
            is ProxySelectMode -> it.label
            else -> it.toString()
        }
    },
    enabled: Boolean = true,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { if (enabled) expanded = it }
    ) {
        OutlinedTextField(
            value = if (enabled) itemLabel(selected) else itemLabel(selected) + "（已劫持）",
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { item ->
                DropdownMenuItem(
                    text = { Text(itemLabel(item)) },
                    onClick = {
                        onSelect(item)
                        expanded = false
                    }
                )
            }
        }
    }



}

private data class HsvColorValue(
    val hue: Float,
    val saturation: Float,
    val value: Float
)

private fun hsvFromHex(raw: String): HsvColorValue {
    val hsv = FloatArray(3)
    val color = runCatching { AndroidColor.parseColor(raw) }.getOrDefault(AndroidColor.WHITE)
    AndroidColor.colorToHSV(color, hsv)
    return HsvColorValue(hsv[0], hsv[1], hsv[2])
}

private fun hsvToHex(value: HsvColorValue): String {
    val color = AndroidColor.HSVToColor(
        floatArrayOf(
            value.hue.coerceIn(0f, 360f),
            value.saturation.coerceIn(0f, 1f),
            value.value.coerceIn(0f, 1f)
        )
    )
    return "#%08X".format(color)
}

@Composable
private fun ColorPickerEntry(
    title: String,
    value: HsvColorValue,
    hint: String,
    onClick: () -> Unit
) {
    val selectedColor = Color(AndroidColor.HSVToColor(floatArrayOf(value.hue, value.saturation, value.value)))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(Modifier.size(34.dp).background(selectedColor))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(hint, style = MaterialTheme.typography.bodySmall)
            Text(hsvToHex(value), style = MaterialTheme.typography.bodySmall)
        }
        ThemeOutlinedButton(onClick = onClick) { Text("选择颜色") }
    }
}

@Composable
private fun HsvColorPicker(
    title: String,
    value: HsvColorValue,
    onValueChange: (HsvColorValue) -> Unit,
    hint: String
) {
    val hueColor = Color(AndroidColor.HSVToColor(floatArrayOf(value.hue, 1f, 1f)))
    val selectedColor = Color(AndroidColor.HSVToColor(floatArrayOf(value.hue, value.saturation, value.value)))

    Text(title, style = MaterialTheme.typography.titleSmall)
    Text(hint, style = MaterialTheme.typography.bodySmall)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(42.dp).background(selectedColor))
        Text(hsvToHex(value), style = MaterialTheme.typography.bodySmall)
    }
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(170.dp)
            .pointerInput(value.hue) {
                fun update(position: Offset) {
                    onValueChange(
                        value.copy(
                            saturation = (position.x / size.width).coerceIn(0f, 1f),
                            value = (1f - position.y / size.height).coerceIn(0f, 1f)
                        )
                    )
                }
                detectDragGestures(
                    onDragStart = ::update,
                    onDrag = { change, _ -> update(change.position) }
                )
            }
    ) {
        drawRect(Brush.horizontalGradient(listOf(Color.White, hueColor)))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        drawCircle(
            color = Color.White,
            radius = 9.dp.toPx(),
            center = Offset(size.width * value.saturation, size.height * (1f - value.value))
        )
        drawCircle(
            color = Color.Black,
            radius = 7.dp.toPx(),
            center = Offset(size.width * value.saturation, size.height * (1f - value.value))
        )
    }
    Slider(
        value = value.hue,
        onValueChange = { onValueChange(value.copy(hue = it)) },
        valueRange = 0f..360f,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun AccelPrivacyDialog(
    countdown: Int,
    onCountdown: (Int) -> Unit,
    onAgree: () -> Unit,
    onDismiss: () -> Unit
) {
    androidx.compose.runtime.LaunchedEffect(Unit) {
        var left = 10
        onCountdown(left)
        while (left > 0) {
            kotlinx.coroutines.delay(1000)
            left--
            onCountdown(left)
        }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("加速模式 · 安全与隐私声明") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("请仔细阅读后再决定是否启用：", style = MaterialTheme.typography.titleSmall)
                Text(
                    "1. 加速模式会将本应用网络请求（含 Wallhaven 搜索与图片下载等）经内置或配置的中转节点转发。\n" +
                        "2. 中转方可能看到访问目标、时间与部分流量特征；请仅使用你信任或自建的节点。\n" +
                        "3. API Key 等若出现在请求中，中转方理论上可见，请自行评估风险。\n" +
                        "4. 与「网络代理 / 超级代理」互斥，启用后将关闭用户代理。\n" +
                        "5. 不保证可用性与速度；节点失效时回退系统直连。\n" +
                        "6. 请遵守当地法律法规与 Wallhaven 服务条款。"
                )
                Text(
                    if (countdown > 0) "请阅读满 10 秒后再同意（还剩 ${countdown} 秒）"
                    else "若你已理解风险，可点击同意启用。",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            Button(onClick = onAgree, enabled = countdown <= 0) {
                Text(if (countdown > 0) "请等待 ${countdown}s" else "同意并启用")
            }
        },
        dismissButton = {
            ThemeOutlinedButton(onClick = onDismiss) { Text("不同意") }
        }
    )

}
