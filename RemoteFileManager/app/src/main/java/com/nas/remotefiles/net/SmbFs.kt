package com.nas.remotefiles.net

import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.RemoteEntry
import com.nas.remotefiles.model.StorageInfo
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbException
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Properties

/**
 * SMB / SMB2 / SMB3 实现，基于 jcifs-ng。
 * root = smb://host:port/share ；share 为空时 root 是服务器共享列表。
 */
class SmbFs(private val conn: Connection) : RemoteFs {

    /**
     * 延迟建连：jcifs 的 BaseContext 构造函数内部会做 InetAddress.getLocalHost()（网络调用），
     * 而 RemoteFsFactory.create() 常常是在 Compose 的组合线程（主线程）里调用的，
     * 直接建会抛 NetworkOnMainThreadException。真正用到时再建，那时都在 IO 线程。
     */
    private val ctxHolder = lazy(LazyThreadSafetyMode.SYNCHRONIZED) { buildContext(conn) }
    private val ctx: CIFSContext get() = ctxHolder.value

    private fun buildContext(c: Connection): CIFSContext {
        val p = Properties()
        p["jcifs.smb.client.connTimeout"] = "20000"
        p["jcifs.smb.client.responseTimeout"] = "20000"
        p["jcifs.smb.client.soTimeout"] = "40000"
        p["jcifs.smb.client.minVersion"] = if (c.useSmb1) "SMB1" else "SMB202"
        p["jcifs.smb.client.maxVersion"] = "SMB311"
        p["jcifs.resolveOrder"] = "DNS"
        p["jcifs.smb.client.dfs.disabled"] = "true"
        p["jcifs.smb.client.ipcSigningEnforced"] = "false"
        val base = BaseContext(PropertyConfiguration(p))
        return if (c.user.isBlank()) {
            base
        } else {
            base.withCredentials(NtlmPasswordAuthenticator(c.domain.trim(), c.user, c.password))
        }
    }

    private fun rootUrl(): String {
        val share = conn.share.trim().trim('/')
        val rawHost = conn.host.trim().trim('[', ']')
        val host = if (rawHost.contains(':')) "[$rawHost]" else rawHost
        val hostPort = "$host:${conn.port}"
        return if (share.isEmpty()) {
            "smb://$hostPort/"
        } else {
            // 注意：jcifs-ng 不会对 URL 里的百分号编码做解码，中文/空格必须原样传，否则会去找字面量的 %XX 文件
            "smb://$hostPort/" + pathSegments(share).joinToString("/")
        }
    }

    private fun urlFor(path: String, dir: Boolean): String {
        val sb = StringBuilder(rootUrl())
        if (!sb.endsWith("/")) sb.append('/')
        sb.append(pathSegments(path).joinToString("/"))
        var s = sb.toString()
        if (s.startsWith("smb://") && s.length > 6 && !s.substring(6).contains('/')) s += "/"
        if (dir && !s.endsWith("/")) s += "/"
        return s
    }

    private fun open(path: String, dir: Boolean): SmbFile = SmbFile(urlFor(path, dir), ctx)

    override suspend fun list(path: String): List<RemoteEntry> = withContext(Dispatchers.IO) {
        var dir: SmbFile? = null
        try {
            dir = open(path, true)
            val children: Array<SmbFile> = dir.listFiles() ?: emptyArray()
            val out = ArrayList<RemoteEntry>(children.size)
            for (f in children) {
                try {
                    val name = f.name.trimEnd('/')
                    if (name.isEmpty()) continue
                    val isDir = f.isDirectory
                    out.add(
                        RemoteEntry(
                            name = name,
                            path = childPath(path, name),
                            isDir = isDir,
                            size = if (isDir) 0L else runCatching { f.length() }.getOrDefault(0L),
                            modified = runCatching { f.lastModified() }.getOrDefault(0L)
                        )
                    )
                } finally {
                    runCatching { f.close() }
                }
            }
            sortEntries(out)
        } catch (e: SmbException) {
            throw wrap(e)
        } catch (e: IOException) {
            throw wrap(e)
        } finally {
            runCatching { dir?.close() }
        }
    }

