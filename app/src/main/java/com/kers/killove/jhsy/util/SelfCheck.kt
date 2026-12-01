package com.kers.killove.jhsy.util

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import androidx.core.content.ContextCompat
import com.kers.killove.jhsy.data.remote.ProxyHttp
import com.kers.killove.jhsy.data.remote.WallhavenApi
import com.kers.killove.jhsy.data.translate.KeywordTranslator
import com.kers.killove.jhsy.domain.AiFeature
import com.kers.killove.jhsy.domain.AiRouter
import com.kers.killove.jhsy.domain.AppSettings
import com.kers.killove.jhsy.domain.TranslateProvider
import com.kers.killove.jhsy.util.TranslationQuota
import com.kers.killove.jhsy.util.TranslationTrace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File

/**
 * 检测与修复：逐项自检，返回可读结论。
 * 只依赖本机与已配置的接口，不做破坏性操作。
 */
object SelfCheck {

    enum class Level { OK, WARN, FAIL }

    data class Outcome(val level: Level, val detail: String) {
        val problematic: Boolean get() = level != Level.OK
    }

    private fun ok(detail: String) = Outcome(Level.OK, detail)
    private fun warn(detail: String) = Outcome(Level.WARN, detail)
    private fun fail(detail: String) = Outcome(Level.FAIL, detail)

    private val mediaExts = setOf(
        "jpg", "jpeg", "png", "webp", "bmp", "gif",
        "mp4", "webm", "mkv", "mov", "3gp"
    )

    private val api = WallhavenApi()
    private val translator = KeywordTranslator()

    /** 基础设定：换图来源、间隔、关键开关 */
    suspend fun basic(s: AppSettings): Outcome = withContext(Dispatchers.IO) {
        val sources = mutableListOf<String>()
        if (s.apiKeys.any { it.isNotBlank() }) sources += "Wallhaven Key"
        if (s.networkFallbackEnabled && s.fallbackApiUrl.isNotBlank()) sources += "网络兜底 API"
        if (s.localFallbackEnabled) sources += "本地兜底"
        if (sources.isEmpty()) {
            return@withContext fail("没有可用的换图来源：请填写 Wallhaven Key，或启用网络兜底 / 本地兜底")
        }
        val warns = mutableListOf<String>()
        if (s.intervalMinutes < 5) warns += "换图间隔 ${s.intervalMinutes} 分钟偏短"
        val base = "来源：${sources.joinToString("、")} · 间隔 ${s.intervalMinutes} 分钟"
        if (warns.isEmpty()) ok(base) else warn(base + "；" + warns.joinToString("；"))
    }

