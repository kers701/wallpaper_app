package com.kers.killove.jhsy.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kers.killove.jhsy.ui.LocalUiTextColor
import com.kers.killove.jhsy.util.RunLog
import kotlinx.coroutines.delay

/**
 * 运行日志查看页：显示 filesDir/run.log 的尾部内容，每 3 秒自动刷新。
 */
@Composable
fun RunLogScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val textColor = LocalUiTextColor.current
    var tick by remember { mutableIntStateOf(0) }
    var lines by remember { mutableStateOf(RunLog.tailLines(context)) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(3000L)
            lines = RunLog.tailLines(context)
            tick++
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("运行日志", style = MaterialTheme.typography.titleMedium, color = textColor)
            TextButton(onClick = onBack) { Text("返回", color = textColor) }
        }
        Text(
            if (RunLog.isLogEnabled(context)) {
                "记录中 · 当前级别：${RunLog.level(context).label} · 每 3 秒自动刷新"
            } else {
                "日志记录已关闭（可在 设置 → 运行日志 中开启）"
            },
            style = MaterialTheme.typography.bodySmall,
            color = textColor.copy(alpha = 0.75f)
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeOutlinedButton(onClick = {
                lines = RunLog.tailLines(context)
                tick++
            }, modifier = Modifier.weight(1f)) { Text("刷新") }
            ThemeOutlinedButton(onClick = {
                RunLog.clear(context)
                lines = RunLog.tailLines(context)
                tick++
            }, modifier = Modifier.weight(1f)) { Text("清空日志") }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            if (lines.isEmpty()) {
                Text("暂无日志", color = textColor.copy(alpha = 0.6f))
            } else {
                Text(
                    lines.joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = textColor.copy(alpha = 0.9f)
                )
            }
        }
    }
}
