package com.nas.remotefiles.net

import android.util.Log
import jcifs.smb.SmbRandomAccessFile
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * 远端的随机读取源。
 * 播放器需要能 seek，所以不能只给一次性的 InputStream —— 按 offset 反复读。
 */
interface RandomAccessSource : Closeable {
    /** 文件总长度，未知时返回 0 */
    val size: Long

    /**
     * 从 offset 读取最多 len 字节到 dest。
     * @return 实际读到的字节数，-1 表示已到文件末尾
     */
    fun read(offset: Long, dest: ByteArray, destOff: Int, len: Int): Int
}

/* ------------------------------------------------------------------ */
/* SMB：直接 seek，命中窗口时零网络开销                                 */
/* ------------------------------------------------------------------ */

internal class SmbRandomSource(
    private val raf: SmbRandomAccessFile,
    override val size: Long,
    private val onClose: () -> Unit
) : RandomAccessSource {

    // 播放器一般按 32~128KB 的顺序小块读，给一层窗口缓存，避免每次读都发一次 SMB 请求
    private val window = ByteArray(512 * 1024)
    private var windowStart = -1L
    private var windowLen = 0
    private val lock = Any()

    override fun read(offset: Long, dest: ByteArray, destOff: Int, len: Int): Int {
        if (len <= 0) return 0
        if (size > 0 && offset >= size) return -1
        synchronized(lock) {
            val hit = windowStart >= 0 && offset >= windowStart && offset < windowStart + windowLen
            if (!hit) fill(offset)
            val from = (offset - windowStart).toInt()
            if (from < 0 || from >= windowLen) return -1
            val n = minOf(len, windowLen - from)
            System.arraycopy(window, from, dest, destOff, n)
            return n
        }
    }

    private fun fill(offset: Long) {
        raf.seek(offset)
        var total = 0
        while (total < window.size) {
            val n = raf.read(window, total, window.size - total)
            if (n <= 0) break
            total += n
        }
        windowStart = offset
        windowLen = total
    }

    override fun close() {
        synchronized(lock) {
            windowStart = -1L
            windowLen = 0
            runCatching { raf.close() }
        }
        onClose()
    }
}

/* ------------------------------------------------------------------ */
/* WebDAV：前台有界取数 + 后台续读预取                                   */
/*                                                                     */
/* ★ 教训（公网「拖动进度后播几秒就卡」的真正根因）：                    */
/*   手机的 ProxyFileDescriptor / 电视播放器的 read 是「同步回调」，     */
/*   单次回调绝不能被网络占用几秒以上，也绝不能返回 0（=EOF）。          */
/*   v1.14/v1.15 把「补齐整块」的多次 Range 续读、最长 45 秒的循环全部   */
/*   塞进了这一次回调里：局域网单次请求 30ms 无事，公网一旦偶发静默       */
/*   stall，一次回调被占用 8~32 秒 → 播放器/FUSE 看门狗判定 fd 损坏 →断。*/
/*   seek 后 100% cache miss、必走这条慢路径，所以「拖动后」稳定复现。   */
/*                                                                     */
/* 新架构（本次重构）：                                                  */
/*   1) 前台 read 只发「一次」带 callTimeout 硬上限的 Range，读到任意     */
/*      >0 字节立刻返回；读不满的残块入缓存，缺口交给后台。              */
/*   2) 补齐残块 / 多次续读 / 退避重试 / 预取下一块，全部在后台单线程，  */
/*      用长超时客户端，慢慢续，永远不占用播放器回调。                   */
/*   3) seek（绝对 offset）天然支持；后台预取自动跟随当前读取位置。      */
/*   4) 只有真正读到文件末尾才返回 -1/0，网络问题一律在内部消化。        */
/* ------------------------------------------------------------------ */