    override suspend fun download(path: String, out: OutputStream): Unit = withContext(Dispatchers.IO) {
        val f = try {
            open(path, false)
        } catch (e: Exception) {
            throw wrap(e)
        }
        try {
            f.inputStream.use { input -> input.copyTo(out, DEFAULT_BUFFER_SIZE * 4) }
        } catch (e: Exception) {
            throw wrap(e)
        } finally {
            runCatching { f.close() }
        }
    }

    /** 断点续传：seek 到 from 后顺序读到文件尾，追加写到 out */
    override suspend fun downloadRange(path: String, out: OutputStream, from: Long): Unit = withContext(Dispatchers.IO) {
        val f = try {
            open(path, false)
        } catch (e: Exception) {
            throw wrap(e)
        }
        var raf: SmbRandomAccessFile? = null
        try {
            raf = SmbRandomAccessFile(f, "r")
            raf.seek(from)
            val buf = ByteArray(DEFAULT_BUFFER_SIZE * 4)
            while (true) {
                val n = raf.read(buf, 0, buf.size)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
        } catch (e: Exception) {
            throw wrap(e)
        } finally {
            runCatching { raf?.close() }
            runCatching { f.close() }
        }
    }

    override fun openRandom(path: String, sizeHint: Long): RandomAccessSource {
        val f = try {
            open(path, false)
        } catch (e: Exception) {
            throw wrap(e)
        }
        val raf = try {
            SmbRandomAccessFile(f, "r")
        } catch (e: Exception) {
            runCatching { f.close() }
            throw wrap(e)
        }
        val len = if (sizeHint > 0) sizeHint else runCatching { raf.length() }.getOrDefault(0L)
        return SmbRandomSource(raf, len) { runCatching { f.close() } }
    }

    override suspend fun uploadFile(local: File, destPath: String): Unit = withContext(Dispatchers.IO) {
        val f = try {
            open(destPath, false)
        } catch (e: Exception) {
            throw wrap(e)
        }
        try {
            local.inputStream().use { input ->
                f.outputStream.use { out -> input.copyTo(out, DEFAULT_BUFFER_SIZE * 4) }
            }
        } catch (e: Exception) {
            throw wrap(e)
        } finally {
            runCatching { f.close() }
        }
    }

    /** 流式上传：边读边写 SMB 输出流，不落本地临时文件（进度由上层计数流上报） */
    override suspend fun uploadStream(
        input: InputStream,
        size: Long,
        destPath: String,
        mime: String
    ): Unit = withContext(Dispatchers.IO) {
        val f = try {
            open(destPath, false)
        } catch (e: Exception) {
            throw wrap(e)
        }
        try {
            f.outputStream.use { out -> input.copyTo(out, DEFAULT_BUFFER_SIZE * 4) }
        } catch (e: Exception) {
            throw wrap(e)
        } finally {
            runCatching { f.close() }
        }
    }

    /**
     * 存储空间：SMB 只能拿到共享的剩余空间（diskFreeSpace），拿不到总量/已用，
     * 所以 usedBytes 留空，UI 不画进度条、只显示剩余可用；同时数根目录文件夹数。
     * 共享名为空（服务器共享列表）时只数共享数。
     */
    override suspend fun storageInfo(): StorageInfo? = withContext(Dispatchers.IO) {
        var root: SmbFile? = null
        try {
            root = open("", true)
            val children: Array<SmbFile> = root.listFiles() ?: emptyArray()
            var folders = 0
            for (f in children) {
                try {
                    if (runCatching { f.isDirectory }.getOrDefault(false)) folders++
                } finally {
                    runCatching { f.close() }
                }
            }
            val free = runCatching { root.diskFreeSpace }.getOrDefault(0L)
            StorageInfo(
                usedBytes = null,
                availableBytes = if (free > 0) free else null,
                rootFolderCount = folders
            )
        } catch (e: Exception) {
            null
        } finally {
            runCatching { root?.close() }
        }
    }

    override suspend fun mkdir(path: String): Unit = withContext(Dispatchers.IO) {
        val f = open(path, true)
        try {
            f.mkdirs()
        } catch (e: Exception) {
            throw wrap(e)
        } finally {
            runCatching { f.close() }
        }
    }

    override suspend fun delete(path: String, isDir: Boolean): Unit = withContext(Dispatchers.IO) {
        val f = open(path, isDir)
        try {
            if (isDir) deleteTree(f) else f.delete()
        } catch (e: Exception) {
            throw wrap(e)
        } finally {
            runCatching { f.close() }
        }
    }

    override suspend fun copy(src: String, destPath: String, isDir: Boolean): Unit =
        withContext(Dispatchers.IO) {
            try {
                copyPath(src, destPath)
            } catch (e: Exception) {
                throw wrap(e)
            }
        }

    override suspend fun move(src: String, destPath: String, isDir: Boolean): Unit =
        withContext(Dispatchers.IO) {
            try {
                // 同一共享内用 SMB 的 rename 最快；失败（跨共享等）再退化为复制 + 删除
                val ok = runCatching {
                    val s = open(src, isDir)
                    try {
                        s.renameTo(open(destPath, isDir))
                    } finally {
                        runCatching { s.close() }
                    }
                }.isSuccess
                if (!ok) {
                    copyPath(src, destPath)
                    val d = open(src, isDir)
                    try {
                        if (isDir) deleteTree(d) else d.delete()
                    } finally {
                        runCatching { d.close() }
                    }
                }
            } catch (e: Exception) {
                throw wrap(e)
            }
        }

    /** 逐层递归复制（先判断目录，再流式拷贝文件） */
    private fun copyPath(srcPath: String, destPath: String) {
        val src = open(srcPath, false)
        try {
            if (src.isDirectory) {
                val dstDir = open(destPath, true)
                try {
                    dstDir.mkdirs()
                } finally {
                    runCatching { dstDir.close() }
                }
                val children: Array<SmbFile> = src.listFiles() ?: emptyArray()
                for (c in children) {
                    try {
                        val n = c.name.trimEnd('/')
                        if (n.isNotEmpty()) copyPath(childPath(srcPath, n), childPath(destPath, n))
                    } finally {
                        runCatching { c.close() }
                    }
                }
            } else {
                val dst = open(destPath, false)
                try {
                    src.inputStream.use { input ->
                        dst.outputStream.use { out -> input.copyTo(out, DEFAULT_BUFFER_SIZE * 4) }
                    }
                } finally {
                    runCatching { dst.close() }
                }
            }
        } finally {
            runCatching { src.close() }
        }
    }

    private fun deleteTree(dir: SmbFile) {
        val children: Array<SmbFile> = dir.listFiles() ?: emptyArray()
        for (c in children) {
            try {
                if (c.isDirectory) deleteTree(c) else c.delete()
            } finally {
                runCatching { c.close() }
            }
        }
        dir.delete()
    }

    override suspend fun rename(path: String, newName: String): String = withContext(Dispatchers.IO) {
        val target = childPath(parentPath(path), newName)
        val src = open(path, false)
        try {
            src.renameTo(open(target, false))
        } catch (e: Exception) {
            throw wrap(e)
        } finally {
            runCatching { src.close() }
        }
        target
    }

    override fun close() {
        // ctx.close() 会断开底层 socket（属于网络操作），不能留在主线程：
        // 浏览页退出时 onDispose 会调它，在主线程执行就会抛 NetworkOnMainThreadException
        if (!ctxHolder.isInitialized()) return
        val c = ctxHolder.value
        kotlin.concurrent.thread(isDaemon = true, name = "smb-close") {
            runCatching { c.close() }
        }
    }

    private fun wrap(e: Throwable): IOException {
        val msg = when {
            e is jcifs.smb.SmbAuthException -> "登录失败：用户名或密码不对，或该账号无访问权限"
            e is SmbException -> "SMB 错误：${e.message ?: "服务器拒绝了请求"}"
            e is java.net.UnknownHostException -> "找不到主机 ${conn.host}，请确认 IP / IPv6 可用、网络通畅"
            e is java.net.ConnectException -> "连不上 ${conn.host}:${conn.port}，请确认 NAS 的 SMB 服务已开启"
            e is java.net.SocketTimeoutException -> "连接超时，请检查网络是否可达"
            else -> e.message ?: e.javaClass.simpleName
        }
        return IOException(msg, e)
    }

    private fun encode(s: String): String {
        // jcifs-ng 期望 URL 中是原始 Unicode 路径，不做百分号编码，保留此方法仅为兼容旧调用
        return s
    }

    private companion object {
        const val HEX = "0123456789ABCDEF"
    }
}
