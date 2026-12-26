package com.nas.remotefilestv

import android.content.Context
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.Protocol

/**
 * 电视版连接一台 NAS：地址、账号、密码都由用户首次使用时在设置里填写，
 * 不预置任何个人信息。密码经 SecureStore 加密存盘（Android Keystore），
 * 之后遥控器上不用再打字。用户能调的还有「协议 / 端口」和可选的起始共享名。
 */
object Prefs {

    /** NAS 地址（IP 或域名），未设置时为空串 */
    fun host(c: Context): String = sp(c).getString("host", "") ?: ""

    fun setHost(c: Context, host: String) {
        sp(c).edit().putString("host", host.trim()).apply()
    }

    /** NAS 账号，未设置时为空串 */
    fun user(c: Context): String = sp(c).getString("user", "") ?: ""

    fun setUser(c: Context, user: String) {
        sp(c).edit().putString("user", user.trim()).apply()
    }

    private const val FILE = "tv_prefs"
    private const val SECURE_FILE = "tv_prefs_secure"

    const val MODE_WEBDAV = "webdav"
    const val MODE_WEBDAV_HTTPS = "webdavs"
    const val MODE_SMB = "smb"

    /** 文件排列方式：大图标网格 / 小图标网格 / 列表 */
    const val LAYOUT_GRID_LARGE = "grid_large"
    const val LAYOUT_GRID_SMALL = "grid_small"
    const val LAYOUT_LIST = "list"

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** NAS 密码（加密存储，未设置时为空串） */
    fun password(c: Context): String =
        SecureStore.get(c, SECURE_FILE, "pass") ?: ""

    fun setPassword(c: Context, pass: String) {
        runCatching { SecureStore.put(c, SECURE_FILE, "pass", pass) }
    }

    fun layoutMode(c: Context): String =
        sp(c).getString("layout_mode", LAYOUT_GRID_LARGE) ?: LAYOUT_GRID_LARGE

    fun setLayoutMode(c: Context, mode: String) {
        sp(c).edit().putString("layout_mode", mode).apply()
    }

    /**
     * 检查更新目录：NAS 上放新版 APK 的目录（相对连接根），与手机版一致默认 /NasDock。
     * 把 NasDock-TV-vX.Y.Z.apk 放进去，菜单「检查更新」即可检出。
     */
    fun updateDir(c: Context): String =
        (sp(c).getString("update_dir", "/NasDock") ?: "/NasDock").trim()
            .let { if (it.isEmpty()) "/NasDock" else if (it.startsWith("/")) it else "/$it" }

    fun setUpdateDir(c: Context, dir: String) {
        sp(c).edit().putString("update_dir", dir.trim()).apply()
    }

    fun layoutLabel(mode: String): String = when (mode) {
        LAYOUT_GRID_SMALL -> "小图标网格"
        LAYOUT_LIST -> "列表"
        else -> "大图标网格"
    }

    fun mode(c: Context): String = sp(c).getString("mode", MODE_WEBDAV) ?: MODE_WEBDAV

    fun setMode(c: Context, mode: String) {
        sp(c).edit().putString("mode", mode).apply()
    }

    fun port(c: Context, mode: String = mode(c)): Int = when (mode) {
        MODE_SMB -> sp(c).getInt("smb_port", 445)
        MODE_WEBDAV_HTTPS -> sp(c).getInt("https_port", 5006)
        else -> sp(c).getInt("webdav_port", 5005)
    }

    fun setPort(c: Context, mode: String, port: Int) {
        val key = when (mode) {
            MODE_SMB -> "smb_port"
            MODE_WEBDAV_HTTPS -> "https_port"
            else -> "webdav_port"
        }
        sp(c).edit().putInt(key, port).apply()
    }

    /** 起始目录（相对 NAS 根），留空就是根目录 */
    fun share(c: Context): String = sp(c).getString("share", "") ?: ""

    fun setShare(c: Context, share: String) {
        sp(c).edit().putString("share", share.trim().trim('/')).apply()
    }

    /** 上次停留的目录，开机续看方便 */
    fun lastPath(c: Context): String = sp(c).getString("last_path", "") ?: ""

    fun setLastPath(c: Context, path: String) {
        sp(c).edit().putString("last_path", path).apply()
    }

    fun connection(c: Context): Connection {
        val mode = mode(c)
        val port = port(c, mode)
        val share = share(c)
        return when (mode) {
            MODE_SMB -> Connection(
                name = "NAS · SMB",
                protocol = Protocol.SMB,
                host = host(c),
                port = port,
                share = share,
                user = user(c),
                password = password(c)
            )

            MODE_WEBDAV_HTTPS -> Connection(
                name = "NAS · WebDAV HTTPS",
                protocol = Protocol.WEBDAV,
                host = host(c),
                port = port,
                share = share,
                user = user(c),
                password = password(c),
                https = true
            )

            else -> Connection(
                name = "NAS · 局域网",
                protocol = Protocol.WEBDAV,
                host = host(c),
                port = port,
                share = share,
                user = user(c),
                password = password(c)
            )
        }
    }

    fun modeLabel(c: Context): String = when (mode(c)) {
        MODE_SMB -> "SMB"
        MODE_WEBDAV_HTTPS -> "WebDAV 加密"
        else -> "WebDAV"
    }

    fun addressLabel(c: Context): String {
        val share = share(c)
        val h = host(c)
        if (h.isEmpty()) return "未设置 NAS 地址（菜单键设置）"
        val base = "$h:${port(c)}"
        return if (share.isEmpty()) base else "$base / $share"
    }
}
