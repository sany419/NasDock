package com.nas.remotefiles.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.ClipData
import androidx.core.content.FileProvider
import com.nas.remotefiles.DownloadManager
import com.nas.remotefiles.DownloadState
import com.nas.remotefiles.DownloadTask
import com.nas.remotefiles.PlaybackKeepAlive
import com.nas.remotefiles.UploadManager
import com.nas.remotefiles.data.SortMode
import com.nas.remotefiles.data.ViewMode
import com.nas.remotefiles.provider.StreamProvider
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.RemoteEntry
import com.nas.remotefiles.net.RemoteFs
import com.nas.remotefiles.net.RemoteFsFactory
import com.nas.remotefiles.net.childPath
import com.nas.remotefiles.net.parentPath
import com.nas.remotefiles.net.LocalProxyServer
import com.nas.remotefiles.util.formatTime
import com.nas.remotefiles.util.friendlyError
import com.nas.remotefiles.util.humanSize
import com.nas.remotefiles.util.isPlayableName
import com.nas.remotefiles.util.mimeOf
import com.nas.remotefiles.util.queryDisplayName
import com.nas.remotefiles.util.querySize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(
    conn: Connection,
    updateTrigger: Int = 0,
    onExitApp: () -> Unit,
    onManageConnections: () -> Unit,
    onEditConnection: () -> Unit,
    onOpenTransfers: () -> Unit = {},
    onOpenPlayer: (List<RemoteEntry>, RemoteEntry) -> Unit = { _, _ -> }
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val prefs = remember(context) { com.nas.remotefiles.data.AppPrefs(context) }

    var viewMode by remember { mutableStateOf(prefs.viewMode()) }
    var menuOpen by remember { mutableStateOf(false) }
    var aboutOpen by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    val currentVersion = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "0"
    }

    // v1.43：记住每个连接上次所在的目录。
    // 原来是 rememberSaveable(conn.id)，但进内置播放器时整个 BrowseScreen 被
    // Screen.Player 替换、离开组合树，saveable 随之丢弃 —— 返回时 path 回到 ""
    // 也就是根目录。现在改成「组合内 state + 持久化到 SharedPreferences」双保险：
    // rememberSaveable 负责同一个浏览页内的状态，AppPrefs 负责离开组合树（进播放页）
    // 与杀进程重启后的恢复。
    var path by rememberSaveable(conn.id) {
        mutableStateOf(prefs.lastBrowsePath(conn.id))
    }
    // 每次路径变化都落盘（防抖交给 SharedPreferences 的 apply，量极小）
    LaunchedEffect(conn.id, path) {
        prefs.setLastBrowsePath(conn.id, path)
    }
    var entries by remember { mutableStateOf<List<RemoteEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }

    var selected by remember { mutableStateOf<RemoteEntry?>(null) }
    // 复制 / 移动：先记住要传的条目，用户导航到目标文件夹后点「粘贴在此」
    var clipOp by remember { mutableStateOf<ClipOp?>(null) }
    var renaming by remember { mutableStateOf<RemoteEntry?>(null) }
    var deleting by remember { mutableStateOf<RemoteEntry?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableStateOf(0) }

    // v1.26 下载管理：从右上角 ⋮ 打开独立弹页。任务进度只在弹页内部订阅，
    // BrowseScreen 本身不 collect —— 否则每 180ms 的进度刷新会重组整个文件列表。
    // v1.45：当前目录搜索 + 排序（偏好持久化）
    var searchQuery by remember { mutableStateOf("") }
    var sortMode by remember { mutableStateOf(prefs.sortMode()) }
    var sortAsc by remember { mutableStateOf(prefs.sortAsc()) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    // v1.47 快捷分类改按文件类型过滤：递归收集匹配扩展名的文件
    var categoryLabel by remember { mutableStateOf<String?>(null) }
    var categoryEntries by remember { mutableStateOf<List<RemoteEntry>>(emptyList()) }
    var categoryScanning by remember { mutableStateOf(false) }
    var categoryScannedDirs by remember { mutableStateOf(0) }
    var categoryJob by remember { mutableStateOf<Job?>(null) }
    // v1.51 分类缓存：上次完整扫描的时间（0=无缓存），状态条据此显示「缓存/已更新」
    var categoryCacheAt by remember { mutableStateOf(0L) }
    val categoryCache = remember(context) { com.nas.remotefiles.data.CategoryCache(context) }

    // 双击打开文件夹：记录上一次点击的文件夹路径与时间，用于判定双击
    var dirClickPath by remember { mutableStateOf<String?>(null) }
    var dirClickTime by remember { mutableStateOf(0L) }

    val fs: RemoteFs = remember(conn) { RemoteFsFactory.create(conn) }
    DisposableEffect(conn) {
        onDispose { runCatching { fs.close() } }
    }

    fun toast(msg: String) {
        scope.launch { snackbar.showSnackbar(msg) }
    }

    /** v1.34：音视频才走内置播放器 */
    fun isPlayable(e: RemoteEntry): Boolean = !e.isDir && isPlayableName(e.name)


    /**
     * v1.47 快捷分类：从根目录递归收集某类型文件（限深度/目录数/结果数，可取消）。
     * v1.51 加缓存记忆：先秒显上次完整扫描结果，后台重扫对比，
     * 有增删变化才更新列表并提示；无变化只更新扫描时间。
     * forceRefresh=true 为状态条手动刷新（仍保留当前列表边看边刷）。
     */
    fun openCategory(label: String, forceRefresh: Boolean = false) {
        val exts = when (label) {
            "视频" -> setOf("mp4","mkv","avi","mov","wmv","flv","ts","m4v","webm","mpg","mpeg","rmvb","3gp")
            "照片" -> setOf("jpg","jpeg","png","gif","webp","bmp","heic","heif","svg","tiff")
            "音乐" -> setOf("mp3","flac","wav","aac","m4a","ogg","ape","wma","opus")
            else -> setOf("pdf","txt","md","doc","docx","xls","xlsx","ppt","pptx","epub","mobi","azw3","rtf","csv")
        }
        categoryJob?.cancel()
        // 先显缓存（手动刷新且已在看同一类别时保留当前列表，不闪空）
        val cached = if (forceRefresh && categoryLabel == label) null
            else categoryCache.load(conn, label)
        val shownBefore: List<RemoteEntry> = when {
            cached != null -> cached.entries
            forceRefresh && categoryLabel == label -> categoryEntries
            else -> emptyList()
        }
        categoryLabel = label
        categoryEntries = shownBefore
        categoryCacheAt = cached?.scannedAt ?: if (forceRefresh) categoryCacheAt else 0L
        categoryScannedDirs = 0
        categoryScanning = true
        val hadCache = shownBefore.isNotEmpty() || cached != null
        categoryJob = scope.launch {
            val found = ArrayList<RemoteEntry>()
            var completed = false
            try {
                withContext(Dispatchers.IO) {
                    // BFS：先扫浅层，常见媒体目录更快出结果
                    val queue = ArrayDeque<Pair<String, Int>>()
                    queue.add("" to 0)
                    var dirs = 0
                    while (queue.isNotEmpty() && isActive && dirs < 400 && found.size < 800) {
                        val (dir, depth) = queue.removeFirst()
                        val items = runCatching { fs.list(dir) }.getOrNull() ?: continue
                        dirs++
                        if (dirs % 10 == 0) {
                            val d = dirs
                            withContext(Dispatchers.Main) { categoryScannedDirs = d }
                        }
                        for (e in items) {
                            if (e.isDir) {
                                if (depth < 5 && !e.name.startsWith(".")) queue.add(e.path to depth + 1)
                            } else if (e.name.substringAfterLast('.', "").lowercase() in exts) {
                                found += e
                                if (found.size >= 800) break
                            }
                        }
                        // 无缓存时边扫边展示，用户不用等全部扫完；
                        // 有缓存时保留缓存列表，等扫完对比有变化再整体更新，避免列表跳动。
                        if (!hadCache && found.isNotEmpty()) {
                            val snapshot = ArrayList(found)
                            withContext(Dispatchers.Main) {
                                if (categoryLabel == label) categoryEntries = snapshot
                            }
                        }
                    }
                    completed = isActive
                    withContext(Dispatchers.Main) { categoryScannedDirs = dirs }
                }
            } finally {
                if (categoryLabel == label) {
                    categoryScanning = false
                    if (completed) {
                        val now = System.currentTimeMillis()
                        // 对比新旧（路径+大小+修改时间），算增删
                        fun key(e: RemoteEntry) = "${e.path}|${e.size}|${e.modified}"
                        val oldKeys = shownBefore.map { key(it) }.toSet()
                        val newKeys = found.map { key(it) }.toSet()
                        val added = (newKeys - oldKeys).size
                        val removed = (oldKeys - newKeys).size
                        categoryEntries = found
                        categoryCacheAt = now
                        scope.launch(Dispatchers.IO) {
                            categoryCache.save(conn, label, found, now)
                        }
                        if (hadCache && (added > 0 || removed > 0)) {
                            toast("全部$label 已更新：新增 $added 个，移除 $removed 个")
                        }
                    } else if (!hadCache) {
                        // 取消且无缓存：保留已扫到的部分结果
                        categoryEntries = found
                    }
                    // 取消且有缓存：继续显示缓存，不动列表
                }
            }
        }
    }

    fun closeCategory() {
        categoryJob?.cancel()
        categoryJob = null
        categoryLabel = null
        categoryEntries = emptyList()
        categoryScanning = false
        categoryCacheAt = 0L
    }

    // v1.51 切换连接时退出分类视图，缓存按连接指纹隔离不会串
    LaunchedEffect(conn.id) { closeCategory() }

    LaunchedEffect(conn, path, reloadKey) {
        loading = true
        errorMsg = null
        try {
            entries = withContext(Dispatchers.IO) { fs.list(path) }
        } catch (e: Throwable) {
            // v1.43：恢复上次目录时，那个文件夹可能已经在 NAS 上被删了/改名了。
            // 这种情况不要卡在报错页，直接退回根目录（只退一次，避免来回弹）。
            val msg = friendlyError(e)
            if (path.isNotEmpty() && (msg.contains("不存在") || msg.contains("404"))) {
                path = ""
                return@LaunchedEffect
            }
            entries = emptyList()
            errorMsg = msg
        } finally {
            loading = false
        }
    }

    // 搜索过滤 + 排序后的展示列表（文件夹始终优先）
    val displayed = remember(entries, categoryLabel, categoryEntries, searchQuery, sortMode, sortAsc) {
        val base = if (categoryLabel != null) categoryEntries else entries
        val filtered = if (searchQuery.isBlank()) base
        else base.filter { it.name.contains(searchQuery.trim(), ignoreCase = true) }
        val collator = java.text.Collator.getInstance(java.util.Locale.CHINA)
        val cmp = when (sortMode) {
            SortMode.NAME -> Comparator<RemoteEntry> { a, b -> collator.compare(a.name, b.name) }
            SortMode.TIME -> compareBy<RemoteEntry> { it.modified }
            SortMode.SIZE -> compareBy<RemoteEntry> { it.size }
        }
        val sorted = filtered.sortedWith(
            compareByDescending<RemoteEntry> { it.isDir }.then(cmp)
        )
        if (sortAsc) sorted else {
            // 降序只反转组内顺序，文件夹仍在前
            sorted.filter { it.isDir }.reversed() + sorted.filter { !it.isDir }.reversed()
        }
    }

    LaunchedEffect(path) { searchQuery = "" }

    // 返回键：在子目录里返回上一级；根目录则交给上层做「再按一次退出」
    BackHandler {
        if (categoryLabel != null) closeCategory()
        else if (path.isNotEmpty()) path = parentPath(path) else onExitApp()
    }

    /** v1.26：交给进程级 DownloadManager（进度 + 暂停续传 + 两种删除），从 ⋮「下载管理」查看 */
    fun downloadEntry(e: RemoteEntry) {
        try {
            DownloadManager.enqueue(context, conn, e)
            toast("已开始下载 ${e.name}，可在「传输」页查看进度")
        } catch (ex: Throwable) {
            toast("无法开始下载：" + friendlyError(ex))
        }
    }

    /** 老办法：整份下载到缓存再交给系统（不支持流式的格式 / 老系统用它兜底） */
    fun openByDownload(e: RemoteEntry, mime: String = mimeOf(e.name)) {
        scope.launch {
            busy = "正在下载 ${e.name}"
            try {
                val dir = File(context.cacheDir, "preview").apply { mkdirs() }
                val f = File(dir, e.name)
                withContext(Dispatchers.IO) {
                    f.outputStream().use { out -> fs.download(e.path, out) }
                }
                val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", f)
                val intent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                try {
                    context.startActivity(intent)
                } catch (noDefault: ActivityNotFoundException) {
                    context.startActivity(Intent.createChooser(intent, "选择打开方式"))
                }
            } catch (ex: ActivityNotFoundException) {
                toast("手机上没有能打开该类型的应用，可以先「下载到手机」")
            } catch (ex: Throwable) {
                toast("打开失败：" + friendlyError(ex))
            } finally {
                busy = null
            }
        }
    }

    /**
     * 打开文件：
     * v1.20 起改用「本机 HTTP 代理」（电视端已验证、能稳定播完整电影的架构）。
     * 把 NAS 文件挂成 http://127.0.0.1:<port>/f/<key>/<文件名>，交给外部播放器用
     * 标准 HTTP Range 播放 / 拖动。彻底绕开 content:// ProxyFileDescriptor 那套
     * 「外部播放器并发乱序开几十个 fd」引发的 use-after-close / OkHttpClient 实例泄漏
     * （局域网内 failed to connect 6s）等越修越坏的问题。
     *
     * ★ conn 原样透传：用户选中的 IPv6 字面量 / DDNS 域名 / 局域网 IP 全部照常，
     *   换成 HTTP 只是「怎么把数据交给播放器」，不碰「怎么连 NAS」—— IPv6 连接完全保留。
     * APK 等需要本地文件的类型仍走「下载到手机再打开」。
     */
    fun openEntry(e: RemoteEntry) {
        val mime = mimeOf(e.name)
        val needLocalFile = e.name.endsWith(".apk", true)
        if (!needLocalFile) {
            // ★ v1.22 防冻结（真机日志锁定的卡断根因）：播放器一打开，本 App 就退到
            //   后台变成「供数方」。ColorOS HANS 会在后台 ~50s 后把整个进程冻结 33s，
            //   rfs-stream / rfs-http-conn 供数线程全停 → 播放器 buffer 归零 → 卡断。
            //   这里（用户点击、App 在前台，启动前台服务完全合法）拉起保活服务 +
            //   活跃 MediaSession，把进程 importance 钉在 foreground，HANS 冻不了。
            //   APK 等本地文件不需要后台供数，走下面的下载路径，不启动保活。
            PlaybackKeepAlive.start(context)
            // key 含连接 + 路径 + 大小：同一文件反复打开复用同一个长连接 source，
            // 文件被覆盖（size 变）则换新 source，避免读到旧缓存。
            val key = Integer.toHexString((conn.id + "|" + e.path + "|" + e.size).hashCode())
            val url = LocalProxyServer.register(
                key,
                e.name,
                LocalProxyServer.Entry(e.size, mime) {
                    LocalProxyServer.sourceFor(conn, e.path, e.size)
                }
            )
            // content:// 流式 fd（v1.23 主入口）：网易爆米花只声明 content/file scheme、
            // 不认 http（真机 resolve-activity 实证），所以主入口必须用 content 才能让它
            // 出现在列表里。系统播放器既认 http 也认 content，走 content 照样能播。
            // 底层 source 是 v1.21 无状态直读、v1.22 前台服务保活，content 路径同样不卡。
            val contentUri = StreamProvider.uriFor(context, conn, e)
            val contentView = Intent(Intent.ACTION_VIEW)
                .setDataAndType(contentUri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .addCategory(Intent.CATEGORY_OPENABLE)   // 爆米花 intent-filter 要求 OPENABLE

            // http://127.0.0.1 的本机代理作为「附加」入口：给只认 http、不认 content 的
            // 播放器（部分盒子/电视播放器）。http Uri 无需读权限，放 initial intents 安全；
            // 反过来把 content 放 initial 会丢 Uri 授权（ColorOS ResolverActivity 不给
            // initial intent 里的 content Uri 授权，且实测直接不把爆米花列出来）。
            val httpView = Intent(Intent.ACTION_VIEW)
                .setDataAndType(android.net.Uri.parse(url), mime)

            try {
                // 主 intent 用 content：ResolverActivity 会把它的读权限通过 clipData +
                // FLAG_GRANT_READ_URI_PERMISSION 正确转授给被选中的应用（含爆米花）。
                val chooser = Intent.createChooser(contentView, "选择打开「${e.name}」的应用")
                chooser.clipData = ClipData.newRawUri(e.name, contentUri)
                chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(httpView))
                context.startActivity(chooser)
                return
            } catch (_: Throwable) {
                // 没有能处理该类型的应用，落回下载路径
                toast("没有能直接打开的应用，改为下载到手机")
            }
        }
        openByDownload(e, mime)
    }

    /** 交给 App 内置播放器（v1.35：把同目录的同级条目一起带过去，用于播放列表/外挂字幕） */
    fun openInPlayer(e: RemoteEntry) {
        if (!isPlayable(e)) {
            toast("这个格式建议下载后打开")
            return
        }
        onOpenPlayer(if (categoryLabel != null) categoryEntries else entries, e)
    }

    /** 列表项点击：文件夹双击才进入（单击不提示，静默忽略）；文件单击直接打开 */
    fun handleEntryClick(e: RemoteEntry) {
        if (e.isDir) {
            val now = System.currentTimeMillis()
            val isDouble = e.path == dirClickPath && (now - dirClickTime) < 400
            dirClickPath = e.path
            dirClickTime = now
            if (isDouble) path = e.path
        } else if (isPlayable(e)) {
            // v1.34：音视频默认用内置播放器（ExoPlayer），不再弹「选择应用」；
            // 想交给外部播放器（爆米花 / MX 等）仍可在文件菜单里选「用手机应用打开」。
            openInPlayer(e)
        } else {
            openEntry(e)
        }
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // 上传跑进程级 scope：切到「传输」页看进度不会取消上传
        UploadManager.scope.launch {
            var uploadId: String? = null
            try {
                val name = queryDisplayName(context, uri)
                val dest = childPath(path, name)
                // 查询文件大小：能拿到就带上长度（进度更准、服务端可预检空间），拿不到走 chunked
                val size = querySize(context, uri)
                uploadId = UploadManager.start(name, dest, size)
                toast("已开始上传 $name，可在「传输」页查看进度")
                withContext(Dispatchers.IO) {
                    val raw = context.contentResolver.openInputStream(uri)
                        ?: throw java.io.IOException("读取本地文件失败")
                    val input = UploadManager.counting(uploadId, raw)
                    input.use {
                        try {
                            // v1.33：流式直传，不再先复制一份到 cacheDir/upload
                            fs.uploadStream(it, size, dest, mimeOf(name))
                        } catch (e: Throwable) {
                            // 老协议 / 服务端不支持 chunked 时，退回到「落临时文件再上传」
                            if (e.message?.contains("不支持流式上传") != true) throw e
                            val tmpDir = File(context.cacheDir, "upload").apply { mkdirs() }
                            val tmp = File(tmpDir, name)
                            context.contentResolver.openInputStream(uri)?.use { src ->
                                tmp.outputStream().use { out -> src.copyTo(out, DEFAULT_BUFFER_SIZE * 8) }
                            } ?: throw java.io.IOException("读取本地文件失败")
                            try {
                                fs.uploadFile(tmp, dest)
                            } finally {
                                tmp.delete()
                            }
                        }
                    }
                }
                uploadId?.let { UploadManager.finish(it) }
                toast("已上传 $name")
                reloadKey++
            } catch (ex: Throwable) {
                uploadId?.let { UploadManager.fail(it, friendlyError(ex)) }
                toast("上传失败：" + friendlyError(ex))
            }
        }
    }

    /** 在检查更新目录里找版本号最大的 APK（目录可配置，默认 NAS 根下的 /NasDock） */
    /** 递归扫检查更新目录（最多 3 层），兼容 v1.7/、手机端/v1.7/、latest/ 等放法 */
    suspend fun collectApks(
        dir: String,
        folderHint: String?,
        depth: Int,
        out: MutableList<Pair<RemoteEntry, List<Int>>>
    ) {
        if (depth > 3 || out.size > 200) return
        val items = runCatching { fs.list(dir) }.getOrNull() ?: return
        for (e in items) {
            if (e.isDir) {
                collectApks(e.path, e.name, depth + 1, out)
            } else if (e.name.endsWith(".apk", true)) {
                // v1.32：只收本项目手机端包，排除电视版与其他项目，避免升级时装错包
                if ((!e.name.contains("远程文件管理") && !e.name.contains("NasDock")) || e.name.contains("电视版")) continue
                // 版本号优先取文件名，其次取所在文件夹名（v1.7/ 这种）
                val v = parseVersion(e.name) ?: parseVersion(folderHint.orEmpty()) ?: continue
                out += e to v
            }
        }
    }

    fun checkUpdate() {
        scope.launch {
            busy = "正在检查更新…"
            try {
                // 检查更新目录可配置（AppPrefs.updateDir，默认 /NasDock）：
                // 把新版 APK 放进 NAS 的该目录（或其 手机端/ 子目录）即可被扫到。
                val updateDir = prefs.updateDir()
                val candidates = listOf("$updateDir/手机端", updateDir)
                val found = ArrayList<Pair<RemoteEntry, List<Int>>>()
                val seenPaths = HashSet<String>()
                var scanned = 0
                for (root in candidates) {
                    if (runCatching { withContext(Dispatchers.IO) { fs.list(root) } }.isFailure) continue
                    scanned++
                    val acc = ArrayList<Pair<RemoteEntry, List<Int>>>()
                    withContext(Dispatchers.IO) { collectApks(root, null, 1, acc) }
                    for (item in acc) {
                        if (seenPaths.add(item.first.path)) found += item
                    }
                }
                if (scanned == 0) {
                    throw java.io.IOException("找不到检查更新目录 $updateDir，请在 NAS 上建好该目录并放入新版 APK")
                }

                if (found.isEmpty()) {
                    toast("$updateDir 下还没有可用的手机端 APK")
                    return@launch
                }
                val latest = found.maxWithOrNull { a, b -> compareVersion(a.second, b.second) }!!
                val local = parseVersion("v$currentVersion") ?: listOf(0)
                if (compareVersion(latest.second, local) > 0) {
                    updateInfo = UpdateInfo(
                        latest.first.name,
                        latest.first.path,
                        latest.second.joinToString(".")
                    )
                } else {
                    toast("已是最新版本 v$currentVersion")
                }
            } catch (ex: Throwable) {
                toast("检查更新失败：" + friendlyError(ex))
            } finally {
                busy = null
            }
        }
    }

    /** 下载新版本并交给系统安装器 */
    fun installUpdate(info: UpdateInfo) {
        scope.launch {
            busy = "正在下载 ${info.name}…"
            try {
                val dir = File(context.cacheDir, "update").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val f = File(dir, info.name)
                withContext(Dispatchers.IO) { f.outputStream().use { out -> fs.download(info.path, out) } }
                val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", f)
                val intent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(intent)
                toast("下载完成，请在系统弹窗里确认安装")
            } catch (ex: Throwable) {
                toast("更新失败：" + friendlyError(ex))
            } finally {
                busy = null
            }
        }
    }

    fun doPaste(op: ClipOp) {
        val targetDir = path
        if (parentPath(op.entry.path).ifEmpty { "" } == targetDir) {
            toast("源文件夹和目标文件夹是同一个")
            return
        }
        // 目标已有同名项时自动加 (1)(2) 后缀，避免直接覆盖
        var name = op.entry.name
        if (entries.any { it.name == name }) {
            val dot = name.lastIndexOf('.')
            val base = if (dot > 0) name.substring(0, dot) else name
            val ext = if (dot > 0) name.substring(dot) else ""
            var i = 1
            while (entries.any { it.name == "$base ($i)$ext" }) i++
            name = "$base ($i)$ext"
        }
        val dest = childPath(targetDir, name)
        clipOp = null
        scope.launch {
            busy = if (op.move) "正在移动 ${op.entry.name}…" else "正在复制 ${op.entry.name}…"
            try {
                withContext(Dispatchers.IO) {
                    if (op.move) fs.move(op.entry.path, dest, op.entry.isDir)
                    else fs.copy(op.entry.path, dest, op.entry.isDir)
                }
                toast(if (op.move) "已移动到 $name" else "已复制为 $name")
                reloadKey++
            } catch (ex: Throwable) {
                toast((if (op.move) "移动失败：" else "复制失败：") + friendlyError(ex))
            } finally {
                busy = null
            }
        }
    }

    // 「我的 → 检查更新」触发
    LaunchedEffect(updateTrigger) {
        if (updateTrigger > 0) checkUpdate()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (path.isNotEmpty()) {
                        IconButton(onClick = { path = parentPath(path) }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    }
                },
                title = {
                    if (path.isEmpty()) {
                        Text(
                            "文件",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Column {
                            Text(
                                path.substringAfterLast('/'),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                path,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    // 上传入口放顶栏（原右下角悬浮按钮太碍眼、遮列表）
                    IconButton(onClick = { pickFile.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Filled.CloudUpload, contentDescription = "上传")
                    }
                    IconButton(onClick = { reloadKey++ }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                    }
                    // 列表 / 图标：顶部栏一个图标直接切换（图标画的是"点一下会变成的样子"）
                    IconButton(onClick = {
                        val next = if (viewMode == ViewMode.LIST) ViewMode.GRID else ViewMode.LIST
                        viewMode = next
                        prefs.setViewMode(next) // 记住这次选择，下次进 App 还是这个排列
                    }) {
                        Icon(
                            if (viewMode == ViewMode.LIST) Icons.Filled.GridView
                            else Icons.Filled.ViewList,
                            contentDescription =
                                if (viewMode == ViewMode.LIST) "切换为图标显示" else "切换为列表显示"
                        )
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "设置")
                        }
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("传输") },
                                leadingIcon = {
                                    Icon(Icons.Filled.CloudDownload, contentDescription = null)
                                },
                                onClick = { menuOpen = false; onOpenTransfers() }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("新建文件夹") },
                                leadingIcon = {
                                    Icon(Icons.Filled.CreateNewFolder, contentDescription = null)
                                },
                                onClick = { menuOpen = false; newFolder = true }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("编辑此连接") },
                                leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                                onClick = { menuOpen = false; onEditConnection() }
                            )
                            DropdownMenuItem(
                                text = { Text("切换连接 / 连接管理") },
                                leadingIcon = { Icon(Icons.Filled.SwapHoriz, contentDescription = null) },
                                onClick = { menuOpen = false; onManageConnections() }
                            )
                            DropdownMenuItem(
                                text = { Text("检查更新") },
                                leadingIcon = { Icon(Icons.Filled.SystemUpdate, contentDescription = null) },
                                onClick = { menuOpen = false; checkUpdate() }
                            )
                            DropdownMenuItem(
                                text = { Text("关于") },
                                leadingIcon = { Icon(Icons.Filled.Info, contentDescription = null) },
                                onClick = { menuOpen = false; aboutOpen = true }
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (busy != null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            // v1.46：连接卡/快捷分类/面包屑/搜索不再固定置顶，
            // 作为列表首项随文件一起滚动，下滑即可拖走。
            val pageHeader: @Composable () -> Unit = {
                Column {
                    if (path.isEmpty()) {
                        ConnectionStatusCard(conn = conn, onSwitch = onManageConnections)
                QuickCategories { label -> openCategory(label) }
            }
            // v1.47 分类过滤状态条：扫描进度 + 退出
            categoryLabel?.let { label ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp, vertical = 4.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp))
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "全部$label · ${categoryEntries.size} 个",
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            when {
                                categoryScanning && categoryCacheAt > 0L ->
                                    "已显示缓存（${formatTime(categoryCacheAt)}）· 后台刷新中…"
                                categoryScanning ->
                                    "正在扫描 NAS… 已扫 $categoryScannedDirs 个文件夹"
                                categoryCacheAt > 0L ->
                                    "已是最新 · 扫描于 ${formatTime(categoryCacheAt)}"
                                else -> "扫描完成"
                            },
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    if (categoryScanning) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(2.dp))
                    } else {
                        // v1.51 手动刷新：保留当前列表，后台重扫对比
                        IconButton(
                            onClick = { openCategory(label, forceRefresh = true) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.Filled.Refresh, contentDescription = "刷新分类",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    TextButton(onClick = { closeCategory() }) {
                        Text(if (categoryScanning) "取消" else "退出", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }


            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f)) {
                    Breadcrumb(path = path, rootLabel = "根目录") { target -> path = target }
                }
                Text(
                    "共 ${displayed.size} 项",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 2.dp)
                )
            }

            // 当前目录搜索 + 排序
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索当前目录", fontSize = 13.sp) },
                    leadingIcon = {
                        Icon(
                            Icons.Filled.Search, contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.outline
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).height(48.dp)
                )
                Box {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.clickable { sortMenuOpen = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.SwapVert, contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("排序", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    DropdownMenu(
                        expanded = sortMenuOpen,
                        onDismissRequest = { sortMenuOpen = false }
                    ) {
                        listOf(
                            SortMode.NAME to "按名称",
                            SortMode.TIME to "按修改时间",
                            SortMode.SIZE to "按大小"
                        ).forEach { (mode, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                leadingIcon = {
                                    if (sortMode == mode) {
                                        Icon(Icons.Filled.Check, contentDescription = null)
                                    }
                                },
                                onClick = {
                                    sortMode = mode
                                    prefs.setSortMode(mode)
                                    sortMenuOpen = false
                                }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(if (sortAsc) "升序 ↑" else "降序 ↓") },
                            onClick = {
                                sortAsc = !sortAsc
                                prefs.setSortAsc(sortAsc)
                                sortMenuOpen = false
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))

            // 复制 / 移动 的待粘贴提示条
            clipOp?.let { op ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp, vertical = 3.dp)
                        .background(
                            MaterialTheme.colorScheme.primaryContainer,
                            RoundedCornerShape(10.dp)
                        )
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (op.move) "移动到…" else "复制到…",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            "${op.entry.name}  →  ${if (path.isEmpty()) "根目录" else path}",
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    TextButton(onClick = { doPaste(op) }) {
                        Text("粘贴在此", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = { clipOp = null }) {
                        Text("取消", fontSize = 12.5.sp)
                    }
                }
            }

                }
            }

            when {
                (categoryLabel == null && (loading || errorMsg != null)) || displayed.isEmpty() -> LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 12.dp, end = 12.dp, top = 2.dp, bottom = 16.dp
                    )
                ) {
                    item { pageHeader() }
                    item {
                        Box(
                            Modifier.fillMaxWidth().height(340.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            when {
                                loading -> Column(
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    CircularProgressIndicator()
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        "正在读取…",
                                        fontSize = 12.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                errorMsg != null -> ErrorState(errorMsg!!) { reloadKey++ }
                                else -> Column(
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(
                                        Icons.Filled.Folder,
                                        contentDescription = null,
                                        modifier = Modifier.size(46.dp),
                                        tint = MaterialTheme.colorScheme.outline
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        when {
                                            categoryScanning -> "正在扫描…"
                                            categoryLabel != null -> "没有找到${categoryLabel}文件"
                                            searchQuery.isNotBlank() -> "没有匹配「$searchQuery」的文件"
                                            else -> "这个文件夹是空的"
                                        },
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                viewMode == ViewMode.GRID -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(94.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 12.dp, end = 12.dp, top = 2.dp, bottom = 16.dp
                        ),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }) { pageHeader() }
                        gridItems(displayed, key = { it.path }) { e ->
                            EntryTile(
                                entry = e,
                                onClick = {
                                    handleEntryClick(e)
                                },
                                onMore = { selected = e }
                            )
                        }
                    }

                    else -> LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 12.dp, end = 12.dp, top = 2.dp, bottom = 16.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item { pageHeader() }
                        items(displayed, key = { it.path }) { e ->
                            EntryRow(
                                entry = e,
                                showParent = categoryLabel != null,
                                onClick = {
                                    handleEntryClick(e)
                                },
                                onMore = { selected = e }
                            )
                        }
                    }
            }
        }
    }

    // 文件操作菜单
    selected?.let { e ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = {
                Text(e.name, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            },
            text = {
                Column {
                    if (!e.isDir && isPlayable(e)) {
                        MenuAction(Icons.Filled.PlayArrow, "内置播放器播放") {
                            selected = null
                            openInPlayer(e)
                        }
                    }
                    if (!e.isDir) {
                        MenuAction(Icons.Filled.OpenInNew, "用手机应用打开") {
                            selected = null
                            openEntry(e)
                        }
                    }
                    MenuAction(Icons.Filled.CloudDownload, "下载到手机") {
                        selected = null
                        downloadEntry(e)
                    }
                    MenuAction(Icons.Filled.Edit, "重命名") {
                        selected = null
                        renaming = e
                    }
                    MenuAction(Icons.Filled.ContentCopy, "复制到…") {
                        selected = null
                        clipOp = ClipOp(move = false, entry = e)
                    }
                    MenuAction(Icons.Filled.DriveFileMove, "移动到…") {
                        selected = null
                        clipOp = ClipOp(move = true, entry = e)
                    }
                    MenuAction(Icons.Filled.Delete, "删除", danger = true) {
                        selected = null
                        deleting = e
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selected = null }) { Text("关闭") }
            }
        )
    }

    // 新建文件夹
    if (newFolder) {
        NameDialog(
            title = "新建文件夹",
            label = "文件夹名称",
            initial = "",
            confirmText = "创建",
            onDismiss = { newFolder = false }
        ) { name ->
            newFolder = false
            scope.launch {
                busy = "正在创建文件夹…"
                try {
                    withContext(Dispatchers.IO) { fs.mkdir(childPath(path, name)) }
                    toast("已创建 $name")
                    reloadKey++
                } catch (ex: Throwable) {
                    toast("创建失败：" + friendlyError(ex))
                } finally {
                    busy = null
                }
            }
        }
    }

    // 重命名
    renaming?.let { e ->
        NameDialog(
            title = "重命名",
            label = "新名称",
            initial = e.name,
            confirmText = "确定",
            onDismiss = { renaming = null }
        ) { name ->
            renaming = null
            scope.launch {
                busy = "正在重命名…"
                try {
                    withContext(Dispatchers.IO) { fs.rename(e.path, name) }
                    toast("已重命名为 $name")
                    reloadKey++
                } catch (ex: Throwable) {
                    toast("重命名失败：" + friendlyError(ex))
                } finally {
                    busy = null
                }
            }
        }
    }

    // 删除确认
    deleting?.let { e ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除") },
            text = {
                Text(
                    if (e.isDir) "确定删除文件夹「${e.name}」及里面的所有内容吗？此操作不可撤销。"
                    else "确定删除文件「${e.name}」吗？此操作不可撤销。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        busy = "正在删除…"
                        try {
                            withContext(Dispatchers.IO) { fs.delete(e.path, e.isDir) }
                            toast("已删除 ${e.name}")
                            reloadKey++
                        } catch (ex: Throwable) {
                            toast("删除失败：" + friendlyError(ex))
                        } finally {
                            busy = null
                        }
                    }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("取消") }
            }
        )
    }

    // 关于
    if (aboutOpen) {
        val version = remember {
            runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull() ?: ""
        }
        AlertDialog(
            onDismissRequest = { aboutOpen = false },
            title = { Text("NasDock") },
            text = {
                Text(
                    "版本 $version\n\n" +
                        "通过 WebDAV / SMB 访问局域网 / 公网上的 NAS。\n\n" +
                        "当前连接：${conn.name}（${conn.address}）"
                )
            },
            confirmButton = {
                TextButton(onClick = { aboutOpen = false }) { Text("知道了") }
            }
        )
    }

    // 发现新版本
    updateInfo?.let { info ->
        AlertDialog(
            onDismissRequest = { updateInfo = null },
            title = { Text("发现新版本 v${info.version}") },
            text = {
                Text(
                    "当前版本：v$currentVersion\n最新版本：v${info.version}\n\n" +
                        "文件：${info.name}\n\n" +
                        "从 NAS 下载后交给系统安装器，安装时请允许「安装未知应用」。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    updateInfo = null
                    installUpdate(info)
                }) { Text("下载并安装") }
            },
            dismissButton = {
                TextButton(onClick = { updateInfo = null }) { Text("以后再说") }
            }
        )
    }
}

