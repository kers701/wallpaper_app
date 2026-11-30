package com.kers.killove.jhsy.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.RadioButton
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
import com.kers.killove.jhsy.domain.AiFeature
import com.kers.killove.jhsy.domain.AiModelEntry
import com.kers.killove.jhsy.domain.AiProjectConfig
import com.kers.killove.jhsy.domain.AiRouter
import com.kers.killove.jhsy.ui.LocalUiTextColor
import com.kers.killove.jhsy.ui.MainViewModel

/**
 * 项目组：以「功能」为基准，为 4 个基础项目（前世今生 / 自然法则 / 智能翻译 / 通用检测）
 * 分别选择默认生效模型与兜底模型（按顺序回退）。模型组只负责拉取/存放模型。
 */
@Composable
fun AiProjectGroupsScreen(vm: MainViewModel, onBack: () -> Unit) {
    val settings by vm.settings.collectAsState()
    val textColor = LocalUiTextColor.current
    val models = remember(settings.aiModelsJson) { AiRouter.models(settings) }
    val providerNames = remember(settings.aiProvidersJson, settings.translateAiApiKey) {
        AiRouter.providers(settings).associate { it.id to it.name.ifBlank { "未命名" } }
    }
    val groups = remember(settings.aiProjectGroupsJson, settings.aiModelsJson) {
        AiRouter.projectGroups(settings)
    }
    var editingFeature by remember { mutableStateOf<AiFeature?>(null) }

    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("项目组", style = MaterialTheme.typography.titleMedium, color = textColor)
            TextButton(onClick = onBack) { Text("返回", color = textColor) }
        }
        Text(
            "以项目为基准：每个功能自己选择生效模型。默认生效模型优先调用，失败后按兜底模型顺序回退。\n" +
                "模型组只负责把模型拉取进来；这里决定每个项目用哪一个模型。",
            style = MaterialTheme.typography.bodySmall,
            color = textColor.copy(alpha = 0.7f)
        )

        AiFeature.entries.forEach { f ->
            val cfg = groups.find { it.featureCode == f.code } ?: AiProjectConfig(featureCode = f.code)
            GlassCard {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(f.label, style = MaterialTheme.typography.titleMedium, color = textColor)
                    Text(
                        "默认生效模型：" + modelLabel(cfg.defaultModelId, models, providerNames),
                        style = MaterialTheme.typography.bodySmall,
                        color = textColor.copy(alpha = 0.85f)
                    )
                    if (cfg.fallbackModelIds.isEmpty()) {
                        Text(
                            "兜底模型：未配置",
                            style = MaterialTheme.typography.bodySmall,
                            color = textColor.copy(alpha = 0.7f)
                        )
                    } else {
                        Text(
                            "兜底模型（按顺序）：" +
                                cfg.fallbackModelIds.mapIndexed { i, id ->
                                    "${i + 1}. " + modelLabel(id, models, providerNames)
                                }.joinToString(" → "),
                            style = MaterialTheme.typography.bodySmall,
                            color = textColor.copy(alpha = 0.85f)
                        )
                    }
                    ThemeOutlinedButton(onClick = { editingFeature = f }) { Text("编辑") }
                }
            }
        }

        Text(
            "提示：点「编辑」为项目选择默认生效模型；再点「添加兜底模型」可添加多行，按列表顺序依次回退。兜底模型不能与默认模型相同。",
            style = MaterialTheme.typography.bodySmall,
            color = textColor.copy(alpha = 0.65f)
        )
    }

    editingFeature?.let { f ->
        ProjectEditDialog(
            feature = f,
            models = models,
            providerNames = providerNames,
            initial = groups.find { it.featureCode == f.code } ?: AiProjectConfig(featureCode = f.code),
            onDismiss = { editingFeature = null },
            onSave = { cfg ->
                val next = groups.map { if (it.featureCode == f.code) cfg else it }
                vm.saveAiProjectGroups(next)
                editingFeature = null
            }
        )
    }
}

/** 模型展示文案：未选择 / 已失效 / 模型名 · 提供商 */
private fun modelLabel(id: String, models: List<AiModelEntry>, providerNames: Map<String, String>): String {
    if (id.isBlank()) return "（未选择）"
    val m = models.find { it.id == id } ?: return "（已失效，请重新选择）"
    val pn = providerNames[m.providerId].orEmpty()
    return m.modelName + if (pn.isNotBlank()) " · $pn" else ""
}

