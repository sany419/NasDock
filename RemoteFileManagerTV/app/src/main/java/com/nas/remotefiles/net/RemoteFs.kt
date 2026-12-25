package com.nas.remotefiles.net

import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.Protocol
import com.nas.remotefiles.model.RemoteEntry
import java.io.File
import java.io.OutputStream

/**
 * 统一的远端文件系统抽象。
 * path 形如 ""（根）、"/照片"、"/照片/2024" —— 相对连接配置的根，不含开头的共享名。
 */
interface RemoteFs : AutoCloseable {

    suspend fun list(path: String): List<RemoteEntry>

    suspend fun download(path: String, out: OutputStream)

    /**
     * 打开一个可随机读取的句柄（给播放器流式播放用，不落盘）。
     * @param sizeHint 列表里已知的文件大小，>0 时可省一次探测
     */
    fun openRandom(path: String, sizeHint: Long = 0L): RandomAccessSource

    suspend fun uploadFile(local: File, destPath: String)

    suspend fun mkdir(path: String)

    suspend fun delete(path: String, isDir: Boolean)

    /** 返回重命名后的新 path */
    suspend fun rename(path: String, newName: String): String

    /** 复制文件或整个目录到 destPath */
    suspend fun copy(src: String, destPath: String, isDir: Boolean)

    /** 移动文件或整个目录到 destPath */
    suspend fun move(src: String, destPath: String, isDir: Boolean)

    override fun close() {}
}

object RemoteFsFactory {
    fun create(c: Connection): RemoteFs = when (c.protocol) {
        Protocol.SMB -> SmbFs(c)
        Protocol.WEBDAV -> WebDavFs(c)
    }
}

/** 把 path 拆成干净的段 */
internal fun pathSegments(path: String): List<String> =
    path.trim().trim('/').split('/').filter { it.isNotEmpty() }

internal fun childPath(parent: String, name: String): String =
    if (parent.isEmpty()) "/$name" else "${parent.trimEnd('/')}/$name"

internal fun parentPath(path: String): String {
    val clean = path.trim().trimEnd('/')
    if (clean.isEmpty() || clean == "/") return ""
    val idx = clean.lastIndexOf('/')
    return if (idx <= 0) "" else clean.substring(0, idx)
}

/** 排序：文件夹优先，再按名称（中文按拼音习惯的 Collator） */
internal fun sortEntries(list: List<RemoteEntry>): List<RemoteEntry> {
    val collator = java.text.Collator.getInstance(java.util.Locale.CHINA)
    return list.sortedWith(
        compareByDescending<RemoteEntry> { it.isDir }
            .thenComparator { a, b -> collator.compare(a.name, b.name) }
    )
}
