package com.nas.remotefiles

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.Protocol
import com.nas.remotefiles.model.RemoteEntry
import com.nas.remotefiles.net.RemoteFs
import com.nas.remotefiles.net.RemoteFsFactory
import com.nas.remotefiles.util.friendlyError
import com.nas.remotefiles.util.humanSize
import com.nas.remotefiles.util.mimeOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "RfsDownload"
private const val DL_DIR = "远程文件管理"

enum class DownloadState { RUNNING, PAUSED, DONE, FAILED, CANCELLED }

data class DownloadTask(
    val id: String,
    val name: String,
    val path: String,
    val size: Long,
    val mime: String,
    val conn: Connection,
    /** MediaStore Downloads 的 uri 字符串；低版本为文件绝对路径。用于续写、打开、删文件 */
    val targetKey: String,
    val state: DownloadState,
    val done: Long,
    val speedBps: Long,
    val where: String?,
    val error: String?,
    val startedAt: Long,
    val finishedAt: Long?
) {
    val fraction: Float get() = if (size > 0) (done.toFloat() / size).coerceIn(0f, 1f) else 0f
    val percent: Int get() = (fraction * 100f).toInt()
    val isActive: Boolean get() = state == DownloadState.RUNNING
    val isFinished: Boolean get() = state == DownloadState.DONE || state == DownloadState.FAILED || state == DownloadState.CANCELLED
    fun isMediaStore(): Boolean = targetKey.startsWith("content://")
    fun displayDone(): String = humanSize(done).ifEmpty { "0 B" }
    fun displaySize(): String = if (size > 0) humanSize(size) else "未知大小"

    fun detail(): String = when (state) {
        DownloadState.RUNNING -> buildString {
            append(if (size > 0) "${displayDone()} / ${displaySize()}" else "已下载 ${displayDone()}")
            if (speedBps > 0) {
                append(" · ${humanSize(speedBps)}/s")
                val remainMs = if (size > done) (size - done) * 1000L / speedBps else 0L
                if (remainMs in 1_000L..86_399_000L) {
                    val s = remainMs / 1000
                    append(" · 剩余 ")
                    append(if (s >= 60) "${s / 60} 分 ${s % 60} 秒" else "$s 秒")
                }
            }
        }
        DownloadState.PAUSED -> "已暂停 · ${displayDone()} / ${displaySize()}"
        DownloadState.DONE -> "已保存到 ${where.orEmpty()}"
        DownloadState.CANCELLED -> "已取消 · 本地文件已删除"
        DownloadState.FAILED -> "失败：${error.orEmpty()}"
    }
}

/** 暂停信号：IOException 子类，能从 copyTo 内部穿透（两个 Fs 的 download 都 catch IOException→wrap） */
internal class DownloadPausedException : IOException("下载已暂停")
/** 取消信号 */
internal class DownloadCancelledException : IOException("下载已取消")

/** 计数 + 可暂停/取消的输出流。written 从 baseOffset 起算，回调/计数都是绝对字节 */
internal class CountingOutputStream(
    private val delegate: OutputStream,
    private val baseOffset: Long,
    private val onProgress: (Long) -> Unit,
    private val control: () -> Int   // 0=继续 1=暂停 2=取消
) : OutputStream() {
    private val written = AtomicLong(baseOffset)
    private val lastEmitMs = AtomicLong(0L)

    override fun write(b: Int) { checkControl(); delegate.write(b); written.incrementAndGet(); emit() }
    override fun write(b: ByteArray, off: Int, len: Int) {
        checkControl(); delegate.write(b, off, len); written.addAndGet(len.toLong()); emit()
    }
    override fun flush() = delegate.flush()
    override fun close() = delegate.close()
    fun count(): Long = written.get()

    private fun checkControl() {
        when (control()) {
            1 -> throw DownloadPausedException()
            2 -> throw DownloadCancelledException()
        }
    }
    private fun emit() {
        val now = System.currentTimeMillis()
        if (now - lastEmitMs.get() >= 180) { lastEmitMs.set(now); onProgress(written.get()) }
    }
}

