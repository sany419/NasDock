package com.nas.remotefilestv

import android.content.Context
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.Protocol

/**
 * 电视版只连一台固定的 NAS：192.168.1.100。
 * 账号固定，密码不再写死在代码里：首次使用时在设置里输入一次，
 * 经 SecureStore 加密存盘（Android Keystore），之后遥控器上不用再打字。
 * 用户能调的还有「协议 / 端口」和可选的起始共享名。
 */
object Prefs {

    const val HOST = "192.168.1.100"
    private const val USER = "admin"
    private const val FILE = "tv_prefs"
    private const val SECURE_FILE = "tv_prefs_secure"

    const val MODE_WEBDAV = "webdav"
    const val MODE_WEBDAV_HTTPS = "webdavs"
    const val MODE_SMB = "smb"

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** NAS 密码（加密存储，未设置时为空串） */
    fun password(c: Context): String =
        SecureStore.get(c, SECURE_FILE, "pass") ?: ""

    fun setPassword(c: Context, pass: String) {
        runCatching { SecureStore.put(c, SECURE_FILE, "pass", pass) }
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
                host = HOST,
                port = port,
                share = share,
                user = USER,
                password = password(c)
            )

            MODE_WEBDAV_HTTPS -> Connection(
                name = "NAS · WebDAV HTTPS",
                protocol = Protocol.WEBDAV,
                host = HOST,
                port = port,
                share = share,
                user = USER,
                password = password(c),
                https = true
            )

            else -> Connection(
                name = "NAS · 局域网",
                protocol = Protocol.WEBDAV,
                host = HOST,
                port = port,
                share = share,
                user = USER,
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
        val base = "$HOST:${port(c)}"
        return if (share.isEmpty()) base else "$base / $share"
    }
}
