package com.kers.killove.jhsy.data.local

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File

/**
 * 把用户从相册 / 文件选择器选中的壁纸复制到「本地兜底目录」。
 * - 默认目录（App 私有目录）：直接 File 写入；
 * - 通过「选择目录」授权的目录：用持久化 SAF tree URI 写入，规避 Android 11+ 分区存储限制。
 */
object LocalWallpaperImporter {

    fun import(context: Context, targetDir: File, treeUri: Uri?, uris: List<Uri>): Result<Int> = runCatching {
        if (uris.isEmpty()) return@runCatching 0
        val resolver = context.contentResolver
        var ok = 0
        var lastError: Exception? = null
        uris.forEach { src ->
            try {
                val name = displayName(resolver, src)
                if (treeUri != null) {
                    writeViaTree(context, treeUri, name, src)
                } else {
                    writeToDir(targetDir, name, resolver, src)
                }
                ok++
            } catch (e: Exception) {
                lastError = e
            }
        }
        if (ok == 0) throw lastError ?: IllegalStateException("没有可写入的图片")
        ok
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String {
        var name = ""
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = c.getString(idx).orEmpty()
                }
            }
        }
        if (name.isBlank()) name = "wallpaper_${System.currentTimeMillis()}.jpg"
        if (name.substringAfterLast('.', "").isBlank()) name = "$name.jpg"
        return name
    }

    private fun writeViaTree(context: Context, treeUri: Uri, name: String, src: Uri) {
        val resolver = context.contentResolver
        val treeDoc = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri)
        )
        val mime = resolver.getType(src) ?: "image/jpeg"
        val created = DocumentsContract.createDocument(resolver, treeDoc, mime, name)
            ?: throw IllegalStateException("无法在所选目录创建文件（可能没有写入权限，请重新「选择目录」）")
        val input = resolver.openInputStream(src) ?: throw IllegalStateException("无法读取所选图片")
        input.use { from ->
            val out = resolver.openOutputStream(created) ?: throw IllegalStateException("无法写入所选目录")
            out.use { to -> from.copyTo(to) }
        }
    }

    private fun writeToDir(dir: File, name: String, resolver: ContentResolver, src: Uri) {
        if (!dir.exists() && !dir.mkdirs()) {
            throw IllegalStateException("无法创建目录：${dir.absolutePath}")
        }
        val file = uniqueFile(dir, name)
        val input = resolver.openInputStream(src) ?: throw IllegalStateException("无法读取所选图片")
        input.use { from -> file.outputStream().use { to -> from.copyTo(to) } }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var file = File(dir, name)
        if (!file.exists()) return file
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "").let { if (it.isBlank()) "" else ".$it" }
        var i = 1
        while (file.exists()) {
            file = File(dir, "$base ($i)$ext")
            i++
        }
        return file
    }
}
