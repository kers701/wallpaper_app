package com.kers.killove.jhsy.util

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 双通道翻译的「每日模型翻译词条」额度。
 * 用文件记录当天已翻译词条数：跨进程（主进程 / :svc）可见，按日期自动清零。
 */
object TranslationQuota {

    private var dir: File? = null

    fun init(context: Context) {
        if (dir == null) {
            dir = File(context.applicationContext.filesDir, "translate_quota")
        }
    }

    private fun today(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun file(): File? {
        val d = dir ?: return null
        runCatching { d.mkdirs() }
        return File(d, "model_daily.json")
    }

    private fun read(): Pair<String, Int> {
        val f = file() ?: return today() to 0
        val obj = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return today() to 0
        val date = obj.optString("date", "")
        if (date != today()) return today() to 0
        return date to obj.optInt("used", 0).coerceAtLeast(0)
    }

    private fun write(date: String, used: Int) {
        val f = file() ?: return
        runCatching {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(JSONObject().put("date", date).put("used", used).toString())
            if (f.exists()) f.delete()
            if (!tmp.renameTo(f)) {
                f.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }

    /** 今日已用词条数 */
    fun usedToday(): Int = read().second

    /** 剩余可用词条数；limit<=0 表示不限额，返回 Int.MAX_VALUE */
    fun remaining(limit: Int): Int =
        if (limit <= 0) Int.MAX_VALUE else (limit - usedToday()).coerceAtLeast(0)

    fun hasRemaining(limit: Int): Boolean = limit <= 0 || usedToday() < limit

    /** 记录本次实际由模型翻译成功的词条数 */
    fun consume(count: Int) {
        if (count <= 0) return
        val (date, used) = read()
        write(today(), if (date == today()) used + count else count)
    }

    /** 清零今天已用词条数（额度统计异常时可手动重置） */
    fun reset() {
        write(today(), 0)
    }
}
