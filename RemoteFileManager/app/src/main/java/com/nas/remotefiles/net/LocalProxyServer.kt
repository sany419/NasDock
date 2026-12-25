package com.nas.remotefiles.net

import android.util.Log
import com.nas.remotefiles.PlaybackKeepAlive
import com.nas.remotefiles.model.Connection
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * 本机 HTTP 反向代理：把 NAS 上的文件挂成 http://127.0.0.1:<port>/f/<key>/<文件名>。
 *
 * ★ 为什么手机端要推倒 content:// 换这套（v1.20 起，架构回归电视端已验证方案）：
 *   外部播放器（系统媒体播放器 / 网易爆米花）对 content:// ProxyFileDescriptor 的
 *   使用方式极不友好——预读、探测 moov、seek、切音轨时会「并发」打开几十个 fd、
 *   乱序读不同 offset、onRelease 时机完全不可控。为了适配它，v1.14~v1.19 层层加了
 *   LRU 缓存 / 后台预取 / 双 client / 共享池 / 引用计数 / 延迟关闭，结果引入
 *   use-after-close（pool 关闭了仍在被 fd 使用的 source）、OkHttpClient 实例泄漏耗尽
 *   TCP 资源（局域网内 failed to connect 6s）、lastReadIndex 被多 fd 踩踏……越改越坏。
 *
 *   电视端从一开始就是另一条路：本机起个小 HTTP 服务，把远端文件挂成 http://，
 *   播放器用「标准 HTTP Range」seek，服务端每个文件只维护「一个」长连接 source。
 *   这套已稳定播完整电影，且网络/DNS/运营商全无关。手机端直接采用同构方案。
 *
 *   ★ v1.21 关键修正（真机日志定位）：v1.20 虽换了 http 外壳，却仍让同一文件的
 *   所有「并发」连接共享一个 WebDavRandomSource（带 LRU cache / 单后台预取线程 /
 *   单 lastReadIndex / 一把大 lock）。播放器会同时开「从头读 + 探测尾部 moov +
 *   拖动 seek」多个连接 → 预取位置被互相踩乱、cache 互相淘汰、一次 9s 超时把
 *   持锁的所有连接堵死 → buffer 耗尽、反复 reset，表现为播几秒断 / 拖动卡。
 *   v1.21 改成「每连接独占一个无状态 WebDavPlainSource、用完即关」：不缓存、
 *   不预取、不共享任何可变状态，网络抖动只在「本连接内」退避续读，绝不让
 *   已声明的 Content-Length 拖欠播放器。连接之间天然隔离、互不干扰。
 */
object LocalProxyServer {

    private const val TAG = "HttpProxy"

    class Entry(
        val size: Long,
        val mime: String,
        val open: () -> RandomAccessSource
    )

    private val files = ConcurrentHashMap<String, Entry>()

    private var serverSocket: ServerSocket? = null
    @Volatile private var running = false

    var port: Int = 0
        private set

    /** 幂等启动：绑定 loopback 随机端口，daemon 线程 accept */
    @Synchronized
    fun ensureStarted() {
        if (running) return
        try {
            val ss = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
            serverSocket = ss
            port = ss.localPort
            running = true
            Thread({ acceptLoop(ss) }, "rfs-http-accept").apply {
                isDaemon = true
                start()
            }
            Log.i(TAG, "started at http://127.0.0.1:$port")
        } catch (e: Throwable) {
            Log.e(TAG, "start failed", e)
        }
    }

    /** 注册一个文件，返回交给播放器的 http 地址（含文件名，利于播放器识别类型/扩展名） */
    fun register(key: String, name: String, entry: Entry): String {
        ensureStarted()
        files[key] = entry
        val safeName = name.replace(Regex("[^A-Za-z0-9._\\-]"), "_")
        return "http://127.0.0.1:$port/f/$key/$safeName"
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        files.clear()
        // v1.21：不再有进程级共享 sources；每个连接的 source 由 handle() 自己关闭
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running) {
            val socket = try {
                ss.accept()
            } catch (e: Throwable) {
                break
            }
            Thread({ handle(socket) }, "rfs-http-conn").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = 30000
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream())
            val header = readHeader(input) ?: return
            val lines = header.split("\r\n")
            if (lines.isEmpty()) return
            val first = lines[0].split(' ')
            if (first.size < 2) return
            val method = first[0].uppercase()
            val rawPath = first[1]

            var rangeHeader: String? = null
            for (i in 1 until lines.size) {
                val idx = lines[i].indexOf(':')
                if (idx <= 0) continue
                if (lines[i].substring(0, idx).trim().equals("Range", true)) {
                    rangeHeader = lines[i].substring(idx + 1).trim()
                }
            }

            val out = socket.getOutputStream()
            // /f/<key>/<文件名>  →  key 是 f/ 之后的第一段
            val rest = rawPath.substringBefore('?').trim('/').removePrefix("f/")
            val key = rest.substringBefore('/')
            val entry = files[key]
            if (entry == null) {
                writePlain(out, "404 Not Found", "no such file")
                return
            }

            val total = entry.size
            var start = 0L
            var end = if (total > 0) total - 1 else -1L
            var partial = false

