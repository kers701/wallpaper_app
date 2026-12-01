package com.kers.killove.jhsy.util

import android.app.ActivityManager
import android.content.Context

/** 一个子进程的说明：作用、触发方式、结束方式 */
data class ProcessSpec(
    val processName: String,
    val title: String,
    val role: String,
    val trigger: String,
    val stopHow: String,
    /** 该进程为「用完即停」的服务进程时，用服务是否在跑来判定在线（避免进程被系统缓存误显示在线） */
    val serviceClass: String? = null,
    val serviceOnly: Boolean = false
)

/**
 * 应用按功能拆分的进程清单与在线状态检测。
 * 拆分：主进程 / :svc 壁纸前台服务 / :manual 手动更换 / :translate 翻译（即用即停）。
 */
object ProcessRegistry {

    fun specs(context: Context): List<ProcessSpec> {
        val pkg = context.packageName
        return listOf(
            ProcessSpec(
                pkg,
                "主进程 · UI",
                "界面、设置、概览、检测与修复；承载 ViewModel 与大部分交互逻辑。",
                "打开 App，或点击通知进入",
                "退出 App / 系统回收；系统「应用信息 → 强行停止」也可结束"
            ),
            ProcessSpec(
                "$pkg:svc",
                "壁纸服务进程",
                "周期换图、前台服务与常驻通知、开机恢复、黑名单/避让/省电判断等后台工作。",
                "开启自动更换、开机/更新后恢复、通知按钮或亮屏补换",
                "关闭自动更换并停止前台服务；系统「强行停止」"
            ),
            ProcessSpec(
                "$pkg:manual",
                "手动更换进程",
                "只执行一次「立即更换」，换完即退出，不参与定时调度。",
                "点「立即更换」或通知里的更换按钮",
                "更换完成自动退出，无需手动",
                serviceClass = "com.kers.killove.jhsy.service.ManualChangeService",
                serviceOnly = true
            ),
            ProcessSpec(
                "$pkg:translate",
                "翻译子进程 · 即用即停",
                "关键词翻译（普通翻译 / 智能模型 / 双通道），独立进程执行，不阻塞换图与界面。",
                "需要翻译关键词时自动拉起（设置刷新、换图、失败自动重试）",
                "任务完成即 stopSelf 并结束进程，不驻留",
                serviceClass = "com.kers.killove.jhsy.service.TranslationService",
                serviceOnly = true
            )
        )
    }

    /** 各进程在线状态：true 在线，false 离线，null 表示系统未返回进程列表 */
    fun onlineStatus(context: Context): Map<String, Boolean?> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val current = AppProcess.name()
        val running = runCatching { am?.runningAppProcesses }.getOrNull()
        val names = running?.map { it.processName }?.toSet()
        // 仅返回调用方自己的服务（含跨进程的 :manual / :translate）
        val services = runCatching { am?.getRunningServices(Int.MAX_VALUE) }.getOrNull()
        return specs(context).associate { spec ->
            val serviceRunning = services?.any { info ->
                info.service?.className == spec.serviceClass
            }
            val online: Boolean? = when {
                spec.processName == current -> true
                spec.serviceOnly && serviceRunning != null -> serviceRunning
                spec.serviceOnly && names == null -> null
                spec.serviceOnly -> spec.processName in names.orEmpty()
                names == null -> null
                else -> spec.processName in names
            }
            spec.processName to online
        }
    }
}
