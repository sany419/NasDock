package com.nas.remotefiles.net

import android.util.Log
import android.util.Xml
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.RemoteEntry
import com.nas.remotefiles.model.StorageInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import okio.BufferedSink
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * 粘性 DNS：进程内缓存域名解析结果，系统 DNS 抽风时回退到上次成功的 IP。
 *
 * 真机实测根因：手机走 5G 时，运营商 DNS 会成片、持续地解析不了 DDNS 域名
 * （实测连续 8 次全部失败）。播放器拖动进度要开新 TCP 连接，OkHttp 每次建连
 * 都重新解析域名，一撞上解析失败就 UnknownHostException → 取数停摆、缓冲卡死。
 * 连续播放复用旧连接、不重新解析，所以能撑住；一拖动就必现。IPv6 字面量直连
 * 全程不查 DNS，实测稳定且更快。
 *
 * 策略：① IP 字面量直接返回；② 域名命中新鲜缓存（TTL 内）直接返回，完全不碰
 * 系统 DNS；③ 缓存过期/首次才解析，成功后更新；④ 解析失败但有旧缓存→粘性回退，
 * 绝不因 DNS 抖动断流；⑤ 从未成功才真正抛异常。
 * 进程级单例：列目录、播放、预取共享同一份缓存；用户总是先浏览再播放，列目录
 * 那次解析已把缓存焐热，之后 seek 开新连接全部命中缓存、零解析风险。DDNS 的 IP
 * 变化时最多等一个 TTL 刷新，刷新失败仍用旧 IP，不断播。
 */
object StickyDns : Dns {
    private const val TAG = "RfsDns"
    private const val TTL_MS = 5 * 60 * 1000L
    private data class Rec(val addrs: List<InetAddress>, val at: Long)
    private val cache = ConcurrentHashMap<String, Rec>()

    override fun lookup(hostname: String): List<InetAddress> {
        // ① IPv6（含冒号）/ IPv4 字面量：零 DNS
        if (isIpLiteral(hostname)) return listOf(InetAddress.getByName(hostname))

        val now = System.currentTimeMillis()
        val hit = cache[hostname]
        // ② 新鲜缓存：完全不碰系统 DNS
        if (hit != null && now - hit.at < TTL_MS) return hit.addrs

        // ③ 过期或首次：尝试系统解析
        val fresh = try {
            Dns.SYSTEM.lookup(hostname)
        } catch (e: IOException) {
            Log.w(TAG, "系统DNS失败 host=$hostname : ${e.message}")
            emptyList()
        }
        if (fresh.isNotEmpty()) {
            cache[hostname] = Rec(fresh, now)
            Log.d(TAG, "DNS解析 host=$hostname -> ${fresh.joinToString { it.hostAddress }}")
            return fresh
        }

        // ④ 系统解析失败但有过成功缓存：粘性回退，并续 TTL 避免反复重试
        if (hit != null && hit.addrs.isNotEmpty()) {
            cache[hostname] = Rec(hit.addrs, now)
            Log.w(TAG, "DNS抽风回退缓存 host=$hostname -> ${hit.addrs.joinToString { it.hostAddress }}")
            return hit.addrs
        }

        // ⑤ 从未成功过：真·失败
        Log.e(TAG, "DNS彻底失败且无缓存 host=$hostname")
        throw UnknownHostException(hostname)
    }

    private fun isIpLiteral(h: String): Boolean =
        h.contains(':') || h.matches(Regex("\\d+(\\.\\d+){3}"))
}

/**
 * WebDAV 实现（PROPFIND / GET / PUT / MKCOL / DELETE / MOVE），Basic 认证。
 * 适合群晖(5005/5006)、威联通、TrueNAS、Nextcloud、群晖 WebDAV Server 等。
 */
class WebDavFs(private val conn: Connection) : RemoteFs {