/**
 * 目标文件生命周期：整个下载过程直接写 MediaStore Downloads 的那个 Uri
 * （暂停保留 IS_PENDING=1 半成品、续传 append 写同一 Uri、完成 publish 置 0），
 * 零拷贝、断点精确。低版本落公共下载目录的普通 File。
 */
internal object DownloadTarget {
    fun create(context: Context, name: String, mime: String): String {
        val safe = name.replace('/', '_')
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safe)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$DL_DIR")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法创建下载文件")
            return uri.toString()
        }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), DL_DIR).apply { mkdirs() }
        return File(dir, safe).absolutePath
    }

    fun openAppend(context: Context, key: String): OutputStream {
        if (key.startsWith("content://")) {
            // "wa" = write + append：续传时从文件尾接着写
            return context.contentResolver.openOutputStream(Uri.parse(key), "wa")
                ?: throw IOException("无法写入下载文件")
        }
        return FileOutputStream(File(key), true)
    }

    fun publish(context: Context, key: String) {
        if (!key.startsWith("content://")) return
        val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        runCatching { context.contentResolver.update(Uri.parse(key), values, null, null) }
    }

    fun deleteFile(context: Context, key: String) {
        runCatching {
            if (key.startsWith("content://")) context.contentResolver.delete(Uri.parse(key), null, null)
            else File(key).delete()
        }
    }

    fun size(context: Context, key: String): Long {
        if (key.startsWith("content://")) {
            // IS_PENDING=1 的半成品：MediaStore 的 SIZE 列常返回 0（尚未 publish），
            // 必须读 fd 的 statSize 才拿得到底层真实字节数；否则续传 from 算成 0、
            // 把整份数据 append 到半成品后面，产出一个损坏的超长文件。
            runCatching {
                context.contentResolver.openFileDescriptor(Uri.parse(key), "r")?.use { it.statSize } ?: 0L
            }.getOrNull()?.let { if (it > 0) return it }
            // 兜底：部分机型 fd 打不开时再查 SIZE 列
            return runCatching {
                context.contentResolver.query(Uri.parse(key), arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getLong(c.getColumnIndex(MediaStore.MediaColumns.SIZE)) else 0L }
                    ?: 0L
            }.getOrDefault(0L)
        }
        return runCatching { File(key).length() }.getOrDefault(0L)
    }

    /** 供外部应用打开该文件的 Uri（低版本用 FileProvider 规避 file:// 暴露） */
    fun contentUri(context: Context, key: String, mime: String): Uri {
        if (key.startsWith("content://")) return Uri.parse(key)
        val f = File(key)
        return FileProvider.getUriForFile(context, context.packageName + ".fileprovider", f)
    }
}

/**
 * 进程级下载任务仓库 + 持久化。
 * 切页面/切连接/重启 App 都不丢历史；进行中的任务重启后转 PAUSED 可手动续传。
 */
object DownloadManager {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    /** id -> (暂停标志, 取消标志)；仅活动任务在 */
    private val pauseFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val jobs = ConcurrentHashMap<String, Job>()
    private val samples = ConcurrentHashMap<String, Pair<Long, Long>>()
    private val seq = AtomicLong(0)

    private var appCtx: Context? = null
    private var loaded = false
    /** 前台保活服务当前是否已拉起（只在 0→1 / 1→0 时切换） */
    private var keepAliveOn = false

    fun init(context: Context) {
        appCtx = context.applicationContext
        if (loaded) return
        loaded = true
        loadFromDisk(context.applicationContext)
    }

    fun activeCount(): Int = _tasks.value.count { it.state == DownloadState.RUNNING }

    /**
     * 有活动传输就拉起前台服务、没有就收掉。
     * 只在状态真正变化时切换，避免每次进度回调都 startService。
     */
    private fun syncKeepAlive(app: Context) {
        val active = activeCount()
        if (active > 0) {
            if (!keepAliveOn) {
                keepAliveOn = true
                TransferKeepAliveService.start(app)
                Log.i(TAG, "keepalive on (active=$active)")
            }
        } else {
            if (keepAliveOn) {
                keepAliveOn = false
                TransferKeepAliveService.stop(app)
                Log.i(TAG, "keepalive off")
            }
        }
    }

