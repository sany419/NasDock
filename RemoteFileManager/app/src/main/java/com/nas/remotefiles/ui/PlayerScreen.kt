package com.nas.remotefiles.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.provider.Settings
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import com.nas.remotefiles.PlaybackKeepAlive
import com.nas.remotefiles.data.AppPrefs
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.RemoteEntry
import com.nas.remotefiles.net.LocalProxyServer
import com.nas.remotefiles.util.friendlyError
import com.nas.remotefiles.util.isPlayableName
import com.nas.remotefiles.util.legacyCodecHint
import com.nas.remotefiles.util.maybeLegacyCodec
import com.nas.remotefiles.util.mimeOf
import com.nas.remotefiles.util.openExternally
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

// 画面比例模式
private const val ASPECT_FIT = 0        // 适应屏幕，完整显示
private const val ASPECT_ZOOM = 1       // 铺满裁剪（裁掉两侧/上下）
private const val ASPECT_STRETCH = 2    // 拉伸填满（会变形）
private const val ASPECT_16_9 = 3       // 强制 16:9
private const val ASPECT_4_3 = 4        // 强制 4:3

// 纵向手势作用对象
private const val VERT_NONE = 0
private const val VERT_BRIGHTNESS = 1
private const val VERT_VOLUME = 2

// 循环模式
private const val LOOP_OFF = 0
private const val LOOP_ALL = 1
private const val LOOP_ONE = 2

// 设置面板里可展开的分组（同时只展开一个）
// v1.38：画面比例已提到底栏做成独立图标，不再占用面板分组
private const val SEC_NONE = 0
private const val SEC_SPEED = 2
private const val SEC_AUDIO = 3
private const val SEC_SUBTITLE = 4
private const val SEC_LOOP = 5
private const val SEC_SLEEP = 6

private val ASPECT_OPTIONS = listOf(
    ASPECT_FIT to "适应屏幕（完整显示）",
    ASPECT_ZOOM to "铺满裁剪",
    ASPECT_STRETCH to "拉伸填满",
    ASPECT_16_9 to "强制 16:9",
    ASPECT_4_3 to "强制 4:3"
)

private val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f)

private val SLEEP_OPTIONS = listOf(0, 15, 30, 45, 60, 90)

// v1.48 跳过片头 / 片尾档位（秒）
private val SKIP_OPTIONS = listOf(0, 30, 45, 60, 90, 120)

// 外挂字幕：同目录同名、这些后缀的文件自动挂载
private val SUBTITLE_EXT = setOf("srt", "ass", "ssa", "vtt")

private const val SEEK_STEP_MS = 10_000L

/** 手势调节 / 切集时屏幕上方的提示气泡 */
private data class PlayerHud(val icon: ImageVector, val text: String, val progress: Float?)

/** 音轨 / 字幕轨的可选项 */
private class TrackChoice(
    val label: String,
    val group: Tracks.Group,
    val trackIndex: Int
)

