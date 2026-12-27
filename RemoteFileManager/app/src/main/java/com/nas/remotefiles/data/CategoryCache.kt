package com.nas.remotefiles.data

import android.content.Context
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.RemoteEntry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * v1.51 快捷分类扫描缓存。
 *
 * 以前每次点「视频/照片/音乐/文档」都要从根目录递归重扫一遍 NAS，
 * 文件多时要等很久。现在把每次完整扫描的结果按「连接 + 类别」存到本地：
 * 再次打开先秒显缓存，后台重新扫描对比，有变化才更新列表。
 *
 * 隔离与上限：
 * - 文件名 = 连接指纹（id+协议+地址+端口+共享+账号）的哈希 + 类别，
 *   换连接、改连接地址都不会串缓存；密码不进指纹也不落盘。
 * - 单个缓存最多 800 条（与扫描上限一致）、文件超过 2MB 不写；
 *   缓存目录总共保留最近 12 个文件、总大小 8MB，超了删最旧的。
 * - 不做硬过期：超过 24 小时的缓存照样先显示，后台刷新后自动更新，
 *   状态条会写明缓存时间，用户也可点刷新按钮手动重扫。
 */
class CategoryCache(context: Context) {

    data class Cached(
        val entries: List<RemoteEntry>,
        val scannedAt: Long
    )

    private val dir: File = File(context.filesDir, "category_cache").apply { mkdirs() }

    private fun fileFor(conn: Connection, label: String): File {
        val fingerprint = listOf(
            conn.id, conn.protocol.name, conn.host, conn.port.toString(),
            conn.share, conn.user
        ).joinToString("|")
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(fingerprint.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
        return File(dir, "${hash}_$label.json")
    }

    /** 读缓存；不存在/损坏返回 null。条数很小（≤800），可直接在主线程调用秒显。 */
    fun load(conn: Connection, label: String): Cached? {
        val f = fileFor(conn, label)
        if (!f.isFile || f.length() > MAX_FILE_BYTES) return null
        return runCatching {
            val root = JSONObject(f.readText(Charsets.UTF_8))
            val arr = root.getJSONArray("entries")
            val entries = ArrayList<RemoteEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                entries += RemoteEntry(
                    name = o.getString("name"),
                    path = o.getString("path"),
                    isDir = false,
                    size = o.optLong("size", 0L),
                    modified = o.optLong("modified", 0L)
                )
            }
            Cached(entries, root.optLong("scannedAt", f.lastModified()))
        }.getOrNull()
    }

    /** 完整扫描结束后落盘；写失败不影响使用。 */
    fun save(conn: Connection, label: String, entries: List<RemoteEntry>, scannedAt: Long) {
        runCatching {
            val arr = JSONArray()
            for (e in entries.take(MAX_ENTRIES)) {
                arr.put(
                    JSONObject()
                        .put("name", e.name)
                        .put("path", e.path)
                        .put("size", e.size)
                        .put("modified", e.modified)
                )
            }
            val text = JSONObject()
                .put("label", label)
                .put("scannedAt", scannedAt)
                .put("entries", arr)
                .toString()
            if (text.length > MAX_FILE_BYTES) return
            val f = fileFor(conn, label)
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                f.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
            prune()
        }
    }

    /** 总量上限：最多留最近 12 个文件、总共 8MB，超了从最旧的开始删。 */
    private fun prune() {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() } ?: return
        var total = 0L
        files.forEachIndexed { index, f ->
            total += f.length()
            if (index >= MAX_FILES || total > MAX_TOTAL_BYTES) f.delete()
        }
    }

    companion object {
        const val MAX_ENTRIES = 800
        const val MAX_FILE_BYTES = 2L * 1024 * 1024
        const val MAX_FILES = 12
        const val MAX_TOTAL_BYTES = 8L * 1024 * 1024
    }
}
