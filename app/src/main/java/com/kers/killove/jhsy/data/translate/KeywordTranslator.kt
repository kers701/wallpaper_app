package com.kers.killove.jhsy.data.translate

import com.kers.killove.jhsy.domain.AppSettings
import com.kers.killove.jhsy.util.AiOneShot
import com.kers.killove.jhsy.domain.AiRouter
import com.kers.killove.jhsy.util.TranslationQuota
import com.kers.killove.jhsy.util.TranslationTrace
import com.kers.killove.jhsy.domain.TranslateProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import com.kers.killove.jhsy.data.remote.ProxyHttp
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.util.Base64

/**
 * 仅用于展示与日志：把跃迁/关键词译成中文，不参与搜索。
 */
class KeywordTranslator(
    
) {


    /**
     * AI 翻译：每个小批次一次**全新对话**（不追加历史），降低上下文与 tokens。
     */
    private suspend fun translateViaAi(
        words: List<String>,
        settings: AppSettings,
        toEnglish: Boolean
    ): Map<String, String> = withContext(Dispatchers.IO) {
        if (words.isEmpty()) return@withContext emptyMap()
        val direction = if (toEnglish) {
            "Translate each Chinese phrase to concise English search keywords for image search."
        } else {
            "Translate each English tag to concise Simplified Chinese. One short phrase per line."
        }
        val out = linkedMapOf<String, String>()
        // 每批独立请求，互不带上一批内容；覆盖全部词条（不截断）
        val chunkSize = 8
        val list = words
        var offset = 0
        while (offset < list.size) {
            val batch = list.subList(offset, minOf(offset + chunkSize, list.size))
            offset += chunkSize
            val numbered = batch.mapIndexed { i, w -> "${i + 1}. $w" }.joinToString("\n")
            val userMsg =
                "$direction\nReply with the same number of lines, format: N. translation\n\n$numbered"
            // 全新对话：仅本批 user，不传历史
            val content = AiOneShot.chat(
                settings = settings,
                userContent = userMsg,
                systemContent = "Precise bilingual keyword translator. Output only numbered lines. No history.",
                temperature = 0.2,
                feature = com.kers.killove.jhsy.domain.AiFeature.TRANSLATE
            ) ?: continue
            out.putAll(parseNumberedTranslations(batch, content))
        }
        TranslationTrace.record(words.size, 0, out.size, "AI 优先")
        out
    }

    private fun parseNumberedTranslations(words: List<String>, content: String): Map<String, String> {
        val out = linkedMapOf<String, String>()
        val lines = content.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val byIndex = mutableMapOf<Int, String>()
        val re = Regex("""^\s*(\d+)\s*[.、:：)\]]\s*(.+)$""")
        for (line in lines) {
            val m = re.find(line)
            if (m != null) {
                val idx = m.groupValues[1].toIntOrNull() ?: continue
                byIndex[idx] = m.groupValues[2].trim()
            }
        }
        for (i in words.indices) {
            val t = byIndex[i + 1]
            if (!t.isNullOrBlank()) out[words[i]] = t
        }
        // fallback: sequential non-empty lines if numbering failed
        if (out.isEmpty() && lines.size >= words.size) {
            for (i in words.indices) {
                val t = lines[i].replace(Regex("""^\d+[.\s、:：)\]]+"""), "").trim()
                if (t.isNotEmpty()) out[words[i]] = t
            }
        }
        return out
    }

    /** 普通翻译（谷歌 / 微软 / 腾讯），返回能翻译出的词条 */
    private suspend fun ordinaryTranslate(
        words: List<String>,
        settings: AppSettings,
        toEnglish: Boolean
    ): Map<String, String> = withContext(Dispatchers.IO) {
        if (words.isEmpty()) return@withContext emptyMap()
        val provider = settings.translateProvider
        if (provider == TranslateProvider.Off) return@withContext emptyMap()
        val key = settings.translateApiKey.trim()
        if (key.isEmpty() && provider != TranslateProvider.Google) return@withContext emptyMap()
        // 按提供商接口上限分批，覆盖全部词条（此前只翻前 20 个，剩下的全被误判为失败）
        val chunkSize = if (provider == TranslateProvider.Tencent) 15 else 20
        val out = linkedMapOf<String, String>()
        var offset = 0
        while (offset < words.size) {
            val batch = words.subList(offset, minOf(offset + chunkSize, words.size))
            offset += chunkSize
            val got = try {
                when (provider) {
                    TranslateProvider.Off -> emptyMap()
                    TranslateProvider.Google ->
                        if (toEnglish) translateGoogleToEn(batch, key) else translateGoogle(batch, key)
                    TranslateProvider.Microsoft ->
                        if (toEnglish) translateMicrosoftToEn(batch, key, settings.translateRegion)
                        else translateMicrosoft(batch, key, settings.translateRegion)
                    TranslateProvider.Tencent ->
                        if (toEnglish) translateTencentToEn(batch, key, settings.translateSecret)
                        else translateTencent(batch, key, settings.translateSecret)
                }
            } catch (_: Exception) {
                emptyMap()
            }
            out.putAll(got)
        }
        out
    }

    /**
     * 双通道：普通翻译优先；没翻出来的词条再走智能模型（默认 → 兜底）。
     * 模型拒绝 / 空回复 / 答非所问都算失败，会继续下一个兜底模型；全部失败则这些词条不翻译。
     * 每日模型额度用尽时，即使普通翻译失败也不进入模型链路。
     */
    private suspend fun dualChannelTranslate(
        words: List<String>,
        settings: AppSettings,
        toEnglish: Boolean
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val out = linkedMapOf<String, String>()
        // 1) 普通翻译优先（内部按接口上限分批，覆盖全部词条）
        out.putAll(runCatching { ordinaryTranslate(words, settings, toEnglish) }.getOrElse { emptyMap() })
        var missing = words.filter { !out.containsKey(it) }
        // 2) 普通翻译失败词条重试一次，排除偶发网络抖动，避免直接跳到模型
        if (missing.isNotEmpty()) {
            out.putAll(runCatching { ordinaryTranslate(missing, settings, toEnglish) }.getOrElse { emptyMap() })
            missing = words.filter { !out.containsKey(it) }
        }
        if (missing.isEmpty()) {
            TranslationTrace.record(words.size, out.size, 0, "双通道")
            return@withContext out
        }
        // 3) 每日模型额度：到上限后普通翻译失败也不再进入模型链路
        val limit = settings.modelTranslateDailyLimit
        if (!TranslationQuota.hasRemaining(limit)) {
            TranslationTrace.record(words.size, out.size, 0, "双通道 · 额度用尽")
            return@withContext out
        }
        val allowance = TranslationQuota.remaining(limit)
        val ask = if (allowance >= missing.size) missing else missing.take(allowance)
        if (ask.isEmpty()) {
            TranslationTrace.record(words.size, out.size, 0, "双通道 · 额度用尽")
            return@withContext out
        }
        // 4) 智能模型：默认 → 兜底；拒绝/答非所问/限制都算失败并继续下一个
        val ai = aiTranslateWithValidation(ask, settings, toEnglish)
        out.putAll(ai)
        if (ai.isNotEmpty()) TranslationQuota.consume(ai.size)
        TranslationTrace.record(words.size, out.size - ai.size, ai.size, "双通道")
        out
    }

    /** 逐批调用智能模型翻译，并按批次校验结果（拒绝/限制/答非所问 → 失败，换下一个模型） */
    private suspend fun aiTranslateWithValidation(
        words: List<String>,
        settings: AppSettings,
        toEnglish: Boolean
    ): Map<String, String> {
        if (!AiRouter.hasAnyConfigured(settings) || words.isEmpty()) return emptyMap()
        val direction = if (toEnglish) {
            "Translate each Chinese phrase to concise English search keywords for image search."
        } else {
            "Translate each English tag to concise Simplified Chinese. One short phrase per line."
        }
        val out = linkedMapOf<String, String>()
        val chunkSize = 8
        val list = words.take(40)
        var offset = 0
        while (offset < list.size) {
            val batch = list.subList(offset, minOf(offset + chunkSize, list.size))
            offset += chunkSize
            val numbered = batch.mapIndexed { i, w -> "${i + 1}. $w" }.joinToString("\n")
            val userMsg =
                "$direction\nReply with the same number of lines, format: N. translation\n\n$numbered"
            val content = AiOneShot.chat(
                settings = settings,
                userContent = userMsg,
                systemContent = "Precise bilingual keyword translator. Output only numbered lines. No history.",
                temperature = 0.2,
                feature = com.kers.killove.jhsy.domain.AiFeature.TRANSLATE,
                accept = { reply -> isPlausibleTranslation(reply, batch, toEnglish) }
            ) ?: continue
            out.putAll(parseNumberedTranslations(batch, content))
        }
        return out
    }

    /** 模型回复有效性：拒绝、限制、答非所问、语言方向不对都判为失败 */
    private fun isPlausibleTranslation(reply: String, words: List<String>, toEnglish: Boolean): Boolean {
        val text = reply.trim()
        if (text.isEmpty()) return false
        val lower = text.lowercase()
        val refusal = listOf(
            "i'm sorry", "i am sorry", "i cannot", "i can't", "sorry,", "as an ai",
            "unable to", "cannot assist", "can't assist", "content policy", "usage policies",
            "against my", "抱歉", "无法翻译", "不能翻译", "无法完成", "不能提供",
            "拒绝", "违规", "内容政策", "限制访问", "无法协助"
        )
        if (refusal.any { lower.contains(it) }) return false
        // 答非所问：回复过长（远超输入体量）
        val budget = words.sumOf { it.length } * 6 + 80
        if (text.length > budget) return false
        if (toEnglish) {
            val letters = text.count { it in 'a'..'z' || it in 'A'..'Z' }
            val cjk = text.count { it.code in 0x4E00..0x9FFF }
            if (letters == 0) return false
            if (cjk > 0 && cjk * 2 > text.length) return false
        } else {
            val cjk = text.count { it.code in 0x4E00..0x9FFF }
            if (cjk == 0) return false
        }
        return true
    }

    /**
     * 中文 → 英文（用于中文关键词同步到本地关键词列表）。
     * 返回 map：原文中文 -> 英文译文。
     */
    /** 对外入口：中文→英文，交给 :translate 子进程执行；子进程不可用时回退当前进程 */
    suspend fun translateListToEn(words: List<String>, settings: AppSettings): Map<String, String> =
        TranslationClient.translate(words, toEnglish = true) {
            translateListToEnLocal(words, settings)
        }

    /** 对外入口：英文→中文，交给 :translate 子进程执行；子进程不可用时回退当前进程 */
    suspend fun translateList(words: List<String>, settings: AppSettings): Map<String, String> =
        TranslationClient.translate(words, toEnglish = false) {
            translateListLocal(words, settings)
        }

    /** 当前进程内实际执行翻译（供 :translate 子进程调用，避免递归） */
    internal suspend fun translateListToEnLocal(words: List<String>, settings: AppSettings): Map<String, String> {
        if (words.isEmpty()) return emptyMap()
        if (settings.translateAiMode) {
            if (settings.dualChannelTranslate) {
                return dualChannelTranslate(words, settings, toEnglish = true)
            }
            if (AiRouter.hasAnyConfigured(settings)) {
                return try {
                    translateViaAi(words, settings, toEnglish = true)
                } catch (_: Exception) {
                    emptyMap()
                }
            }
        }
        val out = ordinaryTranslate(words, settings, toEnglish = true)
        TranslationTrace.record(words.size, out.size, 0, "普通翻译")
        return out
    }

    private suspend fun translateGoogleToEn(words: List<String>, apiKey: String): Map<String, String> =
        withContext(Dispatchers.IO) {
            val out = linkedMapOf<String, String>()
            for (w in words.take(40)) {
                val q = URLEncoder.encode(w, "UTF-8")
                val url = if (apiKey.isNotBlank()) {
                    "https://translation.googleapis.com/language/translate/v2?key=$apiKey&q=$q&target=en&source=zh-CN"
                } else {
                    "https://translate.googleapis.com/translate_a/single?client=gtx&sl=zh-CN&tl=en&dt=t&q=$q"
                }
                val req = Request.Builder().url(url).get().build()
                ProxyHttp.execute(req).use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    val en = if (apiKey.isNotBlank()) {
                        JSONObject(body).optJSONObject("data")
                            ?.optJSONArray("translations")
                            ?.optJSONObject(0)
                            ?.optString("translatedText")
                    } else {
                        try {
                            JSONArray(body).optJSONArray(0)?.optJSONArray(0)?.optString(0)
                        } catch (_: Exception) {
                            null
                        }
                    }
                    if (!en.isNullOrBlank()) out[w] = en.trim()
                }
            }
            out
        }

    private suspend fun translateMicrosoftToEn(
        words: List<String>,
        key: String,
        region: String
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val arr = JSONArray()
        words.take(40).forEach { arr.put(JSONObject().put("Text", it)) }
        val body = arr.toString().toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url("https://api.cognitive.microsofttranslator.com/translate?api-version=3.0&from=zh-Hans&to=en")
            .addHeader("Ocp-Apim-Subscription-Key", key)
            .addHeader("Ocp-Apim-Subscription-Region", region.ifBlank { "global" })
            .addHeader("Content-Type", "application/json")
            .post(body)
            .build()
        ProxyHttp.execute(req).use { resp ->
            if (!resp.isSuccessful) return@withContext emptyMap()
            val root = JSONArray(resp.body?.string().orEmpty())
            val out = linkedMapOf<String, String>()
            for (i in 0 until minOf(root.length(), words.size)) {
                val en = root.optJSONObject(i)
                    ?.optJSONArray("translations")
                    ?.optJSONObject(0)
                    ?.optString("text")
                if (!en.isNullOrBlank()) out[words[i]] = en.trim()
            }
            out
        }
    }

    private suspend fun translateTencentToEn(
        words: List<String>,
        secretId: String,
        secretKey: String
    ): Map<String, String> = withContext(Dispatchers.IO) {
        // 复用 TextTranslate：Source=zh Target=en；若签名逻辑在 translateTencent 内联，这里简化走 Google 网页备用
        val out = linkedMapOf<String, String>()
        for (w in words.take(30)) {
            val q = URLEncoder.encode(w, "UTF-8")
            val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=zh-CN&tl=en&dt=t&q=$q"
            val req = Request.Builder().url(url).get().build()
            try {
                ProxyHttp.execute(req).use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    val en = JSONArray(body).optJSONArray(0)?.optJSONArray(0)?.optString(0)
                    if (!en.isNullOrBlank()) out[w] = en.trim()
                }
            } catch (_: Exception) {
            }
        }
        out
    }

    /** 当前进程内实际执行翻译（供 :translate 子进程调用，避免递归） */
    internal suspend fun translateListLocal(words: List<String>, settings: AppSettings): Map<String, String> {
        if (words.isEmpty()) return emptyMap()
        if (settings.translateAiMode) {
            if (settings.dualChannelTranslate) {
                return dualChannelTranslate(words, settings, toEnglish = false)
            }
            if (AiRouter.hasAnyConfigured(settings)) {
                return try {
                    translateViaAi(words, settings, toEnglish = false)
                } catch (_: Exception) {
                    emptyMap()
                }
            }
        }
        val out = ordinaryTranslate(words, settings, toEnglish = false)
        TranslationTrace.record(words.size, out.size, 0, "普通翻译")
        return out
    }

    /**
     * 检测与修复用：用当前「普通翻译」配置实际翻译一个短词。
     * 返回译文；未配置或请求失败返回 null。
     */
    suspend fun probeProvider(settings: AppSettings): String? {
        val provider = settings.translateProvider
        if (provider == TranslateProvider.Off) return null
        val key = settings.translateApiKey.trim()
        if (key.isEmpty() && provider != TranslateProvider.Google) return null
        return try {
            when (provider) {
                TranslateProvider.Off -> null
                TranslateProvider.Google ->
                    translateGoogle(listOf("hello"), key).values.firstOrNull()
                TranslateProvider.Microsoft ->
                    translateMicrosoft(listOf("hello"), key, settings.translateRegion).values.firstOrNull()
                TranslateProvider.Tencent ->
                    translateTencent(listOf("hello"), key, settings.translateSecret).values.firstOrNull()
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun translateGoogle(words: List<String>, apiKey: String): Map<String, String> =
        withContext(Dispatchers.IO) {
            val out = linkedMapOf<String, String>()
            for (w in words.take(20)) {
                val q = URLEncoder.encode(w, "UTF-8")
                val url = if (apiKey.isNotBlank()) {
                    "https://translation.googleapis.com/language/translate/v2?key=$apiKey&q=$q&target=zh-CN&source=en"
                } else {
                    // 非官方网页接口，仅作展示备用
                    "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=zh-CN&dt=t&q=$q"
                }
                val req = Request.Builder().url(url).get().build()
                ProxyHttp.execute(req).use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    val zh = if (apiKey.isNotBlank()) {
                        JSONObject(body).optJSONObject("data")
                            ?.optJSONArray("translations")
                            ?.optJSONObject(0)
                            ?.optString("translatedText")
                    } else {
                        try {
                            JSONArray(body).optJSONArray(0)?.optJSONArray(0)?.optString(0)
                        } catch (_: Exception) {
                            null
                        }
                    }
                    if (!zh.isNullOrBlank()) out[w] = zh
                }
            }
            out
        }

    private suspend fun translateMicrosoft(
        words: List<String>,
        key: String,
        region: String
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val arr = JSONArray()
        words.take(20).forEach { arr.put(JSONObject().put("Text", it)) }
        val body = arr.toString().toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url("https://api.cognitive.microsofttranslator.com/translate?api-version=3.0&to=zh-Hans")
            .addHeader("Ocp-Apim-Subscription-Key", key)
            .addHeader("Ocp-Apim-Subscription-Region", region.ifBlank { "global" })
            .addHeader("Content-Type", "application/json")
            .post(body)
            .build()
        ProxyHttp.execute(req).use { resp ->
            if (!resp.isSuccessful) return@withContext emptyMap()
            val root = JSONArray(resp.body?.string().orEmpty())
            val out = linkedMapOf<String, String>()
            for (i in 0 until minOf(root.length(), words.size)) {
                val zh = root.optJSONObject(i)
                    ?.optJSONArray("translations")
                    ?.optJSONObject(0)
                    ?.optString("text")
                if (!zh.isNullOrBlank()) out[words[i]] = zh
            }
            out
        }
    }

    private suspend fun translateTencent(
        words: List<String>,
        secretId: String,
        secretKey: String
    ): Map<String, String> = withContext(Dispatchers.IO) {
        if (secretKey.isBlank()) return@withContext emptyMap()
        val out = linkedMapOf<String, String>()
        // 简化：逐条调用 TextTranslate
        for (w in words.take(15)) {
            val payload = JSONObject()
                .put("SourceText", w)
                .put("Source", "auto")
                .put("Target", "zh")
                .put("ProjectId", 0)
                .toString()
            val ts = (System.currentTimeMillis() / 1000).toString()
            val date = java.time.Instant.ofEpochSecond(ts.toLong())
                .atZone(java.time.ZoneOffset.UTC)
                .toLocalDate()
                .toString()
            val service = "tmt"
            val host = "tmt.tencentcloudapi.com"
            val algorithm = "TC3-HMAC-SHA256"
            val hashedPayload = sha256Hex(payload)
            val canonical = "POST\n/\n\ncontent-type:application/json; charset=utf-8\nhost:$host\n\ncontent-type;host\n$hashedPayload"
            val credentialScope = "$date/$service/tc3_request"
            val stringToSign = "$algorithm\n$ts\n$credentialScope\n${sha256Hex(canonical)}"
            val secretDate = hmac("TC3$secretKey".toByteArray(), date)
            val secretService = hmac(secretDate, service)
            val secretSigning = hmac(secretService, "tc3_request")
            val signature = hmacHex(secretSigning, stringToSign)
            val auth = "$algorithm Credential=$secretId/$credentialScope, SignedHeaders=content-type;host, Signature=$signature"
            val req = Request.Builder()
                .url("https://$host")
                .addHeader("Authorization", auth)
                .addHeader("Content-Type", "application/json; charset=utf-8")
                .addHeader("Host", host)
                .addHeader("X-TC-Action", "TextTranslate")
                .addHeader("X-TC-Timestamp", ts)
                .addHeader("X-TC-Version", "2018-03-21")
                .addHeader("X-TC-Region", "ap-guangzhou")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            ProxyHttp.execute(req).use { resp ->
                val body = resp.body?.string().orEmpty()
                val zh = try {
                    JSONObject(body).optJSONObject("Response")?.optString("TargetText")
                } catch (_: Exception) {
                    null
                }
                if (!zh.isNullOrBlank()) out[w] = zh
            }
        }
        out
    }

    private fun sha256Hex(s: String): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        return md.digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun hmac(key: ByteArray, data: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
    }

    private fun hmacHex(key: ByteArray, data: String): String =
        hmac(key, data).joinToString("") { "%02x".format(it) }
}
