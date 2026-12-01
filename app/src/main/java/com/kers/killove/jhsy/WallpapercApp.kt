package com.kers.killove.jhsy

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.work.Configuration
import com.kers.killove.jhsy.data.prefs.SettingsRepository
import com.kers.killove.jhsy.data.translate.TranslationClient
import com.kers.killove.jhsy.service.WallpaperForegroundService
import com.kers.killove.jhsy.util.AppProcess
import com.kers.killove.jhsy.util.CurrentWallpaperTagStore
import com.kers.killove.jhsy.util.ProcessEventStore
import com.kers.killove.jhsy.util.TranslationQuota
import com.kers.killove.jhsy.util.TranslationTrace
import com.kers.killove.jhsy.worker.ChangeWallpaperWorker
import com.kers.killove.jhsy.worker.ScreenOnReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class WallpapercApp : Application(), Configuration.Provider {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var screenReceiver: ScreenOnReceiver? = null

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()

    override fun onCreate() {
        super.onCreate()
        AppProcess.init(this)
        ProcessEventStore.init(this)
        CurrentWallpaperTagStore.init(this)
        TranslationClient.init(this)
        TranslationQuota.init(this)
        TranslationTrace.init(this)
        registerScreenReceiver()
        appScope.launch {
            runCatching {
                val settings = SettingsRepository(this@WallpapercApp).settingsFlow.first()
                if (!settings.enabled) return@runCatching
                // 进程重建：FGS + WorkManager 同时恢复
                WallpaperForegroundService.start(this@WallpapercApp)
                ChangeWallpaperWorker.enqueue(this@WallpapercApp, settings.intervalMinutes)
            }
        }
    }

    private fun registerScreenReceiver() {
        if (screenReceiver != null) return
        val receiver = ScreenOnReceiver()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            // 息屏取消亮屏补换防抖闹钟
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(receiver, filter)
            }
            screenReceiver = receiver
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
