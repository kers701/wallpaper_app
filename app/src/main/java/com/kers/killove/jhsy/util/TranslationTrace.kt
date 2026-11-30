package com.kers.killove.jhsy.util

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 最近一次关键词翻译的统计（普通翻译 / 模型翻译 / 未译数量）。
 * 文件存储、跨进程可读，用于设置页与「检测与修复」展示「为什么没翻译」。
 */
object TranslationTrace {

    data class Snapshot(
        val at: Long = 0L,
        val total: Int = 0,
        val ordinary: Int = 0,
        val model: Int = 0,
        val mode: String = ""
    ) {
        val missing: Int get() = (total - ordinary - model).coerceAtLeast(0)
    }

    private var dir: File? = null

    fun init(context: Context) {
        if (dir == null) dir = File(context.applicationContext.filesDir, "translate_trace")
    }

    private fun file(): File? {
        val d = dir ?: return null
        runCatching { d.mkdirs() }
        return File(d, "last.json")
    }

    fun record(total: Int, ordinary: Int, model: Int, mode: String) {
        val f = file() ?: return
        runCatching {
            val o = JSONObject()
                .put("at", System.currentTimeMillis())
                .put("total", total)
                .put("ordinary", ordinary)
                .put("model", model)
                .put("mode", mode)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(o.toString())
            if (f.exists()) f.delete()
            if (!tmp.renameTo(f)) {
                f.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }

    fun load(): Snapshot? {
        val f = file() ?: return null
        if (!f.isFile || f.length() == 0L) return null
        return runCatching {
            val o = JSONObject(f.readText())
            Snapshot(
                at = o.optLong("at", 0L),
                total = o.optInt("total", 0),
                ordinary = o.optInt("ordinary", 0),
                model = o.optInt("model", 0),
                mode = o.optString("mode", "")
            )
        }.getOrNull()
    }

    /** 一行摘要，如：最近翻译：共 120 词 · 普通 108 · 模型 10 · 未译 2（双通道，17:20） */
    fun summary(): String {
        val s = load() ?: return "最近翻译：暂无记录"
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        val time = if (s.at > 0L) fmt.format(Date(s.at)) else "-"
        return "最近翻译：共 ${s.total} 词 · 普通 ${s.ordinary} · 模型 ${s.model} · 未译 ${s.missing}（${s.mode}，$time）"
    }
}