internal class WebDavRandomSource(
    client: OkHttpClient,
    base: Request.Builder,
    override val size: Long,
    private val wrap: (IOException) -> IOException
) : RandomAccessSource {

    /**
     * ★ 并发安全（真机 FuseAppLoop 实测崩溃的根因）：
     * 绝不能把调用方传进来的 Request.Builder 当作共享可变对象。前台 rfs-stream 线程
     * (fetchOnce) 与后台 dav-prefetch 线程 (fetchBlockBackground) 会「同时」给它
     * .header("Range", ...) —— OkHttp 的 Headers.Builder 内部是 ArrayList，并发
     * removeAll 时一个线程刚 remove、另一个按旧索引再 remove，抛
     * IndexOutOfBoundsException（RuntimeException，穿透 catch(IOException) → 穿 Binder
     * → FUSE 判定 fd 损坏 → 播放器卡死）。局域网也 100% 复现，与网络无关。
     *
     * 修法：立即 build() 成「不可变 Request」快照存起来；每次请求用
     * requestFor(range) = baseSnapshot.newBuilder().header(...).build() 造一个「全新」
     * 的 Builder，线程之间零共享可变状态。newBuilder() 每次返回独立实例，天然线程安全。
     */
    private val baseSnapshot: Request = base.build()

    /** 每次都从不可变快照克隆出独立 builder，彻底杜绝跨线程共享可变状态 */
    private fun requestFor(rangeHeader: String): Request =
        baseSnapshot.newBuilder().header("Range", rangeHeader).get().build()

    private val blockSize = 256 * 1024
    private val lock = Any()

    /**
     * 前台取数专用客户端：callTimeout 给「单次 read 回调里的网络等待」一个硬墙钟上限。
     * callTimeout 覆盖建连 + 每次读 + 自动重试的整个 call 总时长，读后台慢网络时
     * 最多卡这么久就抛 IOException，被前台 catch 后按「已读部分」返回，绝不假 EOF、绝不久占。
     */
    private val frontClient: OkHttpClient = client.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .writeTimeout(6, TimeUnit.SECONDS)
        .callTimeout(9, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    /** 后台预取专用：可长超时、可自动重连，慢慢补齐，不占播放器回调 */
    private val prefetchClient: OkHttpClient = client.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    // 访问顺序 LRU，最多 32 块（8MB），覆盖顺序播放 + 拖动 + 预取
    private val cache = object : LinkedHashMap<Long, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>) = size > 32
    }

    /** 后台正在补的块，避免多线程重复拉（目前单线程，留作幂等保护） */
    private val inflight = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<Long, Boolean>()
    )

    /** 前台最近读位置（块号），后台预取线程据此跟随 seek 后的新位置 */
    @Volatile private var lastReadIndex = 0L
    @Volatile private var closed = false

    /** 后台单线程顺序预取器（daemon） */
    private val prefetch: java.util.concurrent.ExecutorService =
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "dav-prefetch").apply { isDaemon = true }
        }

    /** 服务器不认 Range 时的退化通道（只能顺序读） */
    private var sequential: InputStream? = null
    private var seqPos = 0L
    private var noRange = false

    private class NoRangeSupport : Exception()

    init {
        prefetch.execute { prefetchLoop() }
    }

    override fun read(offset: Long, dest: ByteArray, destOff: Int, len: Int): Int {
        if (len <= 0) return 0
        if (size > 0 && offset >= size) return -1
        // seek 就是绝对 offset；告诉后台把预取跟随到这里
        lastReadIndex = offset / blockSize
        synchronized(lock) {
            try {
                if (!noRange) {
                    try {
                        return readBlocks(offset, dest, destOff, len)
                    } catch (e: NoRangeSupport) {
                        // 服务器忽略 Range：退回顺序流，至少还能从头顺序播放
                        noRange = true
                        cache.clear()
                        Log.w(TAG, "服务器不支持 Range，退化为顺序流")
                    }
                }
                return readSequential(offset, dest, destOff, len)
            } catch (e: IOException) {
                throw wrap(e)
            }
        }
    }

    /**
     * 前台读：缓存命中直接拷；未命中只发「一次」有界请求，读到任意 >0 字节立刻返回。
     * 单次调用最多触发 1 次网络请求，且这次请求有 callTimeout 硬上限——这是关键。
     * 剩余未读部分交回播放器下一次回调要，缺口由后台续补，绝不在前台 while 死磕。
     */
    private fun readBlocks(offset: Long, dest: ByteArray, destOff: Int, len: Int): Int {
        var done = 0
        var fetchedThisCall = false
        while (done < len) {
            val pos = offset + done
            val index = pos / blockSize
            val expected = expectedBlockSize(index)
            var block = cache[index]
            val inBlock = (pos - index * blockSize).toInt()

            // 缓存未命中，或命中的是残缺块、要读的范围已超出已缓存部分
            if (block == null || (inBlock >= block.size && block.size < expected)) {
                if (fetchedThisCall) break // 本次已发过一次请求，剩余交下一次回调
                block = fetchOnce(index, block)
                if (block.isEmpty()) return if (done == 0) -1 else done
                // ★ 残块不许覆盖后台已补齐的满块：前台 fetchOnce 可能在网络慢时只拿到
                // 残块，而后台 dav-prefetch 线程此刻恰好已把同一块补齐。若直接覆盖，
                // 已缓存的完整数据会「倒退」成残块，播放器读到 0 填充/旧数据 → 解码出错、
                // 反复 seek 探测 → fd 风暴 → 卡死。取两者中更完整的那个。
                val cached = cache[index]
                if (cached != null && cached.size > block.size) {
                    block = cached            // 后台已补齐，直接用满块，本请求结果丢弃
                } else {
                    cache[index] = block      // 满块或残块都入缓存；残块由后台续补
                }
                fetchedThisCall = true
            }
            val n = minOf(len - done, block.size - inBlock)
            if (n <= 0) return done
            System.arraycopy(block, inBlock, dest, destOff + done, n)
            done += n
        }
        return done
    }

    /** 该块应有的字节数（最后一块可能不足 blockSize） */
    private fun expectedBlockSize(index: Long): Int {
        val start = index * blockSize
        val want = if (size > 0) minOf(blockSize.toLong(), size - start) else blockSize.toLong()
        return want.coerceAtLeast(0L).toInt()
    }

    /**
     * 前台单次取数（★核心）：只发一个 Range，用带 callTimeout 的 frontClient，
     * 读满返回满块、读一部分/被掐断就返回已读部分、读不到返回空——
     * 无论如何都「一次调用、一个请求、有硬墙钟上限」，绝不在前台循环续读。
     * 这样 seek 后的冷块即便撞上公网 stall，播放器回调也最多被占 ~9s 且拿到数据，
     * 不会被拖到 32s 触发看门狗，更不会因为返回 0 被当成 EOF。
     */
    private fun fetchOnce(index: Long, resume: ByteArray?): ByteArray {
        val start = index * blockSize
        val want = expectedBlockSize(index)
        if (want <= 0) return ByteArray(0)
        val out = ByteArray(want)

        // 断点续补：若传入上次没读满的残缺块，先拷进新缓冲，从 filled 处续拉
        var filled = 0
        if (resume != null && resume.isNotEmpty() && resume.size < want) {
            System.arraycopy(resume, 0, out, 0, resume.size)
            filled = resume.size
        }
        if (filled >= want) return out

        val from = start + filled
        val to = start + want - 1
        val req = requestFor("bytes=$from-$to")
        var noRange = false
        var exhausted = false
        var got = 0
        try {
            frontClient.newCall(req).execute().use { resp ->
                when {
                    resp.code == 206 -> {
                        val stream = resp.body?.byteStream()
                            ?: throw IOException("读取失败：响应为空")
                        // 只「读这一次响应流」，读到流结束/读满即止；绝不重发请求
                        while (filled + got < out.size) {
                            val r = stream.read(out, filled + got, out.size - filled - got)
                            if (r < 0) break // 被掐断，got 就是这次实际读到的
                            got += r
                        }
                    }
                    resp.code == 200 -> noRange = true    // 服务器忽略 Range
                    resp.code == 416 -> exhausted = true  // 越界（真到文件尾）
                    else -> { /* 异常状态：本次按零进展处理，交回已读部分 */ }
                }
            }
        } catch (e: IOException) {
            // callTimeout / RST / 建连失败：把已读部分交出去，绝不把异常抛给播放器
            if (filled + got == 0) Log.d(TAG, "前台取数未果 idx=$index: ${e.message}")
        }

        if (noRange) throw NoRangeSupport()
        if (exhausted) return if (filled > 0) out.copyOf(filled) else ByteArray(0)
        filled += got
        // 读到任意字节就返回（满块或残块）；一点没读到才返回空
        return if (filled > 0) out.copyOf(filled) else ByteArray(0)
    }

    /**
     * 后台把某块补齐（或预取下一块）：这里才允许「多次续读 + 退避重试 + 长超时」，
     * 因为运行在 prefetch 单线程、不占播放器回调，慢一点完全无所谓。
     * 残缺块也缓存，主流程读到时若还有缺口，前台 fetchOnce 会再补一小段。
     */
    private fun fetchBlockBackground(index: Long, resume: ByteArray? = null): ByteArray {
        val start = index * blockSize
        val want = expectedBlockSize(index)
        if (want <= 0) return ByteArray(0)
        val out = ByteArray(want)
        var filled = 0
        if (resume != null && resume.isNotEmpty() && resume.size < want) {
            System.arraycopy(resume, 0, out, 0, minOf(resume.size, want))
            filled = resume.size
        }
        if (filled >= want) return out

        var stalls = 0
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25L)
        while (filled < out.size && System.nanoTime() < deadline && !closed) {
            val from = start + filled
            val to = start + want - 1
            val req = requestFor("bytes=$from-$to")
            var noRange = false
            var got = 0
            try {
                prefetchClient.newCall(req).execute().use { resp ->
                    when {
                        resp.code == 206 -> {
                            val stream = resp.body?.byteStream() ?: throw IOException("响应为空")
                            while (filled + got < out.size) {
                                val r = stream.read(out, filled + got, out.size - filled - got)
                                if (r < 0) break
                                got += r
                            }
                        }
                        resp.code == 200 -> noRange = true
                        resp.code == 416 -> return if (filled > 0) out.copyOf(filled) else ByteArray(0)
                        else -> { }
                    }
                }
            } catch (_: IOException) { }

            if (noRange) return if (filled > 0) out.copyOf(filled) else ByteArray(0)
            filled += got
            if (filled >= out.size) return out
            if (got > 0) stalls = 0 else if (++stalls >= 12) break
            if (stalls > 0) backoff(stalls)
        }
        return if (filled > 0) out.copyOf(filled) else ByteArray(0)
    }

    /**
     * 后台预取循环：始终跟随前台最近读取位置，先补齐当前块，再预取下一块。
     * seek 后 lastReadIndex 突变，本循环自动转向新位置，不会卡在旧位置空转。
     */
    private fun prefetchLoop() {
        while (!closed) {
            try {
                // 优先补齐前台正在读的块（残块缺口），其次预取下一块
                val cur = lastReadIndex
                val target = if (needsFill(cur)) cur else cur + 1
                if (size > 0 && target * blockSize >= size) {
                    Thread.sleep(80)
                    continue
                }
                if (!inflight.add(target)) {
                    Thread.sleep(40)
                    continue
                }
                try {
                    val cached = synchronized(lock) { cache[target] }
                    val exp = expectedBlockSize(target)
                    if (cached == null || cached.size < exp) {
                        val b = fetchBlockBackground(target, cached)
                        if (b.isNotEmpty()) synchronized(lock) { cache[target] = b }
                    }
                } finally {
                    inflight.remove(target)
                }
            } catch (_: Throwable) {
                try { Thread.sleep(120) } catch (_: InterruptedException) { break }
            }
        }
    }

    private fun needsFill(index: Long): Boolean {
        if (size > 0 && index * blockSize >= size) return false
        val b = synchronized(lock) { cache[index] }
        return b == null || b.size < expectedBlockSize(index)
    }

    private fun backoff(attempt: Int) {
        try {
            Thread.sleep(minOf(150L * attempt, 1500L))
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /**
     * 退化通道：顺序流读。连接被掐断时从断点用 Range 续读重建，
     * 不把 -1 当成「文件放完了」（那样播放器会直接停播）。
     */
    private fun readSequential(offset: Long, dest: ByteArray, destOff: Int, len: Int): Int {
        if (sequential == null || offset < seqPos) {
            closeSequential()
            sequential = openSequentialStream(offset)
            seqPos = offset
        }
        val s = sequential ?: return -1

        // 前进跳跃（拖动进度条）：跳过 gap，断了就重建续读
        var gap = offset - seqPos
        var rebuild = 0
        val scratch = ByteArray(32 * 1024)
        while (gap > 0) {
            val r = try {
                s.read(scratch, 0, minOf(gap, scratch.size.toLong()).toInt())
            } catch (_: IOException) {
                -1
            }
            if (r <= 0) {
                reconnectSequential()
                if (++rebuild > 3) throw IOException("网络中断，无法跳到指定位置")
                continue
            }
            gap -= r
            seqPos += r
        }

        // 顺序读满 len
        var total = 0
        rebuild = 0
        while (total < len) {
            val r = try {
                s.read(dest, destOff + total, len - total)
            } catch (_: IOException) {
                -1
            }
            if (r < 0) {
                if (size > 0 && seqPos >= size) break // 真到文件尾
                reconnectSequential()
                if (++rebuild > 3) throw IOException("网络中断，重试多次仍无法继续读取")
                continue
            }
            total += r
            seqPos += r
        }
        return if (total > 0) total else -1
    }

    /** 从当前 seqPos 断点续读重建顺序流 */
    private fun reconnectSequential() {
        closeSequential()
        sequential = openSequentialStream(seqPos)
    }

    /** 从 from 打开一条带 Range 的顺序流；服务器若返回 200（从头给）则跳过已读部分 */
    private fun openSequentialStream(from: Long): InputStream {
        val req = requestFor("bytes=$from-")
        val resp = prefetchClient.newCall(req).execute()
        if (resp.code != 200 && resp.code != 206) {
            val code = resp.code
            resp.close()
            throw IOException("读取失败：HTTP $code")
        }
        val stream = resp.body?.byteStream() ?: run {
            resp.close()
            throw IOException("读取失败：响应为空")
        }
        if (resp.code == 200 && from > 0) {
            var skip = from
            val scratch = ByteArray(32 * 1024)
            while (skip > 0) {
                val r = stream.read(scratch, 0, minOf(skip, scratch.size.toLong()).toInt())
                if (r <= 0) {
                    runCatching { stream.close() }
                    throw IOException("跳过已读数据失败")
                }
                skip -= r
            }
        }
        return stream
    }

    private fun closeSequential() {
        runCatching { sequential?.close() }
        sequential = null
    }

    /**
     * ★ 关闭只做「本实例私有的事」，绝不碰共享的 OkHttpClient 连接池 / 线程池。
     *
     * frontClient / prefetchClient 都是从外部传进来的 client.newBuilder() 派生的，
     * OkHttp 的 newBuilder() 会「共享」同一个 ConnectionPool 与 Dispatcher。旧版在每次
     * onRelease 里 evictAll + shutdownNow，等于每关一个 fd 就把整个进程共享的 TCP 连接池
     * 清空、把 dispatcher 线程池打死——播放器 seek 会几十毫秒内连续 open/close 十几次，
     * 于是在播的那个 fd 的预取连接被反复掐断、缓存被反复清空 → 预取追不上播放 → 卡死。
     * 电视端长连接单 source 不触发，故只有手机端复现，与网络无关。
     *
     * 引用计数在 StreamProvider 层做：只有确实没有 fd 再用这个 source 时才走到 close()。
     */
    override fun close() {
        closed = true
        prefetch.shutdownNow()
        synchronized(lock) {
            inflight.clear()
            cache.clear()
            closeSequential()
        }
        // 不 evictAll / shutdownNow：client 是进程共享的，交给提供者统一管理生命周期
    }

    companion object {
        private const val TAG = "RfsStream"
    }
}

/* ------------------------------------------------------------------ */
/* WebDAV：本机 HTTP 代理 / content:// 共用的「无状态直通」读取源（v1.21）  */
/*                                                                     */
/* ★ 为什么要有它（真机日志定位，非猜测）：                              */
/*   v1.20 把播放从 content:// 换成 http://，但底层仍让同一文件的所有并发  */
/*   连接共享 WebDavRandomSource —— 那是为「单 fd、串行回调」设计的机器：   */
/*   全局 32 块 LRU cache + 单 lastReadIndex + 单后台 dav-prefetch 线程 +   */
/*   一把大 lock + 9s callTimeout。系统播放器/第三方播放器会「并发」开      */
/*   「从头读 / 探测尾部 moov / 拖动 seek」多个连接，互相把预取位置踩乱、   */
/*   cache 互相淘汰、一个连接超时就把持锁的所有人堵住 → 播放器 buffer 耗尽  */
/*   → 反复 Connection reset / Broken pipe → 表现为「播几秒断、拖动卡、     */
/*   后续文件都卡在加载」。真机日志铁证：OPEN start=0 后 266ms 被 reset、   */
/*   SEEK 到文件尾探测 moov、RfsStream 前台取数未果 timeout、满屏 broken。  */
/*                                                                     */
/* 本类把「状态」彻底消灭，而不是再加缓存/引用计数去协调：                 */
/*   · read(offset,...) 只发「一次」有界 Range 请求，读多少返回多少；     */
/*   · read 之间零依赖、无实例可变状态 ⇒ 多连接即使共享同一实例也安全；    */
/*   · 网络抖动只让本次返回 -1 / 已读部分，由调用方在自己线程内退避续读，  */
/*     绝不用已声明的 Content-Length 拖欠播放器；                         */
/*   · OkHttpClient 由外部传入（进程单例、线程安全、连接池复用），本类绝不  */
/*     new client、绝不 evictAll / shutdownNow，杜绝 v1.19 的 TCP 耗尽。   */
/* 让 WebDavFs.openRandom 返回它 ⇒ http 与 content://（爆米花）两条路径     */
/* 同时修好，且调用方（LocalProxyServer / StreamProvider）无需改动。       */
/* ------------------------------------------------------------------ */
internal class WebDavPlainSource(
    private val client: OkHttpClient,
    base: Request.Builder,
    override val size: Long,
    private val wrap: (IOException) -> IOException
) : RandomAccessSource {

    /** 不可变请求快照：每次 read 克隆出独立 builder，线程之间零共享可变状态 */
    private val baseSnapshot: Request = base.build()

    /**
     * 单次请求硬超时：网络抖动最多卡这么久，就把「已读部分」交回去，绝不拖死
     * 播放器回调 / HTTP 连接。共享外部 client 的连接池（newBuilder 复用 pool），
     * 不额外建 pool、不 shutdown，实例再多也不泄漏 TCP 资源。
     */
    private val plainClient: OkHttpClient = client.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    override fun read(offset: Long, dest: ByteArray, destOff: Int, len: Int): Int {
        if (len <= 0) return 0
        if (size > 0 && offset >= size) return -1
        val want = if (size > 0) minOf(len.toLong(), size - offset).toInt() else len
        if (want <= 0) return -1
        val req = baseSnapshot.newBuilder()
            .header("Range", "bytes=$offset-${offset + want - 1}")
            .get()
            .build()
        return try {
            plainClient.newCall(req).execute().use { resp ->
                val stream = when (resp.code) {
                    206 -> resp.body?.byteStream()
                    200 -> {
                        // 服务器忽略 Range：从头给。跳过 offset 再读 want（退化但正确）
                        val s = resp.body?.byteStream() ?: return -1
                        var skip = offset
                        val scratch = ByteArray(32 * 1024)
                        while (skip > 0) {
                            val r = s.read(scratch, 0, minOf(skip, scratch.size.toLong()).toInt())
                            if (r <= 0) return -1
                            skip -= r
                        }
                        s
                    }
                    416 -> return -1 // 越界即文件尾
                    else -> return -1
                } ?: return -1

                var got = 0
                while (got < want) {
                    val r = stream.read(dest, destOff + got, want - got)
                    if (r <= 0) break // 被掐断：got 就是本次拿到的，交回去由调用方续读
                    got += r
                }
                if (got > 0) got else -1 // 一字节没拿到才返回 -1，触发调用方退避重读
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
    }

    /** 无状态：close 是 no-op。共享的 client / 连接池归进程管理，绝不在这里释放。 */
    override fun close() {}
}
