package com.nas.remotefilestv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/**
 * 把 NAS 上的文件落地到电视本机，并负责「打开安装包」这件事。
 *
 * 电视是老 Android（实测 5.1.1 / API 22），有两条坑：
 *  1. 7.0 以下没有 FileUriExposedException，但系统安装器（MiTVPackageInstaller）
 *     只认 file://，给它 content:// 会静默失败 —— 表现为「这台电视没有安装器」；
 *  2. 8.0 起「允许安装未知应用」是按应用授权的，没授权时安装器根本不会启动。
 */
object Installer {

    private const val AUTHORITY_SUFFIX = ".tvfileprovider"
    const val APK_MIME = "application/vnd.android.package-archive"

    /**
     * 下载目录：优先用电视公共的「下载/远程文件管理」，这样电视自带的文件管理器也能看到，
     * 老系统走 file:// 安装时系统安装器也才读得到；写不进去再退到 App 自己的目录。
     */
    fun downloadDir(ctx: Context): File {
        val candidates = ArrayList<File>()
        runCatching {
            candidates += File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "远程文件管理"
            )
        }
        runCatching {
            val ext = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            if (ext != null) candidates += File(ext, "远程文件管理")
        }
        candidates += File(ctx.filesDir, "下载")

        for (d in candidates) {
            val ok = runCatching { d.exists() || d.mkdirs() }.getOrDefault(false)
            if (ok && runCatching { d.canWrite() }.getOrDefault(false)) return d
        }
        return ctx.filesDir
    }

    /** 同名文件不覆盖，自动加 (1)(2) */
    fun uniqueFile(dir: File, name: String): File {
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        val suffix = if (ext.isEmpty()) "" else "." + ext
        var f = File(dir, name)
        var i = 1
        while (f.exists()) {
            f = File(dir, base + " (" + i + ")" + suffix)
            i++
            if (i > 999) break
        }
        return f
    }

    /**
     * 当前是否允许安装未知来源的应用。
     *
     * Android 8.0 起是按应用授权，没授权时安装器根本拉不起来，得先引导用户去开；
     * 7.x 及更老系统（含这台小米电视 5.1）是全局开关，且安装器自己会提示，这里不拦。
     */
    fun canInstallUnknownApps(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return runCatching { ctx.packageManager.canRequestPackageInstalls() }.getOrDefault(true)
    }

    /** 跳到「未知来源 / 安装未知应用」设置页 */
    fun openUnknownSourcesSettings(ctx: Context) {
        val tries = ArrayList<Intent>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            tries += Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + ctx.packageName)
            )
        }
        tries += Intent(Settings.ACTION_SECURITY_SETTINGS)
        tries += Intent(Settings.ACTION_SETTINGS)
        for (i in tries) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { ctx.startActivity(i) }.isSuccess) return
        }
        Toast.makeText(
            ctx,
            "这台电视没有开放设置页，请在系统设置里找「安全 - 未知来源」",
            Toast.LENGTH_LONG
        ).show()
    }

    /**
     * 读安装包里的包名 / 版本号，用来提前判断「能不能装」。
     * 老系统不认识新签名格式时可能返回 null，调用处要容错。
     */
    data class ApkInfo(val packageName: String, val versionCode: Int, val versionName: String)

    fun archiveInfo(ctx: Context, apk: File): ApkInfo? {
        return runCatching {
            val pm = ctx.packageManager
            val info = pm.getPackageArchiveInfo(apk.absolutePath, 0) ?: return null
            @Suppress("DEPRECATION")
            ApkInfo(info.packageName, info.versionCode, info.versionName ?: "")
        }.getOrNull()
    }

    /** 已安装的本应用版本号；没装返回 -1 */
    fun installedVersionCode(ctx: Context, pkg: String): Int {
        return runCatching {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(pkg, 0).versionCode
        }.getOrDefault(-1)
    }

    /**
     * 调起系统安装器；返回 false 表示这台电视上确实没有能处理安装的应用。
     * 老系统用 file://，7.0 以上用 FileProvider 的 content://。
     */
    fun install(ctx: Context, apk: File): Boolean {
        if (!apk.exists() || apk.length() <= 0L) return false
        return runCatching {
            val uri: Uri = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                Uri.fromFile(apk)
            } else {
                FileProvider.getUriForFile(ctx, ctx.packageName + AUTHORITY_SUFFIX, apk)
            }
            val intent = Intent(Intent.ACTION_VIEW)
            intent.setDataAndType(uri, APK_MIME)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