    /**
     * client 按连接构建：自签名信任、Digest 认证都是「按连接」的策略，
     * 进程级共享一份会把某条连接的放松策略泄漏给所有连接（v1.31 之前就是全共享）。
     * 但同一份配置仍走缓存复用同一对 client —— 保留 v1.19 修好的那条教训：
     * 每次 new OkHttpClient 会让 seek 时几十个实例各自建 TCP、耗尽连接池。
     */
    private val client: OkHttpClient get() = clients().first
    private val stream: OkHttpClient get() = clients().second

    private fun clients(): Pair<OkHttpClient, OkHttpClient> {
        val key = listOf(
            conn.host.trim(), conn.port.toString(), conn.https.toString(),
            conn.trustSelfSigned.toString(), conn.user, conn.password
        ).joinToString("|")
        return clientCache[key] ?: buildClients().also { clientCache[key] = it }
    }

    private fun buildClients(): Pair<OkHttpClient, OkHttpClient> {
        val auth = if (conn.user.isNotEmpty()) DigestAuthenticator(conn.user, conn.password) else null

        fun OkHttpClient.Builder.configure(): OkHttpClient.Builder {
            dns(StickyDns) // 粘性 DNS：抗移动网络对 DDNS 域名的间歇性解析失败
            auth?.let { authenticator(it) }
            if (conn.https && conn.trustSelfSigned) {
                // 只对这一条连接放行自签名证书；其它连接仍走系统默认校验
                val tm = InsecureTrustManager()
                runCatching {
                    val ctx = SSLContext.getInstance("TLS")
                    ctx.init(null, arrayOf<javax.net.ssl.TrustManager>(tm), SecureRandom())
                    sslSocketFactory(ctx.socketFactory, tm)
                    hostnameVerifier { _, _ -> true }
                }
            }
            return this
        }

        // CRUD（列目录 / 上传 / 下载 / 移动…）：长超时 + 自动重连
        val api = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .configure()
            .build()

        // Range 流读取（播放）专用：单次请求「硬超时」封顶，网络抖动交给上层在自己
        // 连接内退避续读，绝不让一次 read 占用几秒以上拖垮播放器回调。
        // retryOnConnectionFailure=false：避免一次抖动在底层静默重试数十秒。
        val stream = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .configure()
            .build()

        return api to stream
    }

    private companion object {
        /** 「host|port|https|trust|user|password」→（CRUD client, 播放流 client） */
        private val clientCache = ConcurrentHashMap<String, Pair<OkHttpClient, OkHttpClient>>()
    }

    private val baseSegments: List<String> = pathSegments(conn.share)

    private fun urlFor(path: String, dir: Boolean): HttpUrl {
        val builder = HttpUrl.Builder()
            .scheme(if (conn.https) "https" else "http")
            .host(conn.host.trim())
            .port(conn.port)
        baseSegments.forEach { builder.addPathSegment(it) }
        pathSegments(path).forEach { builder.addPathSegment(it) }
        if (dir) builder.addPathSegment("")
        return builder.build()
    }

    private fun newRequest(url: HttpUrl): Request.Builder {
        val b = Request.Builder().url(url)
        if (conn.user.isNotEmpty()) {
            b.header("Authorization", Credentials.basic(conn.user, conn.password, Charsets.UTF_8))
        }
        b.header("User-Agent", "RemoteFileManager/1.0")
        return b
    }

    override suspend fun list(path: String): List<RemoteEntry> = withContext(Dispatchers.IO) {
        val body = """<?xml version="1.0" encoding="utf-8"?>
            |<d:propfind xmlns:d="DAV:"><d:prop>
            |<d:resourcetype/><d:getcontentlength/><d:getlastmodified/><d:displayname/>
            |</d:prop></d:propfind>""".trimMargin()
        val req = newRequest(urlFor(path, true))
            .method("PROPFIND", body.toRequestBody("application/xml; charset=utf-8".toMediaTypeOrNull()))
            .header("Depth", "1")
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                if (resp.code == 401) throw IOException("WebDAV 认证失败，请检查用户名 / 密码")
                if (resp.code == 404) throw IOException("路径不存在：${conn.share}${path}")
                if (resp.code == 405) throw IOException("服务器不允许 PROPFIND，可能不是标准 WebDAV 服务")
                if (resp.code !in 200..299 && resp.code != 207) {
                    throw IOException("WebDAV 请求失败：HTTP ${resp.code}")
                }
                val stream = resp.body?.byteStream() ?: return@use emptyList<RemoteEntry>()
                sortEntries(parseMultiStatus(stream, path))
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
    }