@Composable
private fun Breadcrumb(path: String, rootLabel: String, onJump: (String) -> Unit) {
    val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 2.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BreadcrumbChip(
            text = rootLabel,
            active = segments.isEmpty(),
            onClick = { onJump("") }
        )
        segments.forEachIndexed { index, seg ->
            Text(
                "/",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            BreadcrumbChip(
                text = seg,
                active = index == segments.lastIndex,
                onClick = {
                    onJump("/" + segments.take(index + 1).joinToString("/"))
                }
            )
        }
    }
}

@Composable
private fun BreadcrumbChip(text: String, active: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (active) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text,
            fontSize = 12.sp,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun EntryRow(entry: RemoteEntry, showParent: Boolean = false, onClick: () -> Unit, onMore: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 2.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val (icon, color) = iconStyleFor(entry)
        Box(
            modifier = Modifier
                .size(44.dp)
                .background(color.copy(alpha = 0.13f), RoundedCornerShape(13.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(23.dp),
                tint = color
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.name,
                fontSize = 14.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val meta = buildString {
                if (showParent) {
                    val parent = entry.path.substringBeforeLast('/', "")
                    append(if (parent.isEmpty()) "根目录" else parent)
                    append(" · ")
                }
                if (entry.isDir) {
                    append("文件夹")
                } else {
                    val s = humanSize(entry.size)
                    if (s.isNotEmpty()) append(s)
                }
                val t = formatTime(entry.modified)
                if (t.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(t)
                }
            }
            if (meta.isNotEmpty()) {
                Text(
                    meta,
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(onClick = onMore) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = "更多操作",
                tint = MaterialTheme.colorScheme.outline
            )
        }
    }
}

@Composable
private fun EntryTile(entry: RemoteEntry, onClick: () -> Unit, onMore: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(top = 14.dp, bottom = 12.dp, start = 4.dp, end = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val (icon, color) = iconStyleFor(entry)
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .background(color.copy(alpha = 0.13f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(27.dp),
                    tint = color
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                entry.name,
                fontSize = 11.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp)
            )
        }
        IconButton(
            onClick = onMore,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(22.dp)
        ) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = "更多操作",
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.outline
            )
        }
    }
}