            if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=") && total > 0) {
                val spec = rangeHeader.removePrefix("bytes=").trim()
                val dash = spec.indexOf('-')
                if (dash >= 0) {
                    val a = spec.substring(0, dash).trim()
                    val b = spec.substring(dash + 1).trim()
                    if (a.isEmpty()) {
                        // 后缀范围 bytes=-N：最后 N 字节
                        val n = b.toLongOrNull() ?: 0L
                        start = (total - n).coerceAtLeast(0L)
                        end = total - 1
                    } else {
                        start = a.toLongOrNull() ?: 0L
                        if (b.isNotEmpty()) end = b.toLongOrNull() ?: end
                    }
                    if (end > total - 1) end = total - 1
                    partial = true
                    if (start > end || start >= total) {
                        val sb = StringBuilder()
                        sb.append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                        sb.append("Content-Range: bytes */$total\r\n")
                        sb.append("Content-Length: 0\r\n")
                        sb.append("Connection: close\r\n\r\n")
                        out.write(sb.toString().toByteArray())
                        out.flush()
                        return
                    }
                }
            }

            val length = if (total > 0) end - start + 1 else -1L
            Log.i(TAG, "${if (partial && start > 0) "SEEK" else "OPEN"} start=$start length=$length range=$rangeHeader")

            val sb = StringBuilder()
            sb.append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            sb.append("Content-Type: ").append(entry.mime).append("\r\n")
            sb.append("Accept-Ranges: bytes\r\n")
            if (partial) sb.append("Content-Range: bytes ").append(start).append('-').append(end)
                .append('/').append(total).append("\r\n")
            if (length >= 0) sb.append("Content-Length: ").append(length).append("\r\n")
            sb.append("Connection: close\r\n\r\n")
            out.write(sb.toString().toByteArray())
            out.flush()

            if (method == "HEAD") return

            // ★ v1.21：每个 HTTP 连接独占一个「无状态」source，用完即关，绝不共享。
            //   播放器并发开多路 Range（从头读 / 探测尾部 moov / 拖动 seek）时，各连接
            //   各读各的，互不踩踏、互不持锁、互不淘汰缓存。这是修掉卡断的核心。
            val source = entry.open()
            try {
                // 铁律：已声明 Content-Length，就必须写满 length 字节才能关连接。
                // 无状态 source 把单次网络抖动收敛为「返回已读部分 / -1」，这里持续
                // 续读直到填满或真到文件尾，把抖动全挡在「本连接」内部，绝不拖欠播放器。
                val buf = ByteArray(64 * 1024)
                var pos = start
                var remaining = length
                var stalls = 0
                var nextLog = start + 8 * 1024 * 1024L
                while (running && remaining != 0L) {
                    val want = if (remaining < 0) buf.size else minOf(buf.size.toLong(), remaining).toInt()
                    if (want <= 0) break
                    val n = try {
                        source.read(pos, buf, 0, want)
                    } catch (e: Throwable) {
                        Log.w(TAG, "read @$pos failed: ${e.message}")
                        -1
                    }
                    if (n > 0) {
                        out.write(buf, 0, n)
                        // v1.22 保活续期：仍在经本机代理供数 = 仍在播放，前台服务不自动收
                        PlaybackKeepAlive.touch()
                        pos += n
                        if (remaining > 0) remaining -= n
                        stalls = 0
                        if (pos >= nextLog) {
                            Log.i(TAG, "stream pos=$pos/$total remaining=$remaining")
                            nextLog = pos + 8 * 1024 * 1024L
                        }
                        continue
                    }
                    if (total > 0 && pos >= total) break      // 真到文件尾
                    if (total <= 0) break                     // 长度未知的退化流
                    stalls++
                    if (stalls % 10 == 0) Log.w(TAG, "stall @$pos stalls=$stalls remaining=$remaining")
                    if (stalls > 250) {
                        Log.w(TAG, "give up @$pos after $stalls stalls")
                        break
                    }
                    try { Thread.sleep(minOf(150L * stalls, 1200L)) } catch (_: InterruptedException) { break }
                }
                out.flush()
                if (remaining == 0L) Log.i(TAG, "DONE start=$start wrote-to=$pos")
                else Log.w(TAG, "END-EARLY start=$start pos=$pos remaining=$remaining stalls=$stalls")
            } finally {
                // 无状态 source 的 close 是 no-op；SMB 源会在这里释放 SmbRandomAccessFile
                runCatching { source.close() }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "conn end: ${e.message}")
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun writePlain(out: OutputStream, status: String, body: String) {
        val bytes = body.toByteArray()
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(status).append("\r\n")
        sb.append("Content-Type: text/plain\r\n")
        sb.append("Content-Length: ").append(bytes.size).append("\r\n")
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray())
        out.write(bytes)
        out.flush()
    }

    private fun readHeader(input: InputStream): String? {
        val buf = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (buf.isEmpty()) null else buf.toString()
            buf.append(c.toChar())
            val n = buf.length
            if (n >= 4 &&
                buf[n - 4] == '\r' && buf[n - 3] == '\n' &&
                buf[n - 2] == '\r' && buf[n - 1] == '\n'
            ) return buf.toString()
            if (n > 16384) return buf.toString()
        }
    }

    /** 便捷：从连接 + 目录项构造 source（SMB / WebDAV 通用） */
    fun sourceFor(conn: Connection, path: String, size: Long): RandomAccessSource =
        RemoteFsFactory.create(conn).openRandom(path, size)
}
