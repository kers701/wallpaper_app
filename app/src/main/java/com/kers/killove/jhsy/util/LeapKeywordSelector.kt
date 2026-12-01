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

    fun select(context: Context, settings: AppSettings): Selection? {
        // 词库：跃迁列表 + 本地关键词，且跨周期累积（跃迁每轮可能只产出 1~2 个新词，
        // 若直接用当前列表会导致永远只有一个词、只能走单关键词）
        val incoming = (settings.jumpKeywords + settings.activeKeywords())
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