private data class ProjectPickerTarget(val isDefault: Boolean, val fallbackIndex: Int)

@Composable
private fun ProjectEditDialog(
    feature: AiFeature,
    models: List<AiModelEntry>,
    providerNames: Map<String, String>,
    initial: AiProjectConfig,
    onDismiss: () -> Unit,
    onSave: (AiProjectConfig) -> Unit
) {
    var defaultId by remember(initial) { mutableStateOf(initial.defaultModelId) }
    var fallbacks by remember(initial) { mutableStateOf(initial.fallbackModelIds.toMutableList()) }
    var picker by remember { mutableStateOf<ProjectPickerTarget?>(null) }

    fun swapFallback(from: Int, to: Int) {
        if (from !in fallbacks.indices || to !in fallbacks.indices) return
        fallbacks = fallbacks.toMutableList().also {
            val tmp = it[from]
            it[from] = it[to]
            it[to] = tmp
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑 · ${feature.label}") },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("默认生效模型", style = MaterialTheme.typography.labelMedium)
                ThemeOutlinedButton(
                    onClick = { picker = ProjectPickerTarget(true, -1) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(modelLabel(defaultId, models, providerNames)) }

                Text("兜底模型（默认失败后按顺序尝试）", style = MaterialTheme.typography.labelMedium)
                fallbacks.forEachIndexed { i, id ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}.", style = MaterialTheme.typography.bodySmall)
                        Text(
                            modelLabel(id, models, providerNames),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 6.dp)
                                .clickable { picker = ProjectPickerTarget(false, i) }
                        )
                        TextButton(onClick = { swapFallback(i, i - 1) }, enabled = i > 0) { Text("↑") }
                        TextButton(
                            onClick = { swapFallback(i, i + 1) },
                            enabled = i < fallbacks.size - 1
                        ) { Text("↓") }
                        TextButton(onClick = {
                            fallbacks = fallbacks.toMutableList().also { it.removeAt(i) }
                        }) { Text("删除") }
                    }
                }
                ThemeOutlinedButton(
                    onClick = {
                        fallbacks = (fallbacks + "").toMutableList()
                        picker = ProjectPickerTarget(false, fallbacks.size - 1)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("添加兜底模型") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    AiProjectConfig(
                        featureCode = feature.code,
                        defaultModelId = defaultId,
                        fallbackModelIds = fallbacks
                            .filter { it.isNotBlank() && it != defaultId }
                            .distinct()
                    )
                )
            }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )

    picker?.let { target ->
        val exclude = buildSet {
            if (target.isDefault) {
                fallbacks.forEach { if (it.isNotBlank()) add(it) }
            } else {
                if (defaultId.isNotBlank()) add(defaultId)
                fallbacks.forEachIndexed { i, id ->
                    if (i != target.fallbackIndex && id.isNotBlank()) add(id)
                }
            }
        }
        val currentId = if (target.isDefault) defaultId else fallbacks.getOrNull(target.fallbackIndex).orEmpty()
        val options = models.filter { it.id !in exclude }
        AlertDialog(
            onDismissRequest = { picker = null },
            title = { Text(if (target.isDefault) "选择默认生效模型" else "选择兜底模型") },
            text = {
                if (options.isEmpty()) {
                    Text(
                        if (models.isEmpty()) {
                            "模型组为空，请先在「模型组」里拉取模型"
                        } else {
                            "没有可选的模型（其余模型已被选为默认/兜底）"
                        }
                    )
                } else {
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                        options.forEach { m ->
                            val pn = providerNames[m.providerId].orEmpty()
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (target.isDefault) {
                                            defaultId = m.id
                                        } else if (target.fallbackIndex >= 0) {
                                            fallbacks = fallbacks.toMutableList().also {
                                                it[target.fallbackIndex] = m.id
                                            }
                                        }
                                        picker = null
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = m.id == currentId, onClick = null)
                                Column(Modifier.padding(start = 8.dp)) {
                                    Text(m.modelName, style = MaterialTheme.typography.bodyMedium)
                                    if (pn.isNotBlank()) {
                                        Text(
                                            pn,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { picker = null }) { Text("关闭") }
            }
        )
    }
}
