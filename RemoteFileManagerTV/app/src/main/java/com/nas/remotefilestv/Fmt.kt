package com.nas.remotefilestv

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 文件大类：决定点下去之后走播放器、看图、装应用、还是提示不支持 */
enum class Kind { VIDEO, AUDIO, IMAGE, APK, OTHER }

object Fmt {

    private val VIDEO = setOf("mp4", "mkv", "avi", "mov", "wmv", "flv", "ts", "m2ts", "m4v", "mpg", "mpeg", "rmvb", "rm", "webm", "3gp", "iso")
    private val AUDIO = setOf("mp3", "flac", "wav", "aac", "m4a", "ogg", "ape", "wma", "dts", "mka")
    private val IMAGE = setOf("jpg", "jpeg", "png", "bmp", "gif", "webp")

    fun ext(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun kindOf(name: String): Kind {
        val e = ext(name)
        return when {
            e == "apk" -> Kind.APK
            e in VIDEO -> Kind.VIDEO
            e in AUDIO -> Kind.AUDIO
            e in IMAGE -> Kind.IMAGE
            else -> Kind.OTHER
        }
    }

    fun mimeOf(name: String): String = when (ext(name)) {
        "apk" -> "application/vnd.android.package-archive"
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "wmv" -> "video/x-ms-wmv"
        "flv" -> "video/x-flv"
        "ts", "m2ts" -> "video/mp2t"
        "webm" -> "video/webm"
        "3gp" -> "video/3gpp"
        "mpg", "mpeg" -> "video/mpeg"
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "aac", "m4a" -> "audio/mp4"
        "ogg" -> "audio/ogg"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "bmp" -> "image/bmp"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        else -> "application/octet-stream"
    }

    fun size(bytes: Long): String {
        if (bytes <= 0) return ""
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    fun date(ms: Long): String {
        if (ms <= 0) return ""
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(ms))
    }

    /** 播放器用的时间格式 mm:ss / h:mm:ss */
    fun clock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun parentPath(path: String): String {
        val clean = path.trim().trimEnd('/')
        if (clean.isEmpty() || clean == "/") return ""
        val idx = clean.lastIndexOf('/')
        return if (idx <= 0) "" else clean.substring(0, idx)
    }

    /** 给遥控器看的中文错误，别把 stacktrace 丢到电视上 */
    fun friendlyError(t: Throwable): String {
        val m = t.message ?: t.javaClass.simpleName
        return when {
            m.contains("SocketTimeout", true) || m.contains("超时") -> "连接超时，请检查电视和 NAS 是否在同一个局域网"
            m.contains("ConnectException", true) -> "连不上 ${Prefs.HOST}，检查 NAS 是否开机、协议端口是否开启"
            m.contains("UnknownHost", true) -> "找不到网络里的 ${Prefs.HOST}"
            m.contains("401", true) -> "账号或密码不对（admin）"
            else -> m
        }
    }
}
