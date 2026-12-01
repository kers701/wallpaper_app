package com.kers.killove.jhsy.util

import android.content.Context
import com.kers.killove.jhsy.domain.AppSettings
import org.json.JSONObject
import java.io.File
import kotlin.random.Random

/**
 * 跃升模式：复刻 wallpaperc 的 5 种关键词选取逻辑，按 1→2→3→4→5→1 顺序轮换。
 * 1 单关键词（孤芳自赏）
 * 2 双关键词（爱恨交织）
 * 3 原子重组（超限血继）
 * 4 杀伐模式（血火审判）    hero -villain
 * 5 征服模式（王者加冕）    king +vassal
 *
 * 词库（每轮覆盖，不累积）：
 * - 开自然法则：跃迁关键词·自然法则（最终列表，即桥接文件里的 keywords，已包含自然法则替换结果）
 * - 开跃迁未开自然法则：跃迁关键词
 * - 未开跃迁：本地关键词
 * n > 3 才五态轮换；n ≤ 3 强制单关键词（且不消耗轮换档位，下次词库变多会接着转）。
 */
object LeapKeywordSelector {

    data class Selection(
        val query: String,
        val zhTag: String,
        val mode: Int,
        val modeName: String,
        val poolSize: Int
    )

    private val modeNames = mapOf(
        1 to "单关键词·孤芳自赏",
        2 to "双关键词·爱恨交织",
        3 to "原子重组·超限血继",
        4 to "杀伐模式·血火审判",
        5 to "征服模式·王者加冕"
    )

    fun modeName(mode: Int): String = modeNames[mode] ?: "单关键词·孤芳自赏"

    private fun flagFile(context: Context) = File(context.filesDir, "leap_mode_enabled")
    private fun stateFile(context: Context) = File(context.filesDir, "leap_state.json")

    /** 供设置页立即生效（避免跨进程 DataStore 缓存导致换图进程读不到开关） */
    fun setEnabled(context: Context, enabled: Boolean) {
        runCatching { flagFile(context).writeText(if (enabled) "1" else "0") }
    }

    fun isEnabled(context: Context, settings: AppSettings): Boolean {
        val flag = runCatching { flagFile(context).readText().trim() }.getOrNull()
        return when (flag) {
            "1" -> true
            "0" -> false
            else -> settings.leapModeEnabled
        }
    }

    // ── 轮换状态（lastMode 只在实际轮换时推进） ──

    private fun readState(context: Context): JSONObject =
        runCatching { JSONObject(stateFile(context).readText()) }.getOrDefault(JSONObject())

