package com.kers.killove.jhsy.util

import android.content.Context
import org.json.JSONObject
import java.io.File

/** 当前桌面/锁屏壁纸标签（跨进程文件，通知与界面读取） */
object CurrentWallpaperTagStore {

    data class Snapshot(
        val desktop: String = "",
        val lock: String = "",
        val desktopAt: Long = 0L,
        val lockAt: Long = 0L
    )

    private var dir: File? = null

    fun init(context: Context) {
        if (dir == null) dir = File(context.applicationContext.filesDir, "current_tags")
    }

    private fun file(): File? {
        val d = dir ?: return null
        runCatching { d.mkdirs() }
        return File(d, "current_wallpaper_tags.json")
    }

    fun load(context: Context): Snapshot {
        val f = file() ?: return Snapshot()
        if (!f.isFile || f.length() == 0L) return Snapshot()
        return runCatching {
            val o = JSONObject(f.readText())
            Snapshot(
                desktop = o.optString("desktop", ""),
                lock = o.optString("lock", ""),
                desktopAt = o.optLong("desktopAt", 0L),
                lockAt = o.optLong("lockAt", 0L)
            )
        }.getOrDefault(Snapshot())
    }

    /** targetSuffix: home / lock / both */
    fun save(context: Context, targetSuffix: String, tag: String) {
        if (tag.isBlank()) return
        val f = file() ?: return
        runCatching {
            val old = load(context)
            val now = System.currentTimeMillis()
            val o = JSONObject()
                .put("desktop", old.desktop)
                .put("lock", old.lock)
                .put("desktopAt", old.desktopAt)
                .put("lockAt", old.lockAt)
            when (targetSuffix) {
                "lock" -> o.put("lock", tag).put("lockAt", now)
                "both" -> o
                    .put("desktop", tag).put("desktopAt", now)
                    .put("lock", tag).put("lockAt", now)
                else -> o.put("desktop", tag).put("desktopAt", now)
            }
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(o.toString())
            if (f.exists()) f.delete()
            if (!tmp.renameTo(f)) {
                f.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }
}
