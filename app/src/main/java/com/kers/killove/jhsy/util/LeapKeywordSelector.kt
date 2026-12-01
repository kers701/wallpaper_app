package com.kers.killove.jhsy.util

import android.content.Context
import com.kers.killove.jhsy.domain.AppSettings
import java.io.File
import kotlin.random.Random

/**
 * 跃升模式：复刻 wallpaperc 的 5 种关键词选取逻辑，按 1→2→3→4→5→1 顺序轮换。
 * 1 单关键词（孤芳自赏）
 * 2 双关键词（爱恨交织）
 * 3 原子重组（超限血继）
 * 4 杀伐模式（血火审判）    hero -villain
 * 5 征服模式（王者加冕）    king +vassal
 * 不修改跃迁/湮灭/虚妄关键词列表本身，只决定本次搜索词与中文标签。
 */
object LeapKeywordSelector {

    data class Selection(
        val query: String,
        val zhTag: String,
        val mode: Int,
        val modeName: String
    )

    private fun stateFile(context: Context) = File(context.filesDir, "leap_mode_state")

    private fun readMode(context: Context): Int =
        runCatching { stateFile(context).readText().trim().toInt() }.getOrDefault(0)

    private fun writeMode(context: Context, mode: Int) {
        runCatching { stateFile(context).writeText(mode.toString()) }
    }

    private fun poolFile(context: Context) = File(context.filesDir, "leap_pool.json")

    private fun loadPool(context: Context): List<String> = runCatching {
        val f = poolFile(context)
        if (!f.isFile) return emptyList()
        val arr = org.json.JSONArray(f.readText())
        buildList {
            for (i in 0 until arr.length()) {
                val w = arr.optString(i, "").trim()
                if (w.isNotEmpty()) add(w)
            }
        }
    }.getOrDefault(emptyList())

    private fun savePool(context: Context, pool: List<String>) {
        runCatching {
            poolFile(context).writeText(org.json.JSONArray(pool).toString())
        }
    }

    private fun flagFile(context: Context) = File(context.filesDir, "leap_mode_enabled")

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

    /** 下载成功后把壁纸标签/关键词补进词库（对应 wallpaperc 的关键词提取/升级） */
    fun addWords(context: Context, words: List<String>) {
        val add = words.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (add.isEmpty()) return
        runCatching {
            val pool = loadPool(context).toMutableList()
            var changed = false
            add.forEach { w -> if (!pool.contains(w)) { pool.add(w); changed = true } }
            while (pool.size > 500) pool.removeAt(0)
            if (changed) savePool(context, pool)
        }
    }

    fun select(context: Context, settings: AppSettings): Selection? {
        // 词库：跃迁 + 自然法则保留/推荐 + 本地关键词，并跨周期累积
        // （对应 wallpaperc 的 .Cores/Keywords/keywords 词库：下载标签也会不断补充进来）
        val incoming = (
            settings.jumpKeywords +
                settings.naturalLawRetainedKeywords +
                settings.naturalLawRecommendedKeywords +
                settings.activeKeywords()
            )
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val pool = loadPool(context).toMutableList()
        var added = false
        incoming.forEach { w ->
            if (!pool.contains(w)) {
                pool.add(w)
                added = true
            }
        }
        while (pool.size > 500) pool.removeAt(0)
        if (added || pool.isNotEmpty()) savePool(context, pool)
        val list = pool.ifEmpty { incoming }
        if (list.isEmpty()) return null

        val zhMap = KeywordZhCacheStore.load(context).map
        fun zhOf(word: String): String = zhMap[word]?.trim().takeUnless { it.isNullOrBlank() } ?: word
        fun quote(word: String): String = if (word.contains(' ')) "\"$word\"" else word

        val want = (readMode(context) % 5) + 1
        val mode = if (list.size < 3) 1 else want
        writeMode(context, mode)

        fun pickTwo(): Pair<String, String> {
            val i1 = Random.nextInt(list.size)
            var i2 = Random.nextInt(list.size)
            while (list.size > 1 && i2 == i1) i2 = Random.nextInt(list.size)
            return list[i1] to list[i2]
        }

        return when (mode) {
            1 -> {
                val w = list[Random.nextInt(list.size)]
                Selection(quote(w), zhOf(w), 1, "单关键词·孤芳自赏")
            }
            2 -> {
                var (a, b) = pickTwo()
                if (Random.nextBoolean()) { val t = a; a = b; b = t }
                Selection("${quote(a)} ${quote(b)}", "${zhOf(a)}＆${zhOf(b)}", 2, "双关键词·爱恨交织")
            }
            3 -> {
                val (w1, w2) = pickTwo()
                val atoms = (atoms(w1) + atoms(w2)).filter { it.isNotEmpty() }
                if (atoms.isEmpty()) {
                    Selection(quote(w1), zhOf(w1), 1, "单关键词·孤芳自赏")
                } else {
                    val count = if (atoms.size < 4) 2 else 3
                    val picked = atoms.shuffled().take(count)
                    val query = picked.joinToString(" ")
                    Selection("\"$query\"", "${zhOf(w1)}％${zhOf(w2)}", 3, "原子重组·超限血继")
                }
            }
            4 -> {
                val (hero, villain) = pickTwo()
                Selection("${quote(hero)} -${quote(villain)}", "${zhOf(hero)}！${zhOf(villain)}", 4, "杀伐模式·血火审判")
            }
            else -> {
                val (king, vassal) = pickTwo()
                Selection("${quote(king)} +${quote(vassal)}", "${zhOf(king)}＾${zhOf(vassal)}", 5, "征服模式·王者加冕")
            }
        }
    }

    private fun atoms(word: String): List<String> =
        word.replace(Regex("[()（）:：,，、/·・\\-_]"), " ")
            .split(Regex("\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
}
