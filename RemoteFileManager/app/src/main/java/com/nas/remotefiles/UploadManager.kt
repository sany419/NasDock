package com.nas.remotefiles

import com.nas.remotefiles.util.humanSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.FilterInputStream
import java.io.InputStream
import java.util.UUID

/**
 * v1.45 上传任务登记：上传本身仍由浏览页协程执行（WebDAV PUT 不支持暂停续传），
 * 这里只记录进度供「传输」页展示。进程内保存，重启后清空（与下载历史不同）。
 */
enum class UploadState { RUNNING, DONE, FAILED }

data class UploadTask(
    val id: String,
    val name: String,
    val destPath: String,
    val size: Long,
    val done: Long = 0L,
    val state: UploadState = UploadState.RUNNING,
    val error: String? = null,
    val startedAt: Long = System.currentTimeMillis()
) {
    val fraction: Float
        get() = if (size > 0) (done.toFloat() / size).coerceIn(0f, 1f) else 0f
    val percent: Int get() = (fraction * 100).toInt()
    val isFinished: Boolean get() = state != UploadState.RUNNING

    fun detail(): String = when (state) {
        UploadState.RUNNING ->
            if (size > 0) "上传中 · ${humanSize(done)} / ${humanSize(size)}"
            else "上传中 · 已传 ${humanSize(done)}"
        UploadState.DONE -> "已完成 · ${humanSize(if (size > 0) size else done)}"
        UploadState.FAILED -> "失败" + (error?.let { " · $it" } ?: "")
    }
}

object UploadManager {
    /** 上传协程跑在进程级 scope：切到「传输」页看进度时不会被取消 */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _tasks = MutableStateFlow<List<UploadTask>>(emptyList())
    val tasks: StateFlow<List<UploadTask>> = _tasks.asStateFlow()

    fun activeCount(): Int = _tasks.value.count { it.state == UploadState.RUNNING }

    fun start(name: String, destPath: String, size: Long): String {
        val id = UUID.randomUUID().toString()
        _tasks.value = listOf(
            UploadTask(id = id, name = name, destPath = destPath, size = size)
        ) + _tasks.value
        return id
    }

    fun progress(id: String, done: Long) = update(id) { it.copy(done = done) }

    fun finish(id: String) = update(id) {
        it.copy(state = UploadState.DONE, done = if (it.size > 0) it.size else it.done)
    }

    fun fail(id: String, error: String?) = update(id) {
        it.copy(state = UploadState.FAILED, error = error)
    }

    fun clearFinished() {
        _tasks.value = _tasks.value.filter { !it.isFinished }
    }

    fun remove(id: String) {
        _tasks.value = _tasks.value.filter { it.id != id }
    }

    private fun update(id: String, block: (UploadTask) -> UploadTask) {
        _tasks.value = _tasks.value.map { if (it.id == id) block(it) else it }
    }

    /** 包一层计数流：边读边上报已传字节（节流到约每 256KB / 300ms 一次） */
    fun counting(id: String, input: InputStream): InputStream =
        object : FilterInputStream(input) {
            private var total = 0L
            private var lastEmitAt = 0L
            private var lastEmitBytes = 0L

            private fun add(n: Int) {
                if (n <= 0) return
                total += n
                val now = System.currentTimeMillis()
                if (total - lastEmitBytes >= 256 * 1024 || now - lastEmitAt >= 300) {
                    lastEmitBytes = total
                    lastEmitAt = now
                    progress(id, total)
                }
            }

            override fun read(): Int {
                val b = super.read()
                if (b >= 0) add(1)
                return b
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                add(n)
                return n
            }
        }
}
