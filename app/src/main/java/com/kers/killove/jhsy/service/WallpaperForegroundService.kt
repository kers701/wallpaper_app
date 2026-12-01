package com.kers.killove.jhsy.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.kers.killove.jhsy.MainActivity
import com.kers.killove.jhsy.R
import com.kers.killove.jhsy.data.local.WallpaperDatabase
import com.kers.killove.jhsy.data.prefs.SettingsRepository
import com.kers.killove.jhsy.data.translate.KeywordTranslationRefresher
import com.kers.killove.jhsy.data.remote.ProxyHttp
import com.kers.killove.jhsy.data.remote.WallhavenApi
import com.kers.killove.jhsy.data.wallpaper.SystemWallpaperSetter
import com.kers.killove.jhsy.domain.AppSettings
import com.kers.killove.jhsy.domain.ChangeResult
import com.kers.killove.jhsy.domain.TranslateProvider
import com.kers.killove.jhsy.domain.TriggerType
import com.kers.killove.jhsy.domain.WallpaperChanger
import com.kers.killove.jhsy.util.CurrentWallpaperTagStore
import com.kers.killove.jhsy.util.KeywordZhCacheStore
import com.kers.killove.jhsy.util.AppProcess
import com.kers.killove.jhsy.util.ProcessBridgePrefs
import com.kers.killove.jhsy.util.ProcessEventStore
import com.kers.killove.jhsy.util.DestinyHelper
import com.kers.killove.jhsy.util.DataSaverBudget
import com.kers.killove.jhsy.util.RunLog
import com.kers.killove.jhsy.util.LocationHelper
import com.kers.killove.jhsy.util.ForegroundAppHelper
import com.kers.killove.jhsy.domain.AvoidanceLocation
import com.kers.killove.jhsy.worker.ChangeWallpaperWorker
import com.kers.killove.jhsy.service.ManualChangeService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 壁纸更换服务，可运行在独立进程 `:svc`，与 UI 进程分离。
 */
class WallpaperForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopJob: Job? = null
    private var translationRefreshJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var lastStatusText: String = "Running · Auto change on (运行中 · 自动更换已开启)"
    /** none | avoid | blacklist | destiny_force — 通知二次确认 */
    @Volatile private var pendingConfirm: String = "none"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jhsy:fgs")
            .apply { setReferenceCounted(false) }
        // 后台也补齐关键词翻译（之前只在主进程/打开 App 时才翻译）
        scheduleTranslationRefresh()
        RunLog.i(this, "前台服务已创建（进程=${AppProcess.name()}）")
    }

    /**
     * 等跃迁关键词稳定后再翻译：一次换图里列表可能更新多次；
     * 翻译在 :translate 子进程执行，完成后刷新通知让后台也能看到中文。
     */
    private fun scheduleTranslationRefresh() {
        translationRefreshJob?.cancel()
        translationRefreshJob = scope.launch {
            RunLog.d(this@WallpaperForegroundService, "关键词翻译已排期：8 秒后执行（等待列表稳定）")
            delay(8_000L)
            val s = runCatching { SettingsRepository(applicationContext).settingsFlow.first() }.getOrNull()
                ?: return@launch
            if (s.translateProvider == TranslateProvider.Off && !s.translateAiMode) return@launch
            runCatching {
                KeywordTranslationRefresher.refresh(applicationContext, s)
                lastStatusText = resolveNotificationText(null)
                refreshNotification(lastStatusText)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val triggerReason = when (intent?.action) {
            null -> "启动 / 恢复前台服务（后台保活或系统重建）"
            ACTION_STOP -> "收到停止指令"
            ACTION_CHANGE_NOW -> "通知 / 外部触发更换"
            ACTION_AVOID_PROMPT -> "通知：定位避让"
            ACTION_BLACK_PROMPT -> "通知：添加应用黑名单"
            ACTION_CYCLE_PURITY_MODE -> "通知：切换纯度模式"
            ACTION_CONFIRM_PENDING -> "通知：确认操作"
            ACTION_CANCEL_PENDING -> "通知：取消操作"
            else -> "启动前台服务（${intent.action}）"
        }
        runCatching { ProcessEventStore.recordTrigger(this, AppProcess.name(), triggerReason) }
        RunLog.i(this, "前台服务收到指令：$triggerReason")
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CHANGE_NOW -> {
                val triggerCode = intent.getStringExtra(EXTRA_TRIGGER) ?: TriggerType.Manual.code
                when (triggerCode) {
                    TriggerType.Manual.code -> {
                        // 真正的用户手动：走 :manual 进程当场下载
                        ManualChangeService.start(this)
                    }
                    else -> {
                        // 亮屏/Worker 等自动补换：在 :svc 内以对应触发类型执行，勿标成「手动」
                        val tt = TriggerType.fromCode(triggerCode)
                        scope.launch {
                            runForcedChange(tt)
                        }
                    }
                }
                if (ProcessBridgePrefs.enabled(this) || ProcessBridgePrefs.superService(this)) {
                    ensureForegroundAndLoop()
                }
            }
            ACTION_DUE_CHECK -> {
                // AlarmManager 到点唤醒：直接走自动补换流程，不依赖循环恰好在运行。
                ensureForegroundAndLoop()
                scope.launch { runForcedChange(TriggerType.Auto, forceIgnoreScreenOff = false) }
            }
            ACTION_AVOID_PROMPT -> {
                pendingConfirm = "avoid"
                lastStatusText = "确认将「当前位置」加入定位避让？"
                refreshNotification(lastStatusText)
                ensureForegroundAndLoop()
            }
            ACTION_BLACK_PROMPT -> {
                pendingConfirm = "blacklist"
                lastStatusText = "确认将「当前前台应用」加入黑名单？"
                refreshNotification(lastStatusText)
                ensureForegroundAndLoop()
            }
            ACTION_CONFIRM_PENDING -> {
                scope.launch {
                    when (pendingConfirm) {
                        "avoid" -> handleAddAvoidHere()
                        "blacklist" -> handleAddFgBlacklist()
                        "destiny_force" -> handleDestinyForceSwitch(force = true)
                        else -> refreshNotification("无待确认操作")
                    }
                    pendingConfirm = "none"
                    ensureForegroundAndLoop()
                }
            }
            ACTION_CANCEL_PENDING -> {
                val wasDestiny = pendingConfirm == "destiny_force"
                pendingConfirm = "none"
                scope.launch {
                    if (wasDestiny) {
                        handleDestinyForceSwitch(force = false)
                    } else {
                        lastStatusText = "已取消"
                        lastStatusText = resolveNotificationText(null)
                        refreshNotification(lastStatusText)
                    }
                    ensureForegroundAndLoop()
                }
            }
            ACTION_CYCLE_PURITY_MODE -> {
                // 命运先机命中时：不直接切换，二次确认是否强制（用桥接文件跨进程判定）
                val active = runCatching { DestinyHelper.resolveActive(this) }.getOrNull()
                if (active != null) {
                    pendingConfirm = "destiny_force"
                    lastStatusText = "命运劫持已生效是否强制恢复？"
                    ensureForegroundOnly()
                    refreshNotification(lastStatusText)
                } else {
                    val next = ProcessBridgePrefs.cyclePurityMode(this)
                    lastStatusText = when (next) {
                        ProcessBridgePrefs.MODE_HEALTH -> "已切换：健康模式（模糊级）"
                        ProcessBridgePrefs.MODE_HEARTBEAT -> "已切换：心跳模式（模糊级+限制级）"
                        else -> "已切换：普通模式（遵循配置纯度）"
                    }
                    refreshNotification(lastStatusText)
                    ensureForegroundAndLoop()
                }
            }
            else -> ensureForegroundAndLoop()
        }
        // 手动一次性：不粘性，换完 stopSelf 后系统不必强拉
        return if (intent?.action == ACTION_CHANGE_NOW &&
            !ProcessBridgePrefs.enabled(this) &&
            !ProcessBridgePrefs.superService(this)
        ) START_NOT_STICKY else START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // 主进程被划掉时，独立 :svc 进程可能仍在；若同进程则自启
        if (!ProcessBridgePrefs.enabled(this) && !ProcessBridgePrefs.superService(this)) return
        scope.launch {
            ChangeWallpaperWorker.enqueue(applicationContext, ProcessBridgePrefs.intervalMinutes(this@WallpaperForegroundService))
            delay(500)
            start(applicationContext)
        }
        try {
            val restart = Intent(applicationContext, WallpaperForegroundService::class.java)
            val pi = PendingIntent.getService(
                applicationContext, 99, restart,
                PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            )
            (getSystemService(Context.ALARM_SERVICE) as AlarmManager).set(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + 1200L,
                pi
            )
        } catch (_: Exception) {
        }
    }


    /** 仅挂前台通知，不启动自动轮询循环（手动一次性用） */

    private fun fgsTypeMask(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        var mask = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // API 34+: specialUse
            mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        }
        // 有定位权限时带上 location，使「仅运行时允许」在 FGS 存活期间仍可读定位
        if (LocationHelper.hasLocationPermission(this)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
        }
        return mask
    }

    private fun startFg(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val type = fgsTypeMask()
                if (type != 0) {
                    startForeground(NOTIFICATION_ID, notification, type)
                    return
                }
            }
            startForeground(NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            e.printStackTrace()
            try {
                startForeground(NOTIFICATION_ID, notification)
            } catch (_: Exception) {
            }
        }
    }

    private fun ensureForegroundOnly() {
        createChannel()
        val notification = buildNotification("独立进程正在更换…")
        startFg(notification)
    }

    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Exception) {
        }
        try {
            getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        } catch (_: Exception) {
        }
    }

    private fun ensureForegroundAndLoop() {
        createChannel()
        val notification = buildNotification()
        startFg(notification)
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, notification)
        } catch (_: Exception) {
        }
        if (loopJob?.isActive != true) {
            loopJob = scope.launch { runLoop() }
        }
    }

    private suspend fun runLoop() {
        // 优先用 DataStore；失败则用桥接（独立进程）
        val settingsRepo = runCatching { SettingsRepository(applicationContext) }.getOrNull()
        val dao = runCatching { WallpaperDatabase.get(applicationContext).dao() }.getOrNull()
        if (settingsRepo != null) {
            runCatching {
                ProxyHttp.applySettings(settingsRepo.settingsFlow.first())
            }
        }
        val changer = if (dao != null && settingsRepo != null) {
            WallpaperChanger(
                applicationContext, settingsRepo, WallhavenApi(),
                SystemWallpaperSetter(applicationContext), dao,
                onProgress = { frac, label ->
                    if (shouldNotifyProgress(label, frac)) {
                        val text = when {
                            label.isNotBlank() -> label
                            frac <= 0f -> "开始更换…"
                            frac >= 1f -> "更换完成"
                            else -> null
                        }
                        if (text != null) refreshNotification(text)
                    }
                }
            )
        } else null

        var tick = 0
        while (scope.isActive) {
            try {
                tick++
                // 命运先机：时段结束衰减生效次数
                runCatching { tickDestinyPeriodDecay() }
                // 约每 30s～2 分钟刷新动态通知状态；二次确认中勿覆盖文案/按钮
                if (pendingConfirm == "none") {
                    lastStatusText = resolveNotificationText(null)
                    refreshNotification(lastStatusText)
                } else {
                    refreshNotification(lastStatusText)
                }
                // 预下载失败 5 分钟重试（与更换周期解耦）
                if (tick % 2 == 0 && changer != null) {
                    runCatching { changer.tickPrefetchMaintenance() }
                }
                val enabled = settingsRepo?.let {
                    runCatching { it.settingsFlow.first().enabled }.getOrNull()
                } ?: ProcessBridgePrefs.enabled(this)

                val superOn = ProcessBridgePrefs.superService(this)
                if (!enabled && !superOn) {
                    stopSelf()
                    break
                }

                val sNow = settingsRepo?.let { runCatching { it.settingsFlow.first() }.getOrNull() }
                val baseInterval = sNow?.intervalMinutes
                    ?: ProcessBridgePrefs.intervalMinutes(this)
                val dataSaverOn = sNow?.dataSaverEnabled == true
                val intervalMin = DataSaverBudget.effectiveIntervalMinutes(
                    this, baseInterval, dataSaverOn
                )

                // 优先 bridge（跨进程一致），DataStore 仅作回退
                val lastBridge = ProcessBridgePrefs.lastChangeAt(this)
                val lastDs = sNow?.lastChangeAt ?: 0L
                val last = maxOf(lastBridge, lastDs)

                if (dataSaverOn && DataSaverBudget.shouldStopToday(this, true)) {
                    lastStatusText = DataSaverBudget.statusLine(this, true, baseInterval)
                    refreshNotification(lastStatusText)
                    delay(60_000L)
                    continue
                }

                val intervalMs = intervalMin.coerceIn(5, 240) * 60_000L
                val now = System.currentTimeMillis()
                val dueAt = if (last > 0L) last + intervalMs else 0L
                val due = last <= 0L || now >= dueAt
                if (due && changer != null) {
                    // 自动轮询：90s 防抖 + changing 锁，避免与 Worker/亮屏 双开
                    if (!ProcessBridgePrefs.tryBeginChange(this, force = false)) {
                        delay(30_000L)
                        continue
                    }
                    // 换之前再刷一次前台通知（用户手滑清通知后尽量挂回）
                    ensureForegroundAndLoop()
                    lastStatusText = if (last <= 0L) {
                        "尚无更换记录，正在执行自动更换…"
                    } else {
                        "下次更换已到期，正在执行自动更换…"
                    }
                    refreshNotification(lastStatusText)
                    acquireWake()
                    RunLog.i(this, "自动更换开始：${if (last <= 0L) "尚无更换记录" else "距上次更换已到期"}")
                    try {
                        // 到期、归零和普通周期都走同一套完整流程：预下载/下载、
                        // 设置桌面锁屏、历史记录、缓存、统计、时间戳和通知刷新。
                        val changeResult = changer.changeOnce(forceIgnoreScreenOff = false, triggerType = TriggerType.Auto)
                        when (changeResult) {
                            is ChangeResult.Success -> RunLog.i(this, "自动更换成功：${changeResult.detail}")
                            is ChangeResult.Failure -> RunLog.w(this, "自动更换失败：${changeResult.message}")
                        }
                        val changedAt = System.currentTimeMillis()
                        ProcessBridgePrefs.setLastChangeAt(this, changedAt)
                        settingsRepo?.setLastChangeAt(changedAt)
                        scheduleDueAlarm(this, changedAt + intervalMs)
                        lastStatusText = resolveNotificationText(null)
                        refreshNotification(lastStatusText)
                        scheduleTranslationRefresh()
                    } finally {
                        ProcessBridgePrefs.releaseChange(this)
                        releaseWake()
                    }
                }
                delay(30_000L)
            } catch (e: Exception) {
                e.printStackTrace()
                delay(30_000L)
            }
        }
    }


    /**
     * 下载/预下载过程中的字节进度不刷新通知，仅开始与成功/失败类文案更新一次。
     */
    private fun shouldNotifyProgress(label: String, frac: Float): Boolean {
        val l = label.trim()
        if (l.isEmpty()) return false
        // 明确的字节/百分比进度文案
        if (l.contains("KB") || Regex("\\d+%").containsMatchIn(l)) return false
        if (l.startsWith("下载 ") && ("/" in l || l.endsWith("KB"))) return false
        if (l.startsWith("预下载 ") && "KB" in l) return false
        // 里程碑：开始 / 完成 / 失败 / 设置中
        return true
    }

    private fun refreshNotification(overrideText: String? = null) {
        try {
            if (!overrideText.isNullOrBlank()) {
                lastStatusText = overrideText
            } else {
                // 异步刷新状态文案后再次 notify
                scope.launch {
                    lastStatusText = resolveNotificationText(null)
                    val nm = getSystemService(NotificationManager::class.java) ?: return@launch
                    val n = buildNotification(null)
                    nm.notify(NOTIFICATION_ID, n)
                }
            }
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val n = buildNotification(overrideText)
            nm.notify(NOTIFICATION_ID, n)
            startFg(n)
        } catch (_: Exception) {
        }
    }

    

    /** 计划时段由内→外时：remainingUses 衰减；到 0 删除配置 */
    private suspend fun tickDestinyPeriodDecay() {
        val repo = runCatching { SettingsRepository(applicationContext) }.getOrNull() ?: return
        val s = runCatching { repo.settingsFlow.first() }.getOrNull() ?: return
        // 即使总开关关闭，也清理已过期的年月日规则，避免堆积
        val rules = DestinyHelper.parseRules(s.destinyRulesJson)
        if (rules.isEmpty()) return
        val afterExpiry = DestinyHelper.removeExpiredDateRangeRules(rules)
        val prev = ProcessBridgePrefs.readDestinyInWindow(this)
        val (nextRules, nextIn) = if (s.destinyEnabled) {
            DestinyHelper.applyPeriodEndDecay(afterExpiry, prev)
        } else {
            afterExpiry to prev.filterKeys { id -> afterExpiry.any { it.id == id } }
        }
        ProcessBridgePrefs.writeDestinyInWindow(this, nextIn)
        if (nextRules.size != rules.size || nextRules.zip(rules).any { it.first != it.second }) {
            val json = DestinyHelper.toJson(nextRules)
            repo.save(s.copy(destinyRulesJson = json))
            ProcessBridgePrefs.writeDestiny(this, s.destinyEnabled, json)
            RunLog.i(this, "destiny cleanup/decay rules ${rules.size}->${nextRules.size}")
        }
    }

    /**
     * 命运先机二次确认：
     * force=true  → 本时段压制 + 置信度-1，恢复通知栏原运行模式（不循环切换）
     * force=false → 继续劫持 + 置信度+1
     */
    private suspend fun handleDestinyForceSwitch(force: Boolean) {
        val repo = runCatching { SettingsRepository(applicationContext) }.getOrNull() ?: run {
            refreshNotification("无法读取配置")
            return
        }
        val s = runCatching { repo.settingsFlow.first() }.getOrNull() ?: run {
            refreshNotification("无法读取配置")
            return
        }
        val active = DestinyHelper.resolveActive(this)
            ?: DestinyHelper.resolveActive(s)
        if (active == null) {
            // 已过期或未命中：无需恢复
            lastStatusText = resolveNotificationText(null)
            refreshNotification(lastStatusText)
            return
        }
        val rules = DestinyHelper.parseRules(s.destinyRulesJson).toMutableList()
        val i = rules.indexOfFirst { it.id == active.id }
        if (i < 0) {
            refreshNotification("规则不存在")
            return
        }
        if (force) {
            rules[i] = DestinyHelper.forceSkipCurrentWindow(rules[i])
            val json = DestinyHelper.toJson(rules)
            repo.save(s.copy(destinyRulesJson = json))
            ProcessBridgePrefs.writeDestiny(this, s.destinyEnabled, json)
            // 不 cycle：保留用户当前通知运行模式，仅解除本时段命运劫持
            val cur = ProcessBridgePrefs.purityMode(this)
            val modeTxt = when (cur) {
                ProcessBridgePrefs.MODE_HEALTH -> "健康模式（模糊级）"
                ProcessBridgePrefs.MODE_HEARTBEAT -> "心跳模式（模糊级+限制级）"
                else -> "普通模式（遵循配置纯度）"
            }
            lastStatusText =
                "已强制恢复：$modeTxt · ${active.name} 本时段跳过（置信度 ${rules[i].confidence}）"
            refreshNotification(lastStatusText)
            RunLog.i(this, "destiny force-restore id=${active.id} conf=${rules[i].confidence} until=${rules[i].suppressedUntilEpoch}")
        } else {
            rules[i] = DestinyHelper.reinforceConfidence(rules[i])
            val json = DestinyHelper.toJson(rules)
            repo.save(s.copy(destinyRulesJson = json))
            ProcessBridgePrefs.writeDestiny(this, s.destinyEnabled, json)
            lastStatusText =
                "继续命运劫持：${active.name}（置信度 ${rules[i].confidence}）"
            refreshNotification(lastStatusText)
            RunLog.i(this, "destiny reinforce id=${active.id} conf=${rules[i].confidence}")
        }
    }

