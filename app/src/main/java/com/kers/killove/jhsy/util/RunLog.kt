package com.kers.killove.jhsy.util

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 运行日志：写入 filesDir/run.log。
 * 学习 wallpaperc 的日志颗粒度：关闭 / 错误 / 警告 / 信息 / 调试，一行格式：
 * `yyyy-MM-dd HH:mm:ss | [信息] 内容`
 */
object RunLog {

    private const val PREFS = "jhsy_meta"
    private const val KEY_DEV = "developer_mode"
    private const val KEY_LOG_ON = "run_log_enabled"
    private const val KEY_LOG_LEVEL = "run_log_level"
    private const val KEY_LOG_MAX_LINES = "run_log_max_lines"
    private const val DEFAULT_MAX_LINES = 2000
    private const val MIN_MAX_LINES = 100
    private const val MAX_MAX_LINES = 20000
    /** 相同内容日志的去重窗口：窗口内只输出一次，避免刷屏 */
    private const val DEDUP_WINDOW_MS = 5 * 60 * 1000L

    /** 日志等级（数字越大越详细） */
    enum class Level(val code: Int, val label: String, val tag: String) {
        Off(0, "关闭", ""),
        Error(1, "错误", "错误"),
        Warning(2, "警告", "警告"),
        Info(3, "信息", "信息"),
        Debug(4, "调试", "调试");

        companion object {
            fun fromCode(code: Int): Level = entries.find { it.code == code } ?: Info
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isDeveloperMode(context: Context): Boolean = prefs(context).getBoolean(KEY_DEV, false)

    fun setDeveloperMode(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_DEV, on).apply()
        if (on) {
            setLogEnabled(context, true)
            if (level(context).code < Level.Info.code) setLevel(context, Level.Info)
        } else {
            setLogEnabled(context, false)
        }
        i(context, "developer_mode=${if (on) "ON" else "OFF"}")
    }

    // ── 开关 / 等级 ──

    fun isLogEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_LOG_ON, false)

    fun setLogEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_LOG_ON, on).apply()
        // 直接写一行，不经等级/开关过滤（刚打开/关闭时也要留痕）
        appendRaw(context, "run_log=${if (on) "ON" else "OFF"}")
    }

    fun level(context: Context): Level = Level.fromCode(prefs(context).getInt(KEY_LOG_LEVEL, Level.Info.code))

    fun setLevel(context: Context, level: Level) {
        prefs(context).edit().putInt(KEY_LOG_LEVEL, level.code).apply()
        // 改变等级即清空旧日志，按新等级重新生成，避免旧级别内容混在显示页里
        runCatching { logFile(context).writeText("", Charsets.UTF_8) }
        if (level == Level.Off) {
            appendRaw(context, "log_level=OFF（已清空旧日志）")
        } else {
            appendRaw(context, "log_level=${level.tag}（已清空旧日志，按新等级重新生成）")
        }
    }

    /** 日志最大保留行数（100–20000，默认 2000） */
    fun maxLines(context: Context): Int =
        prefs(context).getInt(KEY_LOG_MAX_LINES, DEFAULT_MAX_LINES)
            .coerceIn(MIN_MAX_LINES, MAX_MAX_LINES)

    fun setMaxLines(context: Context, lines: Int) {
        val v = lines.coerceIn(MIN_MAX_LINES, MAX_MAX_LINES)
        prefs(context).edit().putInt(KEY_LOG_MAX_LINES, v).apply()
        trimToMaxLines(context, v)
        appendRaw(context, "[信息] 最大保留行数=$v")
    }

    fun logFile(context: Context): File =
        File(context.applicationContext.filesDir, "run.log")

    // ── 写入 ──

    fun e(context: Context, message: String) = log(context, Level.Error, message)
    fun w(context: Context, message: String) = log(context, Level.Warning, message)
    fun i(context: Context, message: String) = log(context, Level.Info, message)
    fun d(context: Context, message: String) = log(context, Level.Debug, message)

    /** 相同日志去重：内容 → (本窗口首次出现时间, 已抑制次数)，最多记 500 条 */
    private val seen = HashMap<String, Pair<Long, Int>>()

    private fun log(context: Context, lvl: Level, message: String) {
        if (lvl == Level.Off) return
        if (!isLogEnabled(context)) return
        val configured = level(context)
        if (configured == Level.Off) return
        if (configured.code < lvl.code) return
        val now = System.currentTimeMillis()
        val key = "${lvl.code}|$message"
        val rec = seen[key]
        if (rec != null && now - rec.first < DEDUP_WINDOW_MS) {
            // 相同日志在窗口内重复：不再输出，只累计抑制次数
            seen[key] = rec.first to (rec.second + 1)
            return
        }
        val suppressed = rec?.second ?: 0
        seen[key] = now to 0
        if (seen.size > 500) {
            val it = seen.entries.iterator()
            if (it.hasNext()) {
                it.next()
                it.remove()
            }
        }
        val suffix = if (suppressed > 0) "（此前相同日志已抑制 ${suppressed} 次）" else ""
        appendRaw(context, "[${lvl.tag}] $message$suffix")
    }

    private fun appendRaw(context: Context, message: String) {
        try {
            val f = logFile(context)
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
            val line = "$ts | $message\n"
            f.appendText(line, Charsets.UTF_8)
            // 超过「最大保留行数」的估算体积时按行裁剪，只保留尾部
            val maxLines = maxLines(context)
            if (f.length() > maxLines * 160L) {
                trimToMaxLines(context, maxLines)
            }
        } catch (_: Exception) {
        }
    }

    private fun trimToMaxLines(context: Context, maxLines: Int) {
        try {
            val f = logFile(context)
            if (!f.isFile) return
            val lines = f.readLines(Charsets.UTF_8)
            if (lines.size <= maxLines) return
            val keep = lines.takeLast(maxLines)
            f.writeText(("…(trimmed, keep last $maxLines lines)…\n" + keep.joinToString("\n") + "\n"), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    fun clear(context: Context) {
        try {
            logFile(context).writeText("", Charsets.UTF_8)
            appendRaw(context, "[信息] 日志已清空")
        } catch (_: Exception) {
        }
    }

    /** 读取日志尾部若干行（查看日志页面用） */
    fun tailLines(context: Context, maxLines: Int = 2000): List<String> {
        return try {
            val f = logFile(context)
            if (!f.isFile) return emptyList()
            val lines = f.readLines(Charsets.UTF_8)
            val cap = maxLines.coerceIn(1, 20000)
            if (lines.size <= cap) lines else lines.takeLast(cap)
        } catch (_: Exception) {
            emptyList()
        }
    }
}
