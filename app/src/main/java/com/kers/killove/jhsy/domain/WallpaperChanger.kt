package com.kers.killove.jhsy.domain

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.kers.killove.jhsy.data.local.LocalFallbackStore
import com.kers.killove.jhsy.data.local.NextWallpaperStore
import com.kers.killove.jhsy.data.local.OverviewCacheStore
import com.kers.killove.jhsy.data.local.WallpaperDao
import com.kers.killove.jhsy.data.local.WallpaperEntity
import com.kers.killove.jhsy.data.prefs.SettingsRepository
import com.kers.killove.jhsy.data.remote.WallhavenApi
import com.kers.killove.jhsy.data.local.PageCacheStore
import com.kers.killove.jhsy.data.wallpaper.SystemWallpaperSetter
import com.kers.killove.jhsy.util.ForegroundAppHelper
import com.kers.killove.jhsy.util.ProcessBridgePrefs
import com.kers.killove.jhsy.util.DataSaverBudget
import com.kers.killove.jhsy.data.translate.KeywordTranslator
import com.kers.killove.jhsy.util.PastLifeAi
import com.kers.killove.jhsy.util.PastLifeStore
import com.kers.killove.jhsy.util.RunLog
import com.kers.killove.jhsy.util.WallpaperTag
import com.kers.killove.jhsy.util.CurrentWallpaperTagStore
import com.kers.killove.jhsy.util.KeywordZhCacheStore
import com.kers.killove.jhsy.util.LocationHelper
import com.kers.killove.jhsy.util.DestinyHelper
import com.kers.killove.jhsy.util.AiOneShot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

