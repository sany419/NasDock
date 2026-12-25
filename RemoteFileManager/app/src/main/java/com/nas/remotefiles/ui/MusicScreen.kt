package com.nas.remotefiles.ui

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.nas.remotefiles.MusicService
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.RemoteEntry
import com.nas.remotefiles.net.LocalProxyServer
import com.nas.remotefiles.util.isAudioName
import com.nas.remotefiles.util.mimeOf
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val MODE_SEQUENCE = 0
private const val MODE_SHUFFLE = 1
private const val MODE_REPEAT_ONE = 2

private data class TrackMeta(
    val title: String,
    val artist: String,
    val album: String,
    val cover: Bitmap?
)

private data class LrcLine(val timeMs: Long, val text: String)

/**
 * v1.48 内置音乐播放页。
 * 队列 = 进入时所在列表里的全部音频（同目录或快捷分类「音乐」结果），
 * 播放器在 MusicService（MediaSessionService）里，后台/锁屏继续播，
 * 通知栏可播控；本页只是 MediaController 的遥控界面，返回不停止播放。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicScreen(
    conn: Connection,
    dirEntries: List<RemoteEntry>,
    startPath: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val queue = remember(dirEntries) { dirEntries.filter { !it.isDir && isAudioName(it.name) } }
    val startIndex = remember(queue, startPath) {
        queue.indexOfFirst { it.path == startPath }.let { if (it >= 0) it else 0 }
    }

    var controller by remember { mutableStateOf<MediaController?>(null) }
    var currentIndex by remember { mutableStateOf(startIndex) }
    var playing by remember { mutableStateOf(false) }
    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }
    var dragMs by remember { mutableStateOf<Float?>(null) }
    var mode by remember { mutableStateOf(MODE_SEQUENCE) }
    var speed by remember { mutableStateOf(1f) }
    var playlistOpen by remember { mutableStateOf(false) }
    var meta by remember { mutableStateOf<TrackMeta?>(null) }
    var lyrics by remember { mutableStateOf<List<LrcLine>>(emptyList()) }

    fun proxyUrl(e: RemoteEntry): String {
        val key = Integer.toHexString((conn.id + "|" + e.path + "|" + e.size).hashCode())
        return LocalProxyServer.register(
            key,
            e.name,
            LocalProxyServer.Entry(e.size, mimeOf(e.name)) {
                LocalProxyServer.sourceFor(conn, e.path, e.size)
            }
        )
    }

    // 连接音乐服务并装队列（同一队列已在播则不重启，方便返回后重进）
    DisposableEffect(Unit) {
        val token = SessionToken(context, ComponentName(context, MusicService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            runCatching { future.get() }.getOrNull()?.let { c ->
                controller = c
                val sameQueue = c.mediaItemCount == queue.size &&
                    queue.getOrNull(startIndex)?.let {
                        c.getMediaItemAt(startIndex).mediaId == "${conn.id}|${it.path}"
                    } == true
                if (!sameQueue && queue.isNotEmpty()) {
                    val items = queue.map { e ->
                        MediaItem.Builder()
                            .setMediaId("${conn.id}|${e.path}")
                            .setUri(proxyUrl(e))
                            .setMediaMetadata(
                                MediaMetadata.Builder()
                                    .setTitle(e.name.substringBeforeLast('.'))
                                    .setArtist(conn.name.ifBlank { "NasDock" })
                                    .build()
                            )
                            .build()
                    }
                    c.setMediaItems(items, startIndex, 0L)
                    c.prepare()
                    c.play()
                }
                currentIndex = c.currentMediaItemIndex.coerceAtLeast(0)
                playing = c.isPlaying
            }
        }, { it.run() })
        onDispose {
            controller?.release()
            controller = null
        }
    }

    // 状态轮询
    LaunchedEffect(controller) {
        val c = controller ?: return@LaunchedEffect
        while (true) {
            currentIndex = c.currentMediaItemIndex.coerceAtLeast(0)
            playing = c.isPlaying
            positionMs = c.currentPosition.coerceAtLeast(0L)
            val d = c.duration
            if (d > 0) durationMs = d
            delay(500)
        }
    }

    val current = queue.getOrNull(currentIndex)

    // 元数据（封面/歌名/歌手/专辑）+ 同名 .lrc 歌词，异步提取，拿不到走占位
    LaunchedEffect(current?.path) {
        val e = current ?: return@LaunchedEffect
        meta = null
        lyrics = emptyList()
        val url = proxyUrl(e)
        val extracted = withContext(Dispatchers.IO) {
            runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(url, HashMap())
                    val title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    val artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    val album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    val pic = r.embeddedPicture
                    val bmp = pic?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                    TrackMeta(
                        title = title?.takeIf { it.isNotBlank() }
                            ?: e.name.substringBeforeLast('.'),
                        artist = artist?.takeIf { it.isNotBlank() } ?: "未知歌手",
                        album = album?.takeIf { it.isNotBlank() } ?: "",
                        cover = bmp
                    )
                } finally {
                    runCatching { r.release() }
                }
            }.getOrNull()
        }
        meta = extracted ?: TrackMeta(
            title = e.name.substringBeforeLast('.'),
            artist = "未知歌手",
            album = "",
            cover = null
        )
        // 歌词：同目录同名 .lrc
        val base = e.name.substringBeforeLast('.', e.name)
        val lrc = dirEntries.firstOrNull {
            !it.isDir && it.name.equals("$base.lrc", ignoreCase = true)
        }
        if (lrc != null) {
            lyrics = withContext(Dispatchers.IO) {
                runCatching { parseLrc(URL(proxyUrl(lrc)).readText()) }
                    .getOrDefault(emptyList())
            }
        }
    }

    BackHandler {
        if (playlistOpen) playlistOpen = false else onBack()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF1E3A8A), Color(0xFF0F172A))
                )
            )
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回（音乐继续播放）",
                        tint = Color.White
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        "正在播放",
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 11.5.sp
                    )
                    Text(
                        conn.name.ifBlank { conn.host },
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = {
                    controller?.stop()
                    onBack()
                }) {
                    Icon(
                        Icons.Filled.Stop,
                        contentDescription = "停止播放",
                        tint = Color.White.copy(alpha = 0.85f)
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            // 封面
            Box(
                Modifier
                    .fillMaxWidth(0.82f)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(22.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF2563EB), Color(0xFF0891B2))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                val cover = meta?.cover
                if (cover != null) {
                    Image(
                        bitmap = cover.asImageBitmap(),
                        contentDescription = "专辑封面",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        Icons.Filled.MusicNote,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.size(80.dp)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                meta?.title ?: current?.name?.substringBeforeLast('.') ?: "",
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                listOfNotNull(
                    meta?.artist,
                    meta?.album?.takeIf { it.isNotBlank() }
                ).joinToString(" · "),
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            // 歌词（有 .lrc 才显示当前行）
            if (lyrics.isNotEmpty()) {
                val cur = lyrics.lastOrNull { it.timeMs <= positionMs }?.text ?: ""
                Spacer(Modifier.height(10.dp))
                Text(
                    cur,
                    color = Color(0xFF7DD3FC),
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.weight(1f))

            // 进度
            val total = if (durationMs > 0) durationMs.toFloat() else 0f
            val shown = (dragMs ?: positionMs.toFloat())
                .coerceIn(0f, if (total > 0) total else 0f)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(fmtMusicTime(shown.toLong()), color = Color.White, fontSize = 11.5.sp)
                Slider(
                    value = shown,
                    onValueChange = { dragMs = it },
                    onValueChangeFinished = {
                        dragMs?.let { controller?.seekTo(it.toLong()) }
                        dragMs = null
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
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                )
                Text(
                    if (total > 0) fmtMusicTime(total.toLong()) else "--:--",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 11.5.sp
                )
            }

            // 控制
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = {
                    mode = (mode + 1) % 3
                    controller?.let { c ->
                        c.shuffleModeEnabled = mode == MODE_SHUFFLE
                        c.repeatMode = if (mode == MODE_REPEAT_ONE) {
                            Player.REPEAT_MODE_ONE
                        } else {
                            Player.REPEAT_MODE_ALL
                        }
                    }
                }) {
                    Icon(
                        when (mode) {
                            MODE_SHUFFLE -> Icons.Filled.Shuffle
                            MODE_REPEAT_ONE -> Icons.Filled.RepeatOne
                            else -> Icons.Filled.Repeat
                        },
                        contentDescription = "播放模式",
                        tint = if (mode == MODE_SEQUENCE) Color.White.copy(alpha = 0.75f)
                        else Color(0xFF7DD3FC)
                    )
                }
                IconButton(
                    onClick = { controller?.seekToPreviousMediaItem() },
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        Icons.Filled.SkipPrevious,
                        contentDescription = "上一首",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Box(
                    Modifier
                        .size(56.dp)
                        .background(Color.White, CircleShape)
                        .clickable {
                            controller?.let { if (it.isPlaying) it.pause() else it.play() }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (playing) "暂停" else "播放",
                        tint = Color(0xFF1E3A8A),
                        modifier = Modifier.size(30.dp)
                    )
                }
                IconButton(
                    onClick = { controller?.seekToNextMediaItem() },
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        Icons.Filled.SkipNext,
                        contentDescription = "下一首",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }
                IconButton(onClick = { playlistOpen = true }) {
                    Icon(
                        Icons.AutoMirrored.Filled.PlaylistPlay,
                        contentDescription = "播放列表",
                        tint = Color.White.copy(alpha = 0.85f)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            // 倍速 + 模式文案
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text(
                    when (mode) {
                        MODE_SHUFFLE -> "随机播放"
                        MODE_REPEAT_ONE -> "单曲循环"
                        else -> "顺序播放"
                    } + " · ${currentIndex + 1}/${queue.size}",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 11.5.sp
                )
                Spacer(Modifier.width(6.dp))
                listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { s ->
                    val sel = s == speed
                    Box(
                        Modifier
                            .background(
                                if (sel) Color(0xFF2563EB)
                                else Color.White.copy(alpha = 0.12f),
                                RoundedCornerShape(8.dp)
                            )
                            .clickable {
                                speed = s
                                controller?.setPlaybackSpeed(s)
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Text(
                            "${s}x".replace(".0x", "x"),
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        // 播放列表抽屉
        if (playlistOpen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable { playlistOpen = false }
            )
            Column(
                Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(264.dp)
                    .background(Color(0xF2161B26))
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 9.dp)
            ) {
                Text(
                    "播放列表（${queue.size} 首）",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(queue) { i, e ->
                        val selected = i == currentIndex
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                                .background(
                                    if (selected) Color(0xFF2563EB).copy(alpha = 0.22f)
                                    else Color.Transparent,
                                    RoundedCornerShape(9.dp)
                                )
                                .clickable {
                                    controller?.seekTo(i, 0L)
                                    controller?.play()
                                    playlistOpen = false
                                }
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${i + 1}",
                                color = if (selected) Color(0xFF7DD3FC)
                                else Color.White.copy(alpha = 0.45f),
                                fontSize = 12.sp,
                                modifier = Modifier.width(27.dp)
                            )
                            Text(
                                e.name.substringBeforeLast('.'),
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
    }
}

private fun fmtMusicTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val m = total / 60
    val s = total % 60
    return String.format(Locale.CHINA, "%d:%02d", m, s)
}

/** 解析 .lrc：[mm:ss.xx]歌词，一行可带多个时间戳 */
private fun parseLrc(text: String): List<LrcLine> {
    val regex = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    val out = mutableListOf<LrcLine>()
    for (line in text.lineSequence()) {
        val matches = regex.findAll(line).toList()
        if (matches.isEmpty()) continue
        val content = line.replace(regex, "").trim()
        if (content.isEmpty()) continue
        for (m in matches) {
            val min = m.groupValues[1].toLongOrNull() ?: continue
            val sec = m.groupValues[2].toLongOrNull() ?: continue
            val frac = m.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
            out.add(LrcLine((min * 60 + sec) * 1000 + frac, content))
        }
    }
    return out.sortedBy { it.timeMs }
}