/**
 * 内置播放器（ExoPlayer）。v1.34 引入，v1.35 补齐常用功能，v1.36 重排界面，
 * v1.37 按用户实机反馈重做交互层（见下）。
 *
 * ★ 数据链路刻意复用 v1.20~v1.22 已经调好的那一套：
 *   远端文件 → LocalProxyServer 挂成 http://127.0.0.1:<port>/f/<key>/<文件名> → ExoPlayer 按
 *   标准 HTTP Range 读。也就是说「怎么把数据交给播放器」和交给外部播放器时完全一样，
 *   一样享受每连接独占的无状态 source、粘性 DNS、前台服务保活（LocalProxyServer 每次
 *   写成功都会 PlaybackKeepAlive.touch()）。播放器换成内置的，取数路径一行没动。
 *   外挂字幕也走同一个代理：再挂一个 /f/<key>/xxx.srt，Media3 用 SubtitleConfiguration 读。
 *
 * ★ 不依赖 media3-ui 的 PlayerView：控制条全部用 Compose 自绘，样式跟随 App 主题，
 *   也避免 media3-ui 对 Activity 主题（AppCompat）的隐含要求。画面比例由 Modifier.layout 计算。
 *
 * ★ v1.37 交互重做（针对 v1.36 实机反馈：左右滑动不能拖进度、点屏幕弹出全部设置、
 *   上一集/下一集没反应）。三条根因与对策：
 *   1) 手势层原来和「控制条 / 设置面板」挤在同一个 Box 上，方向判定用
 *      `abs(dx) > abs(dy) * 1.2` 在第一个 drag 事件上定生死 —— 手指刚动时 dx/dy 都接近 0，
 *      很容易被判成纵向（亮度/音量），于是横向拖动永远拿不到进度的控制权。
 *      现在把「手势层」抽成一个独立的透明 Box，横/纵分别用
 *      detectHorizontalDragGestures / detectVerticalDragGestures，
 *      由 Compose 的横/纵向 touch slop 各自判定，谁先越过 slop 谁接手，方向不再靠猜。
 *
 *   2) 设置面板原来常年挂在右下角、九个分组全部展开显示，任何一次单击都会让它出现，
 *      看起来就是「点一下就弹出全部设置」。现在改成主流播放器的样子：
 *      底栏一排常用按钮（上一集 / 播放暂停 / 下一集 / 进度 / 更多 / 锁定），
 *      点「更多」才打开右侧文字面板，点面板外的遮罩或返回键关掉。
 *
 *   3) 上一集 / 下一集原来只是改 index，然后指望 LaunchedEffect(entry.path) 重新准备；
 *      一旦 entry 的推导被上层数据刷新影响，就会「点了没动静」。现在切集走
 *      goTo()：显式写 index、清空错误、重新 setMediaItem + prepare + play，
 *      并且按钮直接放在底栏（大触点），不再藏进可滚动面板深处。
 *
 * ★ v1.38 底栏排布（按用户要求「选集 - 画面比例图标 - 三个点」）：
 *   右下角依次是「选集」图标（打开集数列表）、「画面比例」图标（打开比例弹层）、
 *   「三个点」图标（打开播放设置面板）。画面比例不再在设置面板里重复列一组；
 *   「锁定」从底栏挪进设置面板底部一行，底栏因此只剩这三个入口 + 播放暂停。
 *
 * ★ 手势总览（锁屏后全部失效）：
 *   单击 = 显隐控制条     双击左/右 = 快退/快进 10 秒     长按 = 临时 2× 加速（松手恢复）
 *   左右滑 = 实时拖动进度（边拖边跳，200ms 节流）   左半屏上下滑 = 亮度   右半屏上下滑 = 音量
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    conn: Connection,
    dirEntries: List<RemoteEntry>,
    startPath: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val prefs = remember(context) { AppPrefs(context) }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    // 播放列表 = 同目录下所有能播的文件；从被点的那一个开始
    val playlist = remember(dirEntries) { dirEntries.filter { !it.isDir && isPlayableName(it.name) } }
    var index by remember(dirEntries, startPath) {
        mutableStateOf(
            playlist.indexOfFirst { it.path == startPath }.let { if (it >= 0) it else 0 }
        )
    }
    val hasPlaylist = playlist.size > 1
    val entry = playlist.getOrNull(index)
        ?: dirEntries.firstOrNull { it.path == startPath }
        ?: dirEntries.first()
    val mime = remember(entry) { mimeOf(entry.name) }
    val isVideo = mime.startsWith("video/")

    /** 同目录同主名的外挂字幕（切集时按新条目现算，所以是个函数而不是 val） */
    fun subsFor(e: RemoteEntry): List<RemoteEntry> {
        val base = e.name.substringBeforeLast('.', e.name)
        return dirEntries.filter { x ->
            !x.isDir &&
                x.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in SUBTITLE_EXT &&
                x.name.substringBeforeLast('.', x.name).equals(base, ignoreCase = true)
        }
    }

    // v1.42：setEnableDecoderFallback(true) —— 硬件解码器初始化失败时自动降级到软件解码器。
    // 老格式（AVI 里的 XviD/DivX、MPG 里的 MPEG-1/2）在很多机型上只有软件解码器
    // （c2.android.mpeg4.decoder / c2.android.mpeg2.decoder），不开这个开关会直接报
    // 「Decoder init failed」而不是回退。这是 AVI/MPG 能否播出来的关键一行。
    val player = remember {
        ExoPlayer.Builder(
            context,
            DefaultRenderersFactory(context).setEnableDecoderFallback(true)
        ).build()
    }

    // onDispose / 常驻 Listener 里要用「当前正在播的那一条」，所以用 rememberUpdatedState 拿最新值
    val currentEntry by rememberUpdatedState(entry)
    val currentPlaylist by rememberUpdatedState(playlist)

    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var ended by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }
    var controlsVisible by remember { mutableStateOf(true) }
    var dragMs by remember { mutableStateOf<Float?>(null) }
    var seekPreviewMs by remember { mutableStateOf<Long?>(null) }
    var landscape by remember { mutableStateOf(isVideo) }
    var videoW by remember { mutableStateOf(0) }
    var videoH by remember { mutableStateOf(0) }
    var aspectMode by remember { mutableStateOf(ASPECT_FIT) }
    var speed by remember { mutableStateOf(1f) }
    var loopMode by remember { mutableStateOf(LOOP_OFF) }
    var locked by remember { mutableStateOf(false) }
    // v1.37：设置面板默认关闭，「更多」按钮才打开
    var menuOpen by remember { mutableStateOf(false) }
    var openSection by remember { mutableStateOf(SEC_NONE) }
    // v1.38：底栏「选集」面板 / 「画面比例」图标弹出层
    var episodeOpen by remember { mutableStateOf(false) }
    var tracksVersion by remember { mutableStateOf(0) }
    var sleepMinutes by remember { mutableStateOf(0) }
    var bufferedMs by remember { mutableStateOf(0L) }
    var skipIntroSec by remember { mutableStateOf(prefs.skipIntroSec()) }
    var skipOutroSec by remember { mutableStateOf(prefs.skipOutroSec()) }
    var outroSkippedPath by remember { mutableStateOf("") }
    var sleepRemainMs by remember { mutableStateOf(0L) }
    var restored by remember { mutableStateOf(false) }
    var hud by remember { mutableStateOf<PlayerHud?>(null) }
    // v1.40：长按临时加速期间常驻的提示（松手才消失），与 1.2 秒自动消失的 hud 分开管理
    var longPressSpeed by remember { mutableStateOf<Float?>(null) }
    // 已经装进播放器的那一条（v1.37：goTo 里显式装载，LaunchedEffect 靠它去重，避免装两次）
    var loadedPath by remember { mutableStateOf("") }

    // 画面比例：aspectMode / videoW / videoH 都是 State，一变就重新测量
    val videoAreaModifier = Modifier.layout { measurable, constraints ->
        val cw = constraints.maxWidth.coerceAtLeast(1)
        val ch = constraints.maxHeight.coerceAtLeast(1)
        val baseRatio = if (videoW > 0 && videoH > 0) {
            videoW.toFloat() / videoH
        } else {
            cw.toFloat() / ch
        }
        val ratio = when (aspectMode) {
            ASPECT_16_9 -> 16f / 9f
            ASPECT_4_3 -> 4f / 3f
            else -> baseRatio
        }
        var w: Int
        var h: Int
        when (aspectMode) {
            // 拉伸填满：不管比例，铺满整块（会变形）
            ASPECT_STRETCH -> {
                w = cw
                h = ch
            }
            // 铺满裁剪：放大到覆盖整块，溢出部分由根布局 clipToBounds 裁掉
            ASPECT_ZOOM -> if (cw.toFloat() / ch > ratio) {
                w = cw
                h = (cw / ratio).toInt()
            } else {
                h = ch
                w = (ch * ratio).toInt()
            }
            // 适应屏幕 / 强制比例：按比例装进整块（留黑边）
            else -> if (cw.toFloat() / ch > ratio) {
                h = ch
                w = (ch * ratio).toInt()
            } else {
                w = cw
                h = (cw / ratio).toInt()
            }
        }
        w = w.coerceAtLeast(1)
        h = h.coerceAtLeast(1)
        val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(w, h))
        layout(w, h) { placeable.place(0, 0) }
    }

    /** 当前条目对应的本机代理地址；字幕也各自挂一个 */
    fun proxyUrl(e: RemoteEntry): String {
        val eMime = mimeOf(e.name)
        val key = Integer.toHexString((conn.id + "|" + e.path + "|" + e.size).hashCode())
        return LocalProxyServer.register(
            key,
            e.name,
            LocalProxyServer.Entry(e.size, eMime) {
                LocalProxyServer.sourceFor(conn, e.path, e.size)
            }
        )
    }

    /** 真正把某一集装进播放器。切集 / 首次 / 重试都走这里 */
    fun loadEntry(e: RemoteEntry, autoPlay: Boolean) {
        errorMsg = null
        ended = false
        buffering = true
        restored = false
        positionMs = 0L
        durationMs = 0L
        dragMs = null
        seekPreviewMs = null
        val item = MediaItem.Builder()
            .setUri(proxyUrl(e))
            .setMediaMetadata(MediaMetadata.Builder().setTitle(e.name).build())
            .apply {
                val subs = subsFor(e)
                if (subs.isNotEmpty()) {
                    setSubtitleConfigurations(
                        subs.map { sub ->
                            MediaItem.SubtitleConfiguration.Builder(
                                android.net.Uri.parse(proxyUrl(sub))
                            )
                                .setMimeType(subtitleMime(sub.name))
                                .setLabel(sub.name.substringAfterLast('.', "").uppercase(Locale.ROOT))
                                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                                .build()
                        }
                    )
                }
            }
            .build()
        player.setMediaItem(item)
        player.prepare()
        player.playWhenReady = autoPlay
        loadedPath = e.path
    }

    /** v1.37：切集统一入口，显式写 index + 重新装载，不依赖外部数据变化 */
    fun goTo(newIndex: Int) {
        if (playlist.size <= 1) return
        val n = ((newIndex % playlist.size) + playlist.size) % playlist.size
        if (n == index) return
        index = n
        loadEntry(playlist[n], autoPlay = true)
        controlsVisible = true
        menuOpen = false
        episodeOpen = false
        hud = PlayerHud(Icons.Filled.PlayArrow, "第 ${n + 1}/${playlist.size} 集", null)
    }

    // 首次进入 / 外部刷新导致条目变化时才准备播放；goTo 已经装好的不重复装
    LaunchedEffect(entry.path, playlist.size) {
        if (loadedPath == entry.path) return@LaunchedEffect
        restored = false
        loadEntry(entry, autoPlay = true)
    }

    // 事件监听
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    val d = player.duration
                    if (d > 0) durationMs = d
                    // 记忆续播：只恢复一次，且必须是「有意义的中断位置」
                    if (!restored) {
                        restored = true
                        val saved = prefs.resumeMs(conn.id, currentEntry.path)
                        if (saved <= 5_000 && skipIntroSec > 0 && d > skipIntroSec * 1000L + 10_000) {
                            // v1.48 跳过片头：无续播位置时直接跳到片头之后
                            player.seekTo(skipIntroSec * 1000L)
                            hud = PlayerHud(
                                Icons.Filled.FastForward,
                                "已跳过片头 ${skipIntroSec} 秒",
                                null
                            )
                        } else if (saved > 5_000 && d > 0 && saved < d - 5_000) {
                            player.seekTo(saved)
                            hud = PlayerHud(
                                Icons.Filled.PlayArrow,
                                "从 ${fmtTime(saved)} 继续播放",
                                null
                            )
                        }
                    }
                }
                if (state == Player.STATE_ENDED) {
                    ended = true
                    prefs.setResumeMs(conn.id, currentEntry.path, 0L)
                    when (loopMode) {
                        LOOP_ALL -> if (currentPlaylist.size > 1) {
                            val n = (index + 1) % currentPlaylist.size
                            index = n
                            loadEntry(currentPlaylist[n], autoPlay = true)
                        }

                        LOOP_ONE -> {
                            player.seekTo(0)
                            player.play()
                        }

                        else -> Unit
                    }
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoW = videoSize.width
                    videoH = videoSize.height
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                tracksVersion++
            }

            override fun onPlayerError(error: PlaybackException) {
                val raw = error.cause?.let { friendlyError(it) } ?: error.errorCodeName
                // v1.42：老格式（XviD/DivX、MPEG-1、RealVideo、WMV、APE）就是解不了，直接把原因写清楚，
                // 免得用户以为是网络问题反复点「重试」。
                errorMsg = if (maybeLegacyCodec(currentEntry.name)) {
                    "$raw\n\n" + legacyCodecHint(currentEntry.name)
                } else {
                    "播放失败：$raw"
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // 进度轮询 + 每 5 秒记忆一次位置
    LaunchedEffect(player) {
        var lastSaved = -1L
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            bufferedMs = player.bufferedPosition.coerceAtLeast(0L)
            val d = player.duration
            // v1.48 跳过片尾：剩余时长进入片尾区间且还有下一集时自动切集（每集只触发一次）
            if (skipOutroSec > 0 && d > 60_000 && player.isPlaying &&
                d - positionMs in 1..(skipOutroSec * 1000L) &&
                outroSkippedPath != currentEntry.path && currentPlaylist.size > 1
            ) {
                outroSkippedPath = currentEntry.path
                val n = playlist.indexOfFirst { it.path == currentEntry.path }
                if (n >= 0 && n < playlist.size - 1) {
                    index = n + 1
                    loadEntry(playlist[n + 1], autoPlay = true)
                    hud = PlayerHud(Icons.Filled.SkipNext, "已跳过片尾，播放下一集", null)
                }
            }
            if (d > 0) durationMs = d
            if (d > 60_000 && abs(positionMs - lastSaved) > 5_000) {
                lastSaved = positionMs
                prefs.setResumeMs(conn.id, currentEntry.path, positionMs)
            }
            delay(500)
        }
    }

    // 控制条自动隐藏（菜单打开 / 拖进度 / 调亮度音量 / 锁屏时不隐藏）
    LaunchedEffect(controlsVisible, playing, dragMs, seekPreviewMs, hud, locked, menuOpen, episodeOpen) {
        if (controlsVisible && playing && !locked && !menuOpen && !episodeOpen &&
            dragMs == null && seekPreviewMs == null && hud == null
        ) {
            delay(4000)
            controlsVisible = false
        }
    }

    // 手势提示气泡 1.2 秒后自动消失
    LaunchedEffect(hud) {
        if (hud != null) {
            delay(1200)
            hud = null
        }
    }

    // 屏幕常亮 + 退出时恢复亮度/竖屏/释放播放器、保存续播位置。
    // 内置播放器与供数代理同进程且 App 在前台，不会被系统冻结，无需播放保活；
    // 保活只保留在「用手机应用打开」等外部播放路径（OpenExternal/BrowseScreen）。
    DisposableEffect(Unit) {
        val win = activity?.window
        val originalBrightness = win?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        runCatching {
            win?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            // DisposableEffect(Unit) 的 onDispose 只捕获首次组合时的变量，
            // 所以位置要现场从 player 读、条目要用 rememberUpdatedState 拿最新的。
            runCatching {
                val pos = player.currentPosition
                val dur = player.duration
                val cur = currentEntry
                if (dur > 60_000 && pos > 5_000 && pos < dur - 5_000) {
                    prefs.setResumeMs(conn.id, cur.path, pos)
                } else {
                    prefs.setResumeMs(conn.id, cur.path, 0L)
                }
            }
            player.release()
            runCatching {
                win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                win?.let { w ->
                    val lp = w.attributes
                    lp.screenBrightness = originalBrightness
                    w.attributes = lp
                }
            }
            runCatching {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }
    }

    // 视频默认转横屏（竖屏视频可在「更多 → 屏幕方向」转回来）
    LaunchedEffect(landscape) {
        runCatching {
            activity?.requestedOrientation = if (landscape) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }
    }

    // 定时关闭
    LaunchedEffect(sleepMinutes) {
        if (sleepMinutes <= 0) {
            sleepRemainMs = 0L
            return@LaunchedEffect
        }
        var remain = sleepMinutes * 60_000L
        while (remain > 0) {
            sleepRemainMs = remain
            delay(1000)
            remain -= 1000
        }
        sleepRemainMs = 0L
        sleepMinutes = 0
        runCatching { player.pause() }
        hud = PlayerHud(Icons.Filled.Timer, "定时关闭：已暂停播放", null)
    }

    // 单曲循环交给 ExoPlayer，列表循环自己切集
    LaunchedEffect(loopMode) {
        runCatching {
            player.repeatMode = if (loopMode == LOOP_ONE) {
                Player.REPEAT_MODE_ONE
            } else {
                Player.REPEAT_MODE_OFF
            }
        }
    }

    // 切集时按需重置横竖屏
    LaunchedEffect(isVideo) {
        landscape = isVideo
    }

    // 亮度：读当前窗口亮度（未设置过则回落到系统亮度）
    fun currentBrightness(): Float {
        val b = activity?.window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (b >= 0f) return b
        val sys = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(128)
        return (sys / 255f).coerceIn(0.02f, 1f)
    }

    fun setBrightness(v: Float) {
        val win = activity?.window ?: return
        runCatching {
            val lp = win.attributes
            lp.screenBrightness = v.coerceIn(0.02f, 1f)
            win.attributes = lp
        }
    }

    fun seekTo(target: Long) {
        val total = durationMs
        val t = if (total > 0) target.coerceIn(0L, total) else target.coerceAtLeast(0L)
        runCatching { player.seekTo(t) }
        positionMs = t
    }

    fun seekBy(deltaMs: Long) {
        val total = if (durationMs > 0) durationMs else Long.MAX_VALUE
        val target = (player.currentPosition + deltaMs).coerceIn(0L, total)
        seekTo(target)
        controlsVisible = true
        hud = PlayerHud(
            Icons.Filled.FastForward,
            (if (deltaMs >= 0) "快进 »  " else "« 快退  ") + fmtTime(target),
            if (durationMs > 0) (target.toFloat() / durationMs).coerceIn(0f, 1f) else null
        )
    }

    BackHandler {
        when {
            menuOpen -> {
                menuOpen = false
                openSection = SEC_NONE
            }


            episodeOpen -> episodeOpen = false

            locked -> {
                locked = false
                controlsVisible = true
            }

            controlsVisible -> onBack()
            else -> controlsVisible = true
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .background(Color.Black)
    ) {
        // ── 1. 画面 ────────────────────────────────────────────────────────
        Box(
            Modifier
                .align(Alignment.Center)
                .then(videoAreaModifier)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    FrameLayout(ctx).also { container ->
                        val surface = SurfaceView(ctx)
                        container.addView(
                            surface,
                            FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )
                        )
                        player.setVideoSurfaceView(surface)
                    }
                }
            )
        }

        // 纯音频：黑屏中央放个音符 + 文件名
        if (!isVideo) {
            Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    Icons.Filled.MusicNote,
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = Color.White.copy(alpha = 0.75f)
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    entry.name,
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
            }
        }

        if (buffering && errorMsg == null) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = Color.White
            )
        }

        // 长按临时加速提示（v1.41）：长按期间常驻屏幕上方，松手才消失。
        // 用「播放箭头 + N倍速播放中」表达，比原来的气泡更明确。
        longPressSpeed?.let { sp ->
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 24.dp)
                    .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color(0xFF8AB4FF),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "${fmtSpeed(sp)}倍速播放中",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // 手势提示气泡
        hud?.let { h ->
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 64.dp)
                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        h.icon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(h.text, color = Color.White, fontSize = 13.sp)
                }
                h.progress?.let { p ->
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier
                            .width(150.dp)
                            .height(4.dp)
                            .background(Color.White.copy(alpha = 0.3f), CircleShape)
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(p.coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .background(Color.White, CircleShape)
                        )
                    }
                }
            }
        }

        // ── 2. 手势层（独立透明层，位于控制条之下，避免和按钮抢事件）──────────
        Box(
            Modifier
                .matchParentSize()
                // 单击显隐 / 双击 ±10 秒 / 长按临时 2×
                .pointerInput(locked, speed) {
                    if (locked) return@pointerInput
                    var longPressHeld = false
                    detectTapGestures(
                        onTap = { controlsVisible = !controlsVisible },
                        onDoubleTap = { offset ->
                            seekBy(if (offset.x < size.width / 2f) -SEEK_STEP_MS else SEEK_STEP_MS)
                        },
                        onLongPress = {
                            longPressHeld = true
                            val temp = (speed * 2f).coerceAtMost(4f)
                            runCatching { player.setPlaybackSpeed(temp) }
                            // v1.40：长按期间在屏幕上方常驻「N倍速播放中」，文字 + 播放箭头
                            longPressSpeed = temp
                            hud = null
                        },
                        onPress = {
                            tryAwaitRelease()
                            if (longPressHeld) {
                                longPressHeld = false
                                runCatching { player.setPlaybackSpeed(speed) }
                                longPressSpeed = null
                                hud = null
                            }
                        }
                    )
                }
                // v1.37：横向拖动 = 实时拖进度。交给 detectHorizontalDragGestures 判定方向，
                // 不再用第一个事件里 dx/dy 的比值猜（那正是 v1.36「左右滑没反应」的原因）。
                .pointerInput(locked, durationMs) {
                    if (locked) return@pointerInput
                    var startPos = 0L
                    var acc = 0f
                    var lastSeekAt = 0L
                    detectHorizontalDragGestures(
                        onDragStart = {
                            startPos = player.currentPosition.coerceAtLeast(0L)
                            acc = 0f
                            lastSeekAt = 0L
                            controlsVisible = true
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            acc += dragAmount
                            val total = durationMs
                            if (total > 0) {
                                val target = (startPos + (acc / size.width * total).toLong())
                                    .coerceIn(0L, total)
                                seekPreviewMs = target
                                dragMs = target.toFloat()
                                hud = PlayerHud(
                                    Icons.Filled.FastForward,
                                    "${fmtTime(target)} / ${fmtTime(total)}",
                                    (target.toFloat() / total).coerceIn(0f, 1f)
                                )
                                // 边拖边跳：200ms 节流，松手时再对齐一次
                                val now = System.currentTimeMillis()
                                if (now - lastSeekAt >= 200) {
                                    lastSeekAt = now
                                    seekTo(target)
                                }
                            }
                        },
                        onDragEnd = {
                            seekPreviewMs?.let { seekTo(it) }
                            seekPreviewMs = null
                            dragMs = null
                            hud = null
                            controlsVisible = true
                        },
                        onDragCancel = {
                            seekPreviewMs = null
                            dragMs = null
                            hud = null
                        }
                    )
                }
                // 纵向拖动：左半屏亮度 / 右半屏音量
                .pointerInput(locked) {
                    if (locked) return@pointerInput
                    var mode = VERT_NONE
                    var startBrightness = 0.5f
                    var startVolume = 0
                    var maxVolume = 15
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            mode = if (offset.x < size.width / 2f) VERT_BRIGHTNESS else VERT_VOLUME
                            startBrightness = currentBrightness()
                            maxVolume = (audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15)
                                .coerceAtLeast(1)
                            startVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                            controlsVisible = true
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            val dy = dragAmount
                            when (mode) {
                                VERT_BRIGHTNESS -> {
                                    val v = (startBrightness - dy / (size.height * 0.65f))
                                        .coerceIn(0.02f, 1f)
                                    setBrightness(v)
                                    hud = PlayerHud(
                                        Icons.Filled.WbSunny,
                                        "亮度 ${(v * 100).roundToInt()}%",
                                        v
                                    )
                                    startBrightness = v
                                }

                                VERT_VOLUME -> {
                                    val v = (startVolume - dy / (size.height * 0.65f) * maxVolume)
                                        .roundToInt().coerceIn(0, maxVolume)
                                    runCatching {
                                        audioManager?.setStreamVolume(
                                            AudioManager.STREAM_MUSIC, v, 0
                                        )
                                    }
                                    hud = PlayerHud(
                                        Icons.AutoMirrored.Filled.VolumeUp,
                                        "音量 ${(v * 100f / maxVolume).roundToInt()}%",
                                        v.toFloat() / maxVolume
                                    )
                                    startVolume = v
                                }

                                else -> Unit
                            }
                        },
                        onDragEnd = { mode = VERT_NONE; hud = null },
                        onDragCancel = { mode = VERT_NONE; hud = null }
                    )
                }
        )

        // ── 3. 锁屏状态：只留一个解锁按钮 ──────────────────────────────────
        // ── 3.1 左中间一键锁定（v1.39：锁定按钮从设置面板挪到屏幕左中间）────
        if (controlsVisible && !locked && !menuOpen && !episodeOpen) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 14.dp)
                    .size(40.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    .clickable {
                        locked = true
                        controlsVisible = false
                        // 锁屏时如果还按着屏幕，把临时加速一起收掉，避免松手回不来
                        longPressSpeed?.let { runCatching { player.setPlaybackSpeed(speed) } }
                        longPressSpeed = null
                        hud = PlayerHud(Icons.Filled.Lock, "已锁定，点左侧锁图标解锁", null)
                    },
                contentAlignment = Alignment.Center
            ) {
                // v1.39.1：未锁定时用「开着的锁」图标，表示点一下就会锁上；
                // 锁定后同一位置换成「关着的锁」，表示当前已锁定。
                Icon(
                    Icons.Filled.LockOpen,
                    contentDescription = "一键锁定屏幕",
                    tint = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        if (locked) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 14.dp)
                    .size(40.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    .clickable {
                        locked = false
                        controlsVisible = true
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = "解锁",
                    tint = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // ── 4. 错误提示（按钮要在手势层之上才点得到）────────────────────────
        errorMsg?.let { msg ->
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(28.dp)
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 22.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    msg,
                    color = Color.White,
                    fontSize = 14.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier
                        .widthIn(max = 300.dp)
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState())
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(onClick = {
                        errorMsg = null
                        loadEntry(entry, autoPlay = true)
                    }) { Text("重试", color = Color.White) }
                    // v1.42：老格式（XviD/DivX、MPEG-1、RealVideo、WMV、APE）系统没有解码器，
                    // 硬解无解 —— 直接交给 MX Player / VLC 这类自带软解的应用。
                    TextButton(onClick = {
                        val ok = openExternally(context, conn, entry)
                        if (!ok) {
                            android.widget.Toast.makeText(
                                context,
                                "手机上没有能打开这个格式的应用，建议先装 MX Player 或 VLC",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                            return@TextButton
                        }
                        // 已交给外部播放器，本机的保活服务继续跑着供数即可，播放页可以退出
                        PlaybackKeepAlive.touch()
                        onBack()
                    }) { Text("用手机应用打开", color = Color.White) }
                    TextButton(onClick = onBack) { Text("返回", color = Color.White) }
                }
            }
        }

        // ── 5. 控制条 ──────────────────────────────────────────────────────
        if (controlsVisible && !locked) {
            // 顶部：返回 + 文件名
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = Color.White,
                        modifier = Modifier.size(21.dp)
                    )
                }
                Text(
                    entry.name,
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            // 中央：大号播放 / 暂停
            if (playing || ended || (!buffering && errorMsg == null)) {
                IconButton(
                    onClick = {
                        when {
                            ended -> {
                                player.seekTo(0)
                                player.play()
                                ended = false
                            }

                            playing -> player.pause()
                            else -> player.play()
                        }
                        controlsVisible = true
                    },
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(48.dp)
                        .background(Color.Black.copy(alpha = 0.42f), CircleShape)
                        .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                ) {
                    Icon(
                        if (playing && !ended) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (playing && !ended) "暂停" else "播放",
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            // 底部：进度条 + 一排常用按钮（参照 MX Player / VLC 的底栏）
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
                        )
                    )
                    .navigationBarsPadding()
                    .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 2.dp)
            ) {
                val total = if (durationMs > 0) durationMs.toFloat() else 0f
                val shown = (seekPreviewMs?.toFloat() ?: dragMs ?: positionMs.toFloat())
                    .coerceIn(0f, if (total > 0) total else 0f)

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        fmtTime(shown.toLong()),
                        color = if (seekPreviewMs != null) Color(0xFF8AB4FF) else Color.White,
                        fontSize = 11.5.sp
                    )
                    Box(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        // 缓冲进度（v1.48）：Slider 轨道下方垫一条已缓冲比例
                        if (total > 0 && bufferedMs > 0) {
                            Box(
                                Modifier
                                    .align(Alignment.CenterStart)
                                    .fillMaxWidth((bufferedMs.toFloat() / total).coerceIn(0f, 1f))
                                    .height(4.dp)
                                    .background(Color.White.copy(alpha = 0.45f), CircleShape)
                            )
                        }
                        Slider(
                        value = shown,
                        onValueChange = { dragMs = it },
                        onValueChangeFinished = {
                            dragMs?.let { seekTo(it.toLong()) }
                            dragMs = null
                            controlsVisible = true
                        },
                        valueRange = 0f..(if (total > 0) total else 1f),
                        enabled = total > 0,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF38BDF8),
                            activeTrackColor = Color(0xFF38BDF8),
                            inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                        ),
                        thumb = {
                            Box(
                                Modifier
                                    .size(14.dp)
                                    .background(Color(0xFF38BDF8), CircleShape)
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Text(
                        if (total > 0) fmtTime(total.toLong()) else "--:--",
                        color = Color.White,
                        fontSize = 11.5.sp
                    )
                }

                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 上一集（列表里多于一集才显示）
                    if (hasPlaylist) {
                        IconButton(modifier = Modifier.size(40.dp), onClick = { goTo(index - 1) }) {
                            Icon(
                                Icons.Filled.SkipPrevious,
                                contentDescription = "上一集",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    IconButton(modifier = Modifier.size(40.dp), onClick = {
                        when {
                            ended -> {
                                player.seekTo(0)
                                player.play()
                                ended = false
                            }

                            playing -> player.pause()
                            else -> player.play()
                        }
                        controlsVisible = true
                    }) {
                        Icon(
                            if (playing && !ended) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (hasPlaylist) {
                        IconButton(modifier = Modifier.size(40.dp), onClick = { goTo(index + 1) }) {
                            Icon(
                                Icons.Filled.SkipNext,
                                contentDescription = "下一集",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Text(
                        buildString {
                            if (hasPlaylist) {
                                append("${index + 1}/${playlist.size}")
                                append("  ")
                            }
                            append(
                                when {
                                    errorMsg != null -> "连接中断"
                                    buffering -> "缓冲中…"
                                    ended -> "播放结束"
                                    playing -> "正在播放"
                                    else -> "已暂停"
                                }
                            )
                            if (speed != 1f) {
                                append("  ·  ")
                                append(fmtSpeed(speed))
                            }
                            if (isVideo && aspectMode != ASPECT_FIT) {
                                append("  ·  ")
                                append(aspectShortLabel(aspectMode))
                            }
                            if (loopMode != LOOP_OFF) {
                                append("  ·  ")
                                append(if (loopMode == LOOP_ONE) "单曲循环" else "列表循环")
                            }
                            if (sleepRemainMs > 0) {
                                append("  ·  ")
                                append("${fmtTime(sleepRemainMs)} 后关闭")
                            }
                        },
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                    )

                    // v1.38：右下角按「选集 → 画面比例图标 → 三个点」排布
                    IconButton(modifier = Modifier.size(40.dp), onClick = {
                        episodeOpen = !episodeOpen
                        menuOpen = false
                        openSection = SEC_NONE
                        controlsVisible = true
                    }) {
                        Icon(
                            Icons.AutoMirrored.Filled.PlaylistPlay,
                            contentDescription = "选集",
                            tint = if (episodeOpen) Color(0xFF8AB4FF) else Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (isVideo) {
                        // v1.39：按用户要求，这个图标直接切比例，不再弹选择框。
                        // 点一下换到下一档（适应屏幕 → 铺满裁剪 → 拉伸填满 → 16:9 → 4:3 → 回到适应屏幕），
                        // 每次切换在画面中央弹一行 HUD 告知当前档位。
                        IconButton(modifier = Modifier.size(40.dp), onClick = {
                            val next = nextAspectMode(aspectMode)
                            aspectMode = next
                            episodeOpen = false
                            menuOpen = false
                            openSection = SEC_NONE
                            controlsVisible = true
                            hud = PlayerHud(
                                Icons.Filled.AspectRatio,
                                "画面比例：" + aspectShortLabel(next),
                                null
                            )
                        }) {
                            Icon(
                                Icons.Filled.AspectRatio,
                                contentDescription = "切换画面比例（当前${aspectShortLabel(aspectMode)}）",
                                tint = if (aspectMode != ASPECT_FIT) {
                                    Color(0xFF8AB4FF)
                                } else {
                                    Color.White
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    // v1.39：横竖屏切换也放到右下角，一键在横屏 / 竖屏之间切换
                    if (isVideo) {
                        IconButton(modifier = Modifier.size(40.dp), onClick = {
                            landscape = !landscape
                            episodeOpen = false
                            menuOpen = false
                            openSection = SEC_NONE
                            controlsVisible = true
                            hud = PlayerHud(
                                Icons.Filled.ScreenRotation,
                                if (landscape) "已切换到横屏" else "已切换到竖屏",
                                null
                            )
                        }) {
                            Icon(
                                Icons.Filled.ScreenRotation,
                                contentDescription = if (landscape) "切换到竖屏" else "切换到横屏",
                                tint = if (!landscape) Color(0xFF8AB4FF) else Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    IconButton(modifier = Modifier.size(40.dp), onClick = {
                        menuOpen = !menuOpen
                        episodeOpen = false
                        openSection = SEC_NONE
                        controlsVisible = true
                    }) {
                        Icon(
                            Icons.Filled.MoreVert,
                            contentDescription = "更多功能",
                            tint = if (menuOpen) Color(0xFF8AB4FF) else Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        // ── 5.1 选集抽屉（v1.48：右侧全高抽屉，50 集分组，当前集高亮）──────
        if (episodeOpen && !locked && controlsVisible) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable { episodeOpen = false }
            )
            val groupSize = 50
            val groupCount = (playlist.size + groupSize - 1) / groupSize
            var episodeGroup by remember(index, playlist.size) {
                mutableStateOf(if (groupCount > 0) index / groupSize else 0)
            }
            val listState = rememberLazyListState()
            LaunchedEffect(episodeOpen, episodeGroup) {
                val local = index - episodeGroup * groupSize
                if (local in 0 until groupSize) {
                    runCatching { listState.scrollToItem(local) }
                }
            }
            Column(
                Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .fillMaxWidth(0.34f)
                    .widthIn(max = 268.dp)
                    .background(Color(0xF2161B26))
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 9.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "选集",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "共 ${playlist.size} 集 · 当前 ${index + 1}",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 10.5.sp
                    )
                }
                if (groupCount > 1) {
                    Spacer(Modifier.height(7.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        for (g in 0 until groupCount) {
                            val start = g * groupSize + 1
                            val end = minOf((g + 1) * groupSize, playlist.size)
                            val sel = g == episodeGroup
                            Box(
                                Modifier
                                    .background(
                                        if (sel) Color(0xFF2563EB)
                                        else Color.White.copy(alpha = 0.10f),
                                        RoundedCornerShape(7.dp)
                                    )
                                    .clickable { episodeGroup = g }
                                    .padding(horizontal = 7.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    "$start–$end",
                                    color = if (sel) Color.White
                                    else Color.White.copy(alpha = 0.8f),
                                    fontSize = 11.sp,
                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(7.dp))
                val from = episodeGroup * groupSize
                val groupItems = playlist.drop(from).take(groupSize)
                LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                    itemsIndexed(groupItems) { localIdx, e ->
                        val i = from + localIdx
                        val selected = i == index
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                                .background(
                                    if (selected) Color(0xFF2563EB).copy(alpha = 0.22f)
                                    else Color.Transparent,
                                    RoundedCornerShape(9.dp)
                                )
                                .clickable { goTo(i) }
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${i + 1}",
                                color = if (selected) Color(0xFF7DD3FC)
                                else Color.White.copy(alpha = 0.45f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(27.dp)
                            )
                            Text(
                                e.name,
                                color = if (selected) Color.White
                                else Color.White.copy(alpha = 0.85f),
                                fontSize = 12.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold
                                else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (selected) {
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    Icons.Filled.GraphicEq,
                                    contentDescription = "正在播放",
                                    tint = Color(0xFF7DD3FC),
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // ── 6. 右侧设置面板（v1.48：分组卡片 + chips，点遮罩关掉）────────────
        if (menuOpen && !locked) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable {
                        menuOpen = false
                        openSection = SEC_NONE
                    }
            )
            Column(
                Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .fillMaxWidth(0.34f)
                    .widthIn(max = 268.dp)
                    .background(Color(0xF2161B26))
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 9.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    "播放设置",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))

                @Composable
                fun groupCard(title: String, content: @Composable () -> Unit) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(11.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(
                            title,
                            color = Color.White.copy(alpha = 0.65f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(6.dp))
                        content()
                    }
                    Spacer(Modifier.height(7.dp))
                }

                @Composable
                fun chip(label: String, selected: Boolean, onClick: () -> Unit) {
                    Box(
                        Modifier
                            .background(
                                if (selected) Color(0xFF2563EB)
                                else Color.White.copy(alpha = 0.10f),
                                RoundedCornerShape(7.dp)
                            )
                            .clickable(onClick = onClick)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            label,
                            color = if (selected) Color.White
                            else Color.White.copy(alpha = 0.85f),
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }

                @Composable
                fun trackRow(label: String, selected: Boolean, onClick: () -> Unit) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(
                                if (selected) Color(0xFF2563EB).copy(alpha = 0.22f)
                                else Color.Transparent,
                                RoundedCornerShape(8.dp)
                            )
                            .clickable(onClick = onClick)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            label,
                            color = if (selected) Color.White
                            else Color.White.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (selected) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = null,
                                tint = Color(0xFF7DD3FC),
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }

                // 播放速度：常用档位 chips 快捷选（长按临时 2× 仍保留）
                groupCard("播放速度") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        SPEED_OPTIONS.forEach { s ->
                            chip(fmtSpeed(s), s == speed) {
                                speed = s
                                runCatching { player.setPlaybackSpeed(s) }
                            }
                        }
                    }
                }

                // 画面比例（底栏图标也可一键循环切换，这里给直选）
                if (isVideo) {
                    groupCard("画面比例") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            ASPECT_OPTIONS.forEach { (mode, label) ->
                                chip(label.substringBefore("（"), mode == aspectMode) {
                                    aspectMode = mode
                                }
                            }
                        }
                    }
                }

                // 音轨
                run {
                    val type = C.TRACK_TYPE_AUDIO
                    val audioChoices = mutableListOf<TrackChoice>()
                    runCatching {
                        @Suppress("UNUSED_EXPRESSION") tracksVersion
                        player.currentTracks.groups.forEach { g ->
                            if (g.type == type) {
                                for (i in 0 until g.length) {
                                    audioChoices.add(
                                        TrackChoice(trackLabel(g.getTrackFormat(i), i), g, i)
                                    )
                                }
                            }
                        }
                    }
                    groupCard("音轨") {
                        if (audioChoices.isEmpty()) {
                            Text(
                                "这个文件只有一条音轨",
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = 11.5.sp
                            )
                        } else {
                            audioChoices.forEach { choice ->
                                val selected = runCatching {
                                    choice.group.isTrackSelected(choice.trackIndex)
                                }.getOrDefault(false)
                                trackRow(choice.label, selected) {
                                    runCatching {
                                        player.trackSelectionParameters = player
                                            .trackSelectionParameters
                                            .buildUpon()
                                            .setTrackTypeDisabled(type, false)
                                            .setOverrideForType(
                                                TrackSelectionOverride(
                                                    choice.group.mediaTrackGroup,
                                                    choice.trackIndex
                                                )
                                            )
                                            .build()
                                    }
                                }
                            }
                        }
                    }
                }

                // 字幕
                run {
                    val type = C.TRACK_TYPE_TEXT
                    val subsDisabled = runCatching {
                        @Suppress("UNUSED_EXPRESSION") tracksVersion
                        player.trackSelectionParameters.disabledTrackTypes.contains(type)
                    }.getOrDefault(false)
                    val subChoices = mutableListOf<TrackChoice>()
                    runCatching {
                        player.currentTracks.groups.forEach { g ->
                            if (g.type == type) {
                                for (i in 0 until g.length) {
                                    subChoices.add(
                                        TrackChoice(trackLabel(g.getTrackFormat(i), i), g, i)
                                    )
                                }
                            }
                        }
                    }
                    groupCard("字幕") {
                        trackRow("关闭字幕", subsDisabled) {
                            runCatching {
                                player.trackSelectionParameters = player.trackSelectionParameters
                                    .buildUpon()
                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                    .build()
                            }
                        }
                        if (subChoices.isEmpty()) {
                            Text(
                                "没有可切换的字幕",
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = 11.5.sp,
                                modifier = Modifier.padding(start = 8.dp, top = 4.dp)
                            )
                        } else {
                            subChoices.forEach { choice ->
                                val selected = !subsDisabled && runCatching {
                                    choice.group.isTrackSelected(choice.trackIndex)
                                }.getOrDefault(false)
                                trackRow(choice.label, selected) {
                                    runCatching {
                                        player.trackSelectionParameters = player
                                            .trackSelectionParameters
                                            .buildUpon()
                                            .setTrackTypeDisabled(type, false)
                                            .setOverrideForType(
                                                TrackSelectionOverride(
                                                    choice.group.mediaTrackGroup,
                                                    choice.trackIndex
                                                )
                                            )
                                            .build()
                                    }
                                }
                            }
                        }
                    }
                }

                // 跳过片头 / 片尾（v1.48 新增，持久化）
                groupCard("跳过片头") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        SKIP_OPTIONS.forEach { sec ->
                            chip(if (sec == 0) "关闭" else "${sec}秒", sec == skipIntroSec) {
                                skipIntroSec = sec
                                prefs.setSkipIntroSec(sec)
                            }
                        }
                    }
                }
                groupCard("跳过片尾（自动下一集）") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        SKIP_OPTIONS.forEach { sec ->
                            chip(if (sec == 0) "关闭" else "${sec}秒", sec == skipOutroSec) {
                                skipOutroSec = sec
                                prefs.setSkipOutroSec(sec)
                            }
                        }
                    }
                }

                // 循环 + 定时关闭（低频项，chips 一行收完，不再层层下拉）
                groupCard("循环") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        chip("不循环", loopMode == LOOP_OFF) { loopMode = LOOP_OFF }
                        chip("列表循环", loopMode == LOOP_ALL) { loopMode = LOOP_ALL }
                        chip("单曲循环", loopMode == LOOP_ONE) { loopMode = LOOP_ONE }
                    }
                }
                groupCard(
                    "定时关闭" + if (sleepRemainMs > 0) " · 剩余 ${fmtTime(sleepRemainMs)}" else ""
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        SLEEP_OPTIONS.forEach { m ->
                            chip(
                                if (m == 0) "关闭" else "${m}分",
                                m == sleepMinutes
                            ) { sleepMinutes = m }
                        }
                    }
                }

                Text(
                    "手势：左右滑拖进度 · 左半屏上下滑亮度 · 右半屏上下滑音量 · 长按 2× 加速 · 双击快进快退",
                    color = Color.White.copy(alpha = 0.45f),
                    fontSize = 10.5.sp,
                    modifier = Modifier.padding(top = 1.dp, bottom = 6.dp)
                )
            }
        }
    }
}


/** 从 Media3 的 Format 里拼一个能看懂的名字 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun trackLabel(format: androidx.media3.common.Format, index: Int): String {
    val name = format.label?.takeIf { it.isNotBlank() }
        ?: format.language?.takeIf { it.isNotBlank() && it != "und" }
        ?: "轨道 ${index + 1}"
    val codec = format.sampleMimeType?.substringAfterLast('/')?.uppercase(Locale.ROOT)
    val ch = format.channelCount
    return buildString {
        append(name)
        if (ch > 2) {
            append("  ")
            append("${ch}ch")
        }
        if (!codec.isNullOrBlank()) {
            append("  ")
            append(codec)
        }
    }
}

/** 字幕文件后缀 → Media3 的 MIME */
private fun subtitleMime(name: String): String {
    return when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "srt" -> "application/x-subrip"
        "ass", "ssa" -> "text/x-ssa"
        "vtt" -> "text/vtt"
        else -> "application/x-subrip"
    }
}

/** 画面比例模式 → 给人看的短名 */
private fun aspectShortLabel(mode: Int): String =
    ASPECT_OPTIONS.firstOrNull { it.first == mode }?.second ?: "适应屏幕（完整显示）"

/**
 * 画面比例「下一档」：按 ASPECT_OPTIONS 的顺序循环。
 *
 * v1.39：底栏的比例图标改为点一下直接切下一档（用户要求「直接变换画面比例，不用弹出选择」），
 * 所以这里要保证任何输入都能落回一个合法档位——未知 mode 一律按第一档处理。
 */
private fun nextAspectMode(mode: Int): Int {
    val idx = ASPECT_OPTIONS.indexOfFirst { it.first == mode }
    val next = if (idx < 0) 0 else (idx + 1) % ASPECT_OPTIONS.size
    return ASPECT_OPTIONS[next].first
}
/** 毫秒 → mm:ss / h:mm:ss */
private fun fmtTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) {
        String.format(Locale.CHINA, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.CHINA, "%02d:%02d", m, s)
    }
}

/** 1.0f → 1x */
private fun fmtSpeed(speed: Float): String {
    val text = if (speed == speed.toInt().toFloat()) {
        speed.toInt().toString()
    } else {
        String.format(Locale.CHINA, "%.2f", speed).trimEnd('0')
    }
    return "${text}x"
}

/** 从 Compose 的 Context 里取出宿主 Activity（旋转 / 亮度 / 常亮都要用） */
private fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