class WallpaperChanger(
    private val context: Context,
    private val settingsRepo: SettingsRepository,
    private val api: WallhavenApi,
    private val setter: SystemWallpaperSetter,
    private val dao: WallpaperDao,
    private val onProgress: (Float, String) -> Unit = { _, _ -> },
    private val localStore: LocalFallbackStore = LocalFallbackStore(context)
) {
    @Volatile private var lastPastLifeTags: List<String> = emptyList()
    @Volatile private var lastPastLifeTagsHome: List<String> = emptyList()
    @Volatile private var lastPastLifeTagsLock: List<String> = emptyList()

    private val pageCache by lazy { PageCacheStore.from(context) }
    private val nextStore by lazy { NextWallpaperStore(context) }

    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var currentTrigger: TriggerType = TriggerType.Auto

    companion object {
        private const val CACHE_LIMIT_BYTES = 10L * 1024 * 1024 * 1024 // 10GB
    }

    /** FGS 周期调用：处理预下载 5 分钟重试 */
    suspend fun tickPrefetchMaintenance() {
        val settings = settingsRepo.settingsFlow.first()
        processPrefetchRetries(settings)
    }

    /**
     * @param liveDownloadOnly 手动立即更换：不用预下载图、成功后不预取下一张、不触发定时相关副作用
     */
    suspend fun changeOnce(
        forceIgnoreScreenOff: Boolean = false,
        triggerType: TriggerType = TriggerType.Auto,
        liveDownloadOnly: Boolean = false
    ): ChangeResult {
        currentTrigger = triggerType
        var settings = settingsRepo.settingsFlow.first()
        RunLog.i(context, "changeOnce start trigger=${triggerType.code} force=$forceIgnoreScreenOff")

        // 定位避让 / 黑名单：以 filesDir 标记文件为准（:svc DataStore 缓存不可靠）
        settings = settings.copy(
            avoidanceLocationsJson = ProcessBridgePrefs.effectiveAvoidLocationsJson(
                context, settings.avoidanceLocationsJson
            ),
            blacklistPackages = ProcessBridgePrefs.effectiveBlacklist(context)
        )

        // 定位避让：进入/离开避让区时调整纯度与强制本地
        // 无避让点或功能关闭时：若仍残留「在区内」标记则清掉（否则首页会一直显示绿色模式）
        if (settings.locationAvoidEnabled && settings.avoidanceLocations().isNotEmpty()) {
            settings = applyLocationAvoidance(settings)
        } else if (settings.locationInAvoidZone) {
            val restoredPurity = if (settings.locationSavedPurity.isNotBlank()) {
                Purity.fromCode(settings.locationSavedPurity)
            } else {
                settings.purity
            }
            settings = settings.copy(
                locationInAvoidZone = false,
                purity = restoredPurity,
                forceLocalMode = settings.locationSavedForceLocal,
                locationSavedPurity = "",
                locationSavedForceLocal = false
            )
            settingsRepo.save(settings)
            RunLog.i(context, "cleared stale locationInAvoidZone (no avoid points or disabled)")
        }

        // 命运先机：时段命中则劫持纯度（优先于通知栏健康/心跳）；未命中则恢复原运行模式
        val destinyRule = DestinyHelper.resolveActive(settings)
        val runtimeMode = ProcessBridgePrefs.purityMode(context)
        if (destinyRule != null) {
            settings = DestinyHelper.applyToSettings(settings, destinyRule)
            RunLog.i(
                context,
                "destiny active name=${destinyRule.name} mode=${destinyRule.mode.code} pri=${destinyRule.priority} effective=${settings.purity.code}"
            )
        } else {
            settings = applyPurityRuntimeMode(settings)
            RunLog.i(context, "purity runtime mode=$runtimeMode effective=${settings.purity.code}")
        }
        RunLog.i(
            context,
            "purity final mode=${if (destinyRule != null) "destiny:${destinyRule.name}" else runtimeMode} effective=${settings.purity.code}/${settings.purity.label} trigger=${triggerType.code}"
        )

        if (!forceIgnoreScreenOff && settings.skipWhenScreenOff && isScreenOff()) {
            return ChangeResult.Failure("息屏已跳过本次更换")
        }

        // 省电：未充电且电量低于阈值 → 休眠（手动立即更换仍执行 force 场景可跳过? 用户说休眠，立即更换应仍可用）
        if (!forceIgnoreScreenOff && shouldPowerSaveSleep(settings)) {
            return ChangeResult.Failure(
                "省电模式休眠中（电量 ${batteryPercent()}% < ${settings.powerSaveBatteryThreshold}%）"
            )
        }


        // 前台黑名单应用：休眠不换（只读 jhsy_blacklist.txt）
        if (!forceIgnoreScreenOff) {
            val bl = ProcessBridgePrefs.effectiveBlacklist(context)
            if (bl.isNotEmpty() && ForegroundAppHelper.isBlacklistedForeground(context, bl)) {
                val fg = ForegroundAppHelper.currentForegroundPackage(context) ?: "?"
                return ChangeResult.Failure("黑名单应用在前台，休眠（$fg）")
            }
        }

        // 省流量：当日缓存写入 ≥20GB 则今日自动停换（手动仍可 force）
        if (!forceIgnoreScreenOff && settings.dataSaverEnabled &&
            DataSaverBudget.shouldStopToday(context, true)
        ) {
            RunLog.i(context, "data_saver stop today bytes=${DataSaverBudget.todayBytes(context)}")
            return ChangeResult.Failure(
                String.format(
                    java.util.Locale.CHINA,
                    "省流量：今日缓存已约 %.1f GB≥20，今日不再自动更换",
                    DataSaverBudget.todayGb(context)
                )
            )
        }

        maybeClearCacheIfHuge()

        if (settings.forceLocalMode) {
            if (settings.isolateHomeLock && settings.target == WallpaperTarget.Both && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val home = applyLocalFallback(settings, "强制本地模式", WallpaperTarget.Home, emptySet(), countChange = false)
                if (home is ChangeResult.Failure) return home
                val used = setOf((home as ChangeResult.Success).item.id)
                val lock = applyLocalFallback(settings, "强制本地模式", WallpaperTarget.Lock, used, countChange = false)
                val combined = combineIsolate(home, lock)
                if (combined is ChangeResult.Success) settingsRepo.incrementChangeCount()
                return combined
            }
            return applyLocalFallback(settings, "强制本地模式", settings.target, emptySet())
        }

        // 自动路径才做预下载重试；手动 live 不碰预取队列
        if (!liveDownloadOnly) {
            processPrefetchRetries(settings)
        }

        // 桌面锁屏隔离
        if (settings.isolateHomeLock &&
            settings.target == WallpaperTarget.Both &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
        ) {
            val kwHome = pickKeyword(settings, offset = 0)
            val kwLock = pickKeyword(settings, offset = 1)
            // 关键词选中后立刻写入湮灭缓存（用哪个记哪个）
            if (settings.jumpModeEnabled && settings.annihilationModeEnabled) {
                val forced = com.kers.killove.jhsy.util.AnnihilationStore.recordUsed(context, kwHome) ||
                    com.kers.killove.jhsy.util.AnnihilationStore.recordUsed(context, kwLock)
                if (forced) {
                    settingsRepo.setAnnihilationEpoch(settings.annihilationEpoch + 1)
                    RunLog.i(context, "annihilation force clear at 777 (isolate pick)")
                }
            }
            // 本轮重新收集标签，避免沿用上轮导致跃迁列表不更新
            lastPastLifeTags = emptyList()
            lastPastLifeTagsHome = emptyList()
            lastPastLifeTagsLock = emptyList()
            val home = changeForTarget(
                settings, WallpaperTarget.Home, emptySet(), forceKeyword = kwHome,
                skipPrefetchUse = liveDownloadOnly, countChange = false,
                touchScheduleClock = !liveDownloadOnly,
                advanceKeyword = false,
                skipJumpFilter = true
            )
            if (home is ChangeResult.Failure) return home
            val homeId = (home as ChangeResult.Success).item.id
            val lock = changeForTarget(
                settings, WallpaperTarget.Lock, setOf(homeId), forceKeyword = kwLock,
                skipPrefetchUse = liveDownloadOnly, countChange = false,
                touchScheduleClock = !liveDownloadOnly,
                advanceKeyword = false,
                skipJumpFilter = true
            )
            // 桌面+锁屏都设完后：合并本轮标签，再跑跃迁→虚妄→湮灭→自然法则
            if (settings.jumpModeEnabled) {
                var mergedTags = (lastPastLifeTagsHome + lastPastLifeTagsLock)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                val lockId = (lock as? ChangeResult.Success)?.item?.id
                // 本轮未带上 tags 时按 id 补拉，避免列表卡死在上轮
                if (mergedTags.isEmpty()) {
                    val apiKey = settings.nextApiKey()
                    val homeTags = if (homeId.isNotBlank()) {
                        runCatching { api.fetchWallpaperTags(homeId, apiKey) }.getOrDefault(emptyList())
                    } else emptyList()
                    val lockTags = if (!lockId.isNullOrBlank()) {
                        runCatching { api.fetchWallpaperTags(lockId, apiKey) }.getOrDefault(emptyList())
                    } else emptyList()
                    lastPastLifeTagsHome = homeTags
                    lastPastLifeTagsLock = lockTags
                    lastPastLifeTags = (homeTags + lockTags).distinct()
                    mergedTags = lastPastLifeTags
                }
                val usedForClean = listOfNotNull(kwHome, kwLock)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString(" ")
                    .ifBlank { null }
                val chainId = lockId ?: homeId.ifBlank { "isolate" }
                applyJumpFilterChain(settings, chainId, mergedTags, usedForClean)
            }
            advanceKeywordIndex(settings, steps = 2)
            val combined = combineIsolate(home, lock)
            if (combined is ChangeResult.Success) {
                settingsRepo.incrementChangeCount()
                if (!liveDownloadOnly) {
                    schedulePrefetch(
                        listOf(WallpaperTarget.Home, WallpaperTarget.Lock),
                        setOf(homeId, (lock as? ChangeResult.Success)?.item?.id ?: "")
                    )
                }
                finalizePastLifeCycleIsolate(settings, kwHome, kwLock)
            }
            return combined
        }

        val singleKw = pickKeyword(settings, offset = 0)
        val single = changeForTarget(
            settings, settings.target, emptySet(), forceKeyword = null,
            skipPrefetchUse = liveDownloadOnly,
            touchScheduleClock = !liveDownloadOnly
        )
        if (!liveDownloadOnly && single is ChangeResult.Success) {
            schedulePrefetch(listOf(settings.target), setOf(single.item.id))
        }
        if (single is ChangeResult.Success) {
            // 非隔离：本周期换完一次即更新前世今生
            val fromDetail = single.detail
                .substringAfter("词:", missingDelimiterValue = "")
                .ifBlank {
                    single.detail.substringAfter("词：", missingDelimiterValue = "")
                }
                .trim()
            val kwFromDetail = fromDetail.ifBlank { singleKw.orEmpty() }
            finalizePastLifeCycleUnified(settings, kwFromDetail.takeIf { it.isNotBlank() }, stepsAdvanced = 1)
        }
        return single
    }

    private fun combineIsolate(home: ChangeResult, lock: ChangeResult): ChangeResult {
        return when {
            home is ChangeResult.Success && lock is ChangeResult.Success ->
                ChangeResult.Success(
                    lock.item,
                    lock.localPath,
                    detail = "桌面[${home.item.id}]词:${extractKw(home)} → 锁屏[${lock.item.id}]词:${extractKw(lock)}"
                )
            home is ChangeResult.Success && lock is ChangeResult.Failure ->
                ChangeResult.Success(home.item, home.localPath, detail = "桌面已设，锁屏失败：${lock.message}")
            else -> home
        }
    }

    private fun extractKw(r: ChangeResult.Success): String {
        val d = r.detail
        val m = Regex("""词:([^\s·]+)""").find(d)
        return m?.groupValues?.getOrNull(1) ?: "—"
    }

    private suspend fun changeForTarget(
        settings: AppSettings,
        target: WallpaperTarget,
        excludeIds: Set<String>,
        forceKeyword: String?,
        advanceKeyword: Boolean = true,
        skipPrefetchUse: Boolean = false,
        countChange: Boolean = true,
        /** false=手动立即换：不写 lastChangeAt，不参与定时 */
        touchScheduleClock: Boolean = true,
        /** true=本轮不跑跃迁链（隔离模式由外层合并标签后再跑一次） */
        skipJumpFilter: Boolean = false
    ): ChangeResult {
        // 手动立即更换：强制当场下载，不消费预下载槽
        if (!skipPrefetchUse) {
            val ready = nextStore.takeReady(target)
            if (ready != null) {
                // 健康/绿色运行时不允许消费 NSFW 预下载（旧槽可能在普通纯度下缓存）
                val mode = ProcessBridgePrefs.purityMode(context)
                val rejectNsfw = mode == ProcessBridgePrefs.MODE_HEALTH ||
                    (settings.locationInAvoidZone && settings.locationFallbackEnabled)
                if (rejectNsfw && ready.purity.equals("nsfw", ignoreCase = true)) {
                    RunLog.i(context, "discard prefetched nsfw under health/green id=${ready.id}")
                    nextStore.clear(target)
                } else {
                    onProgress(0.2f, "使用预下载壁纸…")
                    when (val r = applyReadySlot(ready, settings, target, advanceKeyword, countChange, touchScheduleClock, skipJumpFilter)) {
                        is ChangeResult.Success -> {
                            onProgress(1f, "预下载已应用")
                            return r
                        }
                        is ChangeResult.Failure -> {
                            nextStore.clear(target)
                        }
                    }
                }
            }
        }

        val category = api.nextCategory(settings)
        // 跃升模式：按 wallpaperc 的 5 种逻辑轮换搜索词（不改变跃迁/湮灭/虚妄列表本身）
        val leapSelection = if (
            com.kers.killove.jhsy.util.LeapKeywordSelector.isEnabled(context, settings) &&
            settings.useKeywords && forceKeyword == null
        ) {
            runCatching {
                com.kers.killove.jhsy.util.LeapKeywordSelector.select(context, settings)
            }.getOrNull()
        } else null
        val keyword = forceKeyword ?: leapSelection?.query ?: pickKeyword(settings, offset = 0)
        val annihilationKeyword = if (leapSelection != null) {
            pickKeyword(settings, offset = 0) ?: keyword
        } else keyword
        // 选中后立刻记入湮灭（同词幂等）；隔离外层已记时此处只刷新时间
        if (settings.jumpModeEnabled && settings.annihilationModeEnabled) {
            if (com.kers.killove.jhsy.util.AnnihilationStore.recordUsed(context, annihilationKeyword)) {
                settingsRepo.setAnnihilationEpoch(settings.annihilationEpoch + 1)
                RunLog.i(context, "annihilation force clear at 777 (pick)")
            }
        }
        val (dw, dh) = setter.screenSize()

        var candidates: List<WallpaperItem> = emptyList()
        var lastError: String? = null
        var fromWallhaven = false
        var wallhavenTried = false
        var wallhavenHttpError = false

        wallhavenTried = true
        try {
            val pageResult = api.searchRandomCachedPage(
                settings, category, keyword, dw, dh, pageCache
            )
            candidates = filterOrientation(pageResult.items, settings).filter { it.id !in excludeIds }
            if (candidates.isEmpty()) {
                val retry = api.searchRandomCachedPage(
                    settings, category, keyword, dw, dh, pageCache
                )
                candidates = filterOrientation(retry.items, settings).filter { it.id !in excludeIds }
            }
            fromWallhaven = candidates.isNotEmpty()
            if (candidates.isEmpty()) lastError = "Wallhaven 没找到符合要求的壁纸"
        } catch (e: Exception) {
            wallhavenHttpError = true
            lastError = "Wallhaven 连接失败: ${e.message}"
            val keys = settings.apiKeys.filter { it.isNotBlank() }
            if (keys.size > 1) {
                val next = (settings.apiKeyIndex + 1) % keys.size
                settingsRepo.setApiKeyIndex(next)
                try {
                    val pageResult = api.searchRandomCachedPage(
                        settings.copy(apiKeyIndex = next), category, keyword, dw, dh, pageCache
                    )
                    candidates = filterOrientation(pageResult.items, settings).filter { it.id !in excludeIds }
                    fromWallhaven = candidates.isNotEmpty()
                    if (fromWallhaven) {
                        lastError = null
                        wallhavenHttpError = false
                    } else lastError = "Wallhaven 没找到符合要求的壁纸"
                } catch (e2: Exception) {
                    lastError = "Wallhaven 连接失败: ${e2.message}"
                }
            }
        }

        if (candidates.isNotEmpty()) {
            val item = pickCandidate(candidates, excludeIds)
            if (item != null) {
                when (val r = downloadAndSet(item, settings, category, fromWallhaven, keyword, target, advanceKeyword, countChange, touchScheduleClock, skipJumpFilter, tagZhOverride = leapSelection?.zhTag, jumpSeedKeyword = if (leapSelection != null) annihilationKeyword else null)) {
                    is ChangeResult.Success -> return r
                    is ChangeResult.Failure -> lastError = "Wallhaven 下载失败: ${r.message}"
                }
            }
            // 本页都用过：再随机一页
            try {
                val more = filterOrientation(
                    api.searchRandomCachedPage(settings, category, keyword, dw, dh, pageCache).items,
                    settings
                ).filter { it.id !in excludeIds }
                val alt = pickCandidate(more, excludeIds)
                if (alt != null) {
                    when (val r = downloadAndSet(alt, settings, category, true, keyword, target, advanceKeyword, countChange, touchScheduleClock, skipJumpFilter, tagZhOverride = leapSelection?.zhTag, jumpSeedKeyword = if (leapSelection != null) annihilationKeyword else null)) {
                        is ChangeResult.Success -> return r
                        is ChangeResult.Failure -> lastError = "Wallhaven 下载失败: ${r.message}"
                    }
                }
            } catch (_: Exception) {
            }
        }

        val fallbackUrls = settings.fallbackApiUrls()
        if (settings.networkFallbackEnabled && fallbackUrls.isNotEmpty()) {
            val errors = mutableListOf<String>()
            for ((i, url) in fallbackUrls.withIndex()) {
                try {
                    val fb = api.fetchFallbackApi(url, maxOf(settings.minWidth, dw), maxOf(settings.minHeight, dh))
                    val unique = fb.copy(id = fb.id + "_${target.name}_${System.nanoTime() % 100000}")
                    when (val r = downloadAndSet(unique, settings, category, false, null, target, advanceKeyword = false, countChange = countChange, touchScheduleClock = touchScheduleClock, skipJumpFilter = skipJumpFilter)) {
                        is ChangeResult.Success -> return r
                        is ChangeResult.Failure -> errors += "#${i + 1} ${r.message}"
                    }
                } catch (e: Exception) {
                    errors += "#${i + 1} ${e.message ?: e.javaClass.simpleName}"
                }
            }
            lastError = "兜底 API 全部失败(${fallbackUrls.size}): ${errors.joinToString("；")}" +
                (lastError?.let { "（此前：$it）" } ?: "")
        } else if (!settings.networkFallbackEnabled) {
            if (wallhavenTried && !fromWallhaven) {
                lastError = if (wallhavenHttpError) lastError ?: "Wallhaven 连接失败"
                else "Wallhaven 没找到符合要求的壁纸"
            }
        } else if (fallbackUrls.isEmpty()) {
            lastError = (lastError ?: "Wallhaven 未成功") + "（未配置有效兜底 API URL）"
        }

        if (settings.localFallbackEnabled) {
            return applyLocalFallback(settings, lastError ?: "上游均未成功", target, excludeIds)
        }
        return ChangeResult.Failure(lastError ?: "未找到符合条件的壁纸")
    }

    private suspend fun pickCandidate(
        candidates: List<WallpaperItem>,
        excludeIds: Set<String>
    ): WallpaperItem? {
        if (candidates.isEmpty()) return null
        val pool = candidates.filter { it.id !in excludeIds }.ifEmpty { candidates }
        val unseen = mutableListOf<WallpaperItem>()
        val seen = mutableListOf<WallpaperItem>()
        for (c in pool.shuffled()) {
            val used = runCatching {
                dao.existsBaseOrUrl(c.id, c.pathUrl)
            }.getOrDefault(false)
            if (used) seen += c else unseen += c
        }
        // 优先未用过；全用过则打乱已用过的再抽，避免永远 1～4 张死循环
        return (unseen.ifEmpty { seen }).randomOrNull()
    }

    private fun filterOrientation(list: List<WallpaperItem>, settings: AppSettings): List<WallpaperItem> {
        return when (settings.orientationFilter) {
            OrientationFilter.None -> list
            OrientationFilter.NoLandscape -> list.filter {
                if (it.width <= 0 || it.height <= 0) true else it.height >= it.width
            }
            OrientationFilter.NoPortrait -> list.filter {
                if (it.width <= 0 || it.height <= 0) true else it.width > it.height
            }
        }
    }

    private suspend fun applyLocalFallback(
        settings: AppSettings,
        reason: String,
        target: WallpaperTarget,
        excludeIds: Set<String>,
        countChange: Boolean = true,
        touchScheduleClock: Boolean = true
    ): ChangeResult {
        if (!settings.localFallbackEnabled && !settings.forceLocalMode) {
            return ChangeResult.Failure(reason)
        }
        val files = localStore.listFallbackCandidates(settings).filter { f ->
            val id = "local_${f.name}"
            id !in excludeIds
        }
        if (files.isEmpty()) {
            return ChangeResult.Failure("本地无可用图片（原因：$reason）")
        }
        val file = files.random()
        val item = WallpaperItem(
            id = "local_${file.name}",
            pathUrl = file.absolutePath,
            thumbsUrl = null,
            width = 0, height = 0,
            purity = "local", category = "local", source = "local"
        )
        if (!setter.setFromFile(file, target, settings.fitMode)) {
            return ChangeResult.Failure("系统设置壁纸失败")
        }
        val size = file.length()
        dao.insert(
            WallpaperEntity(
                id = "${item.id}_${target.name}_${System.currentTimeMillis() % 100000}",
                path = file.absolutePath,
                category = item.category,
                purity = item.purity,
                sourceUrl = file.absolutePath,
                setAt = System.currentTimeMillis(),
                width = 0, height = 0,
                fileSize = size,
                source = "local",
                keyword = "",
                triggerType = currentTrigger.code,
                tag = WallpaperTag.build("local", "本地兜底")
            )
        )
        CurrentWallpaperTagStore.save(
            context,
            when (target) {
                WallpaperTarget.Lock -> "lock"
                WallpaperTarget.Both -> "both"
                else -> "home"
            },
            WallpaperTag.build("local", "本地兜底")
        )
        applyRetentionPolicy(settings)
        OverviewCacheStore.update(context, target, file)
        if (touchScheduleClock) {
            val now = System.currentTimeMillis()
            settingsRepo.setLastChangeAt(now)
            ProcessBridgePrefs.setLastChangeAt(context, now)
            // 壁纸设置完成 = 新周期：清空上一周期跃迁/湮灭/虚妄翻译缓存
            com.kers.killove.jhsy.util.KeywordZhCacheStore.beginNewCycle(context, now)
        }
        if (countChange) settingsRepo.incrementChangeCount()
        if (size > 0L) {
            DataSaverBudget.addBytes(context, size)
            RunLog.i(context, "wallpaper set id=${item.id} target=$target size=$size today=${DataSaverBudget.todayBytes(context)}")
        }
        return ChangeResult.Success(
            item.copy(fileSize = size, category = "local←$reason"),
            file.absolutePath,
            detail = "${target.label}（本地）"
        )
    }

    /** 生成本次壁纸中文标签：[分类-翻译标签]；优先跃升模式给的组合标签，其次翻译缓存/即时翻译 */
    private suspend fun resolveTag(
        settings: AppSettings,
        category: String,
        keyword: String?,
        zhOverride: String?
    ): String {
        val direct = zhOverride?.trim().orEmpty()
        if (direct.isNotEmpty()) return WallpaperTag.build(category, direct)

        val kw = keyword?.trim().orEmpty()
        if (kw.isEmpty()) return WallpaperTag.build(category, null)

        val cached = runCatching { KeywordZhCacheStore.load(context).map[kw]?.trim() }.getOrNull()
        if (!cached.isNullOrEmpty()) return WallpaperTag.build(category, cached)

        val z = runCatching {
            KeywordTranslator().translateList(listOf(kw), settings)[kw]?.trim()
        }.getOrNull()
        return WallpaperTag.build(category, z)
    }

    private suspend fun downloadAndSet(
        item: WallpaperItem,
        settings: AppSettings,
        category: String,
        fromWallhaven: Boolean,
        usedKeyword: String?,
        target: WallpaperTarget,
        advanceKeyword: Boolean,
        countChange: Boolean = true,
        touchScheduleClock: Boolean = true,
        skipJumpFilter: Boolean = false,
        tagZhOverride: String? = null,
        jumpSeedKeyword: String? = null
    ): ChangeResult {
        val dir = File(context.filesDir, "wallpapers").apply { mkdirs() }
        val targetSuffix = when (target) {
            WallpaperTarget.Home -> "home"
            WallpaperTarget.Lock -> "lock"
            WallpaperTarget.Both -> "both"
        }
        val dest = File(dir, "${item.id.replace(Regex("[^a-zA-Z0-9._-]"), "_")}_$targetSuffix.jpg")

        val ok = if (item.source == "local") {
            onProgress(1f, "本地图")
            true
        } else {
            val prefetched = item.prefetchedBytes
            if (prefetched != null && prefetched.isNotEmpty()) {
                onProgress(0.5f, "写入缓存…")
                runCatching {
                    dest.parentFile?.mkdirs()
                    dest.writeBytes(prefetched)
                    true
                }.getOrDefault(false)
            } else {
                // 仅开始一次通知；过程中不刷进度，避免通知栏卡顿
                onProgress(0f, "下载中…")
                api.downloadToFile(item.pathUrl, dest)
            }
        }
        val finalFile = if (item.source == "local") File(item.pathUrl) else dest
        if (!ok || !finalFile.exists() || finalFile.length() == 0L) {
            return ChangeResult.Failure("下载失败 (${item.source})")
        }

        onProgress(0.95f, "正在设置壁纸…")
        if (!setter.setFromFile(finalFile, target, settings.fitMode)) {
            return ChangeResult.Failure("系统设置壁纸失败（部分机型锁屏需额外权限）")
        }
        onProgress(1f, "完成")

        // 下载成功即生成中文标签，并直接用标签命名缓存文件
        val tag = resolveTag(settings, category, usedKeyword, tagZhOverride)
        val useFile = if (item.source != "local") {
            runCatching {
                val tagFile = WallpaperTag.tagFile(dir, tag, item.id, targetSuffix)
                if (finalFile.absolutePath != tagFile.absolutePath) {
                    finalFile.copyTo(tagFile, overwrite = true)
                    finalFile.delete()
                }
                tagFile
            }.getOrDefault(finalFile)
        } else {
            finalFile
        }
        val fileSize = useFile.length()
        val kwRecord = if (item.source == "wallhaven") (usedKeyword ?: "") else ""
        dao.insert(
            WallpaperEntity(
                id = "${item.id}_${target.name}",
                path = useFile.absolutePath,
                category = item.category,
                purity = item.purity,
                sourceUrl = item.pathUrl,
                setAt = System.currentTimeMillis(),
                width = item.width,
                height = item.height,
                fileSize = fileSize,
                source = item.source,
                keyword = kwRecord,
                triggerType = currentTrigger.code,
                tag = tag
            )
        )
        CurrentWallpaperTagStore.save(context, targetSuffix, tag)
        runCatching {
            com.kers.killove.jhsy.util.LeapKeywordSelector.addWords(
                context,
                item.tags + listOfNotNull(usedKeyword?.takeIf { it.isNotBlank() })
            )
        }
        applyRetentionPolicy(settings)

        if (settings.categoryMode == CategoryMode.Rotate) {
            settingsRepo.setLastCategory(category)
        }

        // 跃迁/虚妄/湮灭：现场下载与预下载共用（隔离模式可外层合并后再跑）
        if (fromWallhaven && item.source == "wallhaven") {
            var tags = item.tags
            if (tags.isEmpty() && settings.jumpModeEnabled) {
                tags = runCatching {
                    api.fetchWallpaperTags(item.id, settings.nextApiKey())
                }.getOrDefault(emptyList())
            }
            if (tags.isNotEmpty()) {
                lastPastLifeTags = tags
                when (target) {
                    WallpaperTarget.Home -> lastPastLifeTagsHome = tags
                    WallpaperTarget.Lock -> lastPastLifeTagsLock = tags
                    else -> {
                        lastPastLifeTagsHome = tags
                        lastPastLifeTagsLock = tags
                    }
                }
            }
            if (!skipJumpFilter) {
                applyJumpFilterChain(settings, item.id, tags, jumpSeedKeyword ?: usedKeyword)
            }
        }

        // 非隔离路径才在这里 +1；隔离在外层 +2
        if (advanceKeyword && settings.useKeywords && settings.activeKeywords().isNotEmpty()) {
            advanceKeywordIndex(settings, steps = 1)
        }

        if (item.source != "local") applyFileRetention(dir, settings.cacheRetention)
        OverviewCacheStore.update(context, target, finalFile)
        if (touchScheduleClock) {
            val now = System.currentTimeMillis()
            settingsRepo.setLastChangeAt(now)
            ProcessBridgePrefs.setLastChangeAt(context, now)
            // 壁纸设置完成 = 新周期：清空上一周期跃迁/湮灭/虚妄翻译缓存
            com.kers.killove.jhsy.util.KeywordZhCacheStore.beginNewCycle(context, now)
        }
        if (countChange) settingsRepo.incrementChangeCount()
        if (fileSize > 0L) {
            DataSaverBudget.addBytes(context, fileSize)
            RunLog.i(context, "wallpaper set id=${item.id} target=$target size=$fileSize today=${DataSaverBudget.todayBytes(context)}")
        }

        return ChangeResult.Success(
            item.copy(fileSize = fileSize),
            finalFile.absolutePath,
            detail = "${target.label}" + if (kwRecord.isNotBlank()) " · 词:$kwRecord" else ""
        )
    }


    /**
     * 跃迁标签清洗：去空、去重，并忽略与本次搜索词相同的标签（大小写不敏感）。
     * 多词搜索（如 "red car"）时，整句与分词都会排除。
     */

    // ─── 预下载：更换后异步拉下一张（仅 Wallhaven + 兜底 API） ───

    private fun schedulePrefetch(targets: List<WallpaperTarget>, excludeIds: Set<String>) {
        prefetchScope.launch {
            runCatching {
                val base = settingsRepo.settingsFlow.first()
                if (base.forceLocalMode) return@launch
                val settings = settingsForPrefetch(base)
                for ((i, target) in targets.withIndex()) {
                    if (nextStore.hasReady(target)) continue
                    if (nextStore.retriesExhausted(target) && nextStore.failCount(target) >= 2) {
                        // 上次预取已失败两次，等下次更换触发时再下；此处仍尝试一次新周期
                        nextStore.clearFail(target)
                    }
                    val leap = if (
                        com.kers.killove.jhsy.util.LeapKeywordSelector.isEnabled(context, settings) &&
                        settings.useKeywords
                    ) {
                        runCatching {
                            com.kers.killove.jhsy.util.LeapKeywordSelector.select(context, settings)
                        }.getOrNull()
                    } else null
                    val kw = leap?.query ?: pickKeyword(settings, offset = i)
                    val baseKw = pickKeyword(settings, offset = i)
                    if (settings.jumpModeEnabled && settings.annihilationModeEnabled) {
                        if (com.kers.killove.jhsy.util.AnnihilationStore.recordUsed(context, baseKw ?: kw.orEmpty())) {
                            settingsRepo.setAnnihilationEpoch(settings.annihilationEpoch + 1)
                        }
                    }
                    prefetchDownload(settings, target, excludeIds, kw, leap?.zhTag)
                }
            }
        }
    }

    private suspend fun processPrefetchRetries(settingsIn: AppSettings) {
        if (settingsIn.forceLocalMode) return
        val settings = settingsForPrefetch(settingsIn)
        val targets = if (settings.isolateHomeLock && settings.target == WallpaperTarget.Both) {
            listOf(WallpaperTarget.Home, WallpaperTarget.Lock)
        } else {
            listOf(settings.target)
        }
        for ((i, target) in targets.withIndex()) {
            if (nextStore.shouldRetryOnce(target)) {
                onProgress(0f, "预下载重试中…")
                val leap = if (
                    com.kers.killove.jhsy.util.LeapKeywordSelector.isEnabled(context, settings) &&
                    settings.useKeywords
                ) {
                    runCatching {
                        com.kers.killove.jhsy.util.LeapKeywordSelector.select(context, settings)
                    }.getOrNull()
                } else null
                val kw = leap?.query ?: pickKeyword(settings, offset = i)
                val baseKw = pickKeyword(settings, offset = i)
                if (settings.jumpModeEnabled && settings.annihilationModeEnabled) {
                    if (com.kers.killove.jhsy.util.AnnihilationStore.recordUsed(context, baseKw ?: kw.orEmpty())) {
                        settingsRepo.setAnnihilationEpoch(settings.annihilationEpoch + 1)
                    }
                }
                prefetchDownload(settings, target, emptySet(), kw, leap?.zhTag)
            }
        }
    }

    /**
     * 搜索并下载到 next_queue，不设置壁纸。
     * 失败：记 1 次，5 分钟后由 processPrefetchRetries 再试；再失败不再自动重试。
     */
    private suspend fun prefetchDownload(
        settings: AppSettings,
        target: WallpaperTarget,
        excludeIds: Set<String>,
        forceKeyword: String?,
        tagZhOverride: String? = null
    ) {
        val category = api.nextCategory(settings)
        var leapZh = tagZhOverride
        var keyword = forceKeyword
        if (keyword.isNullOrBlank() &&
            com.kers.killove.jhsy.util.LeapKeywordSelector.isEnabled(context, settings) &&
            settings.useKeywords
        ) {
            val leap = runCatching {
                com.kers.killove.jhsy.util.LeapKeywordSelector.select(context, settings)
            }.getOrNull()
            keyword = leap?.query
            leapZh = leap?.zhTag
        }
        if (keyword.isNullOrBlank()) keyword = pickKeyword(settings, offset = 0)
        // 选中后立刻记入湮灭（同词幂等）；隔离外层已记时此处只刷新时间
        if (settings.jumpModeEnabled && settings.annihilationModeEnabled) {
            if (com.kers.killove.jhsy.util.AnnihilationStore.recordUsed(context, keyword)) {
                settingsRepo.setAnnihilationEpoch(settings.annihilationEpoch + 1)
                RunLog.i(context, "annihilation force clear at 777 (pick)")
            }
        }
        val (dw, dh) = setter.screenSize()
        var lastError: String? = null

        // Wallhaven
        try {
            val pageResult = api.searchRandomCachedPage(settings, category, keyword, dw, dh, pageCache)
            var candidates = filterOrientation(pageResult.items, settings).filter { it.id !in excludeIds }
            if (candidates.isEmpty()) {
                candidates = filterOrientation(
                    api.searchRandomCachedPage(settings, category, keyword, dw, dh, pageCache).items,
                    settings
                ).filter { it.id !in excludeIds }
            }
            val item = pickCandidate(candidates, excludeIds)
            if (item != null) {
                if (savePrefetchFile(item, target, keyword, category, leapZh.orEmpty())) return
                lastError = "预下载写入失败"
            } else {
                lastError = "Wallhaven 无候选"
            }
        } catch (e: Exception) {
            lastError = "Wallhaven: ${e.message}"
        }

        // 兜底 API
        if (settings.networkFallbackEnabled) {
            for (url in settings.fallbackApiUrls()) {
                try {
                    val fb = api.fetchFallbackApi(url, maxOf(settings.minWidth, dw), maxOf(settings.minHeight, dh))
                    val unique = fb.copy(id = fb.id + "_pref_${target.name}_${System.nanoTime() % 100000}")
                    if (savePrefetchFile(unique, target, null, category, leapZh.orEmpty())) return
                } catch (_: Exception) {
                }
            }
        }

        nextStore.markFail(target)
        // lastError 仅用于调试，不打断主流程
        lastError?.let { /* no-op */ }
    }

    private suspend fun savePrefetchFile(
        item: WallpaperItem,
        target: WallpaperTarget,
        keyword: String?,
        category: String,
        tagZh: String = ""
    ): Boolean {
        val dest = nextStore.fileFor(target)
        dest.parentFile?.mkdirs()
        val ok = if (item.source == "local") {
            false
        } else {
            val prefetched = item.prefetchedBytes
            if (prefetched != null && prefetched.isNotEmpty()) {
                runCatching {
                    dest.writeBytes(prefetched)
                    true
                }.getOrDefault(false)
            } else {
                // 预下载过程不刷通知进度
                onProgress(0f, "预下载中…")
                api.downloadToFile(item.pathUrl, dest)
            }
        }
        if (!ok || !dest.exists() || dest.length() < 32L) {
            runCatching { dest.delete() }
            return false
        }
        nextStore.put(
            NextWallpaperStore.Slot(
                target = target.name,
                id = item.id,
                path = dest.absolutePath,
                sourceUrl = item.pathUrl,
                keyword = keyword.orEmpty(),
                category = item.category.ifBlank { category },
                purity = item.purity,
                width = item.width,
                height = item.height,
                source = item.source,
                readyAt = System.currentTimeMillis(),
                tagZh = tagZh
            )
        )
        onProgress(1f, "下一张已预下载")
        return true
    }

    private suspend fun applyReadySlot(
        slot: NextWallpaperStore.Slot,
        settings: AppSettings,
        target: WallpaperTarget,
        advanceKeyword: Boolean,
        countChange: Boolean = true,
        touchScheduleClock: Boolean = true,
        skipJumpFilter: Boolean = false
    ): ChangeResult {
        val file = slot.file()
        if (!file.exists() || file.length() < 32L) {
            return ChangeResult.Failure("预下载文件丢失")
        }
        onProgress(0.9f, "正在设置预下载壁纸…")
        if (!setter.setFromFile(file, target, settings.fitMode)) {
            return ChangeResult.Failure("系统设置壁纸失败（预下载）")
        }
        // 移入正式缓存目录，避免 next_queue 被下次预取覆盖时丢历史
        val dir = File(context.filesDir, "wallpapers").apply { mkdirs() }
        val targetSuffix = when (target) {
            WallpaperTarget.Home -> "home"
            WallpaperTarget.Lock -> "lock"
            WallpaperTarget.Both -> "both"
        }
        val tag = resolveTag(settings, slot.category, slot.keyword.takeIf { it.isNotBlank() }, slot.tagZh.takeIf { it.isNotBlank() })
        val finalFile = WallpaperTag.tagFile(dir, tag, slot.id, targetSuffix)
        runCatching {
            if (file.absolutePath != finalFile.absolutePath) {
                file.copyTo(finalFile, overwrite = true)
            }
        }
        val useFile = if (finalFile.exists()) finalFile else file
        val fileSize = useFile.length()
        dao.insert(
            WallpaperEntity(
                id = "${slot.id}_${target.name}",
                path = useFile.absolutePath,
                category = slot.category,
                purity = slot.purity,
                sourceUrl = slot.sourceUrl,
                setAt = System.currentTimeMillis(),
                width = slot.width,
                height = slot.height,
                fileSize = fileSize,
                source = slot.source,
                keyword = slot.keyword,
                triggerType = currentTrigger.code,
                tag = tag
            )
        )
        CurrentWallpaperTagStore.save(context, targetSuffix, tag)
        runCatching {
            com.kers.killove.jhsy.util.LeapKeywordSelector.addWords(
                context,
                listOfNotNull(slot.keyword.takeIf { it.isNotBlank() })
            )
        }
        applyRetentionPolicy(settings)
        if (advanceKeyword && settings.useKeywords && settings.activeKeywords().isNotEmpty()) {
            advanceKeywordIndex(settings, steps = 1)
        }
        OverviewCacheStore.update(context, target, useFile)
        if (touchScheduleClock) {
            val now = System.currentTimeMillis()
            settingsRepo.setLastChangeAt(now)
            ProcessBridgePrefs.setLastChangeAt(context, now)
            // 壁纸设置完成 = 新周期：清空上一周期跃迁/湮灭/虚妄翻译缓存
            com.kers.killove.jhsy.util.KeywordZhCacheStore.beginNewCycle(context, now)
        }
        if (countChange) settingsRepo.incrementChangeCount()
        if (fileSize > 0L) {
            DataSaverBudget.addBytes(context, fileSize)
            RunLog.i(context, "wallpaper set id=${slot.id} target=$target size=$fileSize today=${DataSaverBudget.todayBytes(context)}")
        }
        val item = WallpaperItem(
            id = slot.id,
            pathUrl = slot.sourceUrl,
            thumbsUrl = null,
            width = slot.width,
            height = slot.height,
            purity = slot.purity,
            category = slot.category,
            source = slot.source,
            fileSize = fileSize
        )
        // 预下载路径：默认同样跑跃迁链；隔离模式由外层合并后再跑
        if (slot.source == "wallhaven") {
            if (settings.jumpModeEnabled && settings.annihilationModeEnabled) {
                if (com.kers.killove.jhsy.util.AnnihilationStore.recordUsed(context, slot.keyword)) {
                    settingsRepo.setAnnihilationEpoch(settings.annihilationEpoch + 1)
                }
            }
            var tags = emptyList<String>()
            if (settings.jumpModeEnabled) {
                tags = runCatching {
                    api.fetchWallpaperTags(slot.id, settings.nextApiKey())
                }.getOrDefault(emptyList())
                if (tags.isNotEmpty()) {
                    lastPastLifeTags = tags
                    when (target) {
                        WallpaperTarget.Home -> lastPastLifeTagsHome = tags
                        WallpaperTarget.Lock -> lastPastLifeTagsLock = tags
                        else -> {
                            lastPastLifeTagsHome = tags
                            lastPastLifeTagsLock = tags
                        }
                    }
                }
            }
            if (!skipJumpFilter) {
                applyJumpFilterChain(settings, slot.id, tags, slot.keyword.ifBlank { null })
            }
        }
        return ChangeResult.Success(
            item,
            useFile.absolutePath,
            detail = "${target.label}（预下载）" + if (slot.keyword.isNotBlank()) " · 词:${slot.keyword}" else ""
        )
    }

    /**
     * 换图成功后更新跃迁词池 + 虚妄/湮灭本轮记录。
     * 现场下载与「使用预下载」必须都走这里，否则看板 meta 不刷新。
     */
    private suspend fun applyJumpFilterChain(
        settings: AppSettings,
        wallpaperId: String,
        initialTags: List<String>,
        usedKeyword: String?
    ) {
        if (!settings.jumpModeEnabled) return
        var tags = initialTags
        if (tags.isEmpty()) {
            tags = runCatching {
                api.fetchWallpaperTags(wallpaperId, settings.nextApiKey())
            }.getOrDefault(emptyList())
        }
        // 清洗 →（虚妄）→（湮灭）；虚妄/湮灭无论候选是否为空都执行以写 meta
        val cleaned = filterJumpTags(settings, tags, usedKeyword)
        var forJump = cleaned
        if (settings.annihilationModeEnabled && settings.illusionModeEnabled) {
            val (kept, illusory) = com.kers.killove.jhsy.util.IllusionStore.filterForJump(
                context, forJump, usedKeyword
            )
            forJump = kept
            RunLog.i(
                context,
                "illusion blocked=${illusory.size} kept=${kept.size} used=${usedKeyword ?: ""} id=$wallpaperId"
            )
        }
        if (settings.annihilationModeEnabled) {
            val (filtered, newEpoch) = com.kers.killove.jhsy.util.AnnihilationStore.filterForJump(
                context, forJump
            )
            forJump = filtered
            if (newEpoch) {
                settingsRepo.setAnnihilationEpoch(settings.annihilationEpoch + 1)
                RunLog.i(context, "annihilation epoch -> ${settings.annihilationEpoch + 1} (all hit) id=$wallpaperId")
            }
        }
        if (settings.naturalLawEnabled) {
            val naturalResult = applyNaturalLaw(forJump, settings)
            forJump = naturalResult.combined
            settingsRepo.setNaturalLawParts(naturalResult.retained, naturalResult.recommended)
        }
        if (forJump.isNotEmpty()) {
            settingsRepo.setJumpKeywords(forJump)
            RunLog.i(context, "jump list updated size=${forJump.size} id=$wallpaperId sample=${forJump.take(5)}")
        } else {
            // forJump 为空：不覆盖旧跃迁列表，但记日志便于排查
            RunLog.i(
                context,
                "jump list NOT updated (empty after filter) tags=${tags.size} cleaned=${cleaned.size} id=$wallpaperId"
            )
        }
    }

    /**
     * 自然法则：让 AI 根据本次提取的跃迁词推荐同等数量的一半，
     * 再随机替换原词中的一半。请求失败或推荐不足时保留原始列表。
     */
    private data class NaturalLawResult(
        val combined: List<String>,
        val retained: List<String>,
        val recommended: List<String>
    )

    private suspend fun applyNaturalLaw(
        original: List<String>,
        settings: AppSettings
    ): NaturalLawResult {
        val replaceCount = original.size / 2
        if (replaceCount <= 0 || !AiRouter.hasAnyConfigured(settings) || !settings.aiEnabled) {
            return NaturalLawResult(original, original, emptyList())
        }
        val source = original.joinToString("\n") { "- $it" }
        val content = AiOneShot.chat(
            settings = settings,
            userContent = """
                下面是一组用于壁纸搜索的英文关键词：
                $source

                请根据这些词组的整体语义，推荐恰好 $replaceCount 个新的、适合图片搜索的英文关键词或短语。
                只推荐具体且有画面信息的词：人物外观、服饰、动作、表情、场景、环境、物件、色彩或具体作品/角色名称。
                不要推荐无意义的通用词或格式词，例如 vertical wallpaper、wallpaper、phone wallpaper、desktop wallpaper、digital illustration、illustration、artwork、character artwork、fan art、anime aesthetic、高清、4k、portrait、background。
                不要推荐泛化的媒介/画风/发布形式词，也不要推荐艺术家模仿词（例如 xxx style、in the style of xxx、artist style）。
                要求：每行只输出一个关键词；不要编号、解释、句号或 Markdown；不要重复输入列表中的词。
            """.trimIndent(),
            systemContent = "You recommend concise English image-search keywords. Output only one keyword or phrase per line.",
            temperature = 0.7,
            feature = AiFeature.NATURAL_LAW
        ) ?: return NaturalLawResult(original, original, emptyList())
        val existing = original.map { it.trim().lowercase() }.toSet()
        val recommended = content
            .split(Regex("[\\r\\n,，;；]+"))
            .map { it.trim() }
            .map { it.replace(Regex("^[-*•]\\s*|^\\d+\\s*[.)、:：]\\s*"), "") }
            .map { it.trim().trim('`', '"', '\'').trimEnd('.', '。', ';', '；') }
            .filter { it.isNotBlank() && it.length <= 80 }
            .filter { isMeaningfulNaturalKeyword(it) }
            .filter { it.lowercase() !in existing }
            .distinctBy { it.lowercase() }
            .take(replaceCount)
        if (recommended.isEmpty()) return NaturalLawResult(original, original, emptyList())
        val count = minOf(recommended.size, replaceCount)
        val result = original.toMutableList()
        val replacementIndices = original.indices.shuffled().take(count)
        replacementIndices.forEachIndexed { i, index ->
            result[index] = recommended[i]
        }
        RunLog.i(context, "natural law replaced=$count original=${original.size}")
        val retained = original.filterIndexed { index, _ -> index !in replacementIndices }
        return NaturalLawResult(result, retained, recommended.take(count))
    }

    private fun isMeaningfulNaturalKeyword(raw: String): Boolean {
        val keyword = raw.trim().lowercase()
        val generic = setOf(
            "wallpaper", "vertical wallpaper", "phone wallpaper", "desktop wallpaper",
            "mobile wallpaper", "digital illustration", "illustration", "artwork",
            "character artwork", "fan art", "anime aesthetic", "aesthetic", "background",
            "高清", "4k", "8k", "portrait"
        )
        if (keyword in generic) return false
        if (Regex("\\b(?:wallpaper|illustration|artwork|fan art|aesthetic|background)\\b").containsMatchIn(keyword)) {
            return false
        }
        if (Regex("^(?:in the )?style of\\b|\\bstyle$|\\bstyle of\\b").containsMatchIn(keyword)) {
            return false
        }
        return true
    }

    private fun filterJumpTags(settings: AppSettings, tags: List<String>, usedKeyword: String?): List<String> {
        val exclude = mutableSetOf<String>()
        settings.keywordFilters
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .forEach { exclude += it }
        val raw = usedKeyword?.trim().orEmpty()
        if (raw.isNotEmpty()) {
            exclude += raw.lowercase()
            raw.split(Regex("\\s+")).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                .forEach { exclude += it }
        }
        return tags.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filter { it.lowercase() !in exclude }
            .distinct()
            .toList()
    }


    /**
     * 完整更换周期结束后更新前世今生。
     * 来世词 = 索引已推进、跃迁列表可能已更新后的「下一次 pickKeyword(0)」，与真实下次跃迁用词一致。
     */
    private suspend fun finalizePastLifeCycleUnified(
        cycleSettings: AppSettings,
        usedKeyword: String?,
        stepsAdvanced: Int
    ) {
        if (!cycleSettings.pastLifeEnabled || !cycleSettings.jumpModeEnabled) return
        val kw = usedKeyword?.trim().orEmpty()
        if (kw.isEmpty()) return
        val cycleAt = System.currentTimeMillis()
        val tags = lastPastLifeTags
        lastPastLifeTags = emptyList()
        val startList = cycleSettings.activeKeywords()
        val startBase = cycleSettings.activeKeywordIndex()
        val nextFromSteps = if (startList.isNotEmpty()) {
            startList[(startBase + stepsAdvanced).mod(startList.size)]
        } else null
        // 必须在跃迁/自然法则写完 jumpKeywords 并推进索引之后再读
        val fresh = try { settingsRepo.settingsFlow.first() } catch (_: Exception) { cycleSettings }
        val nextKw = when {
            fresh.jumpModeEnabled && fresh.jumpKeywords.isNotEmpty() ->
                pickKeywordFromJump(fresh, 0)
            else -> nextFromSteps ?: pickKeyword(fresh, 0)
        }
        PastLifeStore.onCycleComplete(
            context, kw, nextKw, cycleAt, tags,
            deepExplore = fresh.pastLifeDeepExplore || cycleSettings.pastLifeDeepExplore
        )
        runPastLifeAi()
    }

    private suspend fun finalizePastLifeCycleIsolate(
        cycleSettings: AppSettings,
        kwHome: String?,
        kwLock: String?
    ) {
        if (!cycleSettings.pastLifeEnabled || !cycleSettings.jumpModeEnabled) return
        val homeKw = kwHome?.trim().orEmpty()
        val lockKw = kwLock?.trim().orEmpty()
        if (homeKw.isEmpty() && lockKw.isEmpty()) return
        val cycleAt = System.currentTimeMillis()
        val homeTags = lastPastLifeTagsHome.ifEmpty { lastPastLifeTags }
        val lockTags = lastPastLifeTagsLock.ifEmpty { lastPastLifeTags }
        lastPastLifeTags = emptyList()
        lastPastLifeTagsHome = emptyList()
        lastPastLifeTagsLock = emptyList()
        val startList = cycleSettings.activeKeywords()
        val startBase = cycleSettings.activeKeywordIndex()
        fun at(offset: Int): String? =
            if (startList.isEmpty()) null else startList[(startBase + offset).mod(startList.size)]
        // 跃迁列表已由外层 applyJumpFilterChain 生成，索引已 +2；下次用词必须来自最终 jumpKeywords
        val fresh = try { settingsRepo.settingsFlow.first() } catch (_: Exception) { cycleSettings }
        val homeNext = when {
            fresh.jumpModeEnabled && fresh.jumpKeywords.isNotEmpty() ->
                pickKeywordFromJump(fresh, 0)
            else -> at(2)
        }
        val lockNext = when {
            fresh.jumpModeEnabled && fresh.jumpKeywords.isNotEmpty() ->
                pickKeywordFromJump(fresh, 1)
            else -> at(3)
        }
        val deep = fresh.pastLifeDeepExplore || cycleSettings.pastLifeDeepExplore
        val split = cycleSettings.pastLifeIsolateSplit && cycleSettings.isolateHomeLock
        if (split) {
            PastLifeStore.onCycleCompleteSplit(
                context = context,
                homeUsed = homeKw.ifBlank { lockKw },
                homeNext = homeNext,
                homeTags = homeTags,
                lockUsed = lockKw.ifBlank { homeKw },
                lockNext = lockNext,
                lockTags = lockTags,
                cycleAt = cycleAt,
                deepExplore = deep
            )
        } else {
            PastLifeStore.onCycleComplete(
                context,
                lockKw.ifBlank { homeKw },
                homeNext,
                cycleAt,
                lockTags.ifEmpty { homeTags },
                deepExplore = deep
            )
        }
        runPastLifeAi()
    }

    private suspend fun runPastLifeAi() {
        runCatching {
            val s = settingsRepo.settingsFlow.first()
            if (!PastLifeAi.canUse(s)) return@runCatching
            var st = PastLifeStore.read(context)
            if (!st.needsNarrative) return@runCatching
            val words = buildList {
                fun addTrack(t: PastLifeStore.Track) {
                    add(t.prevKw); add(t.currKw); add(t.nextKw)
                    addAll(t.prevAux); addAll(t.currAux)
                }
                if (st.splitMode) {
                    addTrack(st.home); addTrack(st.lock)
                } else {
                    addTrack(st.unified)
                }
            }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
            val zh = try {
                KeywordTranslator().translateList(words, s)
            } catch (_: Exception) {
                emptyMap()
            }
            PastLifeAi.refresh(context, s, st, zh, force = false)
        }
    }

    private fun pickKeyword(settings: AppSettings, offset: Int): String? {
        if (!settings.useKeywords) return null
        val list = settings.activeKeywords()
        if (list.isEmpty()) return null
        val base = settings.activeKeywordIndex()
        return list[(base + offset).mod(list.size)]
    }

    /** 仅从最终跃迁列表选词（不回落到本地关键词），用于来世/下次展示 */
    private fun pickKeywordFromJump(settings: AppSettings, offset: Int): String? {
        val list = settings.jumpKeywords.map { it.trim() }.filter { it.isNotEmpty() }
        if (list.isEmpty()) return null
        val base = settings.jumpKeywordIndex
        return list[(base + offset).mod(list.size)]
    }

    private suspend fun advanceKeywordIndex(settings: AppSettings, steps: Int) {
        // applyJumpFilterChain / 自然法则可能刚刚重建并将索引归零，必须读取最新词组后再推进。
        val current = settingsRepo.settingsFlow.first()
        if (!current.useKeywords || current.activeKeywords().isEmpty()) return
        if (current.jumpModeEnabled && current.jumpKeywords.isNotEmpty()) {
            settingsRepo.setJumpKeywordIndex(current.jumpKeywordIndex + steps)
        } else {
            settingsRepo.setKeywordIndex(current.keywordIndex + steps)
        }
    }



    /**
     * 通知栏纯度运行模式（跨进程）：
     * - health 健康：锁定模糊级 (010)
     * - heartbeat 心跳：锁定模糊级+限制级 (011)
     * - normal：遵循用户设置（本函数不改）
     */
    private fun applyPurityRuntimeMode(settings: AppSettings): AppSettings {
        return when (ProcessBridgePrefs.purityMode(context)) {
            ProcessBridgePrefs.MODE_HEALTH ->
                // 健康模式锁定：仅模糊级 (010)
                settings.copy(purity = Purity.SketchyOnly, purityFilterEnabled = true)
            ProcessBridgePrefs.MODE_HEARTBEAT ->
                // 心跳模式锁定：模糊级+限制级 (011)
                settings.copy(purity = Purity.SketchyNsfw, purityFilterEnabled = true)
            else -> {
                // 普通模式：关闭筛选则完全随机；开启则用用户勾选组合
                if (!settings.purityFilterEnabled) {
                    settings.copy(purity = Purity.randomAny())
                } else {
                    settings
                }
            }
        }
    }

    /**
     * 预下载用：与 changeOnce 一致的运行时纯度，但不写回 DataStore。
     * 若在避让区且开启绿色模式，纯度锁定为保守级+模糊级 (110)。
     * （原先预取直接读用户设置，健康模式下仍可能预下 nsfw，历史里就会出现 NSFW。）
     */
    private suspend fun settingsForPrefetch(base: AppSettings): AppSettings {
        var s = base.copy(
            avoidanceLocationsJson = ProcessBridgePrefs.effectiveAvoidLocationsJson(
                context, base.avoidanceLocationsJson
            ),
            blacklistPackages = ProcessBridgePrefs.effectiveBlacklist(context)
        )
        if (s.locationAvoidEnabled && s.avoidanceLocations().isNotEmpty()) {
            val locs = s.avoidanceLocations()
            val (inZone, _) = LocationHelper.isInAvoidZone(
                context, locs, s.locationAvoidRadiusMeters.toDouble()
            )
            if (inZone && s.locationFallbackEnabled) {
                val green = Purity.SfwSketchy // 绿色模式锁定：保守级+模糊级 (110)
                s = s.copy(purity = green, locationInAvoidZone = true)
            }
        }
        val dr = DestinyHelper.resolveActive(s)
        return if (dr != null) DestinyHelper.applyToSettings(s, dr) else applyPurityRuntimeMode(s)
    }

    /** 定位避让：进入避让区启用绿色模式（保守+模糊 110）与极限本地；离开后恢复 */
    private suspend fun applyLocationAvoidance(settings: AppSettings): AppSettings {
        // 避让点始终从标记文件读，避免 :svc 内 DataStore 仍持有已删除点
        val locs = settings.copy(
            avoidanceLocationsJson = ProcessBridgePrefs.effectiveAvoidLocationsJson(
                context, settings.avoidanceLocationsJson
            )
        ).avoidanceLocations()
        val (inZone, _) = LocationHelper.isInAvoidZone(context, locs, settings.locationAvoidRadiusMeters.toDouble())
        if (inZone) {
            if (!settings.locationInAvoidZone) {
                var next = settings.copy(
                    locationInAvoidZone = true,
                    locationSavedPurity = settings.purity.code,
                    locationSavedForceLocal = settings.forceLocalMode
                )
                if (settings.locationFallbackEnabled) {
                    // 绿色模式：区内锁定保守级+模糊级 (110)，限制级关闭
                    val green = Purity.SfwSketchy // 绿色模式锁定：保守级+模糊级 (110)
                    next = next.copy(purity = green)
                }
                if (settings.locationExtremeFallbackEnabled) {
                    next = next.copy(forceLocalMode = true)
                }
                settingsRepo.save(next)
                return next
            }
            // 已在区内：每次更换保持绿色纯度锁定 (110)
            if (settings.locationFallbackEnabled) {
                val green = Purity.SfwSketchy // 绿色模式锁定：保守级+模糊级 (110)
                if (green != settings.purity) {
                    val next = settings.copy(purity = green)
                    settingsRepo.save(next)
                    return next
                }
            }
            return settings
        } else {
            if (settings.locationInAvoidZone) {
                val restoredPurity = if (settings.locationSavedPurity.isNotBlank()) {
                    Purity.fromCode(settings.locationSavedPurity)
                } else {
                    settings.purity
                }
                val next = settings.copy(
                    locationInAvoidZone = false,
                    purity = restoredPurity,
                    forceLocalMode = settings.locationSavedForceLocal,
                    locationSavedPurity = "",
                    locationSavedForceLocal = false
                )
                settingsRepo.save(next)
                return next
            }
            return settings
        }
    }

    private fun shouldPowerSaveSleep(settings: AppSettings): Boolean {
        if (!settings.powerSaveEnabled) return false
        if (isCharging()) return false
        val pct = batteryPercent() ?: return false
        return pct < settings.powerSaveBatteryThreshold.coerceIn(5, 50)
    }

    private fun isCharging(): Boolean {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return false
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        if (status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        ) return true
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        return plugged != 0
    }

    private fun batteryPercent(): Int? {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val fromBm = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (fromBm != null && fromBm in 0..100) return fromBm
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return null
        return ((level * 100f) / scale).toInt().coerceIn(0, 100)
    }

    private fun isScreenOff(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return !pm.isInteractive
    }

    /**
     * 按「设置 → 基础 → 缓存与记录」同步清理更换记录与 wallpapers 缓存。
     * - 关闭：记录与文件均只保留最近 2 条
     * - 六小时/一天/三天/七天：删除早于时长的记录；缓存只保留仍被记录引用的文件
     *   （避免仅按 lastModified 漏删、或记录与文件时间轴对不上）
     */
    suspend fun applyRetentionPolicy(settings: AppSettings) {
        val policy = settings.cacheRetention
        val now = System.currentTimeMillis()
        if (policy == CacheRetention.Off) {
            dao.trimToKeep(2)
        } else {
            val cutoff = now - policy.maxAgeMs
            dao.deleteOlderThan(cutoff)
        }
        syncWallpaperFilesToRecords(policy, now)
    }

    /**
     * 缓存目录与更换记录对齐：
     * 1) 删除早于保留时长的文件（按 lastModified）
     * 2) 删除已无对应更换记录的孤儿文件
     * 关闭策略：只保留最近 2 个文件（优先记录中的路径，否则按 mtime）
     */
    private suspend fun syncWallpaperFilesToRecords(policy: CacheRetention, now: Long) {
        val dir = File(context.filesDir, "wallpapers")
        if (!dir.isDirectory) return
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        if (files.isEmpty()) return

        if (policy == CacheRetention.Off) {
            val keepFromRecords = dao.recentList(2)
                .map { File(it.path).name }
                .filter { it.isNotBlank() }
                .toHashSet()
            if (keepFromRecords.isNotEmpty()) {
                files.forEach { f -> if (f.name !in keepFromRecords) f.delete() }
            } else {
                files.sortedByDescending { it.lastModified() }.drop(2).forEach { it.delete() }
            }
            return
        }

        val cutoff = now - policy.maxAgeMs
        val kept = dao.recentList(1000)
        val keepPaths = kept.map { it.path }.filter { it.isNotBlank() }.toHashSet()
        val keepNames = kept.map { File(it.path).name }.filter { it.isNotBlank() }.toHashSet()

        files.forEach { f ->
            val tooOld = f.lastModified() < cutoff
            val referenced =
                (f.absolutePath in keepPaths) ||
                    (f.canonicalPath in keepPaths) ||
                    (f.name in keepNames)
            // 超时 或 无记录引用 → 删除，保证与更换记录一致
            if (tooOld || !referenced) {
                runCatching { f.delete() }
            }
        }
    }

    /** @deprecated 内部改走 syncWallpaperFilesToRecords；保留空实现避免旧调用编译失败 */
    private fun applyFileRetention(dir: File, policy: CacheRetention) {
        // 由 applyRetentionPolicy 统一处理；此处仅作按 mtime 的兜底清理
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        if (policy == CacheRetention.Off) {
            files.sortedByDescending { it.lastModified() }.drop(2).forEach { it.delete() }
            return
        }
        val cutoff = System.currentTimeMillis() - policy.maxAgeMs
        files.filter { it.lastModified() < cutoff }.forEach { it.delete() }
    }

    private fun trimCache(dir: File, keep: Int) {
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(keep).forEach { it.delete() }
    }

    /** 应用数据目录超过 10GB 时清空 wallpapers 缓存 */
    private fun maybeClearCacheIfHuge() {
        try {
            val root = context.filesDir ?: return
            val total = dirSize(root)
            if (total < CACHE_LIMIT_BYTES) return
            val wp = File(root, "wallpapers")
            if (wp.isDirectory) {
                wp.listFiles()?.forEach { it.delete() }
            }
        } catch (_: Exception) {
        }
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        var sum = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) sum += f.length()
        }
        return sum
    }
}
