package com.nas.remotefiles.net

import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.Protocol
import com.nas.remotefiles.model.RemoteEntry
import com.nas.remotefiles.model.StorageInfo
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * 统一的远端文件系统抽象。
 * path 形如 ""（根）、"/照片"、"/照片/2024" —— 相对连接配置的根，不含开头的共享名。
 */
interface RemoteFs : AutoCloseable {

    suspend fun list(path: String): List<RemoteEntry>

    /** 存储空间信息（配额/根目录文件夹数）；不支持的协议返回 null */
    suspend fun storageInfo(): StorageInfo? = null

    suspend fun download(path: String, out: OutputStream)

    /**
     * 从 from 字节偏移断点续传（暂停后继续用）：把 [from, 文件尾) 的数据追加写到 out。
     * 实现必须保证数据从 from 开始（WebDAV 用 Range: bytes=from- 并校验 206 + Content-Range
     * 起始；SMB 用 SmbRandomAccessFile.seek(from)）。若服务端不支持 Range，应抛异常，
     * 由上层决定退化为从头重下。
     */
    suspend fun downloadRange(path: String, out: OutputStream, from: Long)

    /**
     * 打开一个可随机读取的句柄（给播放器流式播放用，不落盘）。
     * @param sizeHint 列表里已知的文件大小，>0 时可省一次探测
     */
    fun openRandom(path: String, sizeHint: Long = 0L): RandomAccessSource

    suspend fun uploadFile(local: File, destPath: String)

    /**
     * 流式上传：直接从 [input] 边读边传，不先在本地复制一份完整临时文件。
     * 大文件上传不再需要「缓存目录预留等量空间」。
     * @param size 内容总长度（未知传 -1，WebDAV 会用 chunked 传输）
     * @param mime 内容类型，空则按目标文件名猜
     */
    suspend fun uploadStream(input: InputStream, size: Long, destPath: String, mime: String = "") {
        // 默认实现直接报不支持，由调用方回退到 uploadFile；
        // 这样 SMB 等暂未实现的协议不会因为新增接口编译不过
        throw IOException("当前协议不支持流式上传")
    }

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