    fun enqueue(context: Context, conn: Connection, e: RemoteEntry): String {
        init(context)
        val app = context.applicationContext
        val id = "dl-${seq.incrementAndGet()}-${System.currentTimeMillis()}"
        val key = DownloadTarget.create(app, e.name, mimeOf(e.name))
        val task = DownloadTask(
            id = id, name = e.name, path = e.path, size = e.size, mime = mimeOf(e.name),
            conn = conn, targetKey = key, state = DownloadState.RUNNING, done = 0L,
            speedBps = 0L, where = null, error = null, startedAt = System.currentTimeMillis(), finishedAt = null
        )
        synchronized(lock) { _tasks.value = listOf(task) + _tasks.value }
        persist()
        Log.i(TAG, "enqueue id=$id name=${e.name} size=${e.size} key=$key")
        launchTransfer(app, id, from = 0L)
        return id
    }

    /** 暂停：仅进行中 */
    fun pause(id: String) {
        val t = find(id) ?: return
        if (t.state != DownloadState.RUNNING) return
        val flag = pauseFlags[id]
        if (flag != null) flag.set(true)
        else {
            // 没有活跃传输（僵尸态）→ 直接落地 PAUSED，避免点了没反应
            update(id) { it.copy(state = DownloadState.PAUSED, speedBps = 0L) }
            persist()
        }
        Log.i(TAG, "pause requested id=$id")
    }

    /** 继续：从文件真实大小断点续传；半成品缺失/异常则重建空文件从头下（绝不往残缺文件尾部 append） */
    fun resume(context: Context, id: String) {
        init(context)
        val app = context.applicationContext
        val t = find(id) ?: return
        if (t.state == DownloadState.RUNNING) return

        // 目标 uri 被清了（上次不支持续传从头下）→ 重建空文件
        if (t.targetKey.isBlank()) {
            recreateAndStart(app, id, t)
            return
        }

        val realSize = DownloadTarget.size(app, t.targetKey)
        val resumable = realSize > 0 && (t.size <= 0 || realSize <= t.size)
        if (!resumable) {
            // 文件没了 / 为空 / 比预期还大：删掉重建，从头写空文件。
            // 关键：from 必须严格等于文件真实字节数，否则 "wa" 追加会把整份接到旧数据后面产出损坏文件。
            Log.w(TAG, "resume id=$id 半成品不可用(realSize=$realSize size=${t.size})，重建从头下")
            recreateAndStart(app, id, t)
            return
        }

        // from == 文件真实尾部，downloadRange 从 realSize 拉、append 正好接上，字节连续不重下
        update(id) { it.copy(state = DownloadState.RUNNING, done = realSize, error = null, where = null, finishedAt = null) }
        persist()
        Log.i(TAG, "resume id=$id realSize=$realSize from=$realSize (记录 done=${t.done})")
        launchTransfer(app, id, from = realSize)
    }

    /** 删旧半成品 + 建空文件 + 从头下 */
    private fun recreateAndStart(app: Context, id: String, t: DownloadTask) {
        if (t.targetKey.isNotBlank()) DownloadTarget.deleteFile(app, t.targetKey)
        val key = DownloadTarget.create(app, t.name, t.mime)
        update(id) { it.copy(targetKey = key, done = 0L, state = DownloadState.RUNNING,
            error = null, where = null, finishedAt = null) }
        persist()
        launchTransfer(app, id, from = 0L)
    }

    /**
     * 取消：删半成品 + 移除记录。取消是用户主动放弃，没下载完就不该在下载管理里
     * 留下任何痕迹（既不留文件，也不留「已取消」空卡片）。
     */
    fun cancel(context: Context, id: String) {
        init(context)
        val app = context.applicationContext
        val t = find(id) ?: return
        val flag = if (t.state == DownloadState.RUNNING) cancelFlags[id] else null
        if (flag != null) {
            // 传输中：置取消标志，transfer 中断后在 finalize("cancelled") 里删文件+删记录
            flag.set(true)
        } else {
            // 无活跃传输（暂停/失败/僵尸态）：立即删半成品并移除记录
            DownloadTarget.deleteFile(app, t.targetKey)
            removeFromList(id)
        }
        Log.i(TAG, "cancel requested id=$id (file + record removed)")
    }