private suspend fun handleAddAvoidHere() {
        try {
            if (!LocationHelper.hasLocationPermission(this)) {
                refreshNotification("定位休眠操作失败：无定位权限")
                return
            }
            val cur = LocationHelper.currentLocation(this)
            if (cur == null) {
                refreshNotification("添加避让失败：暂无定位")
                return
            }
            val repo = SettingsRepository(applicationContext)
            val s = repo.settingsFlow.first()
            val name = LocationHelper.reverseGeocode(s.amapApiKey, cur.latitude, cur.longitude)
                ?: String.format(java.util.Locale.US, "当前位置 %.5f,%.5f", cur.latitude, cur.longitude)
            val id = "cur_${System.currentTimeMillis()}"
            // 避让名单只认标记文件，避免 DataStore 缓存与已删点并集
            val fileJson = ProcessBridgePrefs.effectiveAvoidLocationsJson(this, s.avoidanceLocationsJson)
            val list = s.copy(avoidanceLocationsJson = fileJson).avoidanceLocations().toMutableList()
            if (list.any { LocationHelper.distanceMeters(it.lat, it.lng, cur.latitude, cur.longitude) < 15.0 }) {
                refreshNotification("附近已有避让点，未重复添加")
                return
            }
            list.add(AvoidanceLocation(id, name, cur.latitude, cur.longitude))
            val json = LocationHelper.locationsToJson(list)
            ProcessBridgePrefs.writeAvoidLocationsJson(this, json)
            repo.save(s.copy(avoidanceLocationsJson = json, locationAvoidEnabled = true))
            refreshNotification("已添加避让点：$name")
        } catch (e: Exception) {
            refreshNotification("添加避让失败：${e.message}")
        }
    }

    private suspend fun handleAddFgBlacklist() {
        try {
            if (!ForegroundAppHelper.hasUsageAccess(this)) {
                // 尽量保持前台通知，避免点按钮后通知被收起且无反馈
                lastStatusText = "添加黑名单失败：请先授予「使用情况访问」权限"
                refreshNotification(lastStatusText)
                ensureForegroundAndLoop()
                return
            }
            // 点通知时 UsageStats 常把本应用/系统界面排在最前，取排除后的最近真实应用
            val candidates = ForegroundAppHelper.recentForegroundCandidates(this, limit = 8)
            val pkg = candidates.firstOrNull()
                ?: ForegroundAppHelper.currentForegroundPackage(this, excludeSelf = true)
            if (pkg.isNullOrBlank()) {
                lastStatusText = "添加黑名单失败：未识别到其他前台应用（请先打开目标 App 再点通知按钮）"
                refreshNotification(lastStatusText)
                ensureForegroundAndLoop()
                return
            }
            val repo = SettingsRepository(applicationContext)
            val s = repo.settingsFlow.first()
            val label = ForegroundAppHelper.appLabel(this, pkg)
            // 黑名单只认标记文件
            val current = ProcessBridgePrefs.effectiveBlacklist(this)
            if (pkg in current) {
                lastStatusText = "「$label」已在黑名单中"
                refreshNotification(lastStatusText)
                ensureForegroundAndLoop()
                return
            }
            val nextList = current + pkg
            // 先整表覆盖写标记文件，再写 DataStore
            ProcessBridgePrefs.writeBlacklist(this, nextList)
            val next = s.copy(blacklistPackages = nextList)
            repo.save(next)
            lastStatusText = "已将「$label」加入黑名单"
            refreshNotification(lastStatusText)
            ensureForegroundAndLoop()
        } catch (e: Exception) {
            lastStatusText = "添加黑名单失败：${e.message}"
            refreshNotification(lastStatusText)
            ensureForegroundAndLoop()
        }
    }

    /** 根据定位/黑名单/省电动态生成通知正文；override 用于更换进度等临时文案 */
    private suspend fun resolveNotificationText(overrideText: String?): String {
        if (!overrideText.isNullOrBlank()) return overrideText
        return try {
            val repo = runCatching { SettingsRepository(applicationContext) }.getOrNull()
            val s = repo?.let { runCatching { it.settingsFlow.first() }.getOrNull() }
            if (s != null) {
                // 应用休眠优先（只读 jhsy_blacklist.txt）
                val bl = ProcessBridgePrefs.effectiveBlacklist(this)
                if (bl.isNotEmpty() &&
                    ForegroundAppHelper.isBlacklistedForeground(this, bl)
                ) {
                    val pkg = ForegroundAppHelper.currentForegroundPackage(this) ?: "?"
                    val label = ForegroundAppHelper.appLabel(this, pkg)
                    return "应用休眠 · 正在使用（$label）"
                }
                // 定位休眠：避让点只认 jhsy_avoid_locations.json
                val avoidJson = ProcessBridgePrefs.effectiveAvoidLocationsJson(this, s.avoidanceLocationsJson)
                val avoidLocs = s.copy(avoidanceLocationsJson = avoidJson).avoidanceLocations()
                if (s.locationAvoidEnabled && avoidLocs.isNotEmpty()) {
                    val (inZone, hit) = LocationHelper.isInAvoidZone(
                        this, avoidLocs, s.locationAvoidRadiusMeters.toDouble()
                    )
                    if (inZone) {
                        val tag = hit?.name?.ifBlank { null } ?: "避让点"
                        return "定位休眠 · 已进入（$tag）范围"
                    }
                    // 有开启避让但读不到位置：提示权限（部分机型无「始终允许」）
                    if (LocationHelper.currentLocation(this) == null) {
                        return if (LocationHelper.hasLocationPermission(this)) {
                            "定位暂不可用 · 请保持前台服务；系统若支持请到权限页选始终允许"
                        } else {
                            "定位权限不足 · 请授予定位（仅运行时亦可，需保持服务运行）"
                        }
                    }
                }
                // 省电休眠
                if (s.powerSaveEnabled) {
                    val bm = getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
                    val pct = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
                    val charging = try {
                        val ifilter = Intent(Intent.ACTION_BATTERY_CHANGED)
                        val st = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                        val status = st?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
                        status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == android.os.BatteryManager.BATTERY_STATUS_FULL
                    } catch (_: Exception) { false }
                    if (!charging && pct in 0..100 && pct < s.powerSaveBatteryThreshold) {
                        return "省电休眠 · 电量 $pct%（阈值 ${s.powerSaveBatteryThreshold}%）"
                    }
                }
                return buildNormalRunningText(s)
            }
            "Running · Auto change on (运行中 · 自动更换已开启)"
        } catch (_: Exception) {
            "Service running in background (后台更换服务运行中)"
        }
    }


    /** 亮屏/Worker 到期补换：在本进程执行，触发类型细分，不走 ManualChangeService */
    private suspend fun runForcedChange(
        triggerType: TriggerType,
        forceIgnoreScreenOff: Boolean = true
    ) {
        if (!ProcessBridgePrefs.tryBeginChange(this, force = true)) {
            refreshNotification("已有更换在进行中")
            return
        }
        acquireWake()
        try {
            val settingsRepo = runCatching { SettingsRepository(applicationContext) }.getOrNull()
            val dao = runCatching { WallpaperDatabase.get(applicationContext).dao() }.getOrNull()
            if (settingsRepo == null || dao == null) {
                refreshNotification("补换失败：组件未就绪")
                return
            }
            runCatching { ProxyHttp.applySettings(settingsRepo.settingsFlow.first()) }
            val changer = WallpaperChanger(
                applicationContext, settingsRepo, WallhavenApi(),
                SystemWallpaperSetter(applicationContext), dao,
                onProgress = { frac, label ->
                    if (shouldNotifyProgress(label, frac)) {
                        val text = when {
                            label.isNotBlank() -> label
                            frac <= 0f -> "开始更换…"
                            frac >= 1f -> "更换完成"
                            else -> null
                        }
                        if (text != null) refreshNotification(text)
                    }
                }
            )
            RunLog.i(this, "补换开始：触发=${triggerType.label}")
            val forcedResult = changer.changeOnce(
                forceIgnoreScreenOff = forceIgnoreScreenOff,
                triggerType = triggerType,
                liveDownloadOnly = false
            )
            when (forcedResult) {
                is ChangeResult.Success -> RunLog.i(this, "补换成功：${forcedResult.detail}")
                is ChangeResult.Failure -> RunLog.w(this, "补换失败：${forcedResult.message}")
            }
            val changedAt = System.currentTimeMillis()
            ProcessBridgePrefs.setLastChangeAt(this, changedAt)
            settingsRepo.setLastChangeAt(changedAt)
            val nextInterval = settingsRepo.settingsFlow.first().intervalMinutes.coerceIn(5, 180)
            scheduleDueAlarm(this, changedAt + nextInterval * 60_000L)
            lastStatusText = resolveNotificationText(null)
            refreshNotification(lastStatusText)
            scheduleTranslationRefresh()
        } catch (e: Exception) {
            RunLog.e(this, "补换异常：${e.message}")
            refreshNotification("补换失败：${e.message}")
        } finally {
            ProcessBridgePrefs.releaseChange(this)
            releaseWake()
        }
    }

        private fun acquireWake() {
        try {
            if (wakeLock?.isHeld != true) wakeLock?.acquire(3 * 60_000L)
        } catch (_: Exception) {
        }
    }

    private fun releaseWake() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        // v3：IMPORTANCE_LOW，便于三星等机型将通知设为「最小化」并弱化/隐藏状态栏图标，降低烧屏风险
        // 渠道重要级别创建后不可改，故换新 id
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
        // 清理旧渠道
        for (old in listOf("jhsy_service", "jhsy_service_v2")) {
            try { nm.deleteNotificationChannel(old) } catch (_: Exception) {}
        }
    }

    private fun buildNotification(overrideText: String? = null): Notification {
        // 同步路径：尽量读即时状态；失败则用 override / 默认
        val contentText = overrideText?.takeIf { it.isNotBlank() } ?: lastStatusText
        val sleeping = contentText.contains("休眠")
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, WallpaperForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val changeNow = PendingIntent.getService(
            this, 2,
            Intent(this, ManualChangeService::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val addAvoid = PendingIntent.getService(
            this, 3,
            Intent(this, WallpaperForegroundService::class.java).setAction(ACTION_AVOID_PROMPT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val addBlack = PendingIntent.getService(
            this, 4,
            Intent(this, WallpaperForegroundService::class.java).setAction(ACTION_BLACK_PROMPT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val mode = ProcessBridgePrefs.purityMode(this)
        val settingsNow = currentSettingsOrNull()
        val activeDestiny = runCatching { DestinyHelper.resolveActive(this) }.getOrNull()
        val modeName = when (mode) {
            ProcessBridgePrefs.MODE_HEALTH -> "健康模式"
            ProcessBridgePrefs.MODE_HEARTBEAT -> "心跳模式"
            else -> "普通模式"
        }
        val remainMin = nextChangeMinutes(settingsNow)
        val runningTitle = "MiroFlweat · $modeName · ${remainMin}分钟"
        val destinyTitle = activeDestiny?.let {
            "MiroFlweat · 命运模式(${DestinyHelper.shortName(it.name)}) · ${remainMin}分钟"
        }
        val title = when {
            activeDestiny != null && contentText.startsWith("定位休眠") ->
                "MiroFlweat · 命运模式(${DestinyHelper.shortName(activeDestiny.name)}) · 定位休眠"
            activeDestiny != null && contentText.startsWith("应用休眠") ->
                "MiroFlweat · 命运模式(${DestinyHelper.shortName(activeDestiny.name)}) · 应用休眠"
            activeDestiny != null && contentText.startsWith("省电休眠") ->
                "MiroFlweat · 命运模式(${DestinyHelper.shortName(activeDestiny.name)}) · 省电休眠"
            contentText.startsWith("定位休眠") -> "MiroFlweat · $modeName · 定位休眠"
            contentText.startsWith("应用休眠") -> "MiroFlweat · $modeName · 应用休眠"
            contentText.startsWith("省电休眠") -> "MiroFlweat · $modeName · 省电休眠"
            contentText.startsWith("命运劫持") -> destinyTitle ?: runningTitle
            contentText.startsWith("确认") -> destinyTitle ?: runningTitle
            else -> destinyTitle ?: runningTitle
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        // 二次确认态：只显示确认/取消
        if (pendingConfirm == "avoid" || pendingConfirm == "blacklist" || pendingConfirm == "destiny_force") {
            val confirm = PendingIntent.getService(
                this, 11,
                Intent(this, WallpaperForegroundService::class.java).setAction(ACTION_CONFIRM_PENDING),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val cancel = PendingIntent.getService(
                this, 12,
                Intent(this, WallpaperForegroundService::class.java).setAction(ACTION_CANCEL_PENDING),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            if (pendingConfirm == "destiny_force") {
                builder.addAction(0, "是（强制恢复）", confirm)
                builder.addAction(0, "否（继续劫持）", cancel)
            } else {
                builder.addAction(0, "确认", confirm)
                builder.addAction(0, "取消", cancel)
            }
            return builder.build()
        }

        val cycleMode = PendingIntent.getService(
            this, 13,
            Intent(this, WallpaperForegroundService::class.java).setAction(ACTION_CYCLE_PURITY_MODE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // 命运命中：按钮改为「模式恢复」；否则为 普通/健康/心跳 循环下一模式
        val destinyActive = runCatching { DestinyHelper.resolveActive(this) }.getOrNull() != null
        val modeBtn = if (destinyActive) "模式恢复" else ProcessBridgePrefs.purityModeNextButtonLabel(mode)

        if (sleeping) {
            // 休眠中：立即更换 + 模式切换/恢复
            builder.addAction(0, "立即更换", changeNow)
            builder.addAction(0, modeBtn, cycleMode)
        } else {
            // 正常：避让/黑名单需二次确认；模式循环或恢复按钮
            builder.addAction(0, "定位避让", addAvoid)
            builder.addAction(0, "应用黑名单", addBlack)
            builder.addAction(0, modeBtn, cycleMode)
        }
        return builder.build()
    }

    /** 同步读取当前设置（通知构建用） */
    private fun currentSettingsOrNull(): AppSettings? = runCatching {
        kotlinx.coroutines.runBlocking { SettingsRepository(applicationContext).settingsFlow.first() }
    }.getOrNull()

    /** 距离下次自动更换还剩多少分钟（无记录时按间隔估算） */
    private fun nextChangeMinutes(s: AppSettings?): Int {
        val fallback = ProcessBridgePrefs.intervalMinutes(this).coerceIn(5, 240)
        val intervalBase = s?.intervalMinutes ?: fallback
        val dataSaver = s?.dataSaverEnabled == true
        val interval = DataSaverBudget.effectiveIntervalMinutes(this, intervalBase, dataSaver)
            .coerceIn(1, 240)
        return try {
            val last = maxOf(ProcessBridgePrefs.lastChangeAt(this), s?.lastChangeAt ?: 0L)
            if (last <= 0L) interval
            else kotlin.math.ceil((last + interval * 60_000L - System.currentTimeMillis()) / 60_000.0)
                .toInt().coerceAtLeast(0)
        } catch (_: Exception) {
            interval
        }
    }

    /** 只在通知里展示用：把每个单词的首字母大写（其余字符保持原样） */
    private fun capitalizeWords(word: String): String =
        word.trim().split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }

    /** 正常运行正文：始终两行；未开桌面锁屏隔离时锁屏标签与桌面一致 */
    private fun buildNormalRunningText(s: AppSettings): String {
        val snap = CurrentWallpaperTagStore.load(this)
        val desktop = snap.desktop.ifBlank { "[获取中]" }
        val lock = snap.lock.ifBlank { desktop }
        return "当前桌面壁纸:$desktop\n当前锁屏壁纸:$lock"
    }

    override fun onDestroy() {
        val stopReason = if (!ProcessBridgePrefs.enabled(this) && !ProcessBridgePrefs.superService(this)) {
            "自动更换已关闭 / 前台服务停止"
        } else {
            "服务被停止（系统回收或手动停止）"
        }
        RunLog.i(this, "前台服务结束：$stopReason")
        runCatching {
            ProcessEventStore.recordStop(this, AppProcess.name(), stopReason)
        }
        loopJob?.cancel()
        loopJob = null
        releaseWake()
        if (ProcessBridgePrefs.enabled(this) || ProcessBridgePrefs.superService(this)) {
            try {
                ChangeWallpaperWorker.enqueue(applicationContext, ProcessBridgePrefs.intervalMinutes(this))
            } catch (_: Exception) {
            }
        }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "jhsy_service_v3"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.kers.killove.jhsy.STOP"
        const val ACTION_CHANGE_NOW = "com.kers.killove.jhsy.CHANGE_NOW"
        const val ACTION_DUE_CHECK = "com.kers.killove.jhsy.DUE_CHECK"
        const val ACTION_ADD_AVOID_HERE = "com.kers.killove.jhsy.ADD_AVOID_HERE"
        const val ACTION_ADD_FG_BLACKLIST = "com.kers.killove.jhsy.ADD_FG_BLACKLIST"
        const val ACTION_AVOID_PROMPT = "com.kers.killove.jhsy.AVOID_PROMPT"
        const val ACTION_BLACK_PROMPT = "com.kers.killove.jhsy.BLACK_PROMPT"
        const val ACTION_CONFIRM_PENDING = "com.kers.killove.jhsy.CONFIRM_PENDING"
        const val ACTION_CANCEL_PENDING = "com.kers.killove.jhsy.CANCEL_PENDING"
        const val ACTION_CYCLE_PURITY_MODE = "com.kers.killove.jhsy.CYCLE_PURITY_MODE"
        private const val DUE_ALARM_REQUEST_CODE = 1002

        fun start(context: Context) {
            val i = Intent(context, WallpaperForegroundService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(i)
                } else {
                    context.startService(i)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        /** 注册下一次到期的系统唤醒，作为前台循环被挂起时的可靠兜底。 */
        fun scheduleDueAlarm(context: Context, atMillis: Long) {
            if (atMillis <= 0L) return
            try {
                val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val intent = Intent(context, WallpaperForegroundService::class.java)
                    .setAction(ACTION_DUE_CHECK)
                val pi = PendingIntent.getService(
                    context,
                    DUE_ALARM_REQUEST_CODE,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
                } else {
                    alarm.setExact(AlarmManager.RTC_WAKEUP, atMillis, pi)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        const val EXTRA_TRIGGER = "trigger_type"

        /**
         * 拉起 FGS 并立即换一次。
         * @param trigger [TriggerType.Manual] 走 :manual；其它类型在 :svc 内执行并正确记入记录
         */
        fun startChangeNow(context: Context, trigger: TriggerType = TriggerType.Manual) {
            val i = Intent(context, WallpaperForegroundService::class.java)
                .setAction(ACTION_CHANGE_NOW)
                .putExtra(EXTRA_TRIGGER, trigger.code)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(i)
                } else {
                    context.startService(i)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        fun stop(context: Context) {
            try {
                context.startService(
                    Intent(context, WallpaperForegroundService::class.java).setAction(ACTION_STOP)
                )
            } catch (_: Exception) {
                context.stopService(Intent(context, WallpaperForegroundService::class.java))
            }
        }
    }
}