    /**
     * v1.46「我的」页存储空间：一次 Depth:1 PROPFIND 同时拿根目录自身的
     * quota-used-bytes / quota-available-bytes（RFC 4331）和根目录文件夹数。
     * 服务端不提供 quota 时 used/available 为 null，UI 隐藏进度条、不造假。
     */
    override suspend fun storageInfo(): StorageInfo? = withContext(Dispatchers.IO) {
        val body = """<?xml version="1.0" encoding="utf-8"?>
            |<d:propfind xmlns:d="DAV:"><d:prop>
            |<d:resourcetype/><d:quota-used-bytes/><d:quota-available-bytes/>
            |</d:prop></d:propfind>""".trimMargin()
        val req = newRequest(urlFor("", true))
            .method("PROPFIND", body.toRequestBody("application/xml; charset=utf-8".toMediaTypeOrNull()))
            .header("Depth", "1")
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                if (resp.code !in 200..299 && resp.code != 207) return@use null
                val stream = resp.body?.byteStream() ?: return@use null
                parseStorageInfo(stream)
            }
        } catch (e: IOException) {
            null
        }
    }

    private fun parseStorageInfo(input: InputStream): StorageInfo {
        val parser = Xml.newPullParser()
        runCatching { parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true) }
        parser.setInput(input, null)
        var inResponse = false
        var href: String? = null
        var isDir = false
        var used: Long? = null
        var available: Long? = null
        var rootUsed: Long? = null
        var rootAvailable: Long? = null
        var folderCount = 0
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (localName(parser.name)) {
                    "response" -> {
                        inResponse = true; href = null; isDir = false
                        used = null; available = null
                    }
                    "href" -> if (inResponse) href = parser.nextText()
                    "collection" -> isDir = true
                    "quota-used-bytes" -> used = parser.nextText().trim().toLongOrNull()
                    "quota-available-bytes" -> available = parser.nextText().trim().toLongOrNull()
                }
            } else if (event == XmlPullParser.END_TAG &&
                localName(parser.name) == "response" && inResponse
            ) {
                inResponse = false
                val h = href
                if (!h.isNullOrBlank()) {
                    val p = normalizePath(hrefToPath(h))
                    if (p == "/" || p.isEmpty()) {
                        // 根目录自身：quota 在这里
                        if (used != null && used >= 0) rootUsed = used
                        if (available != null && available >= 0) rootAvailable = available
                    } else if (isDir) {
                        folderCount++
                    }
                }
            }
            event = parser.next()
        }
        val total = if (rootUsed != null && rootAvailable != null) rootUsed + rootAvailable else 0L
        return StorageInfo(
            usedBytes = if (total > 0) rootUsed else null,
            availableBytes = if (total > 0) rootAvailable else null,
            rootFolderCount = folderCount
        )
    }

    private fun parseMultiStatus(input: InputStream, currentPath: String): List<RemoteEntry> {
        val parser = Xml.newPullParser()
        // 必须开启命名空间处理：NAS 返回的是 <D:multistatus><D:response><D:href>，
        // 关闭后会拿到 "D:response" 这种带前缀的标签名，匹配不上 → 解析结果永远是空列表
        runCatching { parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true) }
        parser.setInput(input, null)

        val result = ArrayList<RemoteEntry>()
        val self = normalizePath(currentPath)
        var inResponse = false
        var href: String? = null
        var isDir = false
        var size = 0L
        var modified = 0L

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (localName(parser.name)) {
                    "response" -> {
                        inResponse = true; href = null; isDir = false; size = 0L; modified = 0L
                    }
                    "href" -> if (inResponse) href = parser.nextText()
                    "collection" -> isDir = true
                    "getcontentlength" -> size = parser.nextText().trim().toLongOrNull() ?: 0L
                    "getlastmodified" -> modified = parseHttpDate(parser.nextText().trim())
                }
            } else if (event == XmlPullParser.END_TAG &&
                localName(parser.name) == "response" && inResponse
            ) {
                inResponse = false
                val h = href
                if (!h.isNullOrBlank()) {
                    val p = normalizePath(hrefToPath(h))
                    if (p != self && p != "/") {
                        val name = p.substringAfterLast('/')
                        if (name.isNotEmpty()) {
                            result.add(
                                RemoteEntry(
                                    name = name,
                                    path = p,
                                    isDir = isDir,
                                    size = size,
                                    modified = modified
                                )
                            )
                        }
                    }
                }
            }
            event = parser.next()
        }
        return result.distinctBy { it.path }
    }

    /** 取本地名，兼容命名空间处理开关两种情况（"D:href" / "href"） */
    private fun localName(raw: String): String {
        val i = raw.indexOf(':')
        return (if (i >= 0) raw.substring(i + 1) else raw).lowercase(Locale.ROOT)
    }

    private fun hrefToPath(href: String): String {
        var p = href
        if (p.startsWith("http://", true) || p.startsWith("https://", true)) {
            p = runCatching { java.net.URI(p).rawPath ?: "/" }.getOrDefault("/")
        }
        p = percentDecode(p)
        val base = "/" + baseSegments.joinToString("/")
        if (base != "/" && p.startsWith(base)) p = p.substring(base.length)
        if (!p.startsWith("/")) p = "/$p"
        return p
    }

    /** 只解 %XX，不把 '+' 当空格（DAV 的 href 用 %20 表示空格，'+' 是文件名的合法字符） */
    private fun percentDecode(s: String): String {
        if (!s.contains('%')) return s
        val bytes = java.io.ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (v != null) {
                    bytes.write(v); i += 3; continue
                }
            }
            bytes.write(c.toString().toByteArray(Charsets.UTF_8)); i++
        }
        return runCatching { String(bytes.toByteArray(), Charsets.UTF_8) }.getOrDefault(s)
    }

    private fun normalizePath(p: String): String {
        val t = p.trim().trimEnd('/')
        return if (t.isEmpty()) "/" else t
    }

    override suspend fun download(path: String, out: OutputStream): Unit = withContext(Dispatchers.IO) {
        val req = newRequest(urlFor(path, false)).get().build()
        try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("下载失败：HTTP ${resp.code}")
                resp.body?.byteStream()?.use { it.copyTo(out, DEFAULT_BUFFER_SIZE * 4) }
                    ?: throw IOException("下载失败：响应为空")
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
    }

    /**
     * 断点续传：从 from 偏移拉到文件尾，数据由上层追加写到已存在的半成品文件。
     * 若服务端忽略 Range（返回 200）或返回的起点不等于 from，抛异常让上层清掉半成品从头重下，
     * 绝不把整份数据追加到 from 后面（那会得到一个损坏的超长文件）。
     */
    override suspend fun downloadRange(path: String, out: OutputStream, from: Long): Unit = withContext(Dispatchers.IO) {
        val req = newRequest(urlFor(path, false))
            .header("Range", "bytes=$from-")
            .get().build()
        try {
            client.newCall(req).execute().use { resp ->
                if (resp.code == 200) {
                    throw IOException("服务端忽略 Range，无法续传")
                }
                if (resp.code != 206) throw IOException("续传失败：HTTP ${resp.code}")
                // Content-Range: bytes <start>-<end>/<total>，校验 start 是否等于 from
                val cr = resp.header("Content-Range")
                val start = cr?.substringAfter("bytes ", "")
                    ?.substringBefore("-", "")
                    ?.trim()?.toLongOrNull()
                if (start == null || start != from) {
                    throw IOException("续传起点不符：期望 $from，实际 $start")
                }
                resp.body?.byteStream()?.use { it.copyTo(out, DEFAULT_BUFFER_SIZE * 4) }
                    ?: throw IOException("续传响应为空")
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
    }

    override fun openRandom(path: String, sizeHint: Long): RandomAccessSource {
        val url = urlFor(path, false)
        val len = if (sizeHint > 0) sizeHint else probeLength(url)
        // v1.21：改用「无状态直通」源。每次 read 发一个独立、有硬超时的 Range，
        // 无 cache / 无后台预取线程 / 无共享可变状态 → 播放器并发开多个连接
        // （从头读 + 探测尾部 moov + 拖动 seek）也互不干扰，从根上消除卡断。
        return WebDavPlainSource(stream, newRequest(url), len) { e -> wrap(e) }
    }

    /** 用 Range: bytes=0-0 探测总长度（多数服务端返回 206 + Content-Range: bytes 0-0/大小） */
    private fun probeLength(url: HttpUrl): Long = try {
        val req = newRequest(url).header("Range", "bytes=0-0").get().build()
        client.newCall(req).execute().use { resp ->
            resp.header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull()
                ?: resp.body?.contentLength()?.takeIf { it > 0 }
                ?: 0L
        }
    } catch (e: IOException) {
        0L
    }

    override suspend fun uploadFile(local: File, destPath: String): Unit = withContext(Dispatchers.IO) {
        val mime = guessMime(local.name).toMediaTypeOrNull()
        val req = newRequest(urlFor(destPath, false))
            .put(local.asRequestBody(mime))
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("上传失败：HTTP ${resp.code}")
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
    }

    /**
     * 流式直传：边读 content:// 边写 socket，不再「先复制到 cacheDir/upload 再 PUT」。
     * size < 0 时用 chunked（Transfer-Encoding: chunked），飞牛/群晖的 WebDAV 都支持。
     */
    override suspend fun uploadStream(
        input: InputStream,
        size: Long,
        destPath: String,
        mime: String
    ): Unit = withContext(Dispatchers.IO) {
        val type = (mime.ifBlank { guessMime(destPath) }).toMediaTypeOrNull()
        val body = StreamingRequestBody(input, size, type)
        val req = newRequest(urlFor(destPath, false)).put(body).build()
        try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("上传失败：HTTP ${resp.code}")
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
    }

    override suspend fun mkdir(path: String): Unit = withContext(Dispatchers.IO) {
        val req = newRequest(urlFor(path, true))
            .method("MKCOL", ByteArray(0).toRequestBody(null))
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                if (resp.code != 201 && resp.code != 405) throw IOException("新建文件夹失败：HTTP ${resp.code}")
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
    }

    override suspend fun delete(path: String, isDir: Boolean): Unit = withContext(Dispatchers.IO) {
        val req = newRequest(urlFor(path, isDir)).delete().build()
        try {
            client.newCall(req).execute().use { resp ->
                if (resp.code !in 200..299 && resp.code != 404) throw IOException("删除失败：HTTP ${resp.code}")
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
    }

    override suspend fun rename(path: String, newName: String): String = withContext(Dispatchers.IO) {
        val target = childPath(parentPath(path), newName)
        val destUrl = urlFor(target, false).toString()
        val req = newRequest(urlFor(path, false))
            .method("MOVE", ByteArray(0).toRequestBody(null))
            .header("Destination", destUrl)
            .header("Overwrite", "F")
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                if (resp.code !in 200..299) throw IOException("重命名失败：HTTP ${resp.code}")
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
        target
    }

    override suspend fun copy(src: String, destPath: String, isDir: Boolean): Unit =
        withContext(Dispatchers.IO) {
            val req = newRequest(urlFor(src, isDir))
                .method("COPY", ByteArray(0).toRequestBody(null))
                .header("Destination", urlFor(destPath, isDir).toString())
                .header("Overwrite", "F")
                .header("Depth", "infinity")
                .build()
            try {
                client.newCall(req).execute().use { resp ->
                    when (resp.code) {
                        412 -> throw IOException("目标位置已有同名文件或文件夹")
                        409 -> throw IOException("目标文件夹不存在")
                    }
                    if (resp.code !in 200..299) throw IOException("复制失败：HTTP ${resp.code}")
                }
            } catch (e: IOException) {
                throw wrap(e)
            }
        }

    override suspend fun move(src: String, destPath: String, isDir: Boolean): Unit =
        withContext(Dispatchers.IO) {
            val req = newRequest(urlFor(src, isDir))
                .method("MOVE", ByteArray(0).toRequestBody(null))
                .header("Destination", urlFor(destPath, isDir).toString())
                .header("Overwrite", "F")
                .build()
            try {
                client.newCall(req).execute().use { resp ->
                    when (resp.code) {
                        412 -> throw IOException("目标位置已有同名文件或文件夹")
                        409 -> throw IOException("目标文件夹不存在")
                    }
                    if (resp.code !in 200..299) throw IOException("移动失败：HTTP ${resp.code}")
                }
            } catch (e: IOException) {
                throw wrap(e)
            }
        }

    private fun wrap(e: IOException): IOException {
        val m = e.message ?: ""
        val msg = when {
            e is java.net.UnknownHostException -> "找不到主机 ${conn.host}，请确认 IP / IPv6 可用、网络通畅"
            e is java.net.ConnectException -> "连不上 ${conn.host}:${conn.port}，请确认 WebDAV 服务已开启"
            e is java.net.SocketTimeoutException -> "连接超时，请检查网络"
            e is javax.net.ssl.SSLException || m.contains("SSL", true) || m.contains("certificate", true) ->
                "HTTPS 证书校验失败：若 NAS 用的是自签名证书，请在连接设置里打开「信任自签名证书」，或改用可信证书"
            else -> m
        }
        return IOException(msg, e)
    }

    private fun parseHttpDate(s: String): Long {
        if (s.isEmpty()) return 0L
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss 'GMT'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'"
        )
        for (p in patterns) {
            val v = runCatching {
                SimpleDateFormat(p, Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("GMT") }.parse(s)?.time
            }.getOrNull()
            if (v != null) return v
        }
        return 0L
    }

    private fun guessMime(name: String): String =
        android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase(Locale.ROOT))
            ?: "application/octet-stream"
}

/**
 * 只信任「自签名」的 TrustManager：不校验链，但也不静默通过——
 * 只在连接被显式勾选「信任自签名证书」时才装进对应的 client。
 */
private class InsecureTrustManager : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/**
 * 把 InputStream 直接当请求体：contentLength 已知就带长度，未知返回 -1 让 OkHttp 走 chunked。
 * 不落盘、不复制，边读边发。
 */
private class StreamingRequestBody(
    private val source: InputStream,
    private val length: Long,
    private val contentType: okhttp3.MediaType?
) : RequestBody() {

    override fun contentType(): okhttp3.MediaType? = contentType

    override fun contentLength(): Long = if (length >= 0) length else -1L

    /**
     * 流只能读一次：标记 one-shot，OkHttp 就不会为了重试/重定向把同一个流再写一遍
     * （那会发出残缺或空的内容）。
     */
    override fun isOneShot(): Boolean = true

    override fun writeTo(sink: BufferedSink) {
        val buf = ByteArray(DEFAULT_BUFFER_SIZE * 8)
        while (true) {
            val n = source.read(buf)
            if (n <= 0) break
            sink.write(buf, 0, n)
        }
        sink.flush()
    }
}

/**
 * Digest 认证（RFC 7616）。
 *
 * 现状：Basic 是 newRequest 里「先手」直接带上，绝大多数 NAS 一次就过；
 * 少数只允许 Digest 的服务端会先回 401 + WWW-Authenticate: Digest …，
 * 这里收到 401 后按挑战算一个 Digest 头重发一次。
 * 因为 Basic 已经在请求头上，服务器要求 Basic 时不会再走到这里，
 * 两条认证路径互不冲突。
 */
private class DigestAuthenticator(
    private val user: String,
    private val password: String
) : Authenticator {

    /** nonce → 已用的 nc，Digest 要求 nc 单调递增 */
    private val counts = ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()

    override fun authenticate(route: Route?, response: Response): Request? {
        // 已经用 Digest 试过一次还 401，就不要再循环（否则 OkHttp 会反复重试）
        val prev = response.request.header("Authorization").orEmpty()
        if (prev.startsWith("Digest", ignoreCase = true)) return null
        // 已经发过 Basic 还 401，说明服务端要的就是 Digest（或者干脆密码错）
        if (responseCount(response) >= 3) return null

        val ch = response.challenges().firstOrNull {
            it.scheme.equals("Digest", ignoreCase = true)
        } ?: return null

        val p = ch.authParams
        val realm = ch.realm ?: p["realm"] ?: return null
        val nonce = p["nonce"] ?: return null
        val opaque = p["opaque"]
        val algorithm = (p["algorithm"] ?: "MD5").uppercase(Locale.ROOT)
        val qopRaw = p["qop"]
        val qop = qopRaw?.split(',')?.map { it.trim().lowercase(Locale.ROOT) }
            ?.firstOrNull { it == "auth" }
            ?: qopRaw?.split(',')?.map { it.trim().lowercase(Locale.ROOT) }?.firstOrNull()

        val req = response.request
        val uri = buildString {
            append(req.url.encodedPath)
            req.url.encodedQuery?.let { append('?').append(it) }
        }
        val method = req.method

        val nc = counts.getOrPut(nonce) { java.util.concurrent.atomic.AtomicInteger(0) }.incrementAndGet()
        val ncHex = String.format(Locale.ROOT, "%08x", nc)
        val cnonce = randomCnonce()

        val ha1Base = md5Or(algorithm, "$user:$realm:$password")
        val ha1 = if (algorithm.endsWith("-SESS")) {
            md5Or(algorithm, "$ha1Base:$nonce:$cnonce")
        } else {
            ha1Base
        }
        val ha2 = md5Or(algorithm, "$method:$uri")

        val response = if (qop == null) {
            md5Or(algorithm, "$ha1:$nonce:$ha2")
        } else {
            md5Or(algorithm, "$ha1:$nonce:$ncHex:$cnonce:$qop:$ha2")
        }

        val header = buildString {
            append("Digest ")
            append("username=\"").append(user).append("\", ")
            append("realm=\"").append(realm).append("\", ")
            append("nonce=\"").append(nonce).append("\", ")
            append("uri=\"").append(uri).append("\", ")
            append("algorithm=").append(algorithm).append(", ")
            if (qop != null) {
                append("qop=").append(qop).append(", ")
                append("nc=").append(ncHex).append(", ")
                append("cnonce=\"").append(cnonce).append("\", ")
            }
            opaque?.let { append("opaque=\"").append(it).append("\", ") }
            append("response=\"").append(response).append("\"")
        }

        return req.newBuilder().header("Authorization", header).build()
    }

    /** MD5 / SHA-256（含 -sess 变体都按前缀取哈希算法） */
    private fun md5Or(algorithm: String, s: String): String {
        val name = when {
            algorithm.startsWith("SHA-256") -> "SHA-256"
            algorithm.startsWith("SHA-512-256") -> "SHA-512/256"
            else -> "MD5"
        }
        val md = MessageDigest.getInstance(name)
        val bytes = md.digest(s.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append(String.format(Locale.ROOT, "%02x", b))
        return sb.toString()
    }

    private fun randomCnonce(): String {
        val r = SecureRandom()
        val b = ByteArray(8)
        r.nextBytes(b)
        val sb = StringBuilder(b.size * 2)
        for (x in b) sb.append(String.format(Locale.ROOT, "%02x", x))
        return sb.toString()
    }

    private fun responseCount(r: Response): Int {
        var n = 0
        var cur: Response? = r
        while (cur != null && n < 10) {
            n++
            cur = cur.priorResponse
        }
        return n
    }
}
