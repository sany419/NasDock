package com.nas.remotefiles.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.util.Log
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import com.nas.remotefiles.PlaybackKeepAlive
import com.nas.remotefiles.data.ConnectionStore
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.RemoteEntry
import com.nas.remotefiles.net.RandomAccessSource
import com.nas.remotefiles.net.RemoteFs
import com.nas.remotefiles.net.RemoteFsFactory
import com.nas.remotefiles.util.mimeOf
import java.io.FileNotFoundException
import java.io.IOException

/**
 * 把 NAS 上的文件以 content:// 暴露给外部播放器 / 阅读器。
 *
 * 关键点：用 StorageManager.openProxyFileDescriptor() 提供一个「可随机读取」的 fd，
 * 播放器 seek 到哪就读到哪，不需要先把整个文件下载到手机。
 * （App 只负责按需供货，真正的解码 / 显示由用户选中的应用完成）
 */
class StreamProvider : ContentProvider() {

    private var ioThread: HandlerThread? = null
    private var ioHandler: Handler? = null

    /**
     * v1.21 架构回归（真机日志定位 + 用户「越复杂越易出错，从头做更快」）：
     *
     * v1.14~v1.19 把「播放器反复 open→close fd」当成敌人，为此叠了 LRU cache、
     * 后台预取、双 client、进程级 pool + 引用计数 + 延迟 2s 关闭……越改越坏，
     * 真机证伪出现 use-after-close（pool 已关、fd 仍在读）、OkHttpClient 实例耗尽
     * TCP（局域网 failed to connect 6s）、lastReadIndex 被多 fd 踩踏。
     *
     * v1.21 砍掉全部复杂度：底层统一换成「无状态」WebDavPlainSource —— 每次 read
     * 独立发一个带硬超时的 Range，无 cache / 无后台线程 / 无共享可变状态；
     * OkHttpClient 是进程单例、连接池共享。于是「多 fd / 多连接并发」天然安全，
     * 根本不需要 pool 去保活任何东西。每个 fd 独占一个轻量 LazyRemoteFile，
     * onRelease 直接 close（对无状态源是 no-op）。零共享、零引用计数、零延迟任务。
     */

    /** 关闭取数线程，避免进程退出时残留线程 */
    override fun shutdown() {
        ioThread?.quitSafely()
        ioThread = null
        ioHandler = null
    }

    /** 日志节流：顺序读时按 1MB 区间抽样，避免刷屏；seek/重试/EOF 仍全量打 */
    private val logThrottle = object {
        @Volatile private var lastBucket = -1L
        fun shouldLog(offset: Long): Boolean {
            val bucket = offset / (1024 * 1024L)
            if (bucket != lastBucket) {
                lastBucket = bucket
                return true
            }
            return false
        }
    }

    override fun onCreate(): Boolean = true

    private fun ioHandler(): Handler {
        var t = ioThread
        if (t == null) {
            t = HandlerThread("rfs-stream").apply { start() }
            ioThread = t
            ioHandler = Handler(t.looper)
        }
        return ioHandler!!
    }

