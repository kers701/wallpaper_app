package com.kers.killove.jhsy.data.translate

import android.content.Context
import android.content.Intent
import com.kers.killove.jhsy.service.TranslationService
import com.kers.killove.jhsy.util.AppProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * 翻译任务入口：把翻译交给独立子进程 :translate 执行，任务完成即 stopSelf，不驻留。
 * 子进程不可用（后台限制 / 启动失败 / 超时）时自动回退到当前进程执行。
 */
object TranslationClient {

    private var app: Context? = null

    fun init(context: Context) {
        if (app == null) app = context.applicationContext
    }

    suspend fun translate(
        words: List<String>,
        toEnglish: Boolean,
        fallback: suspend () -> Map<String, String>
    ): Map<String, String> = withContext(Dispatchers.IO) {
        if (words.isEmpty()) return@withContext emptyMap()
        // 已经在 :translate 子进程内：直接本地执行，避免递归
        if (AppProcess.isTranslateProcess()) return@withContext fallback()
        val ctx = app ?: return@withContext fallback()

        val id = UUID.randomUUID().toString()
        val started = runCatching {
            TranslationJobStore.writeRequest(ctx, id, words, toEnglish)
            val intent = Intent(ctx, TranslationService::class.java)
                .setAction(TranslationService.ACTION_RUN)
                .putExtra(TranslationService.EXTRA_JOB_ID, id)
            ctx.startService(intent)
            true
        }.getOrDefault(false)

        if (!started) {
            TranslationJobStore.deleteRequest(ctx, id)
            return@withContext fallback()
        }

        // 等待子进程写回结果；超时后回退到当前进程
        val deadline = System.currentTimeMillis() + 150_000L
        while (System.currentTimeMillis() < deadline) {
            val res = TranslationJobStore.readResult(ctx, id)
            if (res != null) {
                TranslationJobStore.deleteResult(ctx, id)
                TranslationJobStore.deleteRequest(ctx, id)
                return@withContext if (res.ok) res.map else fallback()
            }
            delay(250L)
        }
        TranslationJobStore.deleteRequest(ctx, id)
        TranslationJobStore.deleteResult(ctx, id)
        fallback()
    }
}