@Composable
private fun MenuAction(
    icon: ImageVector,
    text: String,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(19.dp),
            tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text,
            fontSize = 14.sp,
            color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun ErrorState(message: String, onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 32.dp)
        ) {
            Icon(
                Icons.Filled.Storage,
                contentDescription = null,
                modifier = Modifier.size(44.dp),
                tint = MaterialTheme.colorScheme.error
            )
            Spacer(Modifier.height(12.dp))
            Text(
                message,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onRetry, shape = RoundedCornerShape(12.dp)) { Text("重试") }
        }
    }
}

@Composable
private fun NameDialog(
    title: String,
    label: String,
    initial: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value.trim()) },
                enabled = value.isNotBlank() && !value.contains('/')
            ) { Text(confirmText) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/** v1.45 按类型配色图标（对齐预览：文件夹橙、视频红、照片绿、音乐紫、PDF 红、压缩包橙） */
private fun iconStyleFor(entry: RemoteEntry): Pair<ImageVector, Color> {
    if (entry.isDir) return Icons.Filled.Folder to Color(0xFFF59E0B)
    val ext = entry.name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "svg" ->
            Icons.Filled.Image to Color(0xFF10B981)
        "mp4", "mkv", "avi", "mov", "wmv", "flv", "ts", "m4v", "webm" ->
            Icons.Filled.PlayArrow to Color(0xFFEF4444)
        "mp3", "flac", "wav", "aac", "m4a", "ogg", "ape" ->
            Icons.Filled.MusicNote to Color(0xFF8B5CF6)
        "pdf" -> Icons.Filled.PictureAsPdf to Color(0xFFDC2626)
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz" ->
            Icons.Filled.FolderZip to Color(0xFFF97316)
        "apk" -> Icons.Filled.InsertDriveFile to Color(0xFF0D9488)
        "txt", "md", "log", "json", "xml", "yml", "yaml", "ini", "conf",
        "doc", "docx", "xls", "xlsx", "ppt", "pptx", "epub" ->
            Icons.Filled.Description to Color(0xFF2563EB)
        else -> Icons.Filled.InsertDriveFile to Color(0xFF64748B)
    }
}

