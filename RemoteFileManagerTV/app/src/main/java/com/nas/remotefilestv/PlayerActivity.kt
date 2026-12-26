package com.nas.remotefilestv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.VideoView
import com.nas.remotefiles.model.RemoteEntry
import com.nas.remotefiles.net.RemoteFs
import com.nas.remotefiles.net.RemoteFsFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 电视版播放器。
 * 片源是 NAS 上的原文件，经过本机小 HTTP 服务「翻译」成 http://127.0.0.1:port/...，
 * 播到哪取到哪、可以拖动，不用先下载整部片子。
 *
 * 底部信息条不常驻：开播后几秒自动淡出，按任意键短暂重现；
 * 只有「加载中 / 出错」这类必要提示会一直留着，菜单键可立即收起信息条。
 */
class PlayerActivity : Activity() {

    companion object {
        private const val EXTRA_NAME = "name"
        private const val EXTRA_PATH = "path"
        private const val EXTRA_SIZE = "size"
        /** 遥控器左右键一次快退 / 快进 30 秒（对称）；电视版不需要倍速播放 */
        private const val SEEK_STEP = 30_000
        /** 播放中信息条停留时长，之后自动隐藏，避免一直盖着画面 */
        private const val HINT_DELAY = 5000L
        private const val HINT_PLAYING = "OK 暂停 · ◀ ▶ 快退 / 快进 30 秒 · 返回键 退出"
        private const val HINT_PAUSED = "已暂停 · OK 继续播放 · 返回键 退出"

        fun intent(context: Context, entry: RemoteEntry): Intent =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_NAME, entry.name)
                .putExtra(EXTRA_PATH, entry.path)
                .putExtra(EXTRA_SIZE, entry.size)
    }

    private lateinit var video: VideoView
    private lateinit var loading: ProgressBar
    private lateinit var nameView: TextView
    private lateinit var timeView: TextView
    private lateinit var stateView: TextView
    private lateinit var overlay: View

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val handler = Handler(Looper.getMainLooper())

    private var server: LocalHttpServer? = null
    private var fs: RemoteFs? = null
    private var totalMs = 0L
    private var playing = false
    private var finished = false
    private var preparedReady = false

    /** seek 后短暂显示的提示（如「快进 30 秒 → 12:34」），过期后恢复常驻提示 */
    private var seekHint: String? = null
    private var seekHintUntil = 0L

    /** true = 信息条常驻（仅加载中 / 出错这类必须看见的提示），不允许自动隐藏 */
    private var holdOverlay = true

    /** 兜底：20 秒还没开播就给出明确提示，别让电视一直转圈 */
    private val prepareTimeout = Runnable {
        if (!preparedReady && !finished) {
            fail("加载超时：NAS 没有响应，检查网络或换个协议端口试试")
        }
    }

    /** 播放中悄悄收起信息条；若期间出错，回调里会再判断一次 */
    private val hideOverlay = Runnable {
        if (!holdOverlay) overlay.visibility = View.GONE
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (overlay.visibility == View.VISIBLE) updateInfo()
            handler.postDelayed(this, 500)
        }
    }

    /** 只更新文字，不改动信息条的显示状态 */
    private fun updateInfo() {
        val pos = runCatching { video.currentPosition.toLong() }.getOrDefault(0L)
        val total = if (totalMs > 0) Fmt.clock(totalMs) else "--:--"
        timeView.text = "${Fmt.clock(pos)} / $total"
        val hint = seekHint
        stateView.text = if (hint != null && System.currentTimeMillis() < seekHintUntil) hint
        else if (playing) HINT_PLAYING else HINT_PAUSED
    }

    /** 显示信息条并重新计时；加载中 / 出错时不自动隐藏 */
    private fun showOverlay() {
        handler.removeCallbacks(hideOverlay)
        overlay.visibility = View.VISIBLE
        if (preparedReady) updateInfo()
        if (!holdOverlay) {
            handler.postDelayed(hideOverlay, HINT_DELAY)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_player)

        video = findViewById(R.id.video)
        loading = findViewById(R.id.loading)
        nameView = findViewById(R.id.name)
        timeView = findViewById(R.id.time)
        stateView = findViewById(R.id.state)
        overlay = findViewById(R.id.overlay)

        val name = intent.getStringExtra(EXTRA_NAME) ?: "视频"
        android.util.Log.w("TvPlayer", "create name=$name path=${intent.getStringExtra(EXTRA_PATH)} size=${intent.getLongExtra(EXTRA_SIZE, 0L)}")
        nameView.text = name
        timeView.text = "--:-- / --:--"
        stateView.text = "正在连接 NAS …"
        // 加载阶段保持显示，免得黑屏不知道在等什么；开播后自动收起
        holdOverlay = true
        overlay.visibility = View.VISIBLE

        startPlayback()
    }

    private fun startPlayback() {
        val path = intent.getStringExtra(EXTRA_PATH) ?: run {
            fail("没有拿到文件路径")
            return
        }
        val size = intent.getLongExtra(EXTRA_SIZE, 0L)
        val name = intent.getStringExtra(EXTRA_NAME) ?: ""

        scope.launch {
            try {
                val remote = withContext(Dispatchers.IO) {
                    RemoteFsFactory.create(Prefs.connection(this@PlayerActivity))
                }
                fs = remote
                val source = withContext(Dispatchers.IO) { remote.openRandom(path, size) }
                val http = LocalHttpServer()
                http.start()
                server = http
                val key = Integer.toHexString(name.hashCode()) + "-" + System.currentTimeMillis()
                val url = http.register(
                    key,
                    LocalHttpServer.Entry(
                        size = if (size > 0) size else source.size,
                        mime = Fmt.mimeOf(name)
                    ) { source }
                )
                android.util.Log.w("TvPlayer", "url=$url")
                prepare(url)
            } catch (e: Throwable) {
                android.util.Log.e("TvPlayer", "startPlayback failed", e)
                fail("打不开这个文件\n\n" + Fmt.friendlyError(e))
            }
        }
    }

    private fun prepare(url: String) {
        stateView.text = "正在打开视频流 …"
        handler.postDelayed(prepareTimeout, 20000)
        video.setVideoURI(Uri.parse(url))
        video.setOnPreparedListener { mp ->
            android.util.Log.w("TvPlayer", "prepared dur=${mp.duration}")
            preparedReady = true
            handler.removeCallbacks(prepareTimeout)
            loading.visibility = View.GONE
            totalMs = runCatching { mp.duration.toLong() }.getOrDefault(0L)
            mp.start()
            playing = true
            // 开播后信息条再留 5 秒就自动淡出
            holdOverlay = false
            showOverlay()
            handler.removeCallbacks(ticker)
            handler.post(ticker)
        }
        video.setOnCompletionListener {
            android.util.Log.w("TvPlayer", "completion")
            if (!finished) {
                playing = false
                handler.removeCallbacks(ticker)
                finish()
            }
        }
        video.setOnErrorListener { _, what, extra ->
            android.util.Log.w("TvPlayer", "error what=$what extra=$extra")
            fail("系统播放器解不了这个格式（$what / $extra）\n\n换成 mp4 / H.264 的片子通常就能放")
            true
        }
        video.requestFocus()
    }

    private fun fail(message: String) {
        android.util.Log.w("TvPlayer", "fail: $message")
        playing = false
        loading.visibility = View.GONE
        // 出错信息必须一直看得见，不能被自动隐藏掉
        holdOverlay = true
        handler.removeCallbacks(hideOverlay)
        overlay.visibility = View.VISIBLE
        stateView.text = message
        handler.removeCallbacks(ticker)
        handler.removeCallbacks(prepareTimeout)
        if (!finished) {
            handler.postDelayed({
                if (!isFinishing) finish()
            }, 5000)
        }
    }

    private fun togglePlay() {
        if (video.isPlaying) {
            video.pause()
            playing = false
        } else {
            video.start()
            playing = true
        }
        // 暂停时也只短暂显示，不常驻
        showOverlay()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    private fun seekBy(deltaMs: Long) {
        val current = runCatching { video.currentPosition.toLong() }.getOrDefault(0L)
        var target = current + deltaMs
        if (target < 0) target = 0
        if (totalMs > 0 && target > totalMs - 1000) target = totalMs - 1000
        video.seekTo(target.toInt())
        val label = if (deltaMs >= 0) "快进 30 秒" else "快退 30 秒"
        val total = if (totalMs > 0) " / ${Fmt.clock(totalMs)}" else ""
        seekHint = "$label → ${Fmt.clock(target)}$total"
        seekHintUntil = System.currentTimeMillis() + 2500L
        // 立刻刷新信息条，让进度提示马上可见（不等 ticker）；放在 showOverlay 之后，
        // 避免它内部的 updateInfo 用 seek 前的位置覆盖目标时间
        showOverlay()
        overlay.visibility = View.VISIBLE
        timeView.text = "${Fmt.clock(target)} / ${if (totalMs > 0) Fmt.clock(totalMs) else "--:--"}"
        stateView.text = seekHint
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // 加载中不响应操作，避免误触；出错/未开播时也不重复弹信息条
        if (preparedReady && !finished && keyCode != KeyEvent.KEYCODE_BACK &&
            keyCode != KeyEvent.KEYCODE_MENU
        ) {
            showOverlay()
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_SPACE -> {
                togglePlay()
                return true
            }

            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                seekBy(-SEEK_STEP.toLong())
                return true
            }

            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                seekBy(SEEK_STEP.toLong())
                return true
            }

            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                // 上下键在播放器里没有别的用途，用来唤出信息条
                return true
            }

            KeyEvent.KEYCODE_MENU -> {
                // 菜单键：立即收起信息条，还画面一个干净的全屏
                handler.removeCallbacks(hideOverlay)
                overlay.visibility = View.GONE
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        if (preparedReady && !finished) {
            handler.removeCallbacks(ticker)
            handler.post(ticker)
        }
    }

    override fun onPause() {
        super.onPause()
        if (video.isPlaying) {
            video.pause()
            playing = false
        }
        handler.removeCallbacks(ticker)
    }

    override fun onDestroy() {
        super.onDestroy()
        finished = true
        handler.removeCallbacks(ticker)
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        runCatching { video.stopPlayback() }
        runCatching { server?.stop() }
        server = null
        runCatching { fs?.close() }
        fs = null
    }
}
