package com.kers.killove.jhsy.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.kers.killove.jhsy.data.prefs.SettingsRepository
import com.kers.killove.jhsy.data.translate.KeywordTranslator
import com.kers.killove.jhsy.data.translate.TranslationJobStore
import com.kers.killove.jhsy.util.AppProcess
import com.kers.killove.jhsy.util.ProcessEventStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 翻译子进程 :translate 的短命服务：拉起的第一个任务执行完就 stopSelf，不常驻。
 * 翻译耗时/网络阻塞都不再占用主进程或 :svc，避免打断换图与界面。
 */
class TranslationService : Service() {

    companion object {
        const val ACTION_RUN = "com.kers.killove.jhsy.action.TRANSLATE_RUN"
        const val EXTRA_JOB_ID = "job_id"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingLock = Any()
    private var pendingJobs = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(EXTRA_JOB_ID)
        if (id.isNullOrBlank()) {
            maybeStop()
            return START_NOT_STICKY
        }
        synchronized(pendingLock) { pendingJobs++ }
        scope.launch {
            var ok = false
            try {
                val req = TranslationJobStore.readRequest(this@TranslationService, id)
                if (req != null) {
                    runCatching {
                        ProcessEventStore.recordTrigger(
                            this@TranslationService, AppProcess.name(),
                            "翻译任务：${req.words.size} 词（${if (req.toEnglish) "中→英" else "英→中"}）"
                        )
                    }
                    val settings = SettingsRepository(this@TranslationService).settingsFlow.first()
                    val translator = KeywordTranslator()
                    val result = if (req.toEnglish) {
                        translator.translateListToEnLocal(req.words, settings)
                    } else {
                        translator.translateListLocal(req.words, settings)
                    }
                    TranslationJobStore.writeResult(this@TranslationService, id, result, ok = true)
                    TranslationJobStore.deleteRequest(this@TranslationService, id)
                    ok = true
                }
            } catch (_: Exception) {
                // 通知调用方失败，让它回退到调用方进程执行
                runCatching { TranslationJobStore.writeResult(this@TranslationService, id, emptyMap(), ok = false) }
                TranslationJobStore.deleteRequest(this@TranslationService, id)
            } finally {
                runCatching {
                    ProcessEventStore.recordStop(
                        this@TranslationService, AppProcess.name(),
                        if (ok) "任务完成，自动退出" else "任务失败，已回退调用方进程"
                    )
                }
                synchronized(pendingLock) { pendingJobs = (pendingJobs - 1).coerceAtLeast(0) }
                maybeStop()
            }
        }
        return START_NOT_STICKY
    }

    /** 所有任务处理完就停掉自己并结束进程，避免被系统缓存而显示「在线」/驻留 */
    private fun maybeStop() {
        val idle = synchronized(pendingLock) { pendingJobs <= 0 }
        if (!idle) return
        runCatching { stopSelf() }
        runCatching {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                val stillIdle = synchronized(pendingLock) { pendingJobs <= 0 }
                if (stillIdle) {
                    runCatching { android.os.Process.killProcess(android.os.Process.myPid()) }
                }
            }, 400L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