    /** 权限：通知、电池优化、定位（按开关要求）、使用情况访问（黑名单） */
    suspend fun permissions(context: Context, s: AppSettings): Outcome = withContext(Dispatchers.IO) {
        val missingRequired = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) warnings += "未授予通知权限（后台换图/异常无通知）"
        }
        if (!BatteryHelper.isIgnoringBatteryOptimizations(context)) {
            warnings += "未忽略电池优化（划掉/息屏易被系统杀进程）"
        }
        if (s.locationAvoidEnabled) {
            val fine = ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            if (!fine) missingRequired += "已开启定位避让，但未授予定位权限"
        }
        if (s.blacklistPackages.isNotEmpty() && !hasUsageStats(context)) {
            missingRequired += "配置了应用黑名单，但未授予「使用情况访问」权限"
        }
        return@withContext when {
            missingRequired.isNotEmpty() -> fail((missingRequired + warnings).joinToString("；"))
            warnings.isNotEmpty() -> warn(warnings.joinToString("；"))
            else -> ok("通知 / 电池优化 / 必要权限均已就绪")
        }
    }

    private fun hasUsageStats(context: Context): Boolean = try {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
        }
        mode == AppOpsManager.MODE_ALLOWED
    } catch (_: Exception) {
        false
    }

    /** 网络：Wallhaven 接口连通性（会走当前代理设置） */
    suspend fun network(): Outcome = withContext(Dispatchers.IO) {
        val r = api.probeUrl("Wallhaven", "https://wallhaven.cc/api/v1/search?q=nature&page=1")
        if (r.ok) ok("可访问 Wallhaven（${r.latencyMs}ms，${r.detail}）")
        else fail("无法访问 Wallhaven：${r.detail}")
    }

    /** Wallhaven API Key 有效性（配置了多个时全部检测） */
    suspend fun wallhavenKey(s: AppSettings): Outcome = withContext(Dispatchers.IO) {
        val keys = s.apiKeys.map { it.trim() }.filter { it.isNotBlank() }
        if (keys.isEmpty()) return@withContext warn("未配置 Wallhaven Key（公共内容仍可用，限制级不可用）")
        val lines = mutableListOf<String>()
        var valid = 0
        keys.forEachIndexed { i, key ->
            val r = api.validateApiKey(key)
            if (r.ok) valid++
            lines += "Key ${i + 1}：${if (r.ok) "有效 ${r.latencyMs}ms" else "无效（${r.detail}）"}"
        }
        val summary = "共 ${keys.size} 个，有效 $valid 个\n" + lines.joinToString("\n")
        when {
            valid == keys.size -> ok(summary)
            valid > 0 -> warn(summary)
            else -> fail(summary)
        }
    }

    /** 兜底 API 可用性（支持多行/逗号分隔的多个地址，全部检测） */
    suspend fun fallbackApi(s: AppSettings): Outcome = withContext(Dispatchers.IO) {
        if (!s.networkFallbackEnabled) return@withContext ok("网络兜底未启用（跳过）")
        val urls = s.fallbackApiUrls()
        if (urls.isEmpty()) return@withContext warn("已启用网络兜底，但未填写有效的兜底 API URL")
        val lines = mutableListOf<String>()
        var okCount = 0
        urls.forEachIndexed { i, raw ->
            val url = raw
                .replace("{width}", "1920")
                .replace("{height}", "1080")
                .replace("{w}", "1920")
                .replace("{h}", "1080")
            val r = api.probeUrl("兜底 API ${i + 1}", url)
            if (r.ok) okCount++
            lines += "${i + 1}. ${if (r.ok) "可访问 ${r.latencyMs}ms" else "失败（${r.detail}）"}"
        }
        val summary = "共 ${urls.size} 个地址，可访问 $okCount 个\n" + lines.joinToString("\n")
        when {
            okCount == urls.size -> ok(summary)
            okCount > 0 -> warn(summary)
            else -> fail(summary)
        }
    }

    /** AI 模型连通性（通用/检测项目） */
    suspend fun aiProvider(s: AppSettings): Outcome = withContext(Dispatchers.IO) {
        if (!AiRouter.hasAnyConfigured(s)) {
            return@withContext warn("未配置 AI 提供商 / 模型（AI 相关功能不可用）")
        }
        val reply = AiOneShot.chat(
            settings = s,
            userContent = "Reply with exactly one word: OK",
            systemContent = "You are a connectivity probe. Reply only: OK",
            temperature = 0.0,
            feature = AiFeature.GENERAL
        )
        if (reply.isNullOrBlank()) {
            fail("候选模型全部无响应（检查提供商 Key / BaseURL / 模型名 / 项目组「通用/检测」）")
        } else {
            ok("AI 可用 · 返回：${reply.take(40)}")
        }
    }

    /** 智能翻译链路：开启后能否真正翻译（对应「开了翻译却没翻译」的问题）；双通道时同时报告普通翻译与额度 */
    suspend fun translation(s: AppSettings): Outcome = withContext(Dispatchers.IO) {
        if (!s.translateAiMode) return@withContext ok("AI 智能翻译未启用（跳过）")
        val trace = TranslationTrace.summary()

        // 双通道：普通翻译是主力，模型是兜底
        var ordinaryOk = false
        var ordinaryNote = ""
        if (s.dualChannelTranslate) {
            val ordinary = runCatching { translator.probeProvider(s) }.getOrNull()
            ordinaryOk = !ordinary.isNullOrBlank()
            val quotaText = if (s.modelTranslateDailyLimit > 0) {
                "今日模型额度 ${TranslationQuota.usedToday()}/${s.modelTranslateDailyLimit}"
            } else {
                "今日模型已用 ${TranslationQuota.usedToday()}（不限额）"
            }
            ordinaryNote = when {
                s.translateProvider == TranslateProvider.Off -> "普通翻译未启用"
                ordinaryOk -> "普通翻译可用"
                else -> "普通翻译不可用"
            } + " · " + quotaText
        }

        if (!AiRouter.hasAnyConfigured(s)) {
            return@withContext if (s.dualChannelTranslate && ordinaryOk) {
                warn("双通道：$ordinaryNote；但未配置 AI 模型，普通翻译失败时无兜底")
            } else {
                fail("已开启 AI 智能翻译，但没有可用的 AI 提供商 / 模型")
            }
        }
        val cfg = AiRouter.projectGroups(s).find { it.featureCode == AiFeature.TRANSLATE.code }
        if (cfg == null || cfg.defaultModelId.isBlank()) {
            return@withContext if (s.dualChannelTranslate && ordinaryOk) {
                warn("双通道：$ordinaryNote；项目组「智能翻译」未选默认模型，普通翻译失败时无兜底")
            } else {
                fail("项目组「智能翻译」未选择默认生效模型（去「设置 → 超级智能体 → 项目组」选择）")
            }
        }
        val reply = AiOneShot.chat(
            settings = s,
            userContent = "把 hello 翻译成中文，只输出译文",
            systemContent = "你是翻译引擎，只输出译文本身。",
            temperature = 0.0,
            feature = AiFeature.TRANSLATE
        )
        if (s.dualChannelTranslate) {
            return@withContext when {
                reply.isNullOrBlank() && ordinaryOk ->
                    warn("双通道：$ordinaryNote；模型兜底不可用（检查模型 / Key / 冷却或额度），普通翻译失败时无法兜底；$trace")
                reply.isNullOrBlank() ->
                    fail("双通道：$ordinaryNote；模型兜底也不可用，当前翻译会全部失败；$trace")
                else -> ok("双通道：$ordinaryNote；模型兜底正常 · 示例：${reply.take(20)}；$trace")
            }
        }
        if (reply.isNullOrBlank()) {
            fail("翻译模型无响应：检查 Key / BaseURL / 模型名，或模型处于失败冷却")
        } else {
            ok("翻译链路正常 · 示例返回：${reply.take(30)}；$trace")
        }
    }

    /** 普通翻译（谷歌 / 微软 / 腾讯等）：AI 智能翻译未开启时实际走这里，做真实翻译请求 */
    suspend fun translationProvider(s: AppSettings): Outcome = withContext(Dispatchers.IO) {
        val provider = s.translateProvider
        if (provider == TranslateProvider.Off) {
            return@withContext if (s.translateAiMode) {
                ok("普通翻译未启用（当前由 AI 智能翻译接管）")
            } else {
                warn("AI 智能翻译与普通翻译都未开启：关键词不会翻译")
            }
        }
        val key = s.translateApiKey.trim()
        if (provider != TranslateProvider.Google && key.isEmpty()) {
            return@withContext fail("已选择「${provider.label}」，但 API Key 为空")
        }
        if (provider == TranslateProvider.Tencent && s.translateSecret.isBlank()) {
            return@withContext fail("腾讯翻译需要 API Key + Secret Key，Secret 为空")
        }
        val reply = translator.probeProvider(s)
        if (reply.isNullOrBlank()) {
            val tip = when (provider) {
                TranslateProvider.Google -> "检查网络/配额，或改用带 Key 的 Google 翻译 API"
                TranslateProvider.Microsoft -> "检查 Key 与 Region（默认 global）"
                TranslateProvider.Tencent -> "检查 SecretId / SecretKey 与接口额度"
                TranslateProvider.Off -> ""
            }
            fail("${provider.label} 翻译请求失败：$tip")
        } else {
            ok("${provider.label} 翻译正常 · 示例返回：${reply.take(20)}")
        }
    }

    /** 跃升模式：词库来源/数量、上次档位与查询、下次轮换档位（只读诊断） */
    suspend fun leapMode(context: Context, s: AppSettings): Outcome = withContext(Dispatchers.IO) {
        val text = LeapKeywordSelector.diagnosticText(context, s)
        if (LeapKeywordSelector.isEnabled(context, s)) ok(text) else warn("跃升模式未开启\n" + text)
    }

    /** 云同步 GitHub 令牌有效性 */
    suspend fun gitSync(s: AppSettings): Outcome = withContext(Dispatchers.IO) {
        if (!s.gitSyncEnabled) return@withContext ok("云同步未启用（跳过）")
        val token = s.gitToken.trim()
        if (token.isBlank()) return@withContext fail("云同步已启用，但 Git 令牌为空")
        try {
            val req = Request.Builder()
                .url("https://api.github.com/user")
                .header("Authorization", "Bearer $token")
                .header("User-Agent", "Wallpaperc-diagnostics")
                .get()
                .build()
            ProxyHttp.execute(req).use { resp ->
                when {
                    resp.isSuccessful -> ok("GitHub 令牌有效（HTTP ${resp.code}）")
                    resp.code == 401 || resp.code == 403 -> fail("GitHub 令牌无效或已过期（HTTP ${resp.code}）")
                    else -> fail("GitHub 返回 HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            fail("请求 GitHub 失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 本地兜底目录：存在性 + 文件数量 */
    suspend fun localFallback(context: Context, s: AppSettings): Outcome = withContext(Dispatchers.IO) {
        if (!s.localFallbackEnabled) return@withContext ok("本地兜底未启用（跳过）")
        val dir = if (s.localFallbackDir.isBlank()) {
            File(context.filesDir, "local_fallback")
        } else {
            File(s.localFallbackDir.trim())
        }
        if (!dir.exists()) return@withContext warn("目录不存在：${dir.absolutePath}")
        val files = dir.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in mediaExts }
            .orEmpty()
        if (files.isEmpty()) {
            warn("目录为空：${dir.absolutePath}（可在设置里「上传壁纸」放入）")
        } else {
            ok("${files.size} 个文件 · ${dir.absolutePath}")
        }
    }

    /** 高德 Key 有效性（定位避让使用） */
    suspend fun amapKey(s: AppSettings): Outcome = withContext(Dispatchers.IO) {
        val key = s.amapApiKey.trim()
        if (key.isEmpty()) return@withContext ok("未配置高德 Key（跳过）")
        try {
            val req = Request.Builder()
                .url("https://restapi.amap.com/v3/geocode/geo?key=$key&address=%E5%8C%97%E4%BA%AC")
                .header("User-Agent", "Wallpaperc-diagnostics")
                .get()
                .build()
            ProxyHttp.execute(req).use { resp ->
                val body = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(body) }.getOrNull()
                val status = json?.optString("status").orEmpty()
                val info = json?.optString("info").orEmpty()
                if (resp.isSuccessful && status == "1") {
                    ok("高德 Key 有效（HTTP ${resp.code}）")
                } else {
                    fail("高德 Key 校验失败：HTTP ${resp.code} · ${info.ifBlank { body.take(80) }}")
                }
            }
        } catch (e: Exception) {
            fail("请求高德失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 代理订阅地址可访问性 */
    suspend fun proxySubscription(s: AppSettings): Outcome = withContext(Dispatchers.IO) {
        if (!s.proxyEnabled) return@withContext ok("代理未启用（跳过）")
        if (s.proxySubUrl.isBlank()) return@withContext ok("未使用代理订阅链接（跳过）")
        val r = api.probeUrl("代理订阅", s.proxySubUrl.trim())
        if (r.ok) ok("订阅地址可访问（${r.latencyMs}ms）")
        else fail("订阅地址不可访问：${r.detail}")
    }
}
