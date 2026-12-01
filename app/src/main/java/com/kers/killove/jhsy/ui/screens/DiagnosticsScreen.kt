package com.kers.killove.jhsy.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kers.killove.jhsy.domain.AiFeature
import com.kers.killove.jhsy.domain.AppSettings
import com.kers.killove.jhsy.ui.LocalUiTextColor
import com.kers.killove.jhsy.ui.MainViewModel
import com.kers.killove.jhsy.util.AiOneShot
import com.kers.killove.jhsy.util.SelfCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class DiagItem(
    val id: String,
    val title: String,
    val hint: String,
    /** 异常时「去修复」跳转的设置分区 key；null 表示无对应设置 */
    val section: String?,
    val run: suspend (AppSettings) -> SelfCheck.Outcome
)

/**
 * 检测与修复：逐项自检（基础设定 / 权限 / 网络 / 密钥 / 翻译链路 …），
 * 异常项可跳转到对应设置，或把检测报告交给「异常修复」项目组的 AI 诊断。
 */
@Composable
fun DiagnosticsScreen(
    vm: MainViewModel,
    onBack: () -> Unit,
    onOpenSettings: (String) -> Unit = {},
    onOpenProcesses: () -> Unit = {}
) {
    val context = LocalContext.current
    val textColor = LocalUiTextColor.current
    val scope = rememberCoroutineScope()

    val items = remember(context) {
        listOf(
            DiagItem("basic", "基础设定", "换图来源 / 间隔 / 关键开关", "basic") { s -> SelfCheck.basic(s) },
            DiagItem("perm", "权限", "通知 / 电池优化 / 定位 / 使用情况访问", "basic") { s -> SelfCheck.permissions(context, s) },
            DiagItem("net", "网络", "Wallhaven 连通性（会走当前代理）", "fb") { SelfCheck.network() },
            DiagItem("whkey", "Wallhaven 密钥", "API Key 是否有效", "keys") { s -> SelfCheck.wallhavenKey(s) },
            DiagItem("fbapi", "兜底 API", "兜底地址是否可访问", "fb") { s -> SelfCheck.fallbackApi(s) },
            DiagItem("ai", "AI 模型连通", "通用/检测项目能否正常回复", "ai") { s -> SelfCheck.aiProvider(s) },
            DiagItem("trans", "智能翻译链路", "开了 AI 翻译却没翻译时先查这里", "trans") { s -> SelfCheck.translation(s) },
            DiagItem("transprovider", "普通翻译", "谷歌 / 微软 / 腾讯等提供商实测（AI 翻译未开时走这里）", "trans") { s -> SelfCheck.translationProvider(s) },
            DiagItem("leap", "跃升模式", "词库大小 / 轮换档位 / 上次查询词", "keys") { s -> SelfCheck.leapMode(context, s) },
            DiagItem("git", "云同步令牌", "GitHub 令牌是否有效", "backup") { s -> SelfCheck.gitSync(s) },
            DiagItem("local", "本地兜底目录", "目录是否存在、是否有壁纸", "fb") { s -> SelfCheck.localFallback(context, s) },
            DiagItem("amap", "高德 Key", "定位避让使用的地图 Key", "loc") { s -> SelfCheck.amapKey(s) },
            DiagItem("proxysub", "代理订阅", "订阅链接是否可访问", "proxy") { s -> SelfCheck.proxySubscription(s) }
        )
    }

    var results by remember { mutableStateOf<Map<String, SelfCheck.Outcome>>(emptyMap()) }
    var runningIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var allRunning by remember { mutableStateOf(false) }
    var aiBusy by remember { mutableStateOf(false) }
    var aiTitle by remember { mutableStateOf("AI 诊断") }
    var aiResult by remember { mutableStateOf<String?>(null) }

    fun runOne(item: DiagItem) {
        if (allRunning || item.id in runningIds) return
        runningIds = runningIds + item.id
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { item.run(vm.settings.value) }.getOrElse {
                    SelfCheck.Outcome(SelfCheck.Level.FAIL, "检测异常：${it.message ?: it.javaClass.simpleName}")
                }
            }
            results = results + (item.id to outcome)
            runningIds = runningIds - item.id
        }
    }

    fun runAll() {
        if (allRunning) return
        allRunning = true
        scope.launch {
            for (item in items) {
                runningIds = runningIds + item.id
                val outcome = withContext(Dispatchers.IO) {
                    runCatching { item.run(vm.settings.value) }.getOrElse {
                        SelfCheck.Outcome(SelfCheck.Level.FAIL, "检测异常：${it.message ?: it.javaClass.simpleName}")
                    }
                }
                results = results + (item.id to outcome)
                runningIds = runningIds - item.id
            }
            allRunning = false
        }
    }

    fun buildReport(targets: List<DiagItem>): String {
        val a = vm.settings.value
        return buildString {
            appendLine("用户在使用 Android 壁纸应用 MiroFlweat，检测与修复发现以下问题，请给出原因排序与可执行修复方案。")
            appendLine("配置摘要：")
            appendLine("- 换图间隔 ${a.intervalMinutes} 分钟；Wallhaven Key ${a.apiKeys.size} 个；代理 ${if (a.proxyEnabled) "开" else "关"}")
            appendLine("- AI 总开关 ${if (a.aiEnabled) "开" else "关"}；AI 智能翻译 ${if (a.translateAiMode) "开" else "关"}；模型组 ${a.aiModelsJson.length} 字符")
            appendLine("- 网络兜底 ${if (a.networkFallbackEnabled) "开" else "关"}；本地兜底 ${if (a.localFallbackEnabled) "开" else "关"}；云同步 ${if (a.gitSyncEnabled) "开" else "关"}")
            appendLine()
            appendLine("检测结果：")
            targets.forEach { item ->
                val r = results[item.id] ?: return@forEach
                val level = when (r.level) {
                    SelfCheck.Level.FAIL -> "异常"
                    SelfCheck.Level.WARN -> "警告"
                    SelfCheck.Level.OK -> "正常"
                }
                appendLine("- [$level] ${item.title}：${r.detail}")
            }
            appendLine()
            appendLine("请按以下结构回答（中文、简洁、分点）：")
            appendLine("1) 最可能原因（按概率排序，最多 3 条）")
            appendLine("2) 对应修复步骤（写明 App 内具体设置页 / 开关 / 字段）")
            appendLine("3) 若仍无法解决，给出兜底方案（如换模型、换 BaseURL、临时开本地兜底）")
        }
    }

    fun runAi(target: DiagItem?) {
        if (aiBusy) return
        val targets = if (target != null) {
            listOf(target)
        } else {
            items.filter { results[it.id]?.problematic == true }
        }
        if (targets.isEmpty()) {
            aiTitle = "AI 诊断"
            aiResult = "没有可诊断的异常项：请先运行单项或全部检测。"
            return
        }
        aiTitle = if (target != null) "AI 诊断 · ${target.title}" else "AI 诊断 · 全部异常（${targets.size} 项）"
        aiBusy = true
        aiResult = null
        scope.launch {
            val report = buildReport(targets)
            val settings = vm.settings.value
            val reply = withContext(Dispatchers.IO) {
                runCatching {
                    AiOneShot.chat(
                        settings = settings,
                        userContent = report,
                        systemContent = "你是 Android 应用排障助手。只围绕用户提供的检测报告回答，简洁、分点、可执行，不要编造未检测到的信息。",
                        temperature = 0.3,
                        feature = AiFeature.REPAIR,
                        onSettingsUpdate = { vm.saveSettings(it) }
                    )
                }.getOrNull()
            }
            aiResult = reply?.takeIf { it.isNotBlank() }
                ?: "AI 未返回内容：请到「设置 → 超级智能体 → 项目组 → 异常修复」选择一个可用模型，并确认提供商 Key / BaseURL 正常。"
            aiBusy = false
        }
    }

    val okCount = results.values.count { it.level == SelfCheck.Level.OK }
    val problemCount = results.values.count { it.problematic }

    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("检测与修复", style = MaterialTheme.typography.titleMedium, color = textColor)
            TextButton(onClick = onBack) { Text("返回", color = textColor) }
        }
        Text(
            "逐项自检，异常项可跳转到对应设置，或点「AI 诊断」把报告交给项目组「异常修复」的 AI 给出建议。\n" +
                "检测会发起少量网络请求（AI 项会消耗少量 token）。",
            style = MaterialTheme.typography.bodySmall,
            color = textColor.copy(alpha = 0.7f)
        )
        ThemeOutlinedButton(
            onClick = onOpenProcesses,
            modifier = Modifier.fillMaxWidth()
        ) { Text("进程检测页面…（查看各子进程在线状态）") }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ThemeButton(
                onClick = { runAll() },
                enabled = !allRunning
            ) { Text(if (allRunning) "检测中…" else "全部检测") }
            Text(
                "正常 $okCount · 异常/警告 $problemCount · 未测 ${items.size - results.size}",
                style = MaterialTheme.typography.bodySmall,
                color = textColor.copy(alpha = 0.8f)
            )
        }

        items.forEach { item ->
            val result = results[item.id]
            val running = item.id in runningIds
            GlassCard {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            item.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = textColor,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            when {
                                running -> "检测中…"
                                result == null -> "未检测"
                                result.level == SelfCheck.Level.OK -> "正常"
                                result.level == SelfCheck.Level.WARN -> "警告"
                                else -> "异常"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                running -> MaterialTheme.colorScheme.primary
                                result == null -> textColor.copy(alpha = 0.5f)
                                result.level == SelfCheck.Level.OK -> Color(0xFF4CAF50)
                                result.level == SelfCheck.Level.WARN -> Color(0xFFFFA726)
                                else -> MaterialTheme.colorScheme.error
                            }
                        )
                    }
                    Text(
                        item.hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = textColor.copy(alpha = 0.65f)
                    )
                    result?.let {
                        Text(
                            it.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = when (it.level) {
                                SelfCheck.Level.OK -> textColor.copy(alpha = 0.85f)
                                SelfCheck.Level.WARN -> Color(0xFFFFA726)
                                SelfCheck.Level.FAIL -> MaterialTheme.colorScheme.error
                            }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeOutlinedButton(
                            onClick = { runOne(item) },
                            enabled = !allRunning && !running
                        ) { Text("检测") }
                        if (result?.problematic == true) {
                            if (item.section != null) {
                                ThemeOutlinedButton(onClick = { onOpenSettings(item.section) }) {
                                    Text("去修复")
                                }
                            }
                            ThemeOutlinedButton(onClick = { runAi(item) }) { Text("AI 诊断") }
                        }
                    }
                }
            }
        }

        ThemeOutlinedButton(
            onClick = { runAi(null) },
            modifier = Modifier.fillMaxWidth(),
            enabled = problemCount > 0 && !aiBusy
        ) { Text("AI 诊断全部异常（$problemCount 项）") }
    }

    if (aiBusy || aiResult != null) {
        AlertDialog(
            onDismissRequest = { if (!aiBusy) aiResult = null },
            title = { Text(aiTitle) },
            text = {
                if (aiBusy) {
                    Text("AI 正在分析检测报告…")
                } else {
                    Column(
                        Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                    ) {
                        Text(aiResult.orEmpty(), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { if (!aiBusy) aiResult = null }) { Text("关闭") }
            }
        )
    }
}
