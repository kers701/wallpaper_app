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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kers.killove.jhsy.ui.LocalUiTextColor
import com.kers.killove.jhsy.util.ProcessEventStore
import com.kers.killove.jhsy.util.ProcessRegistry
import com.kers.killove.jhsy.util.ProcessSpec
import kotlinx.coroutines.delay

/**
 * 进程检测页面：列出按功能拆分的各个子进程，每 3 秒刷新在线状态；
 * 点击进程查看「作用 / 如何触发 / 如何结束」。
 */
@Composable
fun ProcessesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val textColor = LocalUiTextColor.current
    var tick by remember { mutableIntStateOf(0) }
    var detail by remember { mutableStateOf<ProcessSpec?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(3000L)
            tick++
        }
    }

    val specs = remember(tick) { ProcessRegistry.specs(context) }
    val status = remember(tick) { ProcessRegistry.onlineStatus(context) }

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
            Text("进程检测", style = MaterialTheme.typography.titleMedium, color = textColor)
            TextButton(onClick = onBack) { Text("返回", color = textColor) }
        }
        Text(
            "应用已按功能拆分进程：主进程 / 壁纸服务 / 手动更换 / 翻译（即用即停）。\n" +
                "状态每 3 秒自动刷新；点击进程可查看作用、触发方式与结束方式。",
            style = MaterialTheme.typography.bodySmall,
            color = textColor.copy(alpha = 0.7f)
        )

        specs.forEach { spec ->
            val online = status[spec.processName]
            GlassCard {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            spec.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = textColor,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            when (online) {
                                true -> "在线"
                                false -> "离线"
                                null -> "状态未知"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = when (online) {
                                true -> Color(0xFF4CAF50)
                                false -> textColor.copy(alpha = 0.5f)
                                null -> Color(0xFFFFA726)
                            }
                        )
                    }
                    Text(
                        spec.processName,
                        style = MaterialTheme.typography.bodySmall,
                        color = textColor.copy(alpha = 0.6f)
                    )
                    Text(
                        spec.role,
                        style = MaterialTheme.typography.bodySmall,
                        color = textColor.copy(alpha = 0.85f)
                    )
                    val ev = remember(tick, spec.processName) {
                        ProcessEventStore.load(context, spec.processName)
                    }
                    when (online) {
                        true -> Text(
                            "本次触发：" + ev.trigger.ifBlank { "暂无记录" },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF4CAF50)
                        )
                        false -> Text(
                            "上次结束：" + ev.stop.ifBlank { "暂无记录" },
                            style = MaterialTheme.typography.bodySmall,
                            color = textColor.copy(alpha = 0.75f)
                        )
                        null -> Unit
                    }
                    ThemeOutlinedButton(onClick = { detail = spec }) { Text("查看详情") }
                }
            }
        }
    }

    detail?.let { spec ->
        AlertDialog(
            onDismissRequest = { detail = null },
            title = { Text(spec.title) },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val ev = remember(spec.processName) {
                        ProcessEventStore.load(context, spec.processName)
                    }
                    Text("进程名：${spec.processName}", style = MaterialTheme.typography.bodySmall)
                    Text("作用：${spec.role}", style = MaterialTheme.typography.bodySmall)
                    Text("如何触发：${spec.trigger}", style = MaterialTheme.typography.bodySmall)
                    Text("如何结束：${spec.stopHow}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "最近触发：" + ev.trigger.ifBlank { "暂无记录" },
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "最近结束：" + ev.stop.ifBlank { "暂无记录" },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { detail = null }) { Text("关闭") }
            }
        )
    }
}
