package com.kers.killove.jhsy.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kers.killove.jhsy.data.local.LocalFallbackStore
import com.kers.killove.jhsy.data.local.WallpaperDatabase
import com.kers.killove.jhsy.data.prefs.SettingsRepository
import com.kers.killove.jhsy.data.remote.ProxyHttp
import com.kers.killove.jhsy.data.remote.ProxySubscription
import com.kers.killove.jhsy.data.local.NextWallpaperStore
import com.kers.killove.jhsy.domain.ProxySelectMode
import com.kers.killove.jhsy.domain.ProxyType
import com.kers.killove.jhsy.domain.ProxyNode
import com.kers.killove.jhsy.data.remote.WallhavenApi
import com.kers.killove.jhsy.data.wallpaper.SystemWallpaperSetter
import com.kers.killove.jhsy.domain.AppSettings
import com.kers.killove.jhsy.domain.BrainDumpMode
import com.kers.killove.jhsy.domain.AiConfigCodec
import com.kers.killove.jhsy.domain.AiFeature
import com.kers.killove.jhsy.domain.AiModelEntry
import com.kers.killove.jhsy.domain.AiProjectCodec
import com.kers.killove.jhsy.domain.AiProjectConfig
import com.kers.killove.jhsy.domain.AiProviderConfig
import com.kers.killove.jhsy.domain.AiRouter
import com.kers.killove.jhsy.domain.DestinyRule
import com.kers.killove.jhsy.util.DestinyHelper
import com.kers.killove.jhsy.domain.ChangeResult
import com.kers.killove.jhsy.domain.TriggerType
import com.kers.killove.jhsy.domain.AvoidanceLocation
import com.kers.killove.jhsy.util.LocationHelper
import com.kers.killove.jhsy.data.translate.KeywordTranslator
import com.kers.killove.jhsy.domain.WallpaperChanger
import com.kers.killove.jhsy.domain.WallpaperTarget
import com.kers.killove.jhsy.domain.WallpaperFitMode
import com.kers.killove.jhsy.service.ManualChangeService
import com.kers.killove.jhsy.service.WallpaperForegroundService
import com.kers.killove.jhsy.util.SuperServiceController
import com.kers.killove.jhsy.util.ConfigBackup
import com.kers.killove.jhsy.util.GitSync
import com.kers.killove.jhsy.util.AiOneShot
import com.kers.killove.jhsy.util.PastLifeAi
import com.kers.killove.jhsy.util.PastLifeStore
import com.kers.killove.jhsy.worker.GitSyncWorker
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.kers.killove.jhsy.util.AnnihilationStore
import com.kers.killove.jhsy.util.ProcessBridgePrefs
import com.kers.killove.jhsy.util.SuperProxyController
import com.kers.killove.jhsy.util.RunLog
import com.kers.killove.jhsy.util.PinSecurity
import com.kers.killove.jhsy.worker.ChangeWallpaperWorker
import com.kers.killove.jhsy.util.ForegroundAppHelper
import android.app.ActivityManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.content.SharedPreferences
import android.net.Uri
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val settingsRepo = SettingsRepository(app)
    private val dao = WallpaperDatabase.get(app).dao()
    private val api = WallhavenApi()
    private val localStore = LocalFallbackStore(app)
    private val translator = KeywordTranslator()
    private val changer = WallpaperChanger(
        context = app,
        settingsRepo = settingsRepo,
        api = api,
        setter = SystemWallpaperSetter(app),
        dao = dao,
        onProgress = { frac, label ->
            _downloadProgress.value = frac
            _downloadLabel.value = label
            if (label.isNotBlank()) setStatus(label, popup = false)
        },
        localStore = localStore
    )

    val settings: StateFlow<AppSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    init {
        // 升级迁移：旧「模型组声明生效项目」→ 新「项目组选择生效模型」（仅在尚未配置项目组且有模型时执行一次）
        viewModelScope.launch {
            val first = settingsRepo.settingsFlow.first()
            val raw = first.aiProjectGroupsJson.trim()
            if ((raw.isEmpty() || raw == "[]") && AiRouter.models(first).isNotEmpty()) {
                settingsRepo.save(
                    first.copy(
                        aiProjectGroupsJson = AiProjectCodec.toJson(
                            AiRouter.migrateProjectsFromLegacy(first)
                        )
                    )
                )
            }
        }
        viewModelScope.launch {
            settingsRepo.settingsFlow.collect { s ->
                ProxyHttp.applySettings(s)
                scheduleJumpTranslation()
            }
        }
        // 定期从时钟文件 / bridge 同步 last_change 回 DataStore（不依赖进程内存联动）
        viewModelScope.launch {
            val app = getApplication<Application>()
            while (true) {
                runCatching { pullChangeClock(app) }
                runCatching { pullJumpKeywordsBridge(app) }
                runCatching { pullPastLifeLight(app) }
                kotlinx.coroutines.delay(2_000)
            }
        }
    }

    private suspend fun pullChangeClock(app: Application) {
        val b = ProcessBridgePrefs.effectiveLastChangeAt(app)
        _bridgeLastChange.value = b
        val ds = settings.value.lastChangeAt
        if (b > 0L && b > ds + 500L) {
            settingsRepo.setLastChangeAt(b)
        }
    }

    /** 主进程拉取 :svc 写入的跃迁列表文件，使板块先于/同步于来世更新 */
    private suspend fun pullJumpKeywordsBridge(app: Application) {
        val snap = withContext(Dispatchers.IO) {
            ProcessBridgePrefs.readJumpKeywords(app)
        }
        if (snap.updatedAt <= 0L) return
        if (snap.updatedAt <= lastJumpBridgeAt && _liveJumpKeywords.value == snap.keywords) return
        lastJumpBridgeAt = snap.updatedAt
        if (snap.keywords.isNotEmpty()) {
            _liveJumpKeywords.value = snap.keywords
            _liveJumpIndex.value = snap.index
            _liveNaturalRetained.value = snap.retained
            _liveNaturalRecommended.value = snap.recommended
            // 触发翻译缓存刷新（仅缺失词）
            val s = settings.value.copy(
                jumpKeywords = snap.keywords,
                jumpKeywordIndex = snap.index,
                naturalLawRetainedKeywords = snap.retained.ifEmpty { settings.value.naturalLawRetainedKeywords },
                naturalLawRecommendedKeywords = snap.recommended.ifEmpty { settings.value.naturalLawRecommendedKeywords }
            )
            scheduleJumpTranslation(2_500L)
        }
    }

    private suspend fun pullPastLifeLight(app: Application) {
        val st = withContext(Dispatchers.IO) { PastLifeStore.read(app) }
        if (st != _pastLife.value) {
            _pastLife.value = st
        }
    }

    /** 界面 resume 时立刻同步一次桥接时间 */
    fun syncChangeClockFromBridge() {
        viewModelScope.launch {
            pullChangeClock(getApplication())
        }
    }

    /**
     * 概览/首页手动刷新：读时钟文件 → 写回 DataStore，并刷新服务状态与缓存大小。
     */

    /**
     * 本周热词：某词使用超过 20 次则写入本地关键词列表；
     * 已有该词不写入；本地关键词 ≥701 时跳过。
     */
    fun promoteWeeklyHotKeywords() {
        viewModelScope.launch {
            try {
                val s = settings.value
                if (s.keywords.size >= 701) return@launch
                val weekMs = 7L * 24 * 60 * 60 * 1000
                val now = System.currentTimeMillis()
                val weekList = dao.recentList(500).filter { now - it.setAt <= weekMs }
                val counts = weekList
                    .map { it.keyword.trim() }
                    .filter { it.isNotEmpty() }
                    .groupingBy { it }
                    .eachCount()
                val existing = s.keywords.map { it.trim().lowercase() }.toHashSet()
                val toAdd = counts
                    .filter { (kw, c) -> c > 20 && kw.lowercase() !in existing }
                    .keys
                    .toList()
                if (toAdd.isEmpty()) return@launch
                val room = (701 - s.keywords.size).coerceAtLeast(0)
                if (room <= 0) return@launch
                val added = toAdd.take(room)
                val next = s.copy(keywords = s.keywords + added)
                settingsRepo.save(next)
                setStatus("本周热词已写入本地关键词：${added.joinToString("、")}（+${added.size}）", popup = true)
            } catch (e: Exception) {
                // 静默失败，不影响概览
            }
        }
    }

    fun refreshOverview() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            pullChangeClock(app)
            withContext(Dispatchers.IO) {
                runCatching { changer.applyRetentionPolicy(settings.value) }
            }
            refreshServiceStatus()
            refreshCacheSize()
            promoteWeeklyHotKeywords()
            val ts = ProcessBridgePrefs.effectiveLastChangeAt(app)
            val statusMsg = if (ts > 0L) {
                val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                "已刷新 · 上次更换 ${fmt.format(Date(ts))}"
            } else {
                "已刷新 · 尚无更换记录"
            }
            setStatus(statusMsg, popup = true)
        }
    }

    /** 用于 UI 倒计时：取 DataStore 与时钟文件较大者 */
    fun effectiveLastChangeAt(): Long {
        val app = getApplication<Application>()
        return maxOf(settings.value.lastChangeAt, ProcessBridgePrefs.effectiveLastChangeAt(app))
    }

    private var jumpTranslateRetryJob: Job? = null
    private var jumpTranslateRetryRound = 0
    private var jumpTranslateRetryCycle = 0L
    private var jumpTranslateDebounceJob: Job? = null
    private var jumpTranslateFirstRun = true

    /**
     * 等关键词列表稳定后再翻译：一次换图里跃迁词可能更新多次，
     * 立即翻译会翻到一半又变、浪费额度且最终列表可能没翻译。
     */
    private fun scheduleJumpTranslation(delayMs: Long? = null) {
        jumpTranslateDebounceJob?.cancel()
        val delay = delayMs ?: if (jumpTranslateFirstRun) 800L else 5_000L
        jumpTranslateFirstRun = false
        RunLog.d(getApplication(), "关键词翻译已排队：${delay / 1000} 秒后执行（等待列表稳定）")
        jumpTranslateDebounceJob = viewModelScope.launch {
            kotlinx.coroutines.delay(delay)
            runCatching { refreshJumpTranslation(settings.value) }
        }
    }

    private suspend fun refreshJumpTranslation(s: AppSettings) {
        val ctx = getApplication<Application>()
        val cycleId = maxOf(
            s.lastChangeAt,
            ProcessBridgePrefs.effectiveLastChangeAt(ctx)
        ).let { if (it > 0L) it else 0L }
        if (s.translateProvider == com.kers.killove.jhsy.domain.TranslateProvider.Off && !s.translateAiMode) {
            _jumpKeywordsZh.value = emptyMap()
            _annihilationZh.value = emptyMap()
            _illusionZh.value = emptyMap()
            return
        }
        val jumpWords = s.jumpKeywords.map { it.trim() }.filter { it.isNotEmpty() }
        val anniWords = withContext(Dispatchers.IO) { AnnihilationStore.lastRoundBlocked(ctx) }
        val illuWords = withContext(Dispatchers.IO) { com.kers.killove.jhsy.util.IllusionStore.lastRoundIllusory(ctx) }

        RunLog.d(getApplication(), "关键词翻译刷新：跃迁 ${jumpWords.size} 词 / 湮灭 ${anniWords.size} / 虚妄 ${illuWords.size}")
        // 统一用刷新器：缓存按周期管理，缺失词条交给 :translate 子进程翻译
        val cache = withContext(Dispatchers.IO) {
            com.kers.killove.jhsy.data.translate.KeywordTranslationRefresher.refresh(ctx, s)
        }

        fun pick(words: List<String>): Map<String, String> =
            words.mapNotNull { w ->
                val z = cache[w]
                if (z.isNullOrBlank()) null else w to z
            }.toMap()
        _jumpKeywordsZh.value = if (jumpWords.isEmpty()) emptyMap() else pick(jumpWords)
        _annihilationZh.value = if (anniWords.isEmpty()) emptyMap() else pick(anniWords)
        _illusionZh.value = if (illuWords.isEmpty()) emptyMap() else pick(illuWords)

        // 失败词条自动重试（最多 2 轮，20 秒后），避免偶发失败后再也不翻译
        val need = (jumpWords + anniWords + illuWords).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val stillMissing = need.filter { !cache.containsKey(it) }
        if (cycleId != jumpTranslateRetryCycle) {
            jumpTranslateRetryCycle = cycleId
            jumpTranslateRetryRound = 0
        }
        if (stillMissing.isNotEmpty() && jumpTranslateRetryRound < 2) {
            jumpTranslateRetryRound++
            jumpTranslateRetryJob?.cancel()
            jumpTranslateRetryJob = viewModelScope.launch {
                kotlinx.coroutines.delay(20_000L)
                runCatching { refreshJumpTranslation(settings.value) }
            }
        }
    }

    val recent = dao.recent(120)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _status = MutableStateFlow("就绪")
    val status: StateFlow<String> = _status.asStateFlow()

    /** 仅用户点击/改配置触发的状态，用于全局弹窗 */
    private val _statusAlert = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val statusAlert: SharedFlow<String> = _statusAlert.asSharedFlow()

    /** popup=true 时同步弹出状态窗；壁纸进度/轮询等用 false */
    private fun setStatus(msg: String, popup: Boolean = false) {
        _status.value = msg
        if (popup && msg.isNotBlank()) {
            _statusAlert.tryEmit(msg)
        }
    }

    /** 跨进程桥接中的上次更换时间（:svc/:manual 写入，主进程可能更准） */
    private val _bridgeLastChange = MutableStateFlow(0L)
    val bridgeLastChange: StateFlow<Long> = _bridgeLastChange.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _downloadProgress = MutableStateFlow(0f)
    val downloadProgress: StateFlow<Float> = _downloadProgress.asStateFlow()
    private val _downloadLabel = MutableStateFlow("")
    val downloadLabel: StateFlow<String> = _downloadLabel.asStateFlow()

    private val _networkProbe = MutableStateFlow("点击下方按钮检测：本机网络 · Wallhaven · 兜底 API 延迟")
    val networkProbe: StateFlow<String> = _networkProbe.asStateFlow()

    private val _probing = MutableStateFlow(false)
    val probing: StateFlow<Boolean> = _probing.asStateFlow()

    /** 供更换记录等 UI 按需翻译关键词（不改搜索词） */
    suspend fun translateKeywords(words: List<String>): Map<String, String> {
        val s = settings.value
        if (s.translateProvider == com.kers.killove.jhsy.domain.TranslateProvider.Off) return emptyMap()
        return translator.translateList(words.distinct().take(40), s)
    }

    private val _pastLife = MutableStateFlow(PastLifeStore.State())
    val pastLifeState: StateFlow<PastLifeStore.State> = _pastLife.asStateFlow()

    private val _jumpKeywordsZh = MutableStateFlow<Map<String, String>>(emptyMap())
    val jumpKeywordsZh: StateFlow<Map<String, String>> = _jumpKeywordsZh.asStateFlow()

    /** 跨进程桥接的跃迁列表（优先于 DataStore 内存缓存，保证换图后 UI 立刻更新） */
    private val _liveJumpKeywords = MutableStateFlow<List<String>>(emptyList())
    val liveJumpKeywords: StateFlow<List<String>> = _liveJumpKeywords.asStateFlow()
    private val _liveJumpIndex = MutableStateFlow(0)
    val liveJumpIndex: StateFlow<Int> = _liveJumpIndex.asStateFlow()
    private val _liveNaturalRetained = MutableStateFlow<List<String>>(emptyList())
    val liveNaturalRetained: StateFlow<List<String>> = _liveNaturalRetained.asStateFlow()
    private val _liveNaturalRecommended = MutableStateFlow<List<String>>(emptyList())
    val liveNaturalRecommended: StateFlow<List<String>> = _liveNaturalRecommended.asStateFlow()
    private var lastJumpBridgeAt = 0L

    /** 上一轮被湮灭关键词的中文（展示用） */
    private val _annihilationZh = MutableStateFlow<Map<String, String>>(emptyMap())
    val annihilationZh: StateFlow<Map<String, String>> = _annihilationZh.asStateFlow()

    private val _illusionZh = MutableStateFlow<Map<String, String>>(emptyMap())
    val illusionZh: StateFlow<Map<String, String>> = _illusionZh.asStateFlow()

    /** 会话内是否已解锁（进程重启后需重新输入 PIN） */
    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    private val _pinMessage = MutableStateFlow<String?>(null)
    val pinMessage: StateFlow<String?> = _pinMessage.asStateFlow()

    /** 临时解锁有效期（毫秒）：到期自动重新锁定 */
    private val tempUnlockMs = 5 * 60 * 1000L
    private var autoLockJob: Job? = null

    enum class ServiceStatus { Running, Stopped, Abnormal }

    private val _serviceStatus = MutableStateFlow(ServiceStatus.Stopped)
    val serviceStatus: StateFlow<ServiceStatus> = _serviceStatus.asStateFlow()

    private val _cacheBytes = MutableStateFlow(0L)
    val cacheBytes: StateFlow<Long> = _cacheBytes.asStateFlow()

    private val _proxyTestBusy = MutableStateFlow(false)
    val proxyTestBusy = _proxyTestBusy.asStateFlow()
    private var proxyTestJob: Job? = null

    private val _launcherApps = MutableStateFlow<List<com.kers.killove.jhsy.util.LauncherAppInfo>>(emptyList())
    val launcherApps: StateFlow<List<com.kers.killove.jhsy.util.LauncherAppInfo>> = _launcherApps.asStateFlow()

    private val prefs: SharedPreferences =
        getApplication<Application>().getSharedPreferences("jhsy_meta", Context.MODE_PRIVATE)

    private val _onboardingDone = MutableStateFlow(prefs.getBoolean("onboarding_done", false))
    val onboardingDone: StateFlow<Boolean> = _onboardingDone.asStateFlow()

    fun finishOnboarding() {
        prefs.edit().putBoolean("onboarding_done", true).apply()
        _onboardingDone.value = true
    }

    /** 敏感字段是否可见：密钥 / 关键词 / 兜底 API / 云同步凭证 */
    fun keysVisible(s: AppSettings = settings.value): Boolean {
        if (!s.pinEnabled) return true
        // 启用应用锁（PIN 和/或仅生物识别）后：未解锁则隐藏
        return _unlocked.value
    }

    /** 标记为已解锁并启动/续期「临时解锁」计时；到期自动重新锁定 */
    private fun markUnlocked(message: String) {
        _unlocked.value = true
        _pinMessage.value = message
        autoLockJob?.cancel()
        autoLockJob = viewModelScope.launch {
            delay(tempUnlockMs)
            if (_unlocked.value) {
                _unlocked.value = false
                _pinMessage.value = "临时解锁已到期，已重新锁定"
            }
        }
    }

    fun saveSettings(s: AppSettings) {
        viewModelScope.launch {
            val oldFit = settings.value.fitMode
            // 锁定状态下不允许改写敏感字段
            val final = if (!keysVisible(s) && s.pinEnabled) {
                s.copy(
                    apiKeys = settings.value.apiKeys,
                    keywords = settings.value.keywords,
                    keywordsRemoteUrl = settings.value.keywordsRemoteUrl,
                    fallbackApiUrl = settings.value.fallbackApiUrl,
                    jumpKeywords = settings.value.jumpKeywords,
                    keywordsChinese = settings.value.keywordsChinese,
                    translateAiApiKey = settings.value.translateAiApiKey,
                    gitUserName = settings.value.gitUserName,
                    gitUserEmail = settings.value.gitUserEmail,
                    gitToken = settings.value.gitToken,
                    gitRepo = settings.value.gitRepo,
                    gitRepoCustom = settings.value.gitRepoCustom
                )
            } else s
            val wasSuper = settings.value.superProxyEnabled && settings.value.proxyEnabled
            val nowSuper = final.superProxyEnabled && final.proxyEnabled
            val pastOn = final.pastLifeEnabled && final.jumpModeEnabled
            val modelOk = AiRouter.hasAnyConfigured(final)
            val aiReady = final.aiEnabled && modelOk
            val naturalLawOn = final.naturalLawEnabled && final.jumpModeEnabled && aiReady
            val pastOnGated = pastOn && aiReady
            val gated = final.copy(
                pastLifeEnabled = pastOnGated,
                pastLifeDeepExplore = pastOnGated && final.pastLifeDeepExplore,
                pastLifeIsolateSplit = pastOnGated && final.isolateHomeLock && final.pastLifeIsolateSplit,
                naturalLawEnabled = naturalLawOn,
                // 智能翻译仅影响翻译，仍需已配置模型
                translateAiMode = final.translateAiMode && modelOk
            )
            val normalized = BrainDumpMode.enforceIfActive(clearGreenIfNoAvoidPoints(gated))
            settingsRepo.save(normalized)
            // 保存后立即按「缓存与记录」同步清理记录与 wallpapers 缓存
            withContext(Dispatchers.IO) {
                runCatching { changer.applyRetentionPolicy(normalized) }
            }
            if (wasSuper && !nowSuper) {
                withContext(Dispatchers.IO) {
                    SuperProxyController.stop(getApplication())
                }
                ProxyHttp.setSuperRunning(false)
                ProxyHttp.applySettings(getApplication(), final)
            }
            RunLog.i(getApplication(), "设置已保存：自动更换=${if (normalized.enabled) "开" else "关"} 间隔=${normalized.intervalMinutes}分钟 省流量=${if (normalized.dataSaverEnabled) "开" else "关"}")
            applySchedule(normalized)
            GitSyncWorker.schedule(getApplication(), normalized.gitUploadIntervalMinutes)
            if (normalized.fitMode != oldFit) {
                reapplyCurrentWallpapers(normalized)
            } else {
                setStatus(
                    "设置已保存（关键词 ${final.keywords.size} 个，跃迁 ${final.jumpKeywords.size} 个，密钥 ${final.apiKeys.size} 个）",
                    popup = true
                )
            }
        }
    }

    /**
     * 不重新下载，用历史记录里最近的桌面/锁屏缓存图，按当前铺满方式再设一次。
     */
    fun reapplyCurrentWallpapers(s: AppSettings = settings.value) {
        viewModelScope.launch {
            reapplyCurrentWallpapersSuspend(s)
        }
    }

    private suspend fun reapplyCurrentWallpapersSuspend(s: AppSettings) {
        _busy.value = true
        setStatus("铺满方式已更新，正在用当前壁纸重新设置…", popup = true)
        try {
            val list = dao.recentList(40)
            fun match(e: com.kers.killove.jhsy.data.local.WallpaperEntity, keys: List<String>): Boolean {
                val path = e.path.lowercase()
                val id = e.id.lowercase()
                return keys.any { path.contains(it) || id.contains(it) }
            }
            val homeEnt = list.firstOrNull { match(it, listOf("_home", "home")) }
                ?: list.firstOrNull { match(it, listOf("_both", "both")) }
                ?: list.firstOrNull()
            val lockEnt = list.firstOrNull { match(it, listOf("_lock", "lock")) }
                ?: list.firstOrNull { match(it, listOf("_both", "both")) }
                ?: homeEnt

            val setter = SystemWallpaperSetter(getApplication())
            var ok = 0
            var fail = 0

            suspend fun applyOne(path: String?, target: WallpaperTarget) {
                if (path.isNullOrBlank()) {
                    fail++
                    return
                }
                val f = File(path)
                if (!f.exists() || f.length() < 32L) {
                    fail++
                    return
                }
                if (setter.setFromFile(f, target, s.fitMode)) ok++ else fail++
            }

            when (s.target) {
                WallpaperTarget.Home -> applyOne(homeEnt?.path, WallpaperTarget.Home)
                WallpaperTarget.Lock -> applyOne(lockEnt?.path, WallpaperTarget.Lock)
                WallpaperTarget.Both -> {
                    if (s.isolateHomeLock) {
                        applyOne(homeEnt?.path, WallpaperTarget.Home)
                        applyOne(lockEnt?.path, WallpaperTarget.Lock)
                    } else {
                        // 非隔离：用最新一张对 Both
                        val any = homeEnt ?: lockEnt
                        applyOne(any?.path, WallpaperTarget.Both)
                    }
                }
            }

            setStatus(when {
                ok > 0 && fail == 0 -> "铺满方式「${s.fitMode.label}」已应用到当前壁纸（未重新下载）"
                ok > 0 -> "铺满已部分应用（成功 $ok，失败 $fail），请确认缓存图仍在"
                else -> "没有可用的本地壁纸缓存，请先更换一次壁纸"
            }, popup = true)
        } catch (e: Exception) {
            setStatus("重新设置失败：${e.message}", popup = true)
        } finally {
            _busy.value = false
        }
    }


    /** 备份配置到应用专属目录，并复制 JSON 到剪贴板。不含 PIN。 */
    fun backupConfig() {
        viewModelScope.launch {
            try {
                val s = settings.value
                val file = ConfigBackup.writeToFile(getApplication(), s)
                val json = ConfigBackup.toJson(s)
                val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("jhsy_config", json))
                setStatus("配置已备份（不含 PIN）\n${file.absolutePath}\n并已复制到剪贴板", popup = true)
            } catch (e: Exception) {
                setStatus("备份失败：${e.message}", popup = true)
            }
        }
    }

    /** 从默认备份文件恢复；保留当前 PIN。 */
    fun restoreConfigFromFile() {
        viewModelScope.launch {
            try {
                val ctx = getApplication<Application>()
                val file = ConfigBackup.defaultFile(ctx)
                if (!file.exists()) {
                    setStatus("备份文件不存在\n${file.absolutePath}\n请先点「备份配置」或使用「从 JSON 恢复」", popup = true)
                    return@launch
                }
                val restored = ConfigBackup.readFromFile(ctx, settings.value, file)
                applyRestored(restored, "默认文件")
            } catch (e: Exception) {
                e.printStackTrace()
                setStatus("恢复失败：${e.message ?: e.javaClass.simpleName}", popup = true)
            }
        }
    }

    /** 从任意路径/内容恢复（SAF 选文件后调用） */
    fun restoreConfigFromPath(path: String) {
        viewModelScope.launch {
            try {
                val f = File(path)
                if (!f.exists() || !f.canRead()) {
                    setStatus("无法读取：$path", popup = true)
                    return@launch
                }
                val restored = ConfigBackup.fromJson(f.readText(Charsets.UTF_8), settings.value)
                applyRestored(restored, "所选路径")
            } catch (e: Exception) {
                setStatus("恢复失败：${e.message}", popup = true)
            }
        }
    }

    fun restoreConfigFromUriText(text: String) {
        restoreConfigFromJson(text)
    }

    
    /**
     * 将缓存壁纸写入系统相册 Pictures/JHSY。
     * [onDone] 主线程回调 (成功, 提示文案)，预览页即时反馈并防连点。
     */
    fun saveWallpaperToGallery(path: String, onDone: ((Boolean, String) -> Unit)? = null) {
        viewModelScope.launch {
            try {
                val ok = withContext(Dispatchers.IO) {
                    saveFileToGallery(getApplication(), path)
                }
                val msg = if (ok) "已保存到相册 Pictures/JHSY" else "保存失败：文件不存在或无法写入"
                setStatus(msg, popup = true)
                onDone?.invoke(ok, msg)
            } catch (e: Exception) {
                val msg = "保存到相册失败：${e.message}"
                setStatus(msg, popup = true)
                onDone?.invoke(false, msg)
            }
        }
    }

    private fun saveFileToGallery(context: android.content.Context, path: String): Boolean {
        val file = java.io.File(path)
        if (!file.isFile) return false
        val resolver = context.contentResolver
        val name = file.name.ifBlank { "jhsy_${System.currentTimeMillis()}.jpg" }
        val mime = when {
            name.endsWith(".png", true) -> "image/png"
            name.endsWith(".webp", true) -> "image/webp"
            else -> "image/jpeg"
        }
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, mime)
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                put(
                    android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                    android.os.Environment.DIRECTORY_PICTURES + "/JHSY"
                )
                put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        resolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { ins -> ins.copyTo(out) }
        } ?: return false
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            values.clear()
            values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        return true
    }

    fun exportHistoryToUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val list = dao.recentList(200)
                val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                fun esc(s: String): String {
                    val v = s.replace("\"", "\"\"")
                    return if (v.contains(',') || v.contains('"') || v.contains('\n')) "\"$v\"" else v
                }
                val sb = StringBuilder()
                sb.append("id,setAt,trigger,source,category,purity,keyword,width,height,aspectRatio,fileSizeBytes,path,sourceUrl\n")
                for (item in list) {
                    val trigger = com.kers.killove.jhsy.domain.TriggerType.fromCode(item.triggerType).label
                    sb.append(
                        listOf(
                            esc(item.id),
                            esc(fmt.format(Date(item.setAt))),
                            esc(trigger),
                            esc(item.source),
                            esc(item.category),
                            esc(item.purity),
                            esc(item.keyword),
                            item.width.toString(),
                            item.height.toString(),
                            if (item.width > 0 && item.height > 0)
                                "%.4f".format(item.width.toDouble() / item.height.toDouble())
                            else "",
                            item.fileSize.toString(),
                            esc(item.path),
                            esc(item.sourceUrl)
                        ).joinToString(",")
                    )
                    sb.append('\n')
                }
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    // UTF-8 BOM for Excel
                    out.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                    out.write(sb.toString().toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException("无法写入所选位置")
                setStatus("已导出 ${list.size} 条更换记录到所选文件", popup = true)
            } catch (e: Exception) {
                setStatus("导出更换记录失败：${e.message}", popup = true)
            }
        }
    }



    /** 拉取远程加速节点 JSON 列表。 */
    fun refreshAccelNodes(url: String = settings.value.accelNodesRemoteUrl) {
        val u = url.trim()
        viewModelScope.launch {
            try {
                if (u.isEmpty()) {
                    com.kers.killove.jhsy.data.remote.BuiltinAccelNodes.setRemoteNodes(emptyList())
                    return@launch
                }
                val text = withContext(Dispatchers.IO) {
                    val conn = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                    conn.connectTimeout = 12_000
                    conn.readTimeout = 20_000
                    conn.instanceFollowRedirects = true
                    conn.requestMethod = "GET"
                    conn.setRequestProperty("User-Agent", "JHSY-AccelNodes/1")
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val body = stream?.bufferedReader()?.readText().orEmpty()
                    conn.disconnect()
                    if (code !in 200..299) throw IllegalStateException("HTTP $code")
                    body
                }
                val nodes = com.kers.killove.jhsy.data.remote.BuiltinAccelNodes.parseJson(text)
                com.kers.killove.jhsy.data.remote.BuiltinAccelNodes.setRemoteNodes(nodes)
                setStatus("加速节点已更新：${nodes.size} 个", popup = true)
            } catch (e: Exception) {
                setStatus("加速节点拉取失败：${e.message}", popup = true)
            }
        }
    }

    fun backupFilePath(): String = ConfigBackup.defaultFile(getApplication()).absolutePath

    fun backupConfigToUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val json = ConfigBackup.toJson(settings.value)
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException("无法写入所选位置")
                // 同时写默认文件
                ConfigBackup.writeToFile(getApplication(), settings.value)
                setStatus("已备份到所选公共位置（不含 PIN）", popup = true)
            } catch (e: Exception) {
                setStatus("备份失败：${e.message}", popup = true)
            }
        }
    }

    fun restoreConfigFromUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val text = getApplication<Application>().contentResolver.openInputStream(uri)?.use { ins ->
                    BufferedReader(InputStreamReader(ins, Charsets.UTF_8)).readText()
                } ?: throw IllegalStateException("无法读取所选文件")
                val restored = ConfigBackup.fromJson(text, settings.value)
                applyRestored(restored, "所选文件")
            } catch (e: Exception) {
                setStatus("恢复失败：${e.message}", popup = true)
            }
        }
    }


    /** 从粘贴的 JSON 恢复；保留当前 PIN。 */
    fun restoreConfigFromJson(json: String) {
        if (json.isBlank()) {
            setStatus("请先粘贴备份 JSON", popup = true)
            return
        }
        viewModelScope.launch {
            try {
                applyRestored(ConfigBackup.fromJson(json, settings.value), "JSON")
            } catch (e: Exception) {
                setStatus("恢复失败：${e.message}", popup = true)
            }
        }
    }

    /**
     * 从远程 URL 导入完整配置备份（JSON）。
     * 不含 PIN；超级代理本机路径换机后需重新选择文件。
     */
    fun importRemoteConfig(url: String) {
        val u = url.trim()
        if (u.isEmpty()) {
            setStatus("请填写远程配置 URL", popup = true)
            return
        }
        viewModelScope.launch {
            try {
                setStatus("正在拉取远程配置…", popup = true)
                val json = withContext(Dispatchers.IO) {
                    ConfigBackup.fetchRemoteJson(u)
                }
                applyRestored(ConfigBackup.fromJson(json, settings.value), "远程配置")
            } catch (e: Exception) {
                setStatus("远程配置导入失败：${e.message}", popup = true)
            }
        }
    }

    private suspend fun applyRestored(restored: AppSettings, source: String) {
        // 关闭超级代理开关时若内核在跑，先停（路径可能已变）
        if (!restored.superProxyEnabled || !restored.proxyEnabled) {
            withContext(Dispatchers.IO) {
                SuperProxyController.stop(getApplication())
            }
            ProxyHttp.setSuperRunning(false)
        }
        settingsRepo.save(restored)
        applySchedule(restored)
        ProxyHttp.applySettings(getApplication(), restored)
        setStatus("已从${source}恢复（不含 PIN；本机 PIN 未改动）", popup = true)
    }

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val current = settings.value.copy(enabled = enabled)
            settingsRepo.save(current)
            applySchedule(current)
            // 立即刷新概览服务状态，避免 settings Flow 滞后仍显示「运行中」
            if (!enabled) {
                _serviceStatus.value = ServiceStatus.Stopped
            } else {
                refreshServiceStatus()
            }
            setStatus(if (enabled) "已开启自动更换" else "已停止", popup = true)
            RunLog.i(getApplication(), "自动更换开关：${if (enabled) "开启" else "关闭"}")
        }
    }


    /** 壁纸预下载状态：成功 / 失败 / 未完成 */
    fun prefetchStatusLabel(): String {
        val s = settings.value
        return NextWallpaperStore(getApplication()).statusLabel(s.target, s.isolateHomeLock)
    }

    fun isPrefetchReady(): Boolean {
        val s = settings.value
        return NextWallpaperStore(getApplication()).isReadyForSettings(s.target, s.isolateHomeLock)
    }

    /**
     * 将下一次自动更换安排到约 1 分钟后，并立即唤起正常自动更换服务。
     * 不能把上次更换时间直接写成过去时间，否则服务未运行时不会自行醒来，
     * 且跨进程时钟可能继续显示旧的下次更换时间。
     */
    fun zeroWaitTimer() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val s = settings.value
            if (!NextWallpaperStore(app).isReadyForSettings(s.target, s.isolateHomeLock)) {
                setStatus("预下载未成功，无法归零等待", popup = true)
                return@launch
            }
            val now = System.currentTimeMillis()
            val intervalMs = s.intervalMinutes.coerceIn(5, 180) * 60_000L
            val nextAt = now + 60_000L
            val scheduledLastChangeAt = nextAt - intervalMs
            settingsRepo.setLastChangeAt(scheduledLastChangeAt)
            ProcessBridgePrefs.setLastChangeAt(app, scheduledLastChangeAt)
            _bridgeLastChange.value = scheduledLastChangeAt
            // 同时注册系统到点唤醒；即使 :svc 被系统挂起，也会在到期时进入自动更换流程。
            WallpaperForegroundService.scheduleDueAlarm(app, nextAt)
            // 归零按钮不能只改时间戳；确保 :svc 已运行，之后走与正常到期完全相同的流程。
            WallpaperForegroundService.start(app)
            setStatus("等待时间已归零，将在约 1 分钟后执行正常更换", popup = true)
        }
    }

    fun changeNow() {
        if (_busy.value) return
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            if (ProcessBridgePrefs.isChanging(ctx)) {
                setStatus("已有更换在进行中，请稍候", popup = true)
                return@launch
            }
            _busy.value = true
            _downloadProgress.value = 0f
            _downloadLabel.value = ""
            setStatus("已交由 :manual 进程当场下载更换…", popup = false)
            ProcessBridgePrefs.setStatusHint(ctx, "已交由 :manual 进程当场下载更换…")
            // 第三进程 :manual：当场下载、不用预缓存、不触发定时，换完即死
            ManualChangeService.start(ctx)
            // 轮询跨进程 bridge 文件（最长 3 分钟）
            val started = System.currentTimeMillis()
            var lastHint = ""
            var sawBusy = false
            while (System.currentTimeMillis() - started < 180_000L) {
                delay(400)
                val changing = ProcessBridgePrefs.isChanging(ctx)
                if (changing) sawBusy = true
                val hint = ProcessBridgePrefs.statusHint(ctx)
                if (hint.isNotBlank() && hint != lastHint) {
                    lastHint = hint
                    setStatus(hint, popup = false)
                }
                // 曾进入更换且已释放锁 → 结束
                if (sawBusy && !changing) {
                    val finalHint = ProcessBridgePrefs.statusHint(ctx)
                    if (finalHint.isNotBlank()) setStatus(finalHint, popup = false)
                    break
                }
                // 未抢到锁但已有终态文案
                if (!changing &&
                    ProcessBridgePrefs.statusHintAt(ctx) >= started &&
                    hint.isNotBlank() &&
                    (hint.startsWith("已设置") || hint.startsWith("失败") || hint.contains("已有更换"))
                ) {
                    setStatus(hint, popup = false)
                    break
                }
            }
            if (_status.value.contains("已交由")) {
                val h = ProcessBridgePrefs.statusHint(ctx)
                if (h.isNotBlank() && !h.contains("已交由")) setStatus(h, popup = false)
                else if (_status.value.contains("已交由")) setStatus("更换流程已结束", popup = false)
            }
            // 手动不改定时时钟；仅刷新桥接读数供展示（仍是自动上次时间）
            _bridgeLastChange.value = ProcessBridgePrefs.lastChangeAt(ctx)
            _busy.value = false
            _downloadProgress.value = 0f
            _downloadLabel.value = ""
        }
    }

    fun importKeywordsFromUrl(url: String, replace: Boolean = true) {
        if (url.isBlank()) {
            setStatus("请填写远程关键词 URL", popup = true)
            return
        }
        viewModelScope.launch {
            _busy.value = true
            setStatus("正在导入关键词…", popup = true)
            try {
                val remote = api.fetchRemoteKeywordList(url.trim())
                if (remote.isEmpty()) {
                    setStatus("远程列表为空", popup = true)
                } else {
                    val merged = if (replace) remote
                    else (settings.value.keywords + remote).distinct()
                    val next = settings.value.copy(
                        keywords = merged,
                        keywordsRemoteUrl = url.trim()
                    )
                    settingsRepo.save(next)
                    setStatus("已导入 ${remote.size} 个关键词", popup = true)
                }
            } catch (e: Exception) {
                setStatus("导入失败：${e.message}", popup = true)
            }
            _busy.value = false
        }
    }

    fun localFallbackInfo(): String {
        val s = settings.value
        val dir = localStore.resolveDir(s)
        val n = localStore.listImages(s).size
        return "${dir.absolutePath}（${n} 张图）"
    }

    /** 上传壁纸后递增，供设置页刷新「当前目录 / 张数」展示 */
    private val _localFallbackRevision = MutableStateFlow(0)
    val localFallbackRevision: StateFlow<Int> = _localFallbackRevision.asStateFlow()

    /**
     * 把相册 / 文件选择器选中的壁纸复制到本地兜底目录。
     * - 目录为空：写入 App 私有默认目录
     * - 目录来自「选择目录」：用持久化的 SAF tree URI 写入
     */
    fun importLocalWallpaperUris(uris: List<Uri>, dirPath: String, treeUriString: String) {
        if (uris.isEmpty()) return
        val app = getApplication<Application>()
        val dir = dirPath.trim()
        val treeUri = treeUriString.trim().takeIf { it.isNotEmpty() }
            ?.let { runCatching { Uri.parse(it) }.getOrNull() }
        if (dir.isNotEmpty() && treeUri == null) {
            setStatus("该目录还没有写入授权：请先点「选择目录」重新选一次，再上传壁纸", popup = true)
            return
        }
        viewModelScope.launch {
            val target = if (dir.isEmpty()) {
                File(app.filesDir, "local_fallback")
            } else {
                File(dir)
            }
            _busy.value = true
            setStatus("正在上传 ${uris.size} 张壁纸…", popup = false)
            RunLog.i(app, "开始导入本地壁纸：${uris.size} 张 → ${target.absolutePath}")
            val result = withContext(Dispatchers.IO) {
                com.kers.killove.jhsy.data.local.LocalWallpaperImporter.import(app, target, treeUri, uris)
            }
            _busy.value = false
            result.fold(
                onSuccess = { n ->
                    _localFallbackRevision.value++
                    RunLog.i(app, "导入本地壁纸成功：$n 张 → ${target.absolutePath}")
                    setStatus("已上传 $n 张壁纸到 ${target.absolutePath}", popup = true)
                },
                onFailure = { e ->
                    RunLog.e(app, "导入本地壁纸失败：${e.message}")
                    setStatus("上传失败：${e.message}", popup = true)
                }
            )
        }
    }

    fun unlock(pin: String) {
        val s = settings.value
        if (!s.pinEnabled) {
            markUnlocked("已解锁")
            return
        }
        if (s.pinHash.isBlank()) {
            _pinMessage.value = if (s.biometricUnlockEnabled) "请使用指纹 / 面容解锁" else "未设置 PIN"
            return
        }
        if (PinSecurity.verify(pin, s.pinHash)) {
            markUnlocked("已解锁")
            setStatus("PIN 解锁成功", popup = true)
        } else {
            _pinMessage.value = "PIN 错误"
        }
    }

    fun unlockWithBiometric() {
        val s = settings.value
        if (!s.pinEnabled || !s.biometricUnlockEnabled) {
            _pinMessage.value = "未开启生物识别解锁"
            return
        }
        markUnlocked("已解锁")
        setStatus("生物识别解锁成功", popup = true)
    }

    fun lockNow() {
        autoLockJob?.cancel()
        autoLockJob = null
        _unlocked.value = false
        _pinMessage.value = "已锁定"
        setStatus("已锁定，密钥/关键词/兜底 API 已隐藏", popup = false)
    }

    fun setPinWithConfirm(newPin: String, confirmPin: String) {
        if (newPin != confirmPin) {
            _pinMessage.value = "两次 PIN 不一致"
            return
        }
        setPin(newPin, enable = true)
    }

    fun setPin(newPin: String, enable: Boolean) {
        viewModelScope.launch {
            if (enable) {
                if (!PinSecurity.isValidPinFormat(newPin)) {
                    _pinMessage.value = "PIN 需为 4～8 位数字"
                    return@launch
                }
                val next = settings.value.copy(
                    pinEnabled = true,
                    pinHash = PinSecurity.hash(newPin),
                    patternHash = ""
                )
                settingsRepo.save(next)
                markUnlocked("PIN 已设置")
                setStatus("PIN 已启用", popup = true)
            } else {
                if (settings.value.pinEnabled && !_unlocked.value) {
                    _pinMessage.value = "请先解锁再关闭应用锁"
                    return@launch
                }
                val next = settings.value.copy(
                    pinEnabled = false,
                    pinHash = "",
                    patternHash = "",
                    biometricUnlockEnabled = false
                )
                settingsRepo.save(next)
                markUnlocked("应用锁已关闭")
                setStatus("应用锁已关闭", popup = true)
            }
        }
    }

    /** 开启生物识别；允许空 PIN（仅指纹/面容） */
    fun setBiometricUnlock(enabled: Boolean) {
        viewModelScope.launch {
            val s = settings.value
            if (enabled) {
                if (!_unlocked.value && s.pinEnabled) {
                    _pinMessage.value = "请先解锁再修改生物识别"
                    return@launch
                }
                settingsRepo.save(
                    s.copy(
                        pinEnabled = true,
                        biometricUnlockEnabled = true,
                        patternHash = ""
                    )
                )
                markUnlocked(
                    if (s.pinHash.isBlank()) "已开启仅生物识别应用锁（未设 PIN）"
                    else "已开启生物识别解锁"
                )
                setStatus("生物识别解锁已开启", popup = true)
            } else {
                if (s.pinEnabled && !_unlocked.value) {
                    _pinMessage.value = "请先解锁再关闭生物识别"
                    return@launch
                }
                val stillLock = s.pinHash.isNotBlank()
                settingsRepo.save(
                    s.copy(
                        biometricUnlockEnabled = false,
                        pinEnabled = stillLock,
                        patternHash = ""
                    )
                )
                _pinMessage.value = if (stillLock) "已关闭生物识别（仍保留 PIN）" else "已关闭应用锁"
            }
        }
    }



    fun testNetwork() {
        if (_probing.value) return
        viewModelScope.launch {
            _probing.value = true
            _networkProbe.value = "检测中…"
            val s = settings.value
            val lines = mutableListOf<String>()

            // 本机网络
            val cm = getApplication<Application>()
                .getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
                as android.net.ConnectivityManager
            val net = cm.activeNetwork
            val caps = net?.let { cm.getNetworkCapabilities(it) }
            val hasNet = caps?.hasCapability(
                android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET
            ) == true
            val validated = caps?.hasCapability(
                android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED
            ) == true
            lines += if (hasNet) {
                "本机网络：已连接" + if (validated) "（已验证）" else "（未验证）"
            } else {
                "本机网络：不可用"
            }

            // Wallhaven
            val wh = api.probeWallhaven(s.nextApiKey())
            lines += if (wh.ok) {
                "Wallhaven：${wh.latencyMs} ms · ${wh.detail}"
            } else {
                "Wallhaven：失败 ${wh.latencyMs} ms · ${wh.detail}"
            }

            // 兜底 API（支持多行多个）
            val fbList = s.fallbackApiUrls()
            if (fbList.isEmpty()) {
                lines += "兜底 API：未配置有效 URL"
            } else {
                lines += "兜底 API：共 ${fbList.size} 个"
                for ((i, raw) in fbList.withIndex()) {
                    val url = raw
                        .replace("{width}", s.minWidth.toString())
                        .replace("{height}", s.minHeight.toString())
                        .replace("{w}", s.minWidth.toString())
                        .replace("{h}", s.minHeight.toString())
                    val r = api.probeUrl("兜底#${i + 1}", url)
                    lines += if (r.ok) {
                        "  #${i + 1}：${r.latencyMs} ms · ${r.detail}"
                    } else {
                        "  #${i + 1}：失败 ${r.latencyMs} ms · ${r.detail}"
                    }
                }
            }

            // 背景 API（若与任一兜底不同）
            val bg = s.bgApiUrl.trim()
            if (bg.isNotBlank() && bg !in fbList) {
                val r = api.probeUrl("背景 API", bg)
                lines += if (r.ok) {
                    "背景 API：${r.latencyMs} ms · ${r.detail}"
                } else {
                    "背景 API：失败 ${r.latencyMs} ms · ${r.detail}"
                }
            }

            _networkProbe.value = lines.joinToString("\n")
            _probing.value = false
        }
    }



    fun setBrainDumpMode(enabled: Boolean) {
        viewModelScope.launch {
            val cur = settings.value
            if (cur.brainDumpMode == enabled) return@launch
            if (enabled) {
                val snap = BrainDumpMode.snapshotJson(cur)
                settingsRepo.saveBrainDumpBackup(snap)
                val next = BrainDumpMode.apply(cur)
                settingsRepo.save(next)
                applySchedule(next)
                setStatus("已开启呆瓜模式（相关设置已接管，关闭后可还原）", popup = true)
            } else {
                val backup = settingsRepo.loadBrainDumpBackup()
                val restored = if (!backup.isNullOrBlank()) {
                    BrainDumpMode.restore(cur, backup)
                } else {
                    cur.copy(brainDumpMode = false)
                }
                settingsRepo.save(restored)
                settingsRepo.clearBrainDumpBackup()
                applySchedule(restored)
                setStatus("已关闭呆瓜模式（已尝试还原原配置）", popup = true)
            }
        }
    }

    fun setOverviewMinimal(enabled: Boolean) {
        viewModelScope.launch {
            val next = settings.value.copy(overviewMinimalMode = enabled)
            settingsRepo.save(next)
            setStatus(if (enabled) "已开启极简模式" else "已关闭极简模式", popup = false)
        }
    }

    fun setWallpaperPreviewEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.save(settings.value.copy(showWallpaperPreview = enabled))
            setStatus(if (enabled) "已开启壁纸预览" else "已关闭壁纸预览", popup = false)
        }
    }

    /**
     * 先校验 Wallhaven API Key，仅有效才写入本地。
     * @param onResult ok / 说明（可选回调给 UI）
     */
    fun addWallhavenApiKey(key: String, onResult: ((Boolean, String) -> Unit)? = null) {
        val clean = key.trim()
        if (clean.isBlank()) {
            onResult?.invoke(false, "密钥为空")
            return
        }
        viewModelScope.launch {
            setStatus("正在检测 API Key 有效性…", popup = false)
            val probe = try {
                api.validateApiKey(clean)
            } catch (e: Exception) {
                setStatus("API Key 检测失败：${e.message}", popup = true)
                onResult?.invoke(false, e.message ?: "检测失败")
                return@launch
            }
            if (!probe.ok) {
                val msg = "API Key 无效，未写入本地：${probe.detail}"
                setStatus(msg, popup = true)
                onResult?.invoke(false, probe.detail)
                return@launch
            }
            val keys = (settings.value.apiKeys + clean).map { it.trim() }.filter { it.isNotBlank() }.distinct()
            settingsRepo.save(settings.value.copy(apiKeys = keys))
            val msg = "API Key 有效并已保存（${probe.detail}）"
            setStatus(msg, popup = true)
            onResult?.invoke(true, probe.detail)
        }
    }


    fun gitSyncUpload() {
        viewModelScope.launch {
            _busy.value = true
            try {
                val s = settings.value
                RunLog.i(getApplication(), "云同步上传开始")
                val r = withContext(Dispatchers.IO) { GitSync.upload(getApplication(), s) }
                if (r.isSuccess) {
                    settingsRepo.save(s.copy(gitLastUploadAt = System.currentTimeMillis()))
                    RunLog.i(getApplication(), "云同步上传成功：${r.getOrNull() ?: ""}")
                    setStatus(r.getOrNull() ?: "上传成功", popup = false)
                } else {
                    RunLog.e(getApplication(), "云同步上传失败：${r.exceptionOrNull()?.message}")
                    setStatus("上传失败：${r.exceptionOrNull()?.message}", popup = false)
                }
            } finally {
                _busy.value = false
            }
        }
    }

    fun gitSyncDownload() {
        viewModelScope.launch {
            _busy.value = true
            try {
                val s = settings.value
                RunLog.i(getApplication(), "云同步拉取开始")
                val r = withContext(Dispatchers.IO) { GitSync.download(s) }
                if (r.isFailure) {
                    RunLog.e(getApplication(), "云同步拉取失败：${r.exceptionOrNull()?.message}")
                    setStatus("拉取失败：${r.exceptionOrNull()?.message}", popup = false)
                    return@launch
                }
                RunLog.i(getApplication(), "云同步拉取成功：${r.getOrNull()?.length ?: 0} 字节")
                val json = r.getOrNull().orEmpty()
                val restored = ConfigBackup.fromJson(json, s)
                // 保留本机 Git 凭证与 PIN、运行时状态
                val merged = restored.copy(
                    pinHash = s.pinHash,
                    pinEnabled = s.pinEnabled,
                    gitSyncEnabled = s.gitSyncEnabled,
                    gitUserName = s.gitUserName,
                    gitUserEmail = s.gitUserEmail,
                    gitToken = s.gitToken,
                    gitRepo = s.gitRepo,
                    gitBranch = s.gitBranch,
                    gitUploadIntervalMinutes = s.gitUploadIntervalMinutes,
                    gitSyncBasic = s.gitSyncBasic,
                    gitSyncApiKeys = s.gitSyncApiKeys,
                    gitSyncKeywords = s.gitSyncKeywords,
                    gitSyncJump = s.gitSyncJump,
                    gitSyncDestiny = s.gitSyncDestiny,
                    gitSyncBlacklist = s.gitSyncBlacklist,
                    gitSyncLocation = s.gitSyncLocation,
                    gitSyncProxy = s.gitSyncProxy,
                    gitSyncTranslate = s.gitSyncTranslate,
                    gitSyncUi = s.gitSyncUi,
                    gitLastDownloadAt = System.currentTimeMillis(),
                    gitLastUploadAt = s.gitLastUploadAt,
                    locationInAvoidZone = s.locationInAvoidZone,
                    locationSavedPurity = s.locationSavedPurity,
                    locationSavedForceLocal = s.locationSavedForceLocal,
                    lastChangeAt = s.lastChangeAt
                )
                settingsRepo.save(merged)
                ProcessBridgePrefs.sync(getApplication(), merged)
                ProcessBridgePrefs.writeBlacklist(getApplication(), merged.blacklistPackages)
                ProcessBridgePrefs.writeAvoidLocationsJson(getApplication(), merged.avoidanceLocationsJson)
                GitSyncWorker.schedule(getApplication(), merged.gitUploadIntervalMinutes)
                setStatus("已从 Git 同步到本地", popup = true)
            } catch (e: Exception) {
                setStatus("同步失败：${e.message}", popup = false)
            } finally {
                _busy.value = false
            }
        }
    }


    /** 清空跃迁列表，下次搜索回退到本地关键词，成功后会重新写入跃迁列表 */


    /** 检测 AI：按模型组优先级尝试 GENERAL 功能 */
    fun testAiModelAvailability() {
        viewModelScope.launch {
            val s = settings.value
            if (!s.aiEnabled) {
                setStatus("请先在「AI 模型」中开启 AI", popup = true)
                return@launch
            }
            if (!AiRouter.hasAnyConfigured(s)) {
                setStatus("请先添加 AI 提供商配置并写入模型组", popup = true)
                return@launch
            }
            _busy.value = true
            setStatus("正在检测 AI 模型…", popup = true)
            try {
                var working = s
                val reply = withContext(Dispatchers.IO) {
                    AiOneShot.chat(
                        settings = working,
                        userContent = "Reply with exactly one word: OK",
                        systemContent = "You are a connectivity probe. Reply only: OK",
                        temperature = 0.0,
                        feature = AiFeature.GENERAL,
                        onSettingsUpdate = { working = it }
                    )
                }
                if (working.aiModelsJson != s.aiModelsJson) {
                    settingsRepo.save(working)
                }
                if (reply.isNullOrBlank()) {
                    setStatus("AI 不可用：全部候选模型无响应（检查 Key / URL / 模型组）", popup = true)
                } else {
                    setStatus("AI 可用 · 回复：${reply.take(80)}", popup = true)
                }
            } catch (e: Exception) {
                setStatus("AI 检测失败：${e.message}", popup = true)
            } finally {
                _busy.value = false
            }
        }
    }

    fun saveAiProviders(list: List<AiProviderConfig>) {
        viewModelScope.launch {
            val s = settings.value
            settingsRepo.save(s.copy(aiProvidersJson = AiConfigCodec.providersToJson(list)))
            setStatus("已保存 ${list.size} 条 AI 提供商配置", popup = true)
        }
    }

    private val _settingsJumpSection = MutableStateFlow<String?>(null)
    val settingsJumpSection: StateFlow<String?> = _settingsJumpSection.asStateFlow()

    /** 从「检测与修复」跳回设置页时指定要展开并滚动到的分区 */
    fun requestSettingsSection(section: String) {
        _settingsJumpSection.value = section
    }

    fun consumeSettingsJumpSection(): String? {
        val key = _settingsJumpSection.value
        _settingsJumpSection.value = null
        return key
    }

    fun saveAiModels(list: List<AiModelEntry>) {
        viewModelScope.launch {
            var next = settings.value.copy(aiModelsJson = AiConfigCodec.modelsToJson(list))
            next = ensureProjectGroups(next)
            next = pruneProjectGroups(next)
            settingsRepo.save(next)
            setStatus("已保存模型组 ${list.size} 条", popup = true)
        }
    }

    /** 保存项目组：4 个基础项目各自的默认生效模型与兜底顺序 */
    fun saveAiProjectGroups(list: List<AiProjectConfig>) {
        viewModelScope.launch {
            val normalized = AiFeature.entries.map { f ->
                list.find { it.featureCode == f.code } ?: AiProjectConfig(featureCode = f.code)
            }
            settingsRepo.save(
                settings.value.copy(aiProjectGroupsJson = AiProjectCodec.toJson(normalized))
            )
            setStatus("已保存项目组配置", popup = true)
        }
    }

    /** 项目组尚未配置且已有模型时，按旧模型组自动生成一次（升级兼容） */
    private suspend fun ensureProjectGroups(s: AppSettings): AppSettings {
        val raw = s.aiProjectGroupsJson.trim()
        if (raw.isNotEmpty() && raw != "[]") return s
        if (AiRouter.models(s).isEmpty()) return s
        return s.copy(
            aiProjectGroupsJson = AiProjectCodec.toJson(AiRouter.migrateProjectsFromLegacy(s))
        )
    }

    /** 删除模型后清理项目组里指向已不存在模型的引用，避免默认/兜底残留无效 id */
    private fun pruneProjectGroups(s: AppSettings): AppSettings {
        val raw = s.aiProjectGroupsJson.trim()
        if (raw.isEmpty() || raw == "[]") return s
        val ids = AiRouter.models(s).map { it.id }.toSet()
        val parsed = AiProjectCodec.fromJson(raw)
        val pruned = AiFeature.entries.map { f ->
            val cfg = parsed.find { it.featureCode == f.code } ?: AiProjectConfig(featureCode = f.code)
            AiProjectConfig(
                featureCode = f.code,
                defaultModelId = cfg.defaultModelId.takeIf { it in ids }.orEmpty(),
                fallbackModelIds = cfg.fallbackModelIds.filter { it in ids }
            )
        }
        return s.copy(aiProjectGroupsJson = AiProjectCodec.toJson(pruned))
    }

    /** 只把提供商里手写的模型名写入模型组（不请求 /models，避免把接口返回的全部模型都拉进来） */
    fun addManualModelsForProvider(providerId: String) {
        viewModelScope.launch {
            val s = settings.value
            val p = AiRouter.providers(s).find { it.id == providerId }
            if (p == null) {
                setStatus("提供商不存在", popup = true)
                return@launch
            }
            val names = p.modelNames()
            if (names.isEmpty()) {
                setStatus("该提供商没有手写模型名", popup = true)
                return@launch
            }
            _busy.value = true
            mergeModelsFromNames(s, p.id, names, source = "手写")
            _busy.value = false
        }
    }

    /** 从某提供商拉取 /models，合并进模型组 */
    fun fetchModelsForProvider(providerId: String) {
        viewModelScope.launch {
            val s = settings.value
            val providers = AiRouter.providers(s)
            val p = providers.find { it.id == providerId }
            if (p == null || p.apiKey.isBlank()) {
                setStatus("提供商不存在或 Key 为空", popup = true)
                return@launch
            }
            _busy.value = true
            setStatus("正在拉取模型列表…", popup = true)
            val result = withContext(Dispatchers.IO) {
                AiOneShot.listModels(p.apiKey, p.baseUrl)
            }
            result.fold(
                onSuccess = { names ->
                    if (names.isEmpty()) {
                        // 若接口无列表，用配置内手写模型名
                        val manual = p.modelNames()
                        if (manual.isEmpty()) {
                            setStatus("未拉到模型，请在配置中手写模型名", popup = true)
                        } else {
                            mergeModelsFromNames(s, p.id, manual, source = "手写")
                        }
                    } else {
                        mergeModelsFromNames(s, p.id, names, source = "拉取")
                    }
                },
                onFailure = { e ->
                    val manual = p.modelNames()
                    if (manual.isNotEmpty()) {
                        mergeModelsFromNames(s, p.id, manual, source = "手写(拉取失败)")
                        setStatus("拉取失败(${e.message})，已用配置内模型名", popup = true)
                    } else {
                        setStatus("拉取失败：${e.message}", popup = true)
                    }
                }
            )
            _busy.value = false
        }
    }

    private suspend fun mergeModelsFromNames(
        s: AppSettings,
        providerId: String,
        names: List<String>,
        source: String
    ) {
        val existing = AiRouter.models(s).toMutableList()
        val byKey = existing.associateBy { "${it.providerId}::${it.modelName}" }.toMutableMap()
        var added = 0
        names.forEach { name ->
            val k = "$providerId::$name"
            if (!byKey.containsKey(k)) {
                val entry = AiModelEntry(
                    providerId = providerId,
                    modelName = name,
                    tag = source,
                    priority = 50,
                    features = AiFeature.allCodes(),
                    enabled = true
                )
                byKey[k] = entry
                existing.add(entry)
                added++
            }
        }
        // 同步手写到提供商 modelNamesText 可选：不改
        val saved = ensureProjectGroups(s.copy(aiModelsJson = AiConfigCodec.modelsToJson(existing)))
        settingsRepo.save(saved)
        setStatus("$source：新增 $added · 模型组共 ${existing.size}", popup = true)
    }

    fun refreshPastLife(forceAi: Boolean = false) {
        viewModelScope.launch {
            val s = settings.value
            var st = withContext(Dispatchers.IO) { PastLifeStore.read(getApplication()) }
            _pastLife.value = st
            if (!PastLifeAi.canUse(s)) return@launch
            val hasKw = if (st.splitMode) {
                st.home.currKw.isNotBlank() || st.lock.currKw.isNotBlank()
            } else {
                st.unified.currKw.isNotBlank()
            }
            if (!hasKw) return@launch
            // 本周期已有叙述且不强制：只刷新 UI，不调 AI
            val hasPresent = if (st.splitMode) {
                st.home.present.isNotBlank() || st.lock.present.isNotBlank()
            } else {
                st.unified.present.isNotBlank()
            }
            if (!forceAi && !st.needsNarrative && hasPresent) return@launch
            if (!forceAi && !st.needsNarrative) return@launch
            val words = buildList {
                fun addT(t: PastLifeStore.Track) {
                    add(t.prevKw); add(t.currKw); add(t.nextKw)
                    addAll(t.prevAux); addAll(t.currAux)
                }
                if (st.splitMode) {
                    addT(st.home); addT(st.lock)
                } else addT(st.unified)
            }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
            val zh = if (words.isNotEmpty()) {
                try { translator.translateList(words, s) } catch (_: Exception) { emptyMap() }
            } else emptyMap()
            // State 已改为 Track 结构，翻译写入由 PastLifeAi.refresh 完成
            val updated = withContext(Dispatchers.IO) {
                PastLifeAi.refresh(getApplication(), s, st, zh, force = forceAi)
            }
            _pastLife.value = updated
        }
    }

    fun clearJumpKeywords() {
        viewModelScope.launch {
            settingsRepo.setJumpKeywords(emptyList())
            setStatus("跃迁列表已清空，将从本地关键词重新跃迁", popup = true)
        }
    }

    /**
     * 将中文关键词列表经翻译 API 逐条译为英文，追加到本地关键词（去重，保留原中文列表）。
     */
    fun syncChineseKeywordsToLocal() {
        viewModelScope.launch {
            val s = settings.value
            val zhList = s.keywordsChinese.map { it.trim() }.filter { it.isNotEmpty() }
            if (zhList.isEmpty()) {
                setStatus("中文关键词列表为空", popup = true)
                return@launch
            }
            if (!s.translateAiMode && s.translateProvider == com.kers.killove.jhsy.domain.TranslateProvider.Off) {
                setStatus("请开启 AI 模式或翻译提供方", popup = true)
                return@launch
            }
            if (s.translateAiMode && s.translateAiApiKey.isBlank()) {
                setStatus("请配置 AI API Key", popup = true)
                return@launch
            }
            _busy.value = true
            setStatus("正在翻译中文关键词（${zhList.size}）…", popup = true)
            try {
                val map = translator.translateListToEn(zhList, s)
                if (map.isEmpty()) {
                    setStatus("翻译失败：无结果（检查翻译配置/网络）", popup = true)
                    return@launch
                }
                val existing = s.keywords.map { it.trim() }.filter { it.isNotEmpty() }
                val existingLower = existing.map { it.lowercase() }.toHashSet()
                val appended = mutableListOf<String>()
                for (zh in zhList) {
                    val en = map[zh]?.trim().orEmpty()
                    if (en.isBlank()) continue
                    if (en.lowercase() in existingLower) continue
                    existingLower.add(en.lowercase())
                    appended.add(en)
                }
                if (appended.isEmpty()) {
                    setStatus("翻译完成，无新英文词可追加（可能均已存在）", popup = true)
                    return@launch
                }
                val next = existing + appended
                settingsRepo.save(s.copy(keywords = next))
                setStatus("已追加 ${appended.size} 个英文关键词（共 ${next.size}）", popup = false)
            } catch (e: Exception) {
                setStatus("同步失败：${e.message}", popup = false)
            } finally {
                _busy.value = false
            }
        }
    }

    fun setBlacklist(packages: List<String>) {
        viewModelScope.launch {
            val list = packages
                .map { it.trim() }
                .filter { it.isNotEmpty() && ProcessBridgePrefs.isValidPackageName(it) }
                .distinct()
            // 标记文件为唯一真相源：整表覆盖写，:svc 只读文件
            ProcessBridgePrefs.writeBlacklist(getApplication(), list)
            val next = settings.value.copy(blacklistPackages = list)
            settingsRepo.save(next)
            setStatus("黑名单已更新（${list.size} 个应用）", popup = false)
        }
    }

    fun toggleBlacklistPackage(pkg: String) {
        // 以标记文件当前内容为基准增删，避免 DataStore 缓存里的旧项
        val cur = ProcessBridgePrefs.effectiveBlacklist(getApplication()).toMutableList()
        if (pkg in cur) cur.remove(pkg) else cur.add(pkg)
        setBlacklist(cur)
    }

    fun loadLauncherApps() {
        viewModelScope.launch {
            _launcherApps.value = ForegroundAppHelper.listLaunchableApps(getApplication())
        }
    }

    fun refreshServiceStatus() {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val s = settings.value
            // 概览「运行中」跟自动更换开关对齐：关闭自动更换即显示已关闭
            // （不再用 superServiceEnabled 把状态撑成运行中）
            if (!s.enabled) {
                _serviceStatus.value = ServiceStatus.Stopped
                return@launch
            }
            // :svc 独立进程：getRunningServices 在新系统上几乎永远看不到，改查进程名
            val svcAlive = isSvcProcessAlive(ctx)
            val expectsDedicatedProcess = s.useForegroundService || s.superServiceEnabled
            _serviceStatus.value = when {
                expectsDedicatedProcess && svcAlive -> ServiceStatus.Running
                expectsDedicatedProcess && !svcAlive -> ServiceStatus.Abnormal
                // 仅 Worker：已开启自动即视为运行中（后台受限不标异常）
                else -> ServiceStatus.Running
            }
        }
    }

    private fun isSvcProcessAlive(ctx: Context): Boolean {
        return try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val pkg = ctx.packageName
            val names = setOf("$pkg:svc", pkg)
            am.runningAppProcesses?.any { p ->
                p.processName == "$pkg:svc" ||
                    (p.processName.endsWith(":svc") && p.processName.startsWith(pkg.substringBefore(".debug")))
            } == true
        } catch (_: Exception) {
            false
        }
    }

    fun refreshCacheSize() {
        viewModelScope.launch {
            try {
                val dir = File(getApplication<Application>().filesDir, "wallpapers")
                var sum = 0L
                if (dir.isDirectory) {
                    dir.walkTopDown().forEach { if (it.isFile) sum += it.length() }
                }
                _cacheBytes.value = sum
            } catch (_: Exception) {
                _cacheBytes.value = 0L
            }
        }
    }

    fun openUsageAccessSettings() {
        ForegroundAppHelper.openUsageAccessSettings(getApplication())
    }

    fun hasUsageAccess(): Boolean = ForegroundAppHelper.hasUsageAccess(getApplication())



    fun clearWallpaperCache() {
        viewModelScope.launch {
            try {
                val dir = File(getApplication<Application>().filesDir, "wallpapers")
                var n = 0
                if (dir.isDirectory) {
                    dir.listFiles()?.forEach { if (it.isFile) { it.delete(); n++ } }
                }
                val frames = File(getApplication<Application>().cacheDir, "video_frames")
                if (frames.isDirectory) {
                    frames.listFiles()?.forEach { if (it.isFile) { it.delete(); n++ } }
                }
                refreshCacheSize()
                setStatus("已清空壁纸缓存（$n 个文件）", popup = true)
            } catch (e: Exception) {
                setStatus("清空缓存失败：${e.message}", popup = false)
            }
        }
    }

    fun saveDestinyRules(rules: List<DestinyRule>) {
        viewModelScope.launch {
            val s = settingsRepo.settingsFlow.first()
            settingsRepo.save(
                s.copy(
                    destinyRulesJson = DestinyHelper.toJson(rules),
                    destinyEnabled = s.destinyEnabled
                )
            )
            setStatus("命运先机配置已保存", popup = false)
        }
    }

    fun setDestinyEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val s = settingsRepo.settingsFlow.first()
            settingsRepo.save(s.copy(destinyEnabled = enabled))
        }
    }

    fun clearLogs() {
        viewModelScope.launch {
            try {
                dao.deleteAll()
                setStatus("已清空更换记录（日志）", popup = true)
            } catch (e: Exception) {
                setStatus("清空记录失败：${e.message}", popup = false)
            }
        }
    }



    fun searchAvoidPlaces(keyword: String, onResult: (List<LocationHelper.PlaceHit>) -> Unit) {
        viewModelScope.launch {
            val key = settings.value.amapApiKey
            val hits = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                LocationHelper.searchPlaces(key, keyword)
            }
            onResult(hits)
        }
    }


    /** 将当前位置加入避让列表；[label] 为空则尝试高德逆地理，再不行用坐标名 */
    fun addCurrentLocationAsAvoid(label: String = "") {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            if (!LocationHelper.hasLocationPermission(ctx)) {
                setStatus("请先授予定位权限", popup = false)
                return@launch
            }
            val cur = LocationHelper.currentLocation(ctx)
            if (cur == null) {
                setStatus("暂无定位，请打开系统定位后重试", popup = false)
                return@launch
            }
            val name = label.trim().ifBlank {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    LocationHelper.reverseGeocode(settings.value.amapApiKey, cur.latitude, cur.longitude)
                } ?: String.format(java.util.Locale.US, "当前位置 %.5f,%.5f", cur.latitude, cur.longitude)
            }
            val id = "cur_${System.currentTimeMillis()}"
            addAvoidanceLocation(
                AvoidanceLocation(id, name, cur.latitude, cur.longitude)
            )
            setStatus("已将当前位置加入避让：$name", popup = false)
        }
    }

    /** 仅解析当前位置地名（不写入列表） */
    fun resolveCurrentPlaceName(onResult: (String?) -> Unit) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val cur = LocationHelper.currentLocation(ctx)
            if (cur == null) {
                onResult(null)
                return@launch
            }
            val name = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                LocationHelper.reverseGeocode(settings.value.amapApiKey, cur.latitude, cur.longitude)
            }
            onResult(name)
        }
    }

    fun addAvoidanceLocation(loc: AvoidanceLocation) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            // 以标记文件为基准增删
            val fileJson = ProcessBridgePrefs.effectiveAvoidLocationsJson(ctx, settings.value.avoidanceLocationsJson)
            val cur = settings.value.copy(avoidanceLocationsJson = fileJson).avoidanceLocations().toMutableList()
            if (cur.none { it.id == loc.id }) cur.add(loc)
            val json = LocationHelper.locationsToJson(cur)
            ProcessBridgePrefs.writeAvoidLocationsJson(ctx, json)
            settingsRepo.save(settings.value.copy(avoidanceLocationsJson = json))
            setStatus("已加入避让：${loc.name}", popup = false)
        }
    }

    fun setAvoidRadiusMeters(meters: Int) {
        viewModelScope.launch {
            val m = meters.coerceIn(5, 500)
            settingsRepo.save(settings.value.copy(locationAvoidRadiusMeters = m))
            setStatus("避让触发范围已设为 ${m} 米", popup = false)
        }
    }


    /**
     * 无避让点或关闭定位避让时，必须退出绿色模式残留状态
     *（否则 locationInAvoidZone 一直 true，纯度仍显示被绿色接管）。
     */
    private fun clearGreenIfNoAvoidPoints(s: AppSettings): AppSettings {
        val locs = s.avoidanceLocations()
        if (s.locationAvoidEnabled && locs.isNotEmpty()) return s
        if (!s.locationInAvoidZone && s.locationSavedPurity.isBlank()) return s
        val restored = if (s.locationSavedPurity.isNotBlank()) {
            com.kers.killove.jhsy.domain.Purity.fromCode(s.locationSavedPurity)
        } else {
            s.purity
        }
        return s.copy(
            locationInAvoidZone = false,
            purity = restored,
            forceLocalMode = s.locationSavedForceLocal,
            locationSavedPurity = "",
            locationSavedForceLocal = false
        )
    }

    fun removeAvoidanceLocation(id: String) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val fileJson = ProcessBridgePrefs.effectiveAvoidLocationsJson(ctx, settings.value.avoidanceLocationsJson)
            val cur = settings.value.copy(avoidanceLocationsJson = fileJson).avoidanceLocations()
                .filter { it.id != id }
            val json = LocationHelper.locationsToJson(cur)
            // 整表覆盖写标记文件（空列表写 []），:svc 只读文件
            ProcessBridgePrefs.writeAvoidLocationsJson(ctx, json)
            var next = settings.value.copy(avoidanceLocationsJson = json)
            // 列表清空后立刻退出绿色模式，不等下次换壁纸
            next = clearGreenIfNoAvoidPoints(next)
            settingsRepo.save(next)
            val statusMsg = if (cur.isEmpty()) {
                "已清空避让点，绿色模式已解除"
            } else {
                "已移除避让点（剩余 ${cur.size}）"
            }
            setStatus(statusMsg, popup = true)
        }
    }



    /** 从 SAF 选择内核文件 → 复制到私有目录并写路径。 */
    fun importSuperProxyBin(uri: android.net.Uri) {
        viewModelScope.launch {
            setStatus("正在导入内核…", popup = false)
            val result = withContext(Dispatchers.IO) {
                SuperProxyController.importBinFromUri(getApplication(), uri)
            }
            if (!result.ok) {
                setStatus(result.message, popup = false)
                return@launch
            }
            val next = settings.value.copy(
                superProxyEnabled = true,
                superProxyBinPath = result.path
            )
            withContext(Dispatchers.IO) { settingsRepo.save(next) }
            setStatus(result.message, popup = false)
        }
    }

    /** 从 SAF 选择配置文件 → 复制到私有目录并写路径。 */
    fun importSuperProxyConfig(uri: android.net.Uri) {
        viewModelScope.launch {
            setStatus("正在导入配置…", popup = false)
            val result = withContext(Dispatchers.IO) {
                SuperProxyController.importConfigFromUri(getApplication(), uri)
            }
            if (!result.ok) {
                setStatus(result.message, popup = false)
                return@launch
            }
            val next = settings.value.copy(
                superProxyEnabled = true,
                superProxyConfigPath = result.path
            )
            withContext(Dispatchers.IO) { settingsRepo.save(next) }
            setStatus(result.message, popup = false)
        }
    }

    /**
     * 启动超级代理内核。
     * @param draft 若传入（设置页当前表单），会先写入 DataStore 再启动，避免「改了没保存点启动无反应」。
     */
    fun startSuperProxy(draft: AppSettings? = null) {
        viewModelScope.launch {
            val s = if (draft != null) {
                val merged = settings.value.copy(
                    superProxyEnabled = draft.superProxyEnabled,
                    superProxyBinPath = draft.superProxyBinPath,
                    superProxyConfigPath = draft.superProxyConfigPath,
                    superProxySubUrl = draft.superProxySubUrl,
                    superProxyArgs = draft.superProxyArgs,
                    superProxyLocalPort = draft.superProxyLocalPort
                )
                withContext(Dispatchers.IO) {
                    settingsRepo.save(merged)
                }
                merged
            } else {
                settings.value
            }
            if (!s.proxyEnabled) {
                setStatus("请先启用「代理」，再开超级代理", popup = true)
                return@launch
            }
            if (!s.superProxyEnabled) {
                setStatus("请先打开「启用超级代理」开关", popup = true)
                return@launch
            }
            if (s.superProxyBinPath.isBlank()) {
                setStatus("请先点「选择内核文件并导入」", popup = false)
                return@launch
            }
            setStatus("正在解析配置并启动超级代理内核…", popup = true)
            val err = withContext(Dispatchers.IO) {
                SuperProxyController.start(getApplication(), s)
            }
            if (err == null) {
                ProxyHttp.applySettings(getApplication(), s)
                ProxyHttp.setSuperRunning(true)
                setStatus(SuperProxyController.status(getApplication(), s).message, popup = false)
            } else {
                ProxyHttp.setSuperRunning(false)
                ProxyHttp.applySettings(getApplication(), s)
                setStatus("超级代理启动失败：$err（已回退普通代理/系统网络）", popup = true)
            }
        }
    }

    fun stopSuperProxy() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                SuperProxyController.stop(getApplication())
            }
            ProxyHttp.setSuperRunning(false)
            ProxyHttp.applySettings(getApplication(), settings.value)
            setStatus("超级代理内核已停止（已回退普通代理/系统网络）", popup = true)
        }
    }

    fun importProxySubscription(urlOrBody: String) {
        viewModelScope.launch {
            setStatus("正在解析代理订阅…", popup = false)
            val result = withContext(Dispatchers.IO) {
                ProxySubscription.fetchAndParse(urlOrBody)
            }
            if (result.nodes.isEmpty()) {
                setStatus(result.message, popup = false)
                return@launch
            }
            val json = ProxySubscription.nodesToJson(result.nodes)
            val first = result.nodes.first()
            val next = settings.value.copy(
                proxyEnabled = true,
                proxySubUrl = urlOrBody.trim().take(2000),
                proxyNodesJson = json,
                proxySelectedNodeId = first.id,
                proxyType = first.type,
                proxyHost = first.host,
                proxyPort = first.port,
                proxyUser = first.user,
                proxyPassword = first.password
            )
            settingsRepo.save(next)
            ProxyHttp.applySettings(next)
            setStatus(result.message + "，已选用：${first.name}", popup = false)
        }
    }

    fun setProxySelectMode(mode: ProxySelectMode) {
        viewModelScope.launch {
            val next = settings.value.copy(proxySelectMode = mode)
            settingsRepo.save(next)
            if (mode == ProxySelectMode.Auto) {
                autoSelectBestProxyNode()
            }
            setStatus("代理选择模式：${mode.label}", popup = false)
        }
    }

    fun setProxyAutoTestInterval(minutes: Int) {
        viewModelScope.launch {
            val m = minutes.coerceIn(5, 180)
            settingsRepo.save(settings.value.copy(proxyAutoTestIntervalMinutes = m))
            setStatus("自动测速间隔：${m} 分钟", popup = false)
        }
    }

    fun selectProxyNode(nodeId: String) {
        viewModelScope.launch {
            val list = settings.value.proxyNodes()
            val node = list.find { it.id == nodeId } ?: return@launch
            applyProxyNode(node, selectMode = ProxySelectMode.Manual)
            setStatus("已选用节点：${node.name}", popup = false)
        }
    }

    private suspend fun applyProxyNode(node: ProxyNode, selectMode: ProxySelectMode? = null) {
        val base = settings.value
        val next = base.copy(
            proxyEnabled = true,
            proxySelectedNodeId = node.id,
            proxyType = node.type,
            proxyHost = node.host,
            proxyPort = node.port,
            proxyUser = node.user,
            proxyPassword = node.password,
            proxySelectMode = selectMode ?: base.proxySelectMode
        )
        settingsRepo.save(next)
        ProxyHttp.applySettings(next)
    }

    fun testAllProxyNodes() {
        proxyTestJob?.cancel()
        proxyTestJob = viewModelScope.launch {
            val list = settings.value.proxyNodes()
            if (list.isEmpty()) {
                setStatus("无节点可测", popup = false)
                return@launch
            }
            _proxyTestBusy.value = true
            setStatus("测速中 0/${list.size}…", popup = false)
            try {
                val updated = mutableListOf<ProxyNode>()
                for ((i, n) in list.withIndex()) {
                    ensureActive()
                    if (!isActive) break
                    setStatus("测速 ${i + 1}/${list.size}：${n.name}", popup = false)
                    val ms = withContext(Dispatchers.IO) {
                        ensureActive()
                        ProxyHttp.measureLatencyMs(
                            ProxyHttp.Config(
                                enabled = true,
                                type = n.type,
                                host = n.host,
                                port = n.port,
                                user = n.user,
                                password = n.password
                            )
                        )
                    }
                    updated += n.copy(latencyMs = if (ms < 0) -1L else ms)
                    // 边测边写，中断时也保留已测结果
                    if ((i + 1) % 3 == 0 || i == list.lastIndex) {
                        val partial = ProxySubscription.nodesToJson(
                            list.map { old -> updated.find { it.id == old.id } ?: old }
                        )
                        settingsRepo.save(settings.value.copy(proxyNodesJson = partial))
                    }
                }
                ensureActive()
                val merged = list.map { old -> updated.find { it.id == old.id } ?: old }
                val json = ProxySubscription.nodesToJson(merged)
                settingsRepo.save(
                    settings.value.copy(
                        proxyNodesJson = json,
                        proxyLastAutoTestAt = System.currentTimeMillis()
                    )
                )
                val ok = merged.count { it.latencyMs >= 0 }
                setStatus("测速完成：可用 $ok/${merged.size}", popup = false)
            } catch (e: kotlinx.coroutines.CancellationException) {
                setStatus("测速已中断（已保存已测节点）", popup = false)
                throw e
            } finally {
                _proxyTestBusy.value = false
            }
        }
    }

    /** 强制中断正在进行的节点测速。 */
    fun cancelProxyTest() {
        proxyTestJob?.cancel()
        proxyTestJob = null
        _proxyTestBusy.value = false
        setStatus("测速已中断", popup = false)
    }

    fun autoSelectBestProxyNode() {
        viewModelScope.launch {
            var list = settings.value.proxyNodes()
            if (list.isEmpty()) {
                setStatus("无节点", popup = false)
                return@launch
            }
            // 若全未测或间隔到了，先测一遍
            val needTest = list.all { it.latencyMs < 0 } ||
                (System.currentTimeMillis() - settings.value.proxyLastAutoTestAt) >
                settings.value.proxyAutoTestIntervalMinutes.coerceIn(5, 180) * 60_000L
            if (needTest) {
                testAllProxyNodes()
                // wait busy
                while (_proxyTestBusy.value) {
                    kotlinx.coroutines.delay(200)
                }
                list = settings.value.proxyNodes()
            }
            val best = list.filter { it.latencyMs >= 0 }.minByOrNull { it.latencyMs }
            if (best == null) {
                setStatus("没有可用节点（全部超时）", popup = false)
                return@launch
            }
            applyProxyNode(best, selectMode = ProxySelectMode.Auto)
            setStatus("自动选用最快：${best.name}（${best.latencyMs}ms）", popup = false)
        }
    }

    /** 更换壁纸前：自动模式且间隔到期则重测并选最快 */
    fun maybeRefreshAutoProxy() {
        viewModelScope.launch {
            val s = settings.value
            if (!s.proxyEnabled || s.proxySelectMode != ProxySelectMode.Auto) return@launch
            if (s.proxyNodes().isEmpty()) return@launch
            val iv = s.proxyAutoTestIntervalMinutes.coerceIn(5, 180) * 60_000L
            if (s.proxyLastAutoTestAt > 0L && System.currentTimeMillis() - s.proxyLastAutoTestAt < iv) return@launch
            autoSelectBestProxyNode()
        }
    }


    private fun applySchedule(s: AppSettings) {
        val ctx = getApplication<Application>()
        ProcessBridgePrefs.sync(ctx, s)
        if (!s.enabled && !s.superServiceEnabled) {
            ChangeWallpaperWorker.cancel(ctx)
            WallpaperForegroundService.stop(ctx)
            SuperServiceController.disable(ctx)
            return
        }
        // UI 进程只负责调度；真正换壁纸在 :svc 独立进程
        WallpaperForegroundService.start(ctx)
        ChangeWallpaperWorker.enqueue(ctx, s.intervalMinutes)
        if (s.superServiceEnabled) {
            SuperServiceController.enable(ctx)
        } else {
            SuperServiceController.disable(ctx)
        }
    }
}
