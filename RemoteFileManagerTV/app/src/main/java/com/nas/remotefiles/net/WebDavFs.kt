package com.nas.remotefiles.net

import android.util.Xml
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.RemoteEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * WebDAV 实现（PROPFIND / GET / PUT / MKCOL / DELETE / MOVE），Basic 认证。
 * 适合群晖(5005/5006)、威联通、TrueNAS、Nextcloud、群晖 WebDAV Server 等。
 */
class WebDavFs(private val conn: Connection) : RemoteFs {

    private companion object {
        /** v1.2.0：OkHttp 3.x 用 MediaType.get(...) 静态方法，不再是 4.x 的 toMediaTypeOrNull() 扩展 */
        val XML_MEDIA_TYPE: MediaType? = MediaType.parse("application/xml; charset=utf-8")
        /** MKCOL / MOVE / COPY 这些方法没有请求体，但 OkHttp 要求非 null 的 RequestBody */
        val EMPTY_BODY: RequestBody = RequestBody.create(null as MediaType?, ByteArray(0))
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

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
            .method("PROPFIND", RequestBody.create(XML_MEDIA_TYPE, body))
            .header("Depth", "1")
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                if (resp.code() == 401) throw IOException("WebDAV 认证失败，请检查用户名 / 密码")
                if (resp.code() == 404) throw IOException("路径不存在：${conn.share}${path}")
                if (resp.code() == 405) throw IOException("服务器不允许 PROPFIND，可能不是标准 WebDAV 服务")
                if (resp.code() !in 200..299 && resp.code() != 207) {
                    throw IOException("WebDAV 请求失败：HTTP ${resp.code()}")
                }
                val stream = resp.body()?.byteStream() ?: return@use emptyList<RemoteEntry>()
                sortEntries(parseMultiStatus(stream, path))
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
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
                if (!resp.isSuccessful) throw IOException("下载失败：HTTP ${resp.code()}")
                resp.body()?.byteStream()?.use { it.copyTo(out, DEFAULT_BUFFER_SIZE * 4) }
                    ?: throw IOException("下载失败：响应为空")
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
    }

    override fun openRandom(path: String, sizeHint: Long): RandomAccessSource {
        val url = urlFor(path, false)
        val len = if (sizeHint > 0) sizeHint else probeLength(url)
        return WebDavRandomSource(client, newRequest(url), len) { e -> wrap(e) }
    }

    /** 用 Range: bytes=0-0 探测总长度（多数服务端返回 206 + Content-Range: bytes 0-0/大小） */
    private fun probeLength(url: HttpUrl): Long = try {
        val req = newRequest(url).header("Range", "bytes=0-0").get().build()
        client.newCall(req).execute().use { resp ->
            resp.header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull()
                ?: resp.body()?.contentLength()?.takeIf { it > 0 }
                ?: 0L
        }
    } catch (e: IOException) {
        0L
    }

    override suspend fun uploadFile(local: File, destPath: String): Unit = withContext(Dispatchers.IO) {
        val mime = MediaType.parse(guessMime(local.name))
        val req = newRequest(urlFor(destPath, false))
            .put(RequestBody.create(mime, local))
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("上传失败：HTTP ${resp.code()}")
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
    }

    override suspend fun mkdir(path: String): Unit = withContext(Dispatchers.IO) {
        val req = newRequest(urlFor(path, true))
            .method("MKCOL", EMPTY_BODY)
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                if (resp.code() != 201 && resp.code() != 405) throw IOException("新建文件夹失败：HTTP ${resp.code()}")
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
    }

    override suspend fun delete(path: String, isDir: Boolean): Unit = withContext(Dispatchers.IO) {
        val req = newRequest(urlFor(path, isDir)).delete().build()
        try {
            client.newCall(req).execute().use { resp ->
                if (resp.code() !in 200..299 && resp.code() != 404) throw IOException("删除失败：HTTP ${resp.code()}")
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
    }

    override suspend fun rename(path: String, newName: String): String = withContext(Dispatchers.IO) {
        val target = childPath(parentPath(path), newName)
        val destUrl = urlFor(target, false).toString()
        val req = newRequest(urlFor(path, false))
            .method("MOVE", EMPTY_BODY)
            .header("Destination", destUrl)
            .header("Overwrite", "F")
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                if (resp.code() !in 200..299) throw IOException("重命名失败：HTTP ${resp.code()}")
            }
        } catch (e: IOException) {
            throw wrap(e)
        }
        target
    }

    override suspend fun copy(src: String, destPath: String, isDir: Boolean): Unit =
        withContext(Dispatchers.IO) {
            val req = newRequest(urlFor(src, isDir))
                .method("COPY", EMPTY_BODY)
                .header("Destination", urlFor(destPath, isDir).toString())
                .header("Overwrite", "F")
                .header("Depth", "infinity")
                .build()
            try {
                client.newCall(req).execute().use { resp ->
                    when (resp.code()) {
                        412 -> throw IOException("目标位置已有同名文件或文件夹")
                        409 -> throw IOException("目标文件夹不存在")
                    }
                    if (resp.code() !in 200..299) throw IOException("复制失败：HTTP ${resp.code()}")
                }
            } catch (e: IOException) {
                throw wrap(e)
            }
        }

    override suspend fun move(src: String, destPath: String, isDir: Boolean): Unit =
        withContext(Dispatchers.IO) {
            val req = newRequest(urlFor(src, isDir))
                .method("MOVE", EMPTY_BODY)
                .header("Destination", urlFor(destPath, isDir).toString())
                .header("Overwrite", "F")
                .build()
            try {
                client.newCall(req).execute().use { resp ->
                    when (resp.code()) {
                        412 -> throw IOException("目标位置已有同名文件或文件夹")
                        409 -> throw IOException("目标文件夹不存在")
                    }
                    if (resp.code() !in 200..299) throw IOException("移动失败：HTTP ${resp.code()}")
                }
            } catch (e: IOException) {
                throw wrap(e)
            }
        }

    private fun wrap(e: IOException): IOException {
        val m = e.message ?: ""
        val msg = when {
            e is java.net.UnknownHostException -> "找不到主机 ${conn.host}，请确认 IP 或 Tailscale 已连接"
            e is java.net.ConnectException -> "连不上 ${conn.host}:${conn.port}，请确认 WebDAV 服务已开启"
            e is java.net.SocketTimeoutException -> "连接超时，请检查网络"
            e is javax.net.ssl.SSLException || m.contains("SSL", true) || m.contains("certificate", true) ->
                "HTTPS 证书校验失败：可在连接设置里关闭 HTTPS，或改用可信证书"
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
