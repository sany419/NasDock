package com.nas.remotefiles.util

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 人类可读的大小 */
fun humanSize(bytes: Long): String {
    if (bytes <= 0) return ""
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB", "PB")
    var v = bytes.toDouble() / 1024.0
    var i = 0
    while (v >= 1024 && i < units.size - 1) {
        v /= 1024.0
        i++
    }
    return String.format(Locale.CHINA, if (v >= 100) "%.0f %s" else "%.1f %s", v, units[i])
}

fun formatTime(ms: Long): String {
    if (ms <= 0) return ""
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(ms))
}

fun mimeOf(name: String): String {
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
}

/**
 * v1.34：这个文件该不该交给内置播放器。
 * 只看音视频；另外补几个 MimeTypeMap 可能认不出、但 ExoPlayer 能播的常见后缀。
 */
/** v1.48 是否音频文件（进内置音乐播放器） */
fun isAudioName(name: String): Boolean {
    if (mimeOf(name).startsWith("audio/")) return true
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return ext in setOf(
        "mp3", "flac", "wav", "aac", "m4a", "ogg", "opus", "wma", "ape", "dts", "aiff", "alac"
    )
}

fun isPlayableName(name: String): Boolean {
    val mime = mimeOf(name)
    if (mime.startsWith("video/") || mime.startsWith("audio/")) return true
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return ext in setOf(
        "mkv", "flv", "ts", "m2ts", "mts", "rmvb", "rm", "wmv", "avi", "mov",
        "mp4", "m4v", "webm", "3gp", "ogv", "m3u8", "mpd",
        // v1.42：MimeTypeMap 对这几个后缀不一定有映射，但容器本身 ExoPlayer 认（mpg/vob 走 PsExtractor）
        "mpg", "mpeg", "m1v", "m2v", "vob", "divx",
        "flac", "ape", "wav", "aac", "m4a", "ogg", "opus", "wma", "mp3", "dts", "cue"
    )
}

/**
 * v1.42：这些后缀里的音视频编码，Android 平台普遍**没有**解码器。
 *
 * 判定依据（真机 + ffprobe 实测样本）：
 *  - AVI：容器由 media3 的 `AviExtractor` 正常解开（XVID / DX50 / FMP4 都在它的 fourcc 表里），
 *    但帧内编码是 MPEG-4 Part 2（DivX / XviD），Android 只有 H.264 / HEVC / VP8 / VP9 / AV1 的
 *    MediaCodec，拿不到解码器 → 初始化失败。AVI 里若装的是 H.264（avc1）则能播，所以这里只是
 *    "可能播不了"的提示，不作为拦截。
 *  - MPG / VOB：`PsExtractor` 能解 MPEG-PS 容器，但里面常是 mpeg1video + mp2，Android 无
 *    mpeg1video 解码器。
 *  - RMVB / RM：RealVideo 无解码器。WMV / ASF：VC-1 / WMV3 无解码器。APE：Monkey's Audio 无。
 *
 * media3 的 ffmpeg 软解扩展（media3-decoder-ffmpeg）官方从未发布过 aar，
 * 要软解只能自带 NDK 编译 FFmpeg，代价过大 —— 所以这里的策略是：
 * 解不了就明确告诉用户原因，并给一个按钮直接交给 MX Player / VLC 这类自带软解的播放器。
 */
private val LEGACY_CODEC_EXT = setOf(
    "avi", "divx", "mpg", "mpeg", "m1v", "m2v", "vob",
    "rmvb", "rm", "wmv", "asf", "ape"
)

/** 这个后缀是否属于「容器能解、编码可能解不了」的老格式 */
fun maybeLegacyCodec(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return ext in LEGACY_CODEC_EXT
}

/** 给用户看的解释：为什么这个文件内置播放器播不了 */
fun legacyCodecHint(name: String): String {
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val coding = when (ext) {
        "avi", "divx" -> "XviD / DivX（MPEG-4 Part 2）之类"
        "mpg", "mpeg", "m1v", "m2v", "vob" -> "MPEG-1 / MPEG-2 视频"
        "rmvb", "rm" -> "RealVideo"
        "wmv", "asf" -> "WMV / VC-1"
        "ape" -> "Monkey's Audio（APE）"
        else -> "老式编码"
    }
    return "这个 .$ext 文件里装的是 $coding，手机系统没有对应的解码器，" +
        "内置播放器只能解开外壳、解不了画面。\n" +
        "装个 MX Player 或 VLC，点下面「用手机应用打开」，它们自带软件解码。"
}

fun friendlyError(e: Throwable): String {
    val m = e.message
    return if (m.isNullOrBlank()) (e.javaClass.simpleName) else m
}

/** 从 content:// 拿文件名 */
fun queryDisplayName(context: Context, uri: Uri): String {
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) {
                val n = c.getString(idx)
                if (!n.isNullOrBlank()) return n
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "未命名文件"
}

/**
 * 从 content:// 拿文件大小，拿不到返回 -1（上传时走 chunked）。
 * 先问 OpenableColumns.SIZE，再退回 AssetFileDescriptor 的长度。
 */
fun querySize(context: Context, uri: Uri): Long {
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.SIZE)
            if (idx >= 0 && c.moveToFirst() && !c.isNull(idx)) {
                val v = c.getLong(idx)
                if (v >= 0) return v
            }
        }
    }
    runCatching {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
            val v = afd.length
            if (v >= 0) return v
        }
    }
    return -1L
}

/**
 * 保存到手机「下载/远程文件管理」目录。
 * Android 10+ 走 MediaStore（无需权限），低版本回退到公共下载目录或 App 私有目录。
 */
suspend fun saveToDownloads(context: Context, name: String, write: suspend (OutputStream) -> Unit): String {
    val safeName = name.replace('/', '_')
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.MIME_TYPE, mimeOf(safeName))
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/远程文件管理")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("无法创建下载文件")
        try {
            resolver.openOutputStream(uri)?.use { write(it) } ?: throw IOException("无法写入下载目录")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return "下载/远程文件管理/$safeName"
    }

    val dir = runCatching {
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "远程文件管理")
    }.getOrNull()?.takeIf { it.exists() || it.mkdirs() }
        ?: File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "远程文件管理")
            .apply { mkdirs() }

    val out = File(dir, safeName)
    try {
        out.outputStream().use { write(it) }
    } catch (e: Exception) {
        out.delete()
        throw e
    }
    return out.absolutePath
}
