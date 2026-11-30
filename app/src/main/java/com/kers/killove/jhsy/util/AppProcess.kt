package com.kers.killove.jhsy.util

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.os.Build
import java.io.File

/**
 * 当前进程信息与子进程判定。
 * 进程拆分：主进程 / :svc 壁纸服务 / :manual 手动更换 / :translate 翻译（即用即停）。
 */
object AppProcess {

    private var app: Context? = null
    private var cachedName: String? = null

    fun init(context: Context) {
        if (app == null) app = context.applicationContext
    }

    /** 当前进程名（如 com.kers.killove.jhsy 或 com.kers.killove.jhsy:svc） */
    fun name(): String {
        cachedName?.let { return it }
        val n = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Application.getProcessName()
            } else {
                readProcCmdline()
            }
        }.getOrNull()
        val resolved = n?.takeIf { it.isNotBlank() } ?: app?.packageName.orEmpty()
        cachedName = resolved
        return resolved
    }

    @SuppressLint("PrivateApi")
    private fun readProcCmdline(): String? = runCatching {
        File("/proc/self/cmdline").readText().trim().trimEnd('\u0000')
    }.getOrNull()

    fun isMainProcess(): Boolean {
        val pkg = app?.packageName ?: return false
        return name() == pkg
    }

    fun isTranslateProcess(): Boolean = name().endsWith(":translate")
}