    /** 删除本地文件 + 记录（历史项） */
    fun deleteFile(context: Context, id: String) {
        init(context)
        val app = context.applicationContext
        val t = find(id) ?: return
        if (t.state == DownloadState.RUNNING) cancelFlags[id]?.set(true)
        DownloadTarget.deleteFile(app, t.targetKey)
        removeFromList(id)
        Log.i(TAG, "deleted file+record id=$id")
    }

    /** 只删记录、保留本地文件 */
    fun deleteRecordOnly(id: String) {
        removeFromList(id)
        Log.i(TAG, "deleted record only id=$id")
    }

    fun clearFinishedRecords() {
        synchronized(lock) { _tasks.value = _tasks.value.filter { !it.isFinished } }
        persist()
        Log.i(TAG, "cleared finished records")
    }

    private fun removeFromList(id: String) {
        synchronized(lock) { _tasks.value = _tasks.value.filterNot { it.id == id } }
        persist()
    }

    /**
     * 控制异常可能被 Fs 层 wrap() 重新包成普通 IOException（原异常保留在 cause 链里），
     * 直接 `is DownloadPausedException` 会漏判 → 暂停/取消被误报成"失败"、状态错乱。
     * 这里沿 cause 链找，无论包几层都能识别。
     */
    private fun hasControlCause(e: Throwable, clazz: Class<out Throwable>): Boolean {
        var cur: Throwable? = e
        var depth = 0
        while (cur != null && depth < 12) {
            if (clazz.isInstance(cur)) return true
            cur = cur.cause
            depth++
        }
        return false
    }
    private fun isPaused(e: Throwable) = hasControlCause(e, DownloadPausedException::class.java)
    private fun isCancelled(e: Throwable) = hasControlCause(e, DownloadCancelledException::class.java)

    /** 实际传输。from>0 走 downloadRange 追加；CountingOutputStream 从 from 起算绝对进度 */
    private fun launchTransfer(app: Context, id: String, from: Long) {
        jobs.remove(id)?.cancel()
        val pauseFlag = AtomicBoolean(false)
        val cancelFlag = AtomicBoolean(false)
        pauseFlags[id] = pauseFlag
        cancelFlags[id] = cancelFlag
        val job = appScope.launch {
            var fs: RemoteFs? = null
            var stream: OutputStream? = null
            var counting: CountingOutputStream? = null
            var outcome = "done"
            var errMsg: String? = null
            var rangeUnsupported = false
            try {
                val t = find(id) ?: return@launch
                fs = RemoteFsFactory.create(t.conn)
                stream = DownloadTarget.openAppend(app, t.targetKey)
                counting = CountingOutputStream(
                    stream!!, from,
                    onProgress = { absolute -> onBytes(id, absolute) },
                    control = { if (cancelFlag.get()) 2 else if (pauseFlag.get()) 1 else 0 }
                )
                if (from > 0) {
                    try {
                        fs!!.downloadRange(t.path, counting!!, from)
                    } catch (e: IOException) {
                        // 控制异常被 Fs 层 wrap() 包成普通 IOException，必须用 cause 链识别，
                        // 否则暂停会被误判成"不支持 Range"→ 清掉半成品从头下（白费流量）。
                        if (!isPaused(e) && !isCancelled(e)) rangeUnsupported = true
                        throw e
                    }
                } else {
                    fs!!.download(t.path, counting!!)
                }
            } catch (e: Throwable) {
                outcome = when {
                    isCancelled(e) -> "cancelled"
                    isPaused(e) -> "paused"
                    else -> { errMsg = friendlyError(e); "failed" }
                }
            } finally {
                val absolute = counting?.count() ?: from
                runCatching { stream?.flush() }
                runCatching { stream?.close() }
                runCatching { fs?.close() }
                samples.remove(id)
                pauseFlags.remove(id)
                cancelFlags.remove(id)
                jobs.remove(id)
                finalize(app, id, outcome, errMsg, absolute, rangeUnsupported)
            }
        }
        jobs[id] = job
        // 任务刚进 RUNNING：拉起前台保活，切后台不再被系统冻结
        syncKeepAlive(app)
    }

