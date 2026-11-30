package com.kers.killove.jhsy.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kers.killove.jhsy.domain.AiModelEntry
import com.kers.killove.jhsy.domain.AiRouter
import com.kers.killove.jhsy.ui.LocalUiTextColor
import com.kers.killove.jhsy.ui.MainViewModel

/**
 * 模型组：只负责「把所有模型拉取并存放在这里」，以及删除 / 清空。
 * 哪个功能用哪个模型由「项目组」配置（默认生效模型 + 兜底顺序）。
 */
@Composable
fun AiModelGroupScreen(vm: MainViewModel, onBack: () -> Unit) {
    val settings by vm.settings.collectAsState()
    val textColor = LocalUiTextColor.current
    val providers = remember(settings.aiProvidersJson, settings.translateAiApiKey) {
        AiRouter.providers(settings).associateBy { it.id }
    }
    var list by remember(settings.aiModelsJson) {
        mutableStateOf(AiRouter.models(settings).sortedWith(compareBy({ -it.updatedAt })).toMutableList())
    }
    var deleteId by remember { mutableStateOf<String?>(null) }

    // 多选批量删除
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showClearAll by remember { mutableStateOf(false) }
    var showDeleteSelected by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("模型组", style = MaterialTheme.typography.titleMedium, color = textColor)
            TextButton(onClick = onBack) { Text("返回", color = textColor) }
        }
        Text(
            "模型组只负责存放所有拉取到的模型，不再在这里设置生效项目。\n" +
                "去「项目组」为前世今生 / 自然法则 / 智能翻译 / 通用检测分别选择默认生效模型与兜底模型（按顺序回退）。\n" +
                "支持「多选」批量删除与「全部清空」，保存后生效。",
            style = MaterialTheme.typography.bodySmall,
            color = textColor.copy(alpha = 0.7f)
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeOutlinedButton(
                onClick = {
                    selectionMode = !selectionMode
                    if (!selectionMode) selectedIds = emptySet()
                },
                modifier = Modifier.weight(1f),
                enabled = list.isNotEmpty()
            ) { Text(if (selectionMode) "退出多选" else "多选") }
            ThemeOutlinedButton(
                onClick = { showClearAll = true },
                modifier = Modifier.weight(1f),
                enabled = list.isNotEmpty()
            ) { Text("全部清空") }
        }

        if (selectionMode) {
            Text(
                "已选 ${selectedIds.size} / ${list.size} 条",
                style = MaterialTheme.typography.bodySmall,
                color = textColor.copy(alpha = 0.85f)
            )
        }

        list.forEach { m ->
            val pname = providers[m.providerId]?.name ?: m.providerId.ifBlank { "?" }
            val checked = selectedIds.contains(m.id)
            GlassCard {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (selectionMode) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { on ->
                                    selectedIds = if (on) selectedIds + m.id else selectedIds - m.id
                                }
                            )
                        }
                        Text(
                            m.modelName + if (m.tag.isNotBlank()) " · ${m.tag}" else "",
                            style = MaterialTheme.typography.titleSmall,
                            color = textColor,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        "提供商: $pname" +
                            if (!m.enabled) " · 已禁用" else "" +
                            if (m.failedUntil > System.currentTimeMillis()) " · 冷却中" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = textColor.copy(alpha = 0.75f)
                    )
                    if (!selectionMode) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ThemeOutlinedButton(onClick = { deleteId = m.id }) { Text("删除") }
                        }
                    }
                }
            }
        }

        if (list.isEmpty()) {
            Text("暂无模型。请先在提供商配置中拉取或手写模型名。", color = textColor.copy(alpha = 0.7f))
        }

        if (selectionMode) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeOutlinedButton(
                    onClick = {
                        selectedIds = if (list.isNotEmpty() && selectedIds.size == list.size) {
                            emptySet()
                        } else {
                            list.map { it.id }.toSet()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text(if (list.isNotEmpty() && selectedIds.size == list.size) "取消全选" else "全选") }
                ThemeButton(
                    onClick = { showDeleteSelected = true },
                    modifier = Modifier.weight(1f),
                    enabled = selectedIds.isNotEmpty()
                ) { Text("删除所选 (${selectedIds.size})") }
            }
        }

        ThemeButton(
            onClick = {
                vm.saveAiModels(list)
                selectedIds = emptySet()
                selectionMode = false
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("保存模型组") }
    }

    deleteId?.let { id ->
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text("确认删除该模型？") },
            text = { Text("从模型组移除；项目组里引用它的位置会在下次打开项目组时显示为未选择，请记得重新指定。") },
            confirmButton = {
                TextButton(onClick = {
                    list = list.filter { it.id != id }.toMutableList()
                    deleteId = null
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { deleteId = null }) { Text("取消") }
            }
        )
    }

    if (showClearAll) {
        AlertDialog(
            onDismissRequest = { showClearAll = false },
            title = { Text("全部清空模型组？") },
            text = {
                Text(
                    "将清空模型组的全部 ${list.size} 条模型；项目组里引用的模型会全部失效，" +
                        "需重新拉取并在项目组中指定。点「保存模型组」后生效。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    list = mutableListOf()
                    selectedIds = emptySet()
                    selectionMode = false
                    showClearAll = false
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearAll = false }) { Text("取消") }
            }
        )
    }

    if (showDeleteSelected) {
        AlertDialog(
            onDismissRequest = { showDeleteSelected = false },
            title = { Text("删除所选模型？") },
            text = {
                Text(
                    "将删除所选的 ${selectedIds.size} 条模型；项目组里引用这些模型的位置会失效。" +
                        "点「保存模型组」后生效。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    list = list.filterNot { it.id in selectedIds }.toMutableList()
                    selectedIds = emptySet()
                    showDeleteSelected = false
                    if (list.isEmpty()) selectionMode = false
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteSelected = false }) { Text("取消") }
            }
        )
    }
}