    private fun writeState(context: Context, o: JSONObject) {
        runCatching {
            val f = stateFile(context)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(o.toString())
            if (f.exists()) f.delete()
            if (!tmp.renameTo(f)) {
                f.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }

    private fun lastMode(context: Context): Int =
        readState(context).optInt("lastMode", 0).coerceIn(0, 5)

    private fun recordSelection(context: Context, sel: Selection, rotated: Boolean) {
        val o = readState(context)
        o.put("lastMode", if (rotated) sel.mode else lastMode(context))
        o.put("lastAt", System.currentTimeMillis())
        o.put("lastPool", sel.poolSize)
        o.put("lastModeName", sel.modeName)
        o.put("lastQuery", sel.query)
        o.put("lastTag", sel.zhTag)
        writeState(context, o)
    }

    /** 词库来源与内容（与「造化前尘 & 浮生一梦」页面一致） */
    fun resolvePool(context: Context, settings: AppSettings): Pair<String, List<String>> {
        val bridge = runCatching { ProcessBridgePrefs.readJumpKeywords(context) }.getOrNull()
        val jump = bridge?.keywords?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct().orEmpty()
            .ifEmpty {
                settings.jumpKeywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            }
        return when {
            settings.jumpModeEnabled && settings.naturalLawEnabled && jump.isNotEmpty() ->
                "跃迁关键词·自然法则" to jump
            settings.jumpModeEnabled && jump.isNotEmpty() ->
                "跃迁关键词" to jump
            else -> {
                val local = settings.keywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                "本地关键词" to local
            }
        }
    }

    fun diagnosticText(context: Context, settings: AppSettings): String {
        val (source, pool) = resolvePool(context, settings)
        val enabled = isEnabled(context, settings)
        val st = readState(context)
        val lastMode = st.optInt("lastMode", 0).coerceIn(0, 5)
        val nextMode = if (lastMode in 1..5) (lastMode % 5) + 1 else 1
        val sb = StringBuilder()
        sb.append("开关：").append(if (enabled) "开" else "关")
        sb.append(" · 词库来源：").append(source)
        sb.append(" · 词库 ").append(pool.size).append(" 个")
        sb.append(if (pool.size > 3) "（>3 → 五态轮换）" else "（≤3 → 单关键词）")
        val lastAt = st.optLong("lastAt", 0L)
        if (lastAt > 0L) {
            sb.append("\n上次：").append(st.optString("lastModeName", "—"))
            sb.append(" · 词库 ").append(st.optInt("lastPool", 0)).append(" 个")
            val q = st.optString("lastQuery", "")
            if (q.isNotBlank()) sb.append(" · 查询 ").append(q)
        }
        sb.append("\n下次轮换：").append(modeName(nextMode)).append("（" ).append(nextMode).append("/5）")
        return sb.toString()
    }

    fun select(context: Context, settings: AppSettings): Selection? {
        val (_, pool) = resolvePool(context, settings)
        val list = pool
        if (list.isEmpty()) return null

        val zhMap = KeywordZhCacheStore.load(context).map
        fun zhOf(word: String): String = zhMap[word]?.trim().takeUnless { it.isNullOrBlank() } ?: word
        fun quote(word: String): String = if (word.contains(' ')) "\"$word\"" else word

        val canRotate = list.size > 3
        val last = lastMode(context)
        val mode = if (canRotate) {
            if (last in 1..5) (last % 5) + 1 else 1
        } else 1

        fun pickTwo(): Pair<String, String> {
            val i1 = Random.nextInt(list.size)
            var i2 = Random.nextInt(list.size)
            while (list.size > 1 && i2 == i1) i2 = Random.nextInt(list.size)
            return list[i1] to list[i2]
        }

        val sel: Selection = if (!canRotate) {
            if (list.size == 1) {
                val w = list[0]
                Selection(quote(w), zhOf(w), 1, "单关键词（词库≤3）", list.size)
            } else {
                val w = list[Random.nextInt(list.size)]
                Selection(quote(w), zhOf(w), 1, "单关键词（词库≤3）", list.size)
            }
        } else when (mode) {
            1 -> {
                val w = list[Random.nextInt(list.size)]
                Selection(quote(w), zhOf(w), 1, modeName(1), list.size)
            }
            2 -> {
                var (a, b) = pickTwo()
                if (Random.nextBoolean()) { val t = a; a = b; b = t }
                Selection("${quote(a)} ${quote(b)}", "${zhOf(a)}＆${zhOf(b)}", 2, modeName(2), list.size)
            }
            3 -> {
                val (w1, w2) = pickTwo()
                val atoms = (atoms(w1) + atoms(w2)).filter { it.isNotEmpty() }
                if (atoms.isEmpty()) {
                    Selection(quote(w1), zhOf(w1), 3, modeName(3), list.size)
                } else {
                    val count = if (atoms.size < 4) 2 else 3
                    val picked = atoms.shuffled().take(count)
                    Selection("\"${picked.joinToString(" ")}\"", "${zhOf(w1)}％${zhOf(w2)}", 3, modeName(3), list.size)
                }
            }
            4 -> {
                val (hero, villain) = pickTwo()
                Selection("${quote(hero)} -${quote(villain)}", "${zhOf(hero)}！${zhOf(villain)}", 4, modeName(4), list.size)
            }
            else -> {
                val (king, vassal) = pickTwo()
                Selection("${quote(king)} +${quote(vassal)}", "${zhOf(king)}＾${zhOf(vassal)}", 5, modeName(5), list.size)
            }
        }
        recordSelection(context, sel, rotated = canRotate)
        return sel
    }

    private fun atoms(word: String): List<String> =
        word.replace(Regex("[()（）:：,，、/·・\\-_]"), " ")
            .split(Regex("\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
}