    private fun finalize(app: Context, id: String, outcome: String, errMsg: String?, absoluteDone: Long, rangeUnsupported: Boolean) {
        val t = find(id) ?: return   // 可能已被 deleteFile/deleteRecordOnly 移出
        if (t.state == DownloadState.CANCELLED && outcome != "cancelled") return // 外部已取消
        onBytesSilent(id, absoluteDone)
        when (outcome) {
            "done" -> {
                DownloadTarget.publish(app, t.targetKey)
                val where = if (t.isMediaStore()) "$DL_DIR/${t.name}" else t.targetKey
                update(id) {
                    it.copy(state = DownloadState.DONE,
                        done = if (it.size > 0) it.size else absoluteDone,
                        speedBps = 0L, where = where, finishedAt = System.currentTimeMillis())
                }
                Log.i(TAG, "done id=$id bytes=$absoluteDone")
            }
            "paused" -> {
                update(id) { it.copy(state = DownloadState.PAUSED, speedBps = 0L) }
                Log.i(TAG, "paused id=$id done=$absoluteDone")
            }
            "cancelled" -> {
                // 取消 = 删文件 + 删记录，下载管理里不留「已取消」空卡片
                DownloadTarget.deleteFile(app, t.targetKey)
                removeFromList(id)
                Log.i(TAG, "cancelled id=$id (file + record removed)")
            }
            "failed" -> {
                if (rangeUnsupported) {
                    DownloadTarget.deleteFile(app, t.targetKey)
                    update(id) {
                        it.copy(state = DownloadState.FAILED, done = 0L, targetKey = "",
                            error = "服务端不支持断点续传，重试将从头下载", speedBps = 0L,
                            finishedAt = System.currentTimeMillis())
                    }
                } else {
                    update(id) {
                        it.copy(state = DownloadState.FAILED, error = errMsg, speedBps = 0L,
                            finishedAt = System.currentTimeMillis())
                    }
                }
                Log.w(TAG, "failed id=$id err=$errMsg rangeUnsupported=$rangeUnsupported")
            }
        }
        persist()
        // 任务离场后重新评估：全部结束就收掉前台保活服务
        syncKeepAlive(app)
    }

    private fun onBytes(id: String, absolute: Long) {
        val now = System.currentTimeMillis()
        val prev = samples[id]
        val bps = if (prev != null && now > prev.second) ((absolute - prev.first) * 1000L / (now - prev.second)).coerceAtLeast(0L) else 0L
        samples[id] = absolute to now
        update(id) { it.copy(done = absolute, speedBps = bps) }
    }

    private fun onBytesSilent(id: String, absolute: Long) {
        update(id) { it.copy(done = absolute) }
    }

    private fun find(id: String): DownloadTask? = _tasks.value.firstOrNull { it.id == id }

    private fun update(id: String, block: (DownloadTask) -> DownloadTask) {
        synchronized(lock) {
            val list = _tasks.value
            val idx = list.indexOfFirst { it.id == id }
            if (idx >= 0) {
                val next = list.toMutableList()
                next[idx] = block(next[idx])
                _tasks.value = next
            }
        }
    }

    // ---------- 打开 / 在文件夹中查看 ----------

