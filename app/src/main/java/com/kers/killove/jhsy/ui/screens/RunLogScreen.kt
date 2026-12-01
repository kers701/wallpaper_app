package com.kers.killove.jhsy.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.kers.killove.jhsy.ui.LocalUiTextColor
import com.kers.killove.jhsy.util.RunLog
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 运行日志查看页：
 * - 每条日志一张独立玻璃卡片，跟随全局卡片风格/透明度/文字色
 * - 倒序显示（最新在最上面）
 * - 显示内容跟随所选等级（选警告只显示警告+错误）
 * - 可实时切换等级/开关记录/清空/导出
 */
@Composable
fun RunLogScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val textColor = LocalUiTextColor.current
    var lines by remember { mutableStateOf(RunLog.tailLines(context)) }
    var level by remember { mutableStateOf(RunLog.level(context)) }
    var enabled by remember { mutableStateOf(RunLog.isLogEnabled(context)) }
    var levelMenu by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            note = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    val f = RunLog.logFile(context)
                    if (f.isFile) {
                        f.inputStream().use { it.copyTo(out) }
                    } else {
                        out.write("（暂无日志）\n".toByteArray())
                    }
                }
                "已导出日志"
            }.getOrElse { "导出失败：${it.message}" }
        }
    }

    fun refresh() {
        lines = RunLog.tailLines(context)
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(3000L)
            lines = RunLog.tailLines(context)
            enabled = RunLog.isLogEnabled(context)
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("运行日志", style = MaterialTheme.typography.titleMedium, color = textColor)
            TextButton(onClick = onBack) { Text("返回", color = textColor) }
        }
        Text(
            if (enabled && level != RunLog.Level.Off) {
                "记录中 · 当前级别：${level.label} · 每 3 秒自动刷新"
            } else {
                "日志记录已关闭（可在这里打开或切换级别）"
            },
            style = MaterialTheme.typography.bodySmall,
            color = textColor.copy(alpha = 0.75f)
        )

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.weight(1f)) {
                ThemeOutlinedButton(onClick = { levelMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("日志等级：${level.label} ▾")
                }
                DropdownMenu(expanded = levelMenu, onDismissRequest = { levelMenu = false }) {
                    RunLog.Level.entries.forEach { lv ->
                        DropdownMenuItem(
                            text = { Text(lv.label) },
                            onClick = {
                                levelMenu = false
                                level = lv
                                if (lv != RunLog.Level.Off && !RunLog.isLogEnabled(context)) {
                                    RunLog.setLogEnabled(context, true)
                                }
                                // 切换等级会清空旧日志并按新等级重新生成
                                RunLog.setLevel(context, lv)
                                enabled = RunLog.isLogEnabled(context)
                                note = "日志等级已切换为：${lv.label}（旧日志已清空，重新生成）"
                                refresh()
                            }
                        )
                    }
                }
            }
            ThemeOutlinedButton(onClick = {
                enabled = !enabled
                RunLog.setLogEnabled(context, enabled)
                if (enabled && level == RunLog.Level.Off) {
                    level = RunLog.Level.Info
                    RunLog.setLevel(context, level)
                }
                note = if (enabled) "日志记录已开启" else "日志记录已关闭"
                refresh()
            }, modifier = Modifier.weight(1f)) {
                Text(if (enabled) "记录：开" else "记录：关")
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeOutlinedButton(onClick = {
                refresh()
                note = "已刷新"
            }, modifier = Modifier.weight(1f)) { Text("刷新") }
            ThemeOutlinedButton(onClick = {
                RunLog.clear(context)
                refresh()
                note = "日志已清空"
            }, modifier = Modifier.weight(1f)) { Text("清空") }
            ThemeOutlinedButton(onClick = {
                val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                exportLauncher.launch("run_log_$ts.txt")
            }, modifier = Modifier.weight(1f)) { Text("导出日志") }
        }
        if (note.isNotBlank()) {
            Text(note, style = MaterialTheme.typography.bodySmall, color = textColor.copy(alpha = 0.85f))
        }

        val shown = remember(lines, level) {
            lines.filter { visibleAtLevel(it, level) }.asReversed()
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (shown.isEmpty()) {
                item { Text("暂无日志", color = textColor.copy(alpha = 0.6f)) }
            } else {
                items(shown) { line ->
                    val entry = remember(line) { parseLogLine(line) }
                    GlassCard(
                        modifier = Modifier.pointerInput(line) {
                            detectTapGestures(onDoubleTap = {
                                runCatching {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("运行日志", line))
                                }
                                Toast.makeText(context, "日志已复制到剪贴板", Toast.LENGTH_SHORT).show()
                            })
                        }
                    ) {
                        Column(
                            Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    entry.time,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = textColor.copy(alpha = 0.7f)
                                )
                                if (entry.level.isNotBlank()) {
                                    Text(
                                        entry.level,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = levelColor(entry.level)
                                    )
                                }
                            }
                            Text(
                                entry.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = textColor
                            )
                        }
                    }
                }
            }
        }
        Text(
            "倒序显示：最新在最上面 · 当前只显示「${level.label}」及以上级别的日志 · 双击日志可复制",
            style = MaterialTheme.typography.bodySmall,
            color = textColor.copy(alpha = 0.55f)
        )
    }
}

/** 解析一行日志：时间 | [级别] 内容 */
private data class LogEntry(val time: String, val level: String, val message: String)

private fun parseLogLine(line: String): LogEntry {
    val sep = line.indexOf(" | ")
    if (sep < 0) return LogEntry("", "", line)
    val time = line.substring(0, sep)
    val rest = line.substring(sep + 3)
    return if (rest.startsWith("[") && rest.contains("] ")) {
        val close = rest.indexOf("] ")
        LogEntry(time, rest.substring(1, close), rest.substring(close + 2))
    } else {
        LogEntry(time, "", rest)
    }
}

/** 行级别：错误=1、警告=2、信息=3、调试=4、元信息=0（清空/裁剪等行始终显示） */
private fun lineLevelCode(line: String): Int = when {
    line.contains("[错误]") -> 1
    line.contains("[警告]") -> 2
    line.contains("[信息]") -> 3
    line.contains("[调试]") -> 4
    else -> 0
}

/** 显示页只显示所选等级及更严重级别的日志（选警告→警告+错误；选关闭→全部） */
private fun visibleAtLevel(line: String, level: RunLog.Level): Boolean {
    val code = lineLevelCode(line)
    if (code == 0) return true
    if (level == RunLog.Level.Off) return true
    return code <= level.code
}

/** 等级固定颜色（不跟随全局主题）：调试=青，信息=蓝，警告=黄，错误=红 */
private fun levelColor(level: String): Color = when (level) {
    "错误" -> Color(0xFFE53935)
    "警告" -> Color(0xFFFFC107)
    "信息" -> Color(0xFF2196F3)
    "调试" -> Color(0xFF00BCD4)
    else -> Color(0xFFB0BEC5)
}
