package com.kers.killove.jhsy.util

import java.io.File

/**
 * 壁纸中文标签：格式 `[分类-翻译标签]`，如 `[动漫-角色扮演]`。
 * 文件命名与通知/更换记录共用。
 */
object WallpaperTag {

    fun categoryLabel(category: String): String = when (category.trim().lowercase()) {
        "dm", "anime", "010" -> "动漫"
        "zr", "people", "001" -> "真人"
        "general", "100" -> "唯美"
        "local" -> "本地"
        "fallback", "net_fb" -> "兜底"
        else -> "壁纸"
    }

    fun sanitize(raw: String): String =
        raw.replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t ]+"), "_")
            .trim('_')
            .take(48)
            .ifBlank { "壁纸" }

    fun build(category: String, zhKeyword: String?): String {
        val zh = zhKeyword?.trim().orEmpty().ifBlank { "未知" }
        return "[${categoryLabel(category)}-$zh]"
    }

    /** 缓存文件名：标签_唯一id_target.jpg */
    fun fileName(tag: String, uniqueId: String, targetSuffix: String): String {
        val id = uniqueId.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(40).ifBlank { "img" }
        return "${sanitize(tag)}_${id}_$targetSuffix.jpg"
    }

    fun tagFile(dir: File, tag: String, uniqueId: String, targetSuffix: String): File =
        File(dir, fileName(tag, uniqueId, targetSuffix))
}
