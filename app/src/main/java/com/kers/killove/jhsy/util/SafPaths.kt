package com.kers.killove.jhsy.util

import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import java.io.File

/**
 * 把 SAF 目录树 URI 转成文件系统路径。
 * 仅支持设备存储（primary / SD 卡）；云盘、home 等无法映射为真实路径的目录返回 null。
 */
object SafPaths {
    fun treeUriToPath(uri: Uri): String? {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
        val sep = docId.indexOf(':')
        val type = if (sep >= 0) docId.substring(0, sep) else docId
        val rel = if (sep >= 0) docId.substring(sep + 1) else ""
        val base = when (type) {
            "primary" -> Environment.getExternalStorageDirectory()?.absolutePath ?: return null
            "home" -> return null
            else -> "/storage/$type"
        }
        val dir = if (rel.isBlank()) File(base) else File(base, rel)
        return dir.absolutePath
    }
}
