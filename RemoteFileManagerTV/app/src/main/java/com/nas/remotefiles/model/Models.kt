package com.nas.remotefiles.model

import java.util.UUID

/** 访问协议 */
enum class Protocol { SMB, WEBDAV }

/** 一条 nas 连接配置 */
data class Connection(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val protocol: Protocol = Protocol.SMB,
    val host: String = "",
    val port: Int = 445,
    val share: String = "",
    val user: String = "",
    val password: String = "",
    val useSmb1: Boolean = false,
    val https: Boolean = false
) {
    val protocolLabel: String
        get() = when (protocol) {
            Protocol.SMB -> if (useSmb1) "SMB (兼容 SMB1)" else "SMB 2/3"
            Protocol.WEBDAV -> if (https) "WebDAV HTTPS" else "WebDAV"
        }

    val address: String
        get() = buildString {
            append(host)
            append(':')
            append(port)
            val s = share.trim().trim('/')
            if (s.isNotEmpty()) {
                append(" / ")
                append(s)
            }
        }

    val isTailscale: Boolean
        get() = host.startsWith("100.") || host.endsWith(".ts.net")

    companion object {
        fun defaultPort(protocol: Protocol, https: Boolean = false): Int = when (protocol) {
            Protocol.SMB -> 445
            Protocol.WEBDAV -> if (https) 5006 else 5005
        }

        /** 首次启动预置的两条连接：局域网 + Tailscale（共享名留空会列出全部共享） */
        fun seeds(): List<Connection> = listOf(
            Connection(
                name = "NAS · 局域网",
                protocol = Protocol.SMB,
                host = "192.168.1.100",
                port = 445,
                share = "",
                user = "admin",
                password = "" // 首次使用时在 App 里填写，不再硬编码
            ),
            Connection(
                name = "NAS · Tailscale",
                protocol = Protocol.SMB,
                host = "100.100.100.100",
                port = 445,
                share = "",
                user = "admin",
                password = "" // 首次使用时在 App 里填写，不再硬编码
            )
        )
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