/** v1.45 文件页顶部连接状态卡：绿点 + 连接名 + 地址 + 切换入口 */
@Composable
private fun ConnectionStatusCard(conn: Connection, onSwitch: () -> Unit) {
    val isLan = conn.host.startsWith("192.168.") || conn.host.startsWith("10.") ||
        conn.host.startsWith("172.")
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 2.dp)
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .background(Color(0xFF10B981), androidx.compose.foundation.shape.CircleShape)
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        conn.name.ifBlank { conn.host },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(7.dp))
                    Box(
                        modifier = Modifier
                            .background(
                                Color(0xFF0D9488).copy(alpha = 0.13f),
                                RoundedCornerShape(6.dp)
                            )
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    ) {
                        Text(
                            if (isLan) "局域网" else "公网",
                            fontSize = 10.sp,
                            color = Color(0xFF0D9488),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Spacer(Modifier.height(1.dp))
                Text(
                    "${conn.address} · ${conn.protocolLabel}",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onSwitch, modifier = Modifier.height(36.dp)) {
                Text("切换 ›", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** v1.47 快捷分类：按文件类型过滤（递归收集匹配扩展名），不再跳同名目录 */
@Composable
private fun QuickCategories(onPick: (String) -> Unit) {
    data class Cat(val label: String, val icon: ImageVector, val color: Color)

    val cats = listOf(
        Cat("视频", Icons.Filled.PlayArrow, Color(0xFFEF4444)),
        Cat("照片", Icons.Filled.Image, Color(0xFF10B981)),
        Cat("音乐", Icons.Filled.MusicNote, Color(0xFF8B5CF6)),
        Cat("文档", Icons.Filled.Description, Color(0xFF2563EB))
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        cats.forEach { cat ->
            Surface(
                shape = RoundedCornerShape(13.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .weight(1f)
                    .clickable { onPick(cat.label) }
            ) {
                Column(
                    modifier = Modifier.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .background(
                                cat.color.copy(alpha = 0.13f),
                                androidx.compose.foundation.shape.CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            cat.icon, contentDescription = cat.label,
                            modifier = Modifier.size(18.dp), tint = cat.color
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(cat.label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/**
 * v1.26 下载管理独立页：从右上角 ⋮ 进入，接近全屏的 Dialog。
 * 进度刷新只重组本页内部，不波及文件列表。
 */
@Composable
private fun DownloadManagerPage(context: Context, onDismiss: () -> Unit) {
    val tasks by DownloadManager.tasks.collectAsState()
    val active = tasks.count { it.state == DownloadState.RUNNING }
    var deleteTarget by remember { mutableStateOf<DownloadTask?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            Column(Modifier.fillMaxSize()) {
                // 标题栏
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.CloudDownload, contentDescription = null,
                        modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("下载管理", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (active > 0) "$active 个任务进行中" else "共 ${tasks.size} 条记录",
                            fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
                HorizontalDivider()

                if (tasks.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                Icons.Filled.CloudDownload, contentDescription = null,
                                modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline
                            )
                            Spacer(Modifier.height(10.dp))
                            Text("还没有下载任务", fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "在文件右侧「⋮」→「下载到手机」即可开始",
                                fontSize = 11.5.sp, color = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(tasks, key = { it.id }) { t ->
                            DownloadTaskCard(
                                t = t,
                                onOpen = { DownloadManager.openFile(context, t) },
                                onShowInFolder = { DownloadManager.showInFolder(context, t) },
                                onPause = { DownloadManager.pause(t.id) },
                                onResume = { DownloadManager.resume(context, t.id) },
                                onCancel = { DownloadManager.cancel(context, t.id) },
                                onDeleteFile = { deleteTarget = t },
                                onDeleteRecord = { DownloadManager.deleteRecordOnly(t.id) }
                            )
                        }
                    }
                    // 底部：清历史记录（保留文件）
                    if (tasks.any { it.isFinished }) {
                        TextButton(
                            onClick = { DownloadManager.clearFinishedRecords() },
                            modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 4.dp)
                        ) {
                            Text("清除已完成 / 失败的记录（保留文件）", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }

    // 删除文件二次确认
    deleteTarget?.let { t ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除已下载文件") },
            text = { Text("确定从手机里删除「${t.name}」这个文件吗？\n\n删除后无法恢复，记录也会一并移除。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    DownloadManager.deleteFile(context, t.id)
                }) { Text("删除文件", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }
}

@Composable
internal fun DownloadTaskCard(
    t: DownloadTask,
    onOpen: () -> Unit,
    onShowInFolder: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onDeleteFile: () -> Unit,
    onDeleteRecord: () -> Unit
) {
    val status = when (t.state) {
        DownloadState.RUNNING -> "下载中"
        DownloadState.PAUSED -> "已暂停"
        DownloadState.DONE -> "已完成"
        DownloadState.FAILED -> "失败"
        DownloadState.CANCELLED -> "已取消"
    }
    val statusColor = when (t.state) {
        DownloadState.RUNNING -> MaterialTheme.colorScheme.primary
        DownloadState.DONE -> MaterialTheme.colorScheme.primary
        DownloadState.FAILED -> MaterialTheme.colorScheme.error
        DownloadState.CANCELLED -> MaterialTheme.colorScheme.outline
        DownloadState.PAUSED -> MaterialTheme.colorScheme.tertiary
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t.name, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(status, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = statusColor)
            }
            Spacer(Modifier.height(7.dp))

            // 进度条：已完成满格；未知大小进行中用不确定条
            if (t.state == DownloadState.RUNNING && t.size <= 0) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(6.dp))
            } else {
                val p = when (t.state) {
                    DownloadState.DONE -> 1f
                    else -> t.fraction
                }
                LinearProgressIndicator(progress = p, modifier = Modifier.fillMaxWidth().height(6.dp))
            }
            Spacer(Modifier.height(5.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t.detail(), fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                if (t.state == DownloadState.RUNNING) {
                    Spacer(Modifier.width(6.dp))
                    Text("${t.percent}%", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = statusColor)
                }
            }

            // 操作按钮：按状态分组
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (t.state) {
                    DownloadState.RUNNING -> {
                        ActionChip(Icons.Filled.Pause, "暂停", onPause)
                        ActionChip(Icons.Filled.Delete, "取消下载", onCancel, danger = true)
                    }
                    DownloadState.PAUSED -> {
                        ActionChip(Icons.Filled.PlayArrow, "继续", onResume)
                        ActionChip(Icons.Filled.Delete, "取消下载", onCancel, danger = true)
                    }
                    DownloadState.DONE -> {
                        ActionChip(Icons.Filled.OpenInNew, "打开", onOpen)
                        ActionChip(Icons.Filled.Folder, "在文件夹中查看", onShowInFolder)
                        ActionChip(Icons.Filled.Delete, "删除文件", onDeleteFile, danger = true)
                        ActionChip(Icons.Filled.Description, "只删记录", onDeleteRecord)
                    }
                    DownloadState.FAILED, DownloadState.CANCELLED -> {
                        ActionChip(Icons.Filled.Refresh, "重新下载", onResume)
                        ActionChip(Icons.Filled.Delete, "删除文件", onDeleteFile, danger = true)
                        ActionChip(Icons.Filled.Description, "只删记录", onDeleteRecord)
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.ActionChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    danger: Boolean = false
) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 2.dp),
        modifier = Modifier.padding(end = 2.dp)
    ) {
        Icon(
            icon, contentDescription = null, modifier = Modifier.size(15.dp),
            tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.width(4.dp))
        Text(
            label, fontSize = 11.5.sp,
            color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        )
    }
}

private data class ClipOp(val move: Boolean, val entry: RemoteEntry)

private data class UpdateInfo(val name: String, val path: String, val version: String)

/** 从文件名里取版本号：远程文件管理-v1.7.apk -> [1, 7] */
private fun parseVersion(name: String): List<Int>? {
    val m = Regex("""v(\d+(?:\.\d+)*)""").find(name.lowercase()) ?: return null
    return m.groupValues[1].split('.').map { it.toIntOrNull() ?: 0 }
}

private fun compareVersion(a: List<Int>, b: List<Int>): Int {
    val n = maxOf(a.size, b.size)
    for (i in 0 until n) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x.compareTo(y)
    }
    return 0
}
