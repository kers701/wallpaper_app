package com.kers.killove.jhsy.data.translate

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 主进程 / :svc 与 :translate 翻译子进程之间的文件任务桥：
 * 请求文件：translate_req_<id>.json，结果文件：translate_res_<id>.json。
 * 翻译子进程处理完请求后删除请求文件，调用方读取结果后删除结果文件。
 */
object TranslationJobStore {

    data class Request(
        val id: String,
        val words: List<String>,
        val toEnglish: Boolean
    )

    private fun dir(context: Context): File {
        val d = File(context.applicationContext.filesDir, "translate_jobs")
        runCatching { d.mkdirs() }
        return d
    }

    private fun reqFile(context: Context, id: String) = File(dir(context), "translate_req_$id.json")
    private fun resFile(context: Context, id: String) = File(dir(context), "translate_res_$id.json")

    fun writeRequest(context: Context, id: String, words: List<String>, toEnglish: Boolean) {
        val o = JSONObject()
            .put("id", id)
            .put("toEnglish", toEnglish)
            .put("words", JSONArray(words))
        val f = reqFile(context, id)
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(o.toString(), Charsets.UTF_8)
        if (f.exists()) f.delete()
        if (!tmp.renameTo(f)) {
            f.writeText(tmp.readText(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun readRequest(context: Context, id: String): Request? {
        val f = reqFile(context, id)
        if (!f.isFile) return null
        return runCatching {
            val o = JSONObject(f.readText())
            val arr = o.optJSONArray("words") ?: JSONArray()
            val words = buildList {
                for (i in 0 until arr.length()) {
                    val w = arr.optString(i, "").trim()
                    if (w.isNotEmpty()) add(w)
                }
            }
            Request(
                id = o.optString("id").ifBlank { id },
                words = words,
                toEnglish = o.optBoolean("toEnglish", false)
            )
        }.getOrNull()
    }

    fun deleteRequest(context: Context, id: String) {
        runCatching { reqFile(context, id).delete() }
    }

    fun writeResult(context: Context, id: String, result: Map<String, String>, ok: Boolean = true) {
        val m = JSONObject()
        result.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) m.put(k, v) }
        val o = JSONObject().put("id", id).put("ok", ok).put("map", m)
        val f = resFile(context, id)
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(o.toString(), Charsets.UTF_8)
        if (f.exists()) f.delete()
        if (!tmp.renameTo(f)) {
            f.writeText(tmp.readText(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    data class Result(val ok: Boolean, val map: Map<String, String>)

    fun readResult(context: Context, id: String): Result? {
        val f = resFile(context, id)
        if (!f.isFile) return null
        return runCatching {
            val o = JSONObject(f.readText())
            val m = o.optJSONObject("map") ?: JSONObject()
            val map = buildMap {
                val keys = m.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = m.optString(k, "").trim()
                    if (k.isNotBlank() && v.isNotEmpty()) put(k, v)
                }
            }
            Result(ok = o.optBoolean("ok", true), map = map)
        }.getOrNull()
    }

    fun deleteResult(context: Context, id: String) {
        runCatching { resFile(context, id).delete() }
    }
}
