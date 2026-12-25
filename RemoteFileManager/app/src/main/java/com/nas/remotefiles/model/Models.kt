package com.nas.remotefiles.model

import java.util.UUID

/** 访问协议 */
enum class Protocol { SMB, WEBDAV }

/** 一条 nas 连接配置 */
data class Connection(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val protocol: Protocol = Protocol.WEBDAV,
    val host: String = "",
    val port: Int = 5005,
    val share: String = "",
    val user: String = "",
    val password: String = "",
    val useSmb1: Boolean = false,
    /** SMB 域 / 工作组（可选，家用 NAS 一般留空） */
    val domain: String = "",
    val https: Boolean = false,
    /**
     * HTTPS 时是否接受自签名 / 不受信任的证书。
     * NAS 自带的 WebDAV SSL 基本都是自签证书，Android 默认直接拒绝，
     * 打开后该连接单独放行（只影响这一条连接，不影响别的连接）。
     */
    val trustSelfSigned: Boolean = false
) {
    val protocolLabel: String
        get() = when (protocol) {
            Protocol.SMB -> if (useSmb1) "SMB" else "SMB"
            Protocol.WEBDAV -> when {
                https && trustSelfSigned -> "WebDAV HTTPS（信任自签名）"
                https -> "WebDAV HTTPS"
                else -> "WebDAV"
            }
        }

    val address: String
        get() = buildString {
            append(if (host.contains(':')) "[$host]" else host)
            append(':')
            append(port)
            val s = share.trim().trim('/')
            if (s.isNotEmpty()) {
                append(" / ")
                append(s)
            }
        }

    /** 是否是 IPv6 字面量（含冒号），用于列表打「IPv6」标 */
    val isIpv6: Boolean
        get() = host.contains(':')

    companion object {
        fun defaultPort(protocol: Protocol, https: Boolean = false): Int = when (protocol) {
            Protocol.SMB -> 445
            Protocol.WEBDAV -> if (https) 5006 else 5005
        }

        /**
         * 首次启动预置连接：公开版为空，用户首次使用时自行添加
         * （自用构建可在本地改这里预置自己的局域网/域名连接，密码仍留空）。
         */
        fun seeds(): List<Connection> = emptyList()
    }
}

/** 远端一个文件/文件夹 */
data class RemoteEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long
)

/** NAS 存储空间（WebDAV quota / SMB 剩余空间；拿不到时 used/available 为 null，不造假） */
data class StorageInfo(
    val usedBytes: Long?,
    val availableBytes: Long?,
    val rootFolderCount: Int?
) {
    val totalBytes: Long?
        get() = if (usedBytes != null && availableBytes != null) usedBytes + availableBytes else null
}
