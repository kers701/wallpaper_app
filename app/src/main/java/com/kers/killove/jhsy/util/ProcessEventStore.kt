package com.kers.killove.jhsy.util

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * 进程触发 / 结束事件记录（文件存储，跨进程可读）。
 * 进程检测页：在线显示「本次为何触发」，离线显示「上次因何结束」。
 */
object ProcessEventStore {

    data class Event(
        val triggerAt: Long = 0L,
        val trigger: String = "",
        val stopAt: Long = 0L,
        val stop: String = ""
    )

    private var dir: File? = null
    private val lock = Any()

    fun init(context: Context) {
        if (dir == null) dir = File(context.applicationContext.filesDir, "process_events")
    }

    private fun file(): File? {
        val d = dir ?: return null
        runCatching { d.mkdirs() }
        return File(d, "events.json")
    }

    private fun readAll(): MutableMap<String, JSONObject> {
        val f = file() ?: return mutableMapOf()
        if (!f.isFile || f.length() == 0L) return mutableMapOf()
        val root = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return mutableMapOf()
        val out = mutableMapOf<String, JSONObject>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            root.optJSONObject(k)?.let { out[k] = it }
        }
        return out
    }

    private fun writeAll(map: Map<String, JSONObject>) {
        val f = file() ?: return
        runCatching {
            val root = JSONObject()
            map.forEach { (k, v) -> root.put(k, v) }
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(root.toString())
            if (f.exists()) f.delete()
            if (!tmp.renameTo(f)) {
                f.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }

    fun recordTrigger(context: Context, processName: String, reason: String) {
        runCatching {
            synchronized(lock) {
                val map = readAll()
                val o = map[processName] ?: JSONObject()
                o.put("triggerAt", System.currentTimeMillis())
                o.put("trigger", reason.trim())
                map[processName] = o
                writeAll(map)
            }
        }
    }

    fun recordStop(context: Context, processName: String, reason: String) {
        runCatching {
            synchronized(lock) {
                val map = readAll()
                val o = map[processName] ?: JSONObject()
                o.put("stopAt", System.currentTimeMillis())
                o.put("stop", reason.trim())
                map[processName] = o
                writeAll(map)
            }
        }
    }

    fun load(context: Context, processName: String): Event {
        val o = runCatching { readAll()[processName] }.getOrNull() ?: return Event()
        return Event(
            triggerAt = o.optLong("triggerAt", 0L),
            trigger = o.optString("trigger", ""),
            stopAt = o.optLong("stopAt", 0L),
            stop = o.optString("stop", "")
        )
    }
}
