package com.kers.killove.jhsy.ui.screens

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kers.killove.jhsy.ui.LocalUiTextColor
import com.kers.killove.jhsy.ui.MainViewModel
import com.kers.killove.jhsy.util.WallpaperTag
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(vm: MainViewModel, onBack: (() -> Unit)? = null) {
    var confirmAction by remember { mutableStateOf<String?>(null) }

    val recent by vm.recent.collectAsState()
    val settings by vm.settings.collectAsState()
    val fmt = rememberDateFormat()
    val textColor = LocalUiTextColor.current
    var previewPath by remember { mutableStateOf<String?>(null) }
    var historyZh by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(recent, settings.translateProvider, settings.translateApiKey) {
        val words = recent.map { it.keyword }.filter { it.isNotBlank() }.distinct()
        historyZh = if (words.isEmpty()) emptyMap() else vm.translateKeywords(words)
    }

    // —— 筛选：来源 / 类别 / 纯度，三者互锁 ——
    // 可选值都从现有记录里取，出现过的才列；来源变了以后，
    // 类别只列这种来源真出过的类别，纯度再按「来源+类别」收一次。
    var sourceFilter by remember { mutableStateOf<String?>(null) }
    var categoryFilter by remember { mutableStateOf<String?>(null) }
    var purityFilter by remember { mutableStateOf<String?>(null) }

    val allSources = remember(recent) {
        recent.map { it.source.trim().lowercase().ifEmpty { "unknown" } }.distinct().sorted()
    }
    val allCategories = remember(recent) {
        recent.map { historyCategoryLabel(it.category) }.distinct().sorted()
    }
    val allPurities = remember(recent) {
        recent.map { it.purity.trim().lowercase().ifEmpty { "unknown" } }.distinct().sorted()
    }

    val sourceScope = remember(recent, sourceFilter) {
        recent.filter {
            sourceFilter == null || it.source.trim().lowercase().ifEmpty { "unknown" } == sourceFilter
        }
    }
    val enabledCategories = remember(sourceScope) {
        sourceScope.map { historyCategoryLabel(it.category) }.toSet()
    }
    val categoryScope = remember(sourceScope, categoryFilter) {
        sourceScope.filter { categoryFilter == null || historyCategoryLabel(it.category) == categoryFilter }
    }
    val enabledPurities = remember(categoryScope) {
        categoryScope.map { it.purity.trim().lowercase().ifEmpty { "unknown" } }.toSet()
    }
    val visible = remember(categoryScope, purityFilter) {
        categoryScope.filter {
            purityFilter == null || it.purity.trim().lowercase().ifEmpty { "unknown" } == purityFilter
        }
    }

    // 换了来源/类别，原来选的类别/纯度若不再成立，退回「全部」
    LaunchedEffect(sourceFilter) {
        val chosen = categoryFilter
        if (chosen != null && chosen !in enabledCategories) categoryFilter = null
    }
    LaunchedEffect(sourceFilter, categoryFilter) {
        val chosen = purityFilter
        if (chosen != null && chosen !in enabledPurities) purityFilter = null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("最近记录", style = MaterialTheme.typography.headlineSmall, color = textColor)
            if (onBack != null) {
                TextButton(onClick = onBack) { Text("返回", color = textColor) }
            }
        }
        val exportLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("text/csv")
        ) { uri ->
            if (uri != null) vm.exportHistoryToUri(uri)
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ThemeOutlinedButton(onClick = {
                exportLauncher.launch("jhsy_history_${System.currentTimeMillis()}.csv")
            }) {
                Text("导出记录")
            }
            ThemeOutlinedButton(onClick = { confirmAction = "logs" }) {
                Text("清空记录")
            }
            ThemeOutlinedButton(onClick = { confirmAction = "cache" }) {
                Text("清空缓存")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HistoryFilterBox(
                label = "来源",
                selected = sourceFilter,
                options = allSources,
                textOf = { it?.let(::historySourceLabel) ?: "全部" },
                modifier = Modifier.weight(1f)
            ) { sourceFilter = it }
            HistoryFilterBox(
                label = "类别",
                selected = categoryFilter,
                options = allCategories,
                textOf = { it ?: "全部" },
                enabledOf = { it in enabledCategories },
                modifier = Modifier.weight(1f)
            ) { categoryFilter = it }
            HistoryFilterBox(
                label = "纯度",
                selected = purityFilter,
                options = allPurities,
                textOf = { it?.let(::historyPurityLabel) ?: "全部" },
                enabledOf = { it in enabledPurities },
                modifier = Modifier.weight(1f)
            ) { purityFilter = it }
        }
        if (recent.isNotEmpty()) {
            val filtering = sourceFilter != null || categoryFilter != null || purityFilter != null
            Text(
                if (filtering) "筛选出 ${visible.size} 条 · 共 ${recent.size} 条"
                else "共 ${recent.size} 条",
                style = MaterialTheme.typography.bodySmall,
                color = textColor.copy(alpha = 0.7f),
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        if (recent.isEmpty()) {
            Text(
                "暂无记录，点击首页「立即更换」试一次",
                modifier = Modifier.padding(top = 24.dp),
                color = textColor.copy(alpha = 0.7f)
            )
        } else if (visible.isEmpty()) {
            Text(
                "没有符合筛选条件的记录",
                modifier = Modifier.padding(top = 24.dp),
                color = textColor.copy(alpha = 0.7f)
            )
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 12.dp)
            ) {
                items(visible, key = { it.id + it.setAt }) { item ->
                    val cacheExists = remember(item.path) {
                        item.path.isNotBlank() && File(item.path).isFile
                    }
                    GlassCard {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("ID: ${item.id}", style = MaterialTheme.typography.titleSmall, color = textColor)
                            Text(
                                "来源: ${item.source.ifBlank { "—" }} · 类别: ${item.category} · 纯度: ${item.purity}",
                                color = textColor
                            )
                            if (item.tag.isNotBlank()) {
                                Text("标签: ${item.tag}", color = textColor)
                            }

                            val res = if (item.width > 0 && item.height > 0) {
                                "${item.width}×${item.height}"
                            } else "分辨率未知"
                            val ratioStr = if (item.width > 0 && item.height > 0) {
                                val r = item.width.toDouble() / item.height.toDouble()
                                " · 宽高比 ${"%.3f".format(r)}"
                            } else ""
                            Text("分辨率: $res$ratioStr · 大小: ${formatFileSize(item.fileSize)}", color = textColor)
                            val triggerLabel = com.kers.killove.jhsy.domain.TriggerType.fromCode(item.triggerType).label
                            Text(
                                "触发: $triggerLabel · ${fmt.format(Date(item.setAt))}",
                                style = MaterialTheme.typography.bodySmall,
                                color = textColor.copy(alpha = 0.75f)
                            )
                            if (cacheExists) {
                                ThemeOutlinedButton(
                                    onClick = { previewPath = item.path },
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                                ) {
                                    Text("查看壁纸")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    previewPath?.let { path ->
        WallpaperPreviewDialog(
            path = path,
            onDismiss = { previewPath = null },
            onSave = { done ->
                vm.saveWallpaperToGallery(path, onDone = done)
            }
        )
    }

    if (confirmAction != null) {
        val isLogs = confirmAction == "logs"
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text(if (isLogs) "清空更换记录？" else "清空壁纸缓存？") },
            text = {
                Text(
                    if (isLogs) "将删除全部更换历史，此操作不可撤销。"
                    else "将删除已下载的壁纸缓存文件，此操作不可撤销。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (isLogs) vm.clearLogs() else vm.clearWallpaperCache()
                    confirmAction = null
                }) { Text("确认清空") }
            },
            dismissButton = {
                TextButton(onClick = { confirmAction = null }) { Text("取消") }
            }
        )
    }

}

@Composable
private fun WallpaperPreviewDialog(
    path: String,
    onDismiss: () -> Unit,
    onSave: (onDone: (Boolean, String) -> Unit) -> Unit
) {
    val context = LocalContext.current
    var saving by remember { mutableStateOf(false) }
    var savedOk by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }

    val bitmap = remember(path) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var sample = 1
            val maxSide = 2048
            val w = bounds.outWidth.coerceAtLeast(1)
            val h = bounds.outHeight.coerceAtLeast(1)
            while (w / sample > maxSide || h / sample > maxSide) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(path, opts)?.asImageBitmap()
        }.getOrNull()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.92f))
                .padding(16.dp)
        ) {
            Text(
                "壁纸预览",
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = "壁纸预览",
                        modifier = Modifier.fillMaxSize().padding(4.dp),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Text("无法加载图片\n$path", color = Color.White.copy(alpha = 0.8f))
                }
            }
            feedback?.let { msg ->
                Text(
                    msg,
                    color = if (savedOk) Color(0xFF81C784) else Color(0xFFE57373),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 4.dp)
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ThemeOutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) { Text("返回") }
                Button(
                    onClick = {
                        if (saving || savedOk) return@Button
                        saving = true
                        feedback = "正在保存…"
                        onSave { ok, msg ->
                            saving = false
                            savedOk = ok
                            feedback = msg
                            Toast.makeText(
                                context,
                                if (ok) "已保存到相册" else msg,
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = bitmap != null && !saving && !savedOk
                ) {
                    Text(
                        when {
                            saving -> "保存中…"
                            savedOk -> "已保存"
                            else -> "保存到相册"
                        }
                    )
                }
            }
            Text(
                File(path).name,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.5f),
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

/**
 * 一个筛选框：标题 + 当前值，点开是下拉项。
 * 不能选的项照样列出来、灰着不能点 —— 互锁就靠 enabledOf。
 */
@Composable
private fun <T> HistoryFilterBox(
    label: String,
    selected: T?,
    options: List<T>,
    textOf: (T?) -> String,
    modifier: Modifier = Modifier,
    enabledOf: (T) -> Boolean = { true },
    onSelect: (T?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val textColor = LocalUiTextColor.current
    Box(modifier) {
        ThemeOutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "$label: ${textOf(selected)}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("全部", color = textColor) },
                onClick = {
                    onSelect(null)
                    expanded = false
                }
            )
            options.forEach { option ->
                val enabled = enabledOf(option)
                DropdownMenuItem(
                    text = {
                        Text(
                            text = textOf(option),
                            color = if (enabled) textColor else textColor.copy(alpha = 0.35f)
                        )
                    },
                    enabled = enabled,
                    onClick = {
                        onSelect(option)
                        expanded = false
                    }
                )
            }
        }
    }
}

private fun historySourceLabel(key: String): String = when (key) {
    "wallhaven" -> "Wallhaven"
    "fallback_api" -> "兜底接口"
    "local" -> "本地"
    "unknown" -> "未知"
    else -> key
}

private fun historyCategoryLabel(raw: String): String =
    if (raw.isBlank()) "未知" else WallpaperTag.categoryLabel(raw)

private fun historyPurityLabel(key: String): String = when (key) {
    "sfw", "100" -> "保守级"
    "sketchy", "010" -> "模糊级"
    "nsfw", "001" -> "限制级"
    "fallback" -> "兜底"
    "local" -> "本地"
    "unknown" -> "未知"
    else -> key
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "未知"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    return when {
        mb >= 1 -> String.format(Locale.getDefault(), "%.2f MB", mb)
        kb >= 1 -> String.format(Locale.getDefault(), "%.1f KB", kb)
        else -> "$bytes B"
    }
}

@Composable
private fun rememberDateFormat(): SimpleDateFormat =
    androidx.compose.runtime.remember {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    }