    override fun getType(uri: Uri): String =
        uri.getQueryParameter("m")?.takeIf { it.isNotBlank() } ?: "application/octet-stream"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context ?: throw FileNotFoundException("上下文不可用")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            throw FileNotFoundException("系统版本过低，不支持流式打开")
        }
        val connId = uri.getQueryParameter("c").orEmpty()
        val path = uri.getQueryParameter("p").orEmpty()
        val declaredSize = uri.getQueryParameter("s")?.toLongOrNull() ?: 0L

        val connections = ConnectionStore(ctx).load()
        val conn = connections.firstOrNull { it.id == connId }
        if (conn == null) {
            // 诊断：连接 id 对不上（配置损坏 / 被迁移重写 / 用户在播放器里点开旧 URI）
            // 时，旧代码直接抛 FileNotFoundException，外部播放器只弹「无法播放」，
            // RfsStream 一条日志都没有，无从排查。这里把可用 id 全打出来。
            Log.e(TAG, "openFile 连接 id 不匹配: want=$connId, have=${connections.map { it.id }}")
            throw FileNotFoundException("连接配置已不存在，请返回应用重新进入再打开")
        }
        Log.d(TAG, "openFile OK host=${conn.host} port=${conn.port} proto=${conn.protocol} path=$path size=$declaredSize")

        // v1.21：每个 fd 独占一个轻量取数源。底层无状态 + client 进程单例共享连接池，
        // 多路 fd 并发天然安全，不需要 pool / 引用计数去保活（那正是旧版卡断根因）。
        val remote = LazyRemoteFile(conn, path, declaredSize)
        val callback = object : ProxyFileDescriptorCallback() {
            // 优先用列表里的大小，避免打开文件前还要等一次网络握手
            override fun onGetSize(): Long {
                val n = runCatching { remote.length() }.getOrDefault(0L)
                Log.d(TAG, "onGetSize path=$path size=$n")
                return n
            }

            override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                // 两道铁律（公网「拖动进度后播几秒就断」的根因就在取数层）：
                //  1) 绝不让异常穿过 Binder —— ProxyFileDescriptorCallback 一旦抛异常，
                //     系统把这个 fd 判定为损坏、播放器直接停播。
                //  2) 只有真正读到文件尾才返回 0 —— onRead 协议里 0 == EOF，
                //     把一次网络失败当成 0 返回，等于骗播放器「播完了」而断流。
                //
                // v1.21：底层 WebDavPlainSource.read 每次只发「一个」带硬超时的独立
                // Range，读到任意字节立刻返回 >0；网络抖动才返回 -1。因此这里
                // 「要一次 → 有数据就交还」，回调不久占、不假 EOF；仅当底层这次一点
                // 没读到才在回调内做有界短重试。多层 fd 并发各读各的，互不干扰。
                // 兜底：length() 也绝不能让异常穿过 Binder
                val fileSize = runCatching { remote.length() }.getOrDefault(0L)
                var stalls = 0
                // 单次回调硬墙钟上限 6s：绝不能像旧版那样 30 次 × 1.2s 干占
                // 唯一 rfs-stream 线程 32 秒——那会饿死 seek 及其他 fd 的回调，
                // 且逼近 FUSE/Binder 超时被判 fd 损坏。
                val deadline = System.nanoTime() + 6_000_000_000L
                while (true) {
                    val t0 = System.nanoTime()
                    // ★ 必须兜住「所有」Exception，不只是 IOException：
                    //   真机实测 OkHttp Headers.Builder 并发改 Range 抛的
                    //   IndexOutOfBoundsException(RuntimeException) 就是穿透了旧的
                    //   catch(IOException) → 穿 Binder → FUSE 判 fd 损坏 → 播放器卡死。
                    val n = try {
                        val got = remote.read(offset, data, 0, size)
                        // v1.22 保活续期：只要播放器还在经 content:// 取数，就说明「正在播放」，
                        // 前台保活服务绝不自动收。取数一停（播完/退出播放器）超过阈值才自动停服务。
                        if (got > 0) PlaybackKeepAlive.touch()
                        got
                    } catch (e: Exception) {
                        if (stalls == 0) {
                            Log.w(TAG, "onRead 读取异常 off=$offset ${e.javaClass.simpleName}: ${e.message}")
                        }
                        -1
                    }
                    val ms = (System.nanoTime() - t0) / 1_000_000
                    if (n > 0) {
                        if (logThrottle.shouldLog(offset)) {
                            Log.d(TAG, "onRead off=$offset req=$size got=$n ${ms}ms stalls=$stalls")
                        }
                        return n
                    }
                    // n <= 0：先确认是不是真到文件尾
                    if (fileSize > 0 && offset >= fileSize) {
                        Log.d(TAG, "onRead EOF off=$offset (size=$fileSize)")
                        return 0
                    }
                    // 否则是网络问题：退避后原地重试，绝不当 EOF。
                    // 有界（硬墙钟 6s / 最多 20 次 × ≤600ms）：彻底断网时也不会
                    // 久占唯一回调线程，更不会逼近 Binder 超时。
                    stalls++
                    if (stalls % 4 == 0) Log.w(TAG, "onRead 网络重试 off=$offset stalls=$stalls ${ms}ms")
                    if (stalls >= 20 || System.nanoTime() >= deadline) {
                        Log.w(TAG, "onRead 放弃：持续无法取数 off=$offset stalls=$stalls")
                        return 0
                    }
                    try {
                        Thread.sleep(minOf(80L * stalls, 600L))
                    } catch (_: InterruptedException) {
                        return 0
                    }
                }
            }

            override fun onRelease() {
                Log.d(TAG, "onRelease path=$path")
                PlaybackKeepAlive.endFd()   // 会话可能结束；若还有别的 fd 在，计数仍 >0
                remote.close()  // 无状态源：直接关。client 进程单例不受影响
            }
        }
        val sm = ctx.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        // v1.22：fd 成功开出即算「播放器会话开始」，保活服务据此绝不因空闲自动停，
        // 直到播放器 onRelease 全部关闭 fd（会话结束）后才进入空闲计时。
        val pfd = sm.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, callback, ioHandler())
        PlaybackKeepAlive.beginFd()
        return pfd
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val cols = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols)
        cursor.addRow(
            arrayOf(
                uri.getQueryParameter("n") ?: "file",
                uri.getQueryParameter("s")?.toLongOrNull() ?: 0L
            )
        )
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    /** 延迟连接的远端文件：第一次真正读数据时才连 NAS */
    private class LazyRemoteFile(
        private val conn: Connection,
        private val path: String,
        private val declaredSize: Long
    ) {
        private var fs: RemoteFs? = null
        private var source: RandomAccessSource? = null
        private var failure: IOException? = null

        @Synchronized
        private fun sourceOrThrow(): RandomAccessSource {
            source?.let { return it }
            failure?.let { throw it }
            return try {
                val f = RemoteFsFactory.create(conn)
                fs = f
                f.openRandom(path, declaredSize).also { source = it }
            } catch (e: IOException) {
                failure = e
                runCatching { fs?.close() }
                fs = null
                throw e
            }
        }

        fun length(): Long {
            if (declaredSize > 0) return declaredSize
            return runCatching { sourceOrThrow().size }.getOrDefault(0L)
        }

        fun read(offset: Long, dest: ByteArray, off: Int, len: Int): Int =
            sourceOrThrow().read(offset, dest, off, len)

        @Synchronized
        fun close() {
            runCatching { source?.close() }
            source = null
            runCatching { fs?.close() }
            fs = null
        }
    }

    companion object {
        private const val TAG = "RfsStream"
        private const val AUTHORITY_SUFFIX = ".stream"

        fun authority(context: Context): String = context.packageName + AUTHORITY_SUFFIX

        /** 生成给外部应用读取的流式地址 */
        fun uriFor(context: Context, conn: Connection, entry: RemoteEntry): Uri =
            Uri.Builder()
                .scheme("content")
                .authority(authority(context))
                .appendPath("file")
                .appendQueryParameter("c", conn.id)
                .appendQueryParameter("p", entry.path)
                .appendQueryParameter("n", entry.name)
                .appendQueryParameter("s", entry.size.toString())
                .appendQueryParameter("m", mimeOf(entry.name))
                .build()
    }
}
