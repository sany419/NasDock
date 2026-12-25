package com.nas.remotefiles.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import com.nas.remotefiles.PlaybackKeepAlive
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.RemoteEntry
import com.nas.remotefiles.net.LocalProxyServer
import com.nas.remotefiles.provider.StreamProvider

/**
 * v1.42：把 NAS 上的文件交给「手机里的其它应用」打开（MX Player / VLC / 系统播放器…）。
 *
 * 内置播放器（ExoPlayer）只能做硬解 —— Android 平台没有 MPEG-4 Part 2（XviD/DivX）、
 * MPEG-1、RealVideo、WMV/VC-1、APE 的解码器，这类老格式必须靠 MX Player / VLC 自带的
 * 软件解码。所以播放页报错时给一个按钮直接走这里。
 *
 * 做法与 BrowseScreen 里「用手机应用打开」完全一致（v1.20 起的本机 HTTP 代理架构）：
 *  - 数据面：`LocalProxyServer` 把远程文件挂成 http://127.0.0.1:<port>/f/<key>/<名字>，
 *    外部播放器用标准 HTTP Range 边播边取，不落盘、不整份下载。
 *  - 主入口用 `StreamProvider` 的 content://（爆米花之类只声明 content 的应用才认），
 *    http 地址放进 EXTRA_INITIAL_INTENTS 给只认 http 的播放器兜底。
 *  - 拉起前台保活服务，避免 App 退到后台被 ColorOS 冻结导致供数线程停摆。
 *
 * @return true = 已成功唤起外部应用；false = 手机上没人能接这个类型
 */
fun openExternally(context: Context, conn: Connection, e: RemoteEntry): Boolean {
    val mime = mimeOf(e.name)
    PlaybackKeepAlive.start(context)

    val key = Integer.toHexString((conn.id + "|" + e.path + "|" + e.size).hashCode())
    val url = LocalProxyServer.register(
        key,
        e.name,
        LocalProxyServer.Entry(e.size, mime) {
            LocalProxyServer.sourceFor(conn, e.path, e.size)
        }
    )
    val contentUri = StreamProvider.uriFor(context, conn, e)
    val contentView = Intent(Intent.ACTION_VIEW)
        .setDataAndType(contentUri, mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .addCategory(Intent.CATEGORY_OPENABLE)
    val httpView = Intent(Intent.ACTION_VIEW)
        .setDataAndType(android.net.Uri.parse(url), mime)

    return try {
        val chooser = Intent.createChooser(contentView, "选择打开「${e.name}」的应用")
        chooser.clipData = ClipData.newRawUri(e.name, contentUri)
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(httpView))
        context.startActivity(chooser)
        true
    } catch (_: Throwable) {
        false
    }
}
