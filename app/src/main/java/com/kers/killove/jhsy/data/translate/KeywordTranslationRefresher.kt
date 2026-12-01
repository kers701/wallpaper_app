package com.kers.killove.jhsy.data.translate

import android.content.Context
import com.kers.killove.jhsy.domain.AppSettings
import com.kers.killove.jhsy.domain.TranslateProvider
import com.kers.killove.jhsy.util.AnnihilationStore
import com.kers.killove.jhsy.util.IllusionStore
import com.kers.killove.jhsy.util.KeywordZhCacheStore
import com.kers.killove.jhsy.util.ProcessBridgePrefs
import com.kers.killove.jhsy.util.RunLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 关键词中文翻译刷新器（主进程与 :svc 共用）：
 * - 按「壁纸周期」管理翻译缓存（换图进入新周期清空旧周期）
 * - 只翻译缓存里缺失的词条
 * - 翻译统一走 [KeywordTranslator]，即交给 :translate 子进程执行
 */
object KeywordTranslationRefresher {

    suspend fun refresh(context: Context, settings: AppSettings): Map<String, String> =
        withContext(Dispatchers.IO) {
            if (settings.translateProvider == TranslateProvider.Off && !settings.translateAiMode) {
                return@withContext emptyMap()
            }
            val cycleId = maxOf(
                settings.lastChangeAt,
                ProcessBridgePrefs.effectiveLastChangeAt(context)
            ).let { if (it > 0L) it else 0L }

            val anniWords = AnnihilationStore.lastRoundBlocked(context)
            val illuWords = IllusionStore.lastRoundIllusory(context)

            val snap = KeywordZhCacheStore.load(context)
            val cache: MutableMap<String, String> = if (cycleId > 0L && snap.cycleId != cycleId) {
                KeywordZhCacheStore.beginNewCycle(context, cycleId)
                mutableMapOf()
            } else {
                snap.map.toMutableMap()
            }

            val words = (settings.jumpKeywords + anniWords + illuWords)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            val need = words.filter { !cache.containsKey(it) }
            if (words.isNotEmpty()) RunLog.d(context, "关键词翻译检查：共 ${words.size} 词，待翻译 ${need.size} 词")
            if (need.isNotEmpty()) {
                RunLog.i(context, "关键词翻译开始：待翻译 ${need.size} 词（周期 $cycleId）")
                val got = KeywordTranslator().translateList(need, settings)
                for ((k, v) in got) {
                    val kk = k.trim()
                    val vv = v.trim()
                    if (kk.isNotEmpty() && vv.isNotEmpty()) cache[kk] = vv
                }
                val id = if (cycleId > 0L) {
                    cycleId
                } else {
                    KeywordZhCacheStore.load(context).cycleId.takeIf { it > 0L } ?: System.currentTimeMillis()
                }
                KeywordZhCacheStore.save(context, id, cache)
                RunLog.i(context, "关键词翻译完成：成功 ${got.size} / 待译 ${need.size}，未译 ${need.size - got.size}")
            }
            cache
        }
}
