package com.nas.remotefilestv

import com.nas.remotefiles.net.RandomAccessSource
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * 本机小 HTTP 服务：把 NAS 上的文件挂成 http://127.0.0.1:port/f/<key>。
 *
 * 为什么电视版要用它：老盒子上的播放器基本都只认 http / 本地文件，
 * 而 SMB 随机读、WebDAV Range 这些我们自己实现的东西它不认。
 * 于是这里做个「翻译层」——播放器按需发 Range 请求，我们再按需向 NAS 取，
 * 全程不落盘，几 G 的片子也是秒开、可拖动。
 */
class LocalHttpServer {

    class Entry(
        val size: Long,
        val mime: String,
        val open: () -> RandomAccessSource
    )

    private val files = ConcurrentHashMap<String, Entry>()
    private val sources = ConcurrentHashMap<String, RandomAccessSource>()
    private val sourceLock = Any()

    private var serverSocket: ServerSocket? = null
    @Volatile private var running = false

    var port: Int = 0
        private set

    fun start() {
        if (running) return
        val ss = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        port = ss.localPort
        running = true
        Thread({ acceptLoop(ss) }, "tv-http-accept").apply {
            isDaemon = true
            start()
        }
    }

    /** 注册一个文件，返回可以交给播放器的地址 */
    fun register(key: String, entry: Entry): String {
        files[key] = entry
        return "http://127.0.0.1:$port/f/$key"
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        files.clear()
        synchronized(sourceLock) {
            sources.values.forEach { runCatching { it.close() } }
            sources.clear()
        }
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running) {
            val socket = try {
                ss.accept()
            } catch (e: Throwable) {
                break
            }
            Thread({ handle(socket) }, "tv-http-conn").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = 20000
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
            val key = rawPath.substringBefore('?').trim('/').removePrefix("f/")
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
            // 诊断：seek 会带 Range bytes=X-（开区间），start 即拖动落点，是最关键线索
            if (partial && start > 0) {
                android.util.Log.w("TvHttp", "SEEK start=$start length=$length range=$rangeHeader")
            } else {
                android.util.Log.w("TvHttp", "OPEN start=$start length=$length range=$rangeHeader")
            }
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

            val source = try {
                obtainSource(key, entry)
            } catch (e: Throwable) {
                // 头已经发出去了，只能断开让播放器自己报错
                android.util.Log.w("TvHttp", "open source failed", e)
                return
            }

            val buf = ByteArray(64 * 1024)
            var pos = start
            var remaining = length
            var stalls = 0
            var nextLog = start + 4 * 1024 * 1024L // 每 4MB 打一次进度，避免刷屏
            // 铁律：响应头已经声明了 Content-Length，就「必须写满 length 字节才能关连接」。
            // 旧版一次读失败就 break，播放器发现收到的字节少于声明值，直接判定流损坏停播
            // ——这正是公网「播几秒就断」在电视端的根因。现在底层 RandomAccessSource 已把
            // 单次网络问题收敛为「返回已读部分 / -1」，这里持续续读直到填满或真到文件尾，
            // 把抖动全部挡在连接内部，绝不拖欠播放器已承诺的字节。
            while (running && remaining != 0L) {
                val want = if (remaining < 0) buf.size else minOf(buf.size.toLong(), remaining).toInt()
                if (want <= 0) break
                val n = try {
                    source.read(pos, buf, 0, want)
                } catch (e: Throwable) {
                    -1
                }
                if (n > 0) {
                    out.write(buf, 0, n)
                    pos += n
                    if (remaining > 0) remaining -= n
                    stalls = 0
                    if (pos >= nextLog) {
                        android.util.Log.w("TvHttp", "stream pos=$pos/$total remaining=$remaining")
                        nextLog = pos + 4 * 1024 * 1024L
                    }
                    continue
                }
                // n<=0：还没写满声明的长度，绝不能提前 break。原地退避续读。
                // 真到文件尾（size 已知且 pos>=size）才允许结束。
                if (total > 0 && pos >= total) break
                if (total <= 0) break // 长度未知的退化流：读不出即结束，避免无限挂起
                stalls++
                if (stalls % 10 == 0) {
                    android.util.Log.w("TvHttp", "stall at pos=$pos stalls=$stalls remaining=$remaining")
                }
                if (stalls > 200) { // 极端兜底：彻底断网，避免无限挂起
                    android.util.Log.w("TvHttp", "give up at $pos after $stalls stalls")
                    break
                }
                try { Thread.sleep(minOf(200L * stalls, 1500L)) } catch (_: InterruptedException) { break }
            }
            out.flush()
            if (remaining == 0L) {
                android.util.Log.w("TvHttp", "DONE start=$start wrote-to=$pos")
            } else {
                android.util.Log.w("TvHttp", "END-EARLY start=$start pos=$pos remaining=$remaining stalls=$stalls")
            }
        } catch (e: Throwable) {
            android.util.Log.w("TvHttp", "conn end: ${e.message}")
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun obtainSource(key: String, entry: Entry): RandomAccessSource {
        sources[key]?.let { return it }
        synchronized(sourceLock) {
            sources[key]?.let { return it }
            val s = entry.open()
            sources[key] = s
            return s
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
            // 注意：必须把刚读到的这个字符也算进去，否则会多等一个字节（GET 没有 body，直接卡死）
            val n = buf.length
            if (n >= 4 &&
                buf[n - 4] == '\r' && buf[n - 3] == '\n' &&
                buf[n - 2] == '\r' && buf[n - 1] == '\n'
            ) {
                return buf.toString()
            }
            if (n > 16384) return buf.toString()
        }
    }
}