    /** 点已完成条目：用系统应用打开该文件 */
    fun openFile(context: Context, t: DownloadTask) {
        val uri = DownloadTarget.contentUri(context, t.targetKey, t.mime)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, t.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.clipData = android.content.ClipData.newRawUri(t.name, uri)
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            // 没有对应应用时，退化为打开所在文件夹
            showInFolder(context, t)
        }
    }

    /** 打开系统文件管理器，定位到「下载/远程文件管理」文件夹 */
    fun showInFolder(context: Context, t: DownloadTask) {
        val folderDoc = "raw:/storage/emulated/0/Download/$DL_DIR"
        val treeUri = DocumentsContract.buildDocumentUri("com.android.providers.downloads.documents", folderDoc)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(treeUri, DocumentsContract.Document.MIME_TYPE_DIR)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
            return
        } catch (_: Throwable) {
        }
        // 兜底：直接打开 Downloads 根目录
        try {
            val root = Uri.parse("content://com.android.providers.downloads.documents/document/raw%3A%2Fstorage%2Femulated%2F0%2FDownload")
            context.startActivity(Intent(Intent.ACTION_VIEW)
                .setDataAndType(root, "vnd.android.document/directory")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Throwable) {
            Log.w(TAG, "showInFolder failed: ${e.message}")
        }
    }

    // ---------- 持久化 ----------

    private fun prefs(context: Context) = context.getSharedPreferences("rfs_downloads", Context.MODE_PRIVATE)

    private fun persist() {
        val ctx = appCtx ?: return
        val arr = JSONArray()
        _tasks.value.forEach { arr.put(toJson(it)) }
        prefs(ctx).edit().putString("list", arr.toString()).apply()
    }

    private fun loadFromDisk(context: Context) {
        val raw = prefs(context).getString("list", null) ?: return
        val list = runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { runCatching { fromJson(arr.getJSONObject(it)) }.getOrNull() }
        }.getOrDefault(emptyList())
        // 旧版本（≤v1.27）取消会落地一条 CANCELLED 空记录，用户升级后不应再看到它：
        // 剔除这类历史项，并兜底删掉可能残留的半成品文件（若当时没删干净）。
        val restored = list.mapNotNull {
            when (it.state) {
                DownloadState.CANCELLED -> {
                    DownloadTarget.deleteFile(context, it.targetKey)
                    Log.i(TAG, "drop stale CANCELLED record id=${it.id}")
                    null
                }
                DownloadState.RUNNING -> it.copy(state = DownloadState.PAUSED, speedBps = 0L, error = null)
                else -> it
            }
        }
        synchronized(lock) { _tasks.value = restored }
        // 立即落盘，避免下次启动又把旧 CANCELLED 记录读回来
        persist()
        Log.i(TAG, "restored ${restored.size} tasks from disk")
    }

    private fun toJson(t: DownloadTask) = JSONObject().apply {
        put("id", t.id); put("name", t.name); put("path", t.path); put("size", t.size)
        put("mime", t.mime); put("targetKey", t.targetKey); put("state", t.state.name)
        put("done", t.done); put("where", t.where ?: ""); put("error", t.error ?: "")
        put("startedAt", t.startedAt); put("finishedAt", t.finishedAt ?: 0L)
        put("conn", JSONObject().apply {
            put("id", t.conn.id); put("name", t.conn.name); put("protocol", t.conn.protocol.name)
            put("host", t.conn.host); put("port", t.conn.port); put("share", t.conn.share)
            put("user", t.conn.user); put("password", t.conn.password)
            put("useSmb1", t.conn.useSmb1); put("domain", t.conn.domain); put("https", t.conn.https)
        })
    }

    private fun fromJson(o: JSONObject): DownloadTask {
        val c = o.getJSONObject("conn")
        val conn = Connection(
            id = c.optString("id", ""), name = c.optString("name", ""),
            protocol = runCatching { Protocol.valueOf(c.optString("protocol", "WEBDAV")) }.getOrDefault(Protocol.WEBDAV),
            host = c.optString("host", ""), port = c.optInt("port", 5005), share = c.optString("share", ""),
            user = c.optString("user", ""), password = c.optString("password", ""),
            useSmb1 = c.optBoolean("useSmb1", false), domain = c.optString("domain", ""), https = c.optBoolean("https", false)
        )
        return DownloadTask(
            id = o.getString("id"), name = o.getString("name"), path = o.getString("path"),
            size = o.optLong("size", 0L), mime = o.optString("mime", "application/octet-stream"),
            conn = conn, targetKey = o.optString("targetKey", ""),
            state = runCatching { DownloadState.valueOf(o.getString("state")) }.getOrDefault(DownloadState.FAILED),
            done = o.optLong("done", 0L), speedBps = 0L,
            where = o.optString("where", "").ifBlank { null },
            error = o.optString("error", "").ifBlank { null },
            startedAt = o.optLong("startedAt", 0L),
            finishedAt = o.optLong("finishedAt", 0L).takeIf { it > 0 }
        )
    }
}
