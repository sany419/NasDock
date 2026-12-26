package com.nas.remotefilestv

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.net.RemoteFs
import com.nas.remotefiles.net.RemoteFsFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * 电视版主界面：连接用户设置的 NAS，只用遥控器。
 * 上下选、OK 进目录 / 播放、返回键回上一级、菜单键改地址账号协议端口。
 */
class BrowserActivity : Activity() {

    private lateinit var listView: RecyclerView
    private lateinit var titleView: TextView
    private lateinit var addressView: TextView
    private lateinit var pathView: TextView
    private lateinit var statusView: TextView
    private lateinit var progressPanel: View
    private lateinit var progressTitle: TextView
    private lateinit var progressBar: android.widget.ProgressBar
    private lateinit var progressDetail: TextView
    private lateinit var adapter: FileAdapter

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var job: Job? = null
    private var downloadJob: Job? = null
    private var fs: RemoteFs? = null
    private var conn: Connection? = null

    private var path = ""
    private val indexByPath = HashMap<String, Int>()

    /** 从子目录返回时，希望焦点落回刚退出的那个文件夹 */
    private var pendingFocusPath: String? = null

    /** 单击打开文件夹：记录上一次 click 的路径 / 时间，仅用于吞掉一次物理 OK 的第二个 keycode */
    private var lastClickPath: String? = null
    private var lastClickTime = 0L
    /** 一次物理 OK 在部分电视 ROM 上会派发 DPAD_CENTER + ENTER 两次 click，先去重 */
    private val debounceMs = 300L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_browser)

        listView = findViewById(R.id.list)
        titleView = findViewById(R.id.title)
        addressView = findViewById(R.id.address)
        pathView = findViewById(R.id.path)
        statusView = findViewById(R.id.status)
        progressPanel = findViewById(R.id.progress_panel)
        progressTitle = findViewById(R.id.progress_title)
        progressBar = findViewById(R.id.progress_bar)
        progressDetail = findViewById(R.id.progress_detail)

        adapter = FileAdapter { entry -> onEntryClick(entry) }
        listView.adapter = adapter
        applyLayoutMode(Prefs.layoutMode(this), restoreFocus = false)
        listView.setHasFixedSize(true)

        updateHeader(null)
        load(Prefs.lastPath(this), fallbackToRoot = true)
    }

    /* ---------------------------- 列表加载 ---------------------------- */

    private fun load(target: String, fallbackToRoot: Boolean = false) {
        job?.cancel()
        if (Prefs.host(this).isEmpty()) { showStatus("还没设置 NAS 地址\n\n按菜单键 → 设置 NAS 地址 / 账号 / 密码"); updateHeader(null); return }
        showStatus("正在连接 ${Prefs.host(this)} …")
        job = scope.launch {
            try {
                val remote = ensureFs()
                val entries = withContext(Dispatchers.IO) { remote.list(target) }
                path = target
                Prefs.setLastPath(this@BrowserActivity, target)
                adapter.submit(entries)
                updateHeader(target)
                if (entries.isEmpty()) {
                    showStatus("「${target.ifEmpty { "/" }}」是空的")
                } else {
                    hideStatus()
                    val wanted = pendingFocusPath?.let { adapter.positionOf(it) }?.takeIf { it >= 0 }
                        ?: indexByPath[target] ?: 0
                    pendingFocusPath = null
                    val idx = wanted.coerceIn(0, entries.size - 1)
                    listView.post { focusIndex(idx) }
                }
            } catch (e: Throwable) {
                if (fallbackToRoot && target.isNotEmpty()) {
                    load("", fallbackToRoot = false)
                    return@launch
                }
                adapter.submit(emptyList())
                updateHeader(target)
                showStatus(
                    "打不开「${target.ifEmpty { "/" }}」\n\n${Fmt.friendlyError(e)}\n\n" +
                        "按 OK 重试 · 菜单键可改协议 / 端口"
                )
            }
        }
    }

    private fun updateHeader(target: String?) {
        titleView.text = when {
            target.isNullOrEmpty() -> "NasDock TV"
            else -> target.substringAfterLast('/')
        }
        addressView.text = "${Prefs.addressLabel(this)} · ${Prefs.modeLabel(this)}"
        pathView.text = if (target.isNullOrEmpty()) "/" else target
    }

    private fun ensureFs(): RemoteFs {
        val fresh = Prefs.connection(this)
        val old = fs
        val same = old != null && conn?.let {
            it.protocol == fresh.protocol && it.host == fresh.host && it.user == fresh.user && it.port == fresh.port &&
                it.share == fresh.share && it.https == fresh.https
        } == true
        if (old != null && same) return old
        runCatching { old?.close() }
        val created = RemoteFsFactory.create(fresh)
        fs = created
        conn = fresh
        return created
    }

    private fun focusIndex(index: Int) {
        val lm = listView.layoutManager as? LinearLayoutManager ?: return
        lm.scrollToPositionWithOffset(index, 0)
        listView.post {
            var holder = listView.findViewHolderForAdapterPosition(index)
            if (holder == null) {
                listView.post {
                    val h2 = listView.findViewHolderForAdapterPosition(index) ?: return@post
                    h2.itemView.requestFocus()
                }
            } else {
                holder.itemView.requestFocus()
            }
        }
    }

    /* ---------------------------- 交互 ---------------------------- */

    private fun onEntryClick(entry: com.nas.remotefiles.model.RemoteEntry) {
        val now = System.currentTimeMillis()
        // 去重：一次物理 OK 在部分电视 ROM 上会派发 DPAD_CENTER + ENTER 两次 click
        if (entry.path == lastClickPath && now - lastClickTime < debounceMs) {
            return
        }
        lastClickPath = entry.path
        lastClickTime = now

        if (entry.isDir) {
            // v1.1.9：改回单击进目录。v1.1.2 起的双击判定（两次 OK 间隔<700ms）
            // 与 300ms keycode 去重窗口冲突：连按过快两下都被吞、按太慢又超 700ms，
            // 导致要按两次以上才能进。单击 + 保留 keycode 去重即可一次 OK 进入。
            indexByPath[path] = adapter.currentFocusPosition()
            pendingFocusPath = null
            load(entry.path)
            return
        }
        when (Fmt.kindOf(entry.name)) {
            Kind.VIDEO, Kind.AUDIO -> startActivity(PlayerActivity.intent(this, entry))

            Kind.IMAGE -> {
                val images = ArrayList<String>()
                for (i in 0 until adapter.itemCount) {
                    val e = adapter.entryAt(i) ?: continue
                    if (!e.isDir && Fmt.kindOf(e.name) == Kind.IMAGE) images.add(e.path)
                }
                startActivity(ImageActivity.intent(this, entry, images))
            }

            // 安装包：电视不认「直接打开」，只能先落地再交给系统安装器
            Kind.APK -> askInstall(entry)

            // 其它类型（zip / txt / exe…）电视没有能打开它的应用，但可以下载到本机
            Kind.OTHER -> askDownload(entry)
        }
    }

    /* ------------------------ 下载 / 安装 ------------------------ */

    /** 点 APK：问一句「装还是只下载」 */
    private fun askInstall(entry: com.nas.remotefiles.model.RemoteEntry) {
        val size = Fmt.size(entry.size)
        val msg = buildString {
            append(entry.name)
            if (size.isNotEmpty()) append("\n").append(size)
            append("\n\n下载到电视上并打开系统安装器？")
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("安装应用包")
            .setMessage(msg)
            .setPositiveButton("下载并安装") { _, _ -> startDownload(entry, installAfter = true) }
            .setNeutralButton("只下载") { _, _ -> startDownload(entry, installAfter = false) }
            .setNegativeButton("取消", null)
            .create()
        // 遥控器默认焦点给「下载并安装」，按 OK 就是装
        dialog.setOnShowListener {
            runCatching { dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus() }
        }
        dialog.setOnDismissListener {
            listView.post { focusIndex(adapter.currentFocusPosition()) }
        }
        dialog.show()
    }

    /** 点其它文件：问一句要不要下载到电视 */
    private fun askDownload(entry: com.nas.remotefiles.model.RemoteEntry) {
        val ext = Fmt.ext(entry.name).uppercase()
        val size = Fmt.size(entry.size)
        val msg = buildString {
            append(entry.name)
            if (size.isNotEmpty()) append("\n").append(size)
            append("\n\n")
            append(if (ext.isEmpty()) "这个文件" else "「$ext」文件")
            append("电视上不能直接打开，可以下载到本机的「下载/远程文件管理」里，再用电视自带的文件管理器处理。")
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("下载到电视")
            .setMessage(msg)
            .setPositiveButton("下载") { _, _ -> startDownload(entry, installAfter = false) }
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            runCatching { dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus() }
        }
        dialog.setOnDismissListener {
            listView.post { focusIndex(adapter.currentFocusPosition()) }
        }
        dialog.show()
    }

    private fun startDownload(entry: com.nas.remotefiles.model.RemoteEntry, installAfter: Boolean) {
        if (downloadJob?.isActive == true) {
            toast("还有文件正在下载，稍等一下")
            return
        }
        val remote = runCatching { ensureFs() }.getOrNull()
        if (remote == null) {
            toast("连不上 ${Prefs.host(this)}")
            return
        }
        val dir = Installer.downloadDir(this)
        val target = Installer.uniqueFile(dir, entry.name)
        val part = File(dir, target.name + ".part")

        showProgress(entry.name)
        downloadJob = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val total = entry.size
                    val done = AtomicLong(0)
                    val lastPct = intArrayOf(-2)
                    part.outputStream().use { fos ->
                        val counting = object : java.io.OutputStream() {
                            override fun write(b: Int) {
                                fos.write(b)
                                tick(1L)
                            }

                            override fun write(b: ByteArray, off: Int, len: Int) {
                                fos.write(b, off, len)
                                tick(len.toLong())
                            }

                            private fun tick(n: Long) {
                                val d = done.addAndGet(n)
                                val pct =
                                    if (total > 0) ((d * 100) / total).toInt().coerceIn(0, 100) else -1
                                if (pct != lastPct[0]) {
                                    lastPct[0] = pct
                                    runOnUiThread { updateProgress(pct, d, total) }
                                }
                            }
                        }
                        remote.download(entry.path, counting)
                    }
                    val written = part.length()
                    if (total > 0 && written != total) {
                        throw java.io.IOException("下载不完整：$written / $total 字节")
                    }
                    if (written <= 0L) throw java.io.IOException("下载到的文件是空的")
                    if (target.exists()) target.delete()
                    if (!part.renameTo(target)) {
                        part.copyTo(target, overwrite = true)
                        part.delete()
                    }
                }
                hideProgress()
                afterDownloaded(entry, target, installAfter)
            } catch (e: kotlinx.coroutines.CancellationException) {
                runCatching { part.delete() }
                hideProgress()
            } catch (e: Throwable) {
                runCatching { part.delete() }
                hideProgress()
                showRetryInfo("下载「${entry.name}」失败", Fmt.friendlyError(e))
            }
        }
    }

    private fun afterDownloaded(
        entry: com.nas.remotefiles.model.RemoteEntry,
        file: File,
        installAfter: Boolean
    ) {
        if (!installAfter) {
            val dialog = AlertDialog.Builder(this)
                .setTitle("下载完成")
                .setMessage("${file.name}\n\n已保存到：\n${file.absolutePath}")
                .setPositiveButton("知道了", null)
                .create()
            dialog.setOnDismissListener {
                listView.post { focusIndex(adapter.currentFocusPosition()) }
            }
            dialog.show()
            return
        }

        // 先看包里是什么版本：Android 不允许用更旧的包覆盖新包，系统只会甩一个「-25」，
        // 电视上根本看不出原因，这里提前拦下来说清楚。
        val archive = Installer.archiveInfo(this, file)
        if (archive != null) {
            val installed = runCatching {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(archive.packageName, 0)
            }.getOrNull()
            if (installed != null) {
                @Suppress("DEPRECATION")
                val haveCode = installed.versionCode
                @Suppress("DEPRECATION")
                val haveName = installed.versionName ?: "?"
                if (archive.versionCode < haveCode) {
                    showRetryInfo(
                        "这个包装不上（版本更旧）",
                        "NAS 上的包是 v${archive.versionName}（内部版本 ${archive.versionCode}），\n" +
                            "电视上已经装了 v$haveName（内部版本 $haveCode）。\n\n" +
                            "Android 不允许用更旧的包覆盖安装，系统会报「安装失败，错误码 -25」。\n\n" +
                            "装最新的那个包就行（NAS 上版本号更大的目录）。"
                    )
                    return
                }
            }
        }

        if (!Installer.canInstallUnknownApps(this)) {
            val dialog = AlertDialog.Builder(this)
                .setTitle("需要允许「未知来源」")
                .setMessage(
                    "安装包已经下载好了：\n${file.absolutePath}\n\n" +
                        "这台电视还没允许本应用安装程序。到设置里打开「未知来源 / 允许安装未知应用」后，" +
                        "再点这个文件就能安装（也可以直接用电视自带的文件管理器点它）。"
                )
                .setPositiveButton("去设置") { _, _ -> Installer.openUnknownSourcesSettings(this) }
                .setNegativeButton("知道了", null)
                .create()
            dialog.setOnDismissListener {
                listView.post { focusIndex(adapter.currentFocusPosition()) }
            }
            dialog.show()
            return
        }

        if (Installer.install(this, file)) {
            toast("已打开系统安装器：${file.name}")
        } else {
            val dialog = AlertDialog.Builder(this)
                .setTitle("打不开系统安装器")
                .setMessage(
                    "安装包已下载好：\n${file.absolutePath}\n\n" +
                        "可以用电视自带的文件管理器找到它、点一下安装；" +
                        "也可以拷到 U 盘里在别的设备上装。"
                )
                .setPositiveButton("知道了", null)
                .create()
            dialog.setOnDismissListener {
                listView.post { focusIndex(adapter.currentFocusPosition()) }
            }
            dialog.show()
        }
    }

    /* ------------------------ 检查更新 ------------------------ */

    private fun currentVersionName(): String = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    }.getOrDefault("?")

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

    /** 递归扫更新目录（最多 3 层），只收电视版包，避免装错手机版 */
    private suspend fun collectTvApks(
        remote: RemoteFs,
        dir: String,
        folderHint: String?,
        depth: Int,
        out: MutableList<Pair<com.nas.remotefiles.model.RemoteEntry, List<Int>>>
    ) {
        if (depth > 3 || out.size > 200) return
        val items = runCatching { remote.list(dir) }.getOrNull() ?: return
        for (e in items) {
            if (e.isDir) {
                collectTvApks(remote, e.path, e.name, depth + 1, out)
            } else if (e.name.endsWith(".apk", true)) {
                val n = e.name
                val isTv = n.contains("NasDock-TV", true) || n.contains("电视版") ||
                    (n.contains("NasDock", true) && n.contains("-TV", true))
                if (!isTv) continue
                val v = parseVersion(n) ?: parseVersion(folderHint.orEmpty()) ?: continue
                out += e to v
            }
        }
    }

    private fun checkUpdate() {
        if (Prefs.host(this).isEmpty()) {
            showRetryInfo(
                "还没设置 NAS 连接",
                "检查更新要通过当前连接去 NAS 上找新版安装包。\n\n" +
                    "请先按菜单键 → 设置 NAS 地址 / 账号 / 密码，连上之后再检查更新。"
            )
            return
        }
        if (downloadJob?.isActive == true) {
            toast("还有文件正在下载，稍等一下再检查更新")
            return
        }
        val updateDir = Prefs.updateDir(this)
        val waiting = AlertDialog.Builder(this)
            .setTitle("检查更新")
            .setMessage("正在 $updateDir 里找新版 NasDock TV …")
            .setCancelable(false)
            .create()
        waiting.show()
        scope.launch {
            try {
                val remote = ensureFs()
                // 与手机版一致：更新目录可配置，默认 /NasDock；也兼容 电视版/ 子目录放法
                val candidates = listOf("$updateDir/电视版", updateDir)
                val found = ArrayList<Pair<com.nas.remotefiles.model.RemoteEntry, List<Int>>>()
                val seenPaths = HashSet<String>()
                var scanned = 0
                withContext(Dispatchers.IO) {
                    for (root in candidates) {
                        if (runCatching { remote.list(root) }.isFailure) continue
                        scanned++
                        val acc = ArrayList<Pair<com.nas.remotefiles.model.RemoteEntry, List<Int>>>()
                        collectTvApks(remote, root, null, 1, acc)
                        for (item in acc) {
                            if (seenPaths.add(item.first.path)) found += item
                        }
                    }
                }
                waiting.dismiss()
                if (scanned == 0) {
                    showRetryInfo(
                        "找不到更新目录",
                        "在当前连接下打不开「$updateDir」。\n\n" +
                            "请在 NAS 上建好该目录并放入新版 NasDock-TV-vX.Y.Z.apk；" +
                            "如果你的更新包放在别处，按菜单键 → 更新目录 改成实际路径。"
                    )
                    return@launch
                }
                if (found.isEmpty()) {
                    showRetryInfo(
                        "还没有可用的更新包",
                        "「$updateDir」下还没有电视版安装包。\n\n" +
                            "把新版 NasDock-TV-vX.Y.Z.apk 放进该目录，再检查更新即可。"
                    )
                    return@launch
                }
                val latest = found.maxWithOrNull { a, b -> compareVersion(a.second, b.second) }!!
                val current = currentVersionName()
                val local = parseVersion("v$current") ?: listOf(0)
                val latestName = latest.second.joinToString(".")
                if (compareVersion(latest.second, local) <= 0) {
                    showRetryInfo(
                        "已是最新版本",
                        "当前版本 v$current，更新目录里最新的是 v$latestName。\n\n不用更新。"
                    )
                    return@launch
                }
                val entry = latest.first
                val size = Fmt.size(entry.size)
                val dialog = AlertDialog.Builder(this@BrowserActivity)
                    .setTitle("发现新版本 v$latestName")
                    .setMessage(
                        "当前版本 v$current\n${entry.name}" +
                            (if (size.isNotEmpty()) "\n$size" else "") +
                            "\n\n下载到电视上并打开系统安装器？"
                    )
                    .setPositiveButton("下载并安装") { _, _ ->
                        startDownload(entry, installAfter = true)
                    }
                    .setNegativeButton("以后再说", null)
                    .create()
                dialog.setOnShowListener {
                    runCatching { dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus() }
                }
                dialog.setOnDismissListener {
                    listView.post { focusIndex(adapter.currentFocusPosition()) }
                }
                dialog.show()
            } catch (e: kotlinx.coroutines.CancellationException) {
                waiting.dismiss()
                throw e
            } catch (e: Throwable) {
                waiting.dismiss()
                showRetryInfo("检查更新失败", Fmt.friendlyError(e))
            }
        }
    }

    private fun askUpdateDir() {
        val input = EditText(this)
        input.hint = "NAS 上放新版 APK 的目录，如 /NasDock"
        input.setText(Prefs.updateDir(this))
        input.setSelection(input.text.length)
        val wrap = FrameLayout(this)
        val pad = (24 * resources.displayMetrics.density).toInt()
        wrap.setPadding(pad, pad / 2, pad, 0)
        wrap.addView(
            input,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        val dialog = AlertDialog.Builder(this)
            .setTitle("更新目录")
            .setView(wrap)
            .setPositiveButton("保存") { _, _ ->
                Prefs.setUpdateDir(this, input.text.toString())
                toast("更新目录：${Prefs.updateDir(this)}")
            }
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnDismissListener {
            listView.post { focusIndex(adapter.currentFocusPosition()) }
        }
        dialog.show()
    }

    override fun onBackPressed() {
        if (path.isNotEmpty()) {
            indexByPath[path] = adapter.currentFocusPosition()
            val child = path
            val parent = Fmt.parentPath(path)
            pendingFocusPath = child
            load(parent)
            return
        }
        super.onBackPressed()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_MENU -> {
                showSettings()
                return true
            }

            // 遥控器上没有刷新键，用数字 0 代替
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_REFRESH -> {
                load(path)
                return true
            }

            // 数字 1 循环切换排列：大图标网格 → 小图标网格 → 列表
            KeyEvent.KEYCODE_1 -> {
                cycleLayoutMode()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun showSettings() {
        val mode = Prefs.mode(this)
        val m0 = if (mode == Prefs.MODE_WEBDAV) "✓ " else ""
        val m1 = if (mode == Prefs.MODE_WEBDAV_HTTPS) "✓ " else ""
        val m2 = if (mode == Prefs.MODE_SMB) "✓ " else ""
        val items = arrayOf(
            "${m0}WebDAV  ${Prefs.host(this)}:${Prefs.port(this, Prefs.MODE_WEBDAV)}",
            "${m1}WebDAV 加密  ${Prefs.host(this)}:${Prefs.port(this, Prefs.MODE_WEBDAV_HTTPS)}",
            "${m2}SMB  ${Prefs.host(this)}:${Prefs.port(this, Prefs.MODE_SMB)}",
            "设置 NAS 地址…",
            "设置 NAS 账号…",
            "设置 NAS 密码…",
            "修改当前协议的端口…",
            "排列方式：${Prefs.layoutLabel(Prefs.layoutMode(this))}（点击切换）",
            "检查更新（当前 v${currentVersionName()}）",
            "更新目录：${Prefs.updateDir(this)}（点击修改）",
            "回到根目录"
        )
        val dialog = AlertDialog.Builder(this)
            .setTitle("设置 · ${Prefs.addressLabel(this)}")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> switchMode(Prefs.MODE_WEBDAV)
                    1 -> switchMode(Prefs.MODE_WEBDAV_HTTPS)
                    2 -> switchMode(Prefs.MODE_SMB)
                    3 -> askHost()
                    4 -> askUser()
                    5 -> askPassword()
                    6 -> askPort()
                    7 -> cycleLayoutMode()
                    8 -> checkUpdate()
                    9 -> askUpdateDir()
                    10 -> {
                        indexByPath.clear()
                        pendingFocusPath = null
                        load("")
                    }
                }
            }
            .setNegativeButton("关闭", null)
            .create()
        dialog.setOnDismissListener {
            listView.post { focusIndex(adapter.currentFocusPosition()) }
        }
        dialog.show()
    }

    /** 应用排列方式：换 LayoutManager + 适配器布局，焦点回到原来那一项 */
    private fun applyLayoutMode(mode: String, restoreFocus: Boolean = true) {
        val keep = adapter.currentFocusPosition()
        adapter.setLayoutMode(mode)
        listView.layoutManager = when (mode) {
            Prefs.LAYOUT_GRID_SMALL -> GridLayoutManager(this, 6)
            Prefs.LAYOUT_LIST -> LinearLayoutManager(this)
            else -> GridLayoutManager(this, 4)
        }
        if (restoreFocus && adapter.itemCount > 0) {
            listView.post { focusIndex(keep.coerceIn(0, adapter.itemCount - 1)) }
        }
    }

    private fun cycleLayoutMode() {
        val next = when (Prefs.layoutMode(this)) {
            Prefs.LAYOUT_GRID_LARGE -> Prefs.LAYOUT_GRID_SMALL
            Prefs.LAYOUT_GRID_SMALL -> Prefs.LAYOUT_LIST
            else -> Prefs.LAYOUT_GRID_LARGE
        }
        Prefs.setLayoutMode(this, next)
        applyLayoutMode(next)
        toast("排列方式：${Prefs.layoutLabel(next)}")
    }

    private fun switchMode(mode: String) {
        if (Prefs.mode(this) == mode) {
            load("")
            return
        }
        Prefs.setMode(this, mode)
        runCatching { fs?.close() }
        fs = null
        conn = null
        indexByPath.clear()
        pendingFocusPath = null
        toast("已切换为 ${Prefs.modeLabel(this)} ${Prefs.host(this)}:${Prefs.port(this, mode)}")
        load("")
    }


    private fun askText(title: String, hint: String, current: String, save: (String) -> Unit) {
        val input = EditText(this)
        input.hint = hint
        input.setText(current)
        input.setSelection(input.text.length)
        val wrap = FrameLayout(this)
        val pad = (24 * resources.displayMetrics.density).toInt()
        wrap.setPadding(pad, pad / 2, pad, 0)
        wrap.addView(input, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(wrap)
            .setPositiveButton("保存") { _, _ ->
                save(input.text.toString())
                runCatching { fs?.close() }
                fs = null
                conn = null
                indexByPath.clear()
                load("")
            }
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnDismissListener { listView.post { focusIndex(adapter.currentFocusPosition()) } }
        dialog.show()
    }

    private fun askHost() = askText(
        "NAS 地址", "局域网 IP 或域名，如 192.168.1.100", Prefs.host(this)
    ) { Prefs.setHost(this, it) }

    private fun askUser() = askText(
        "NAS 账号", "登录 NAS 的用户名", Prefs.user(this)
    ) { Prefs.setUser(this, it) }

    private fun askPassword() {
        val input = EditText(this)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        input.hint = "NAS 账号的密码（加密保存在本机）"
        if (Prefs.password(this).isNotEmpty()) {
            input.hint = "已保存密码，输入新密码可覆盖"
        }

        val wrap = FrameLayout(this)
        val pad = (24 * resources.displayMetrics.density).toInt()
        wrap.setPadding(pad, pad / 2, pad, 0)
        wrap.addView(
            input,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val dialog = AlertDialog.Builder(this)
            .setTitle("NAS 密码")
            .setView(wrap)
            .setPositiveButton("保存") { _, _ ->
                Prefs.setPassword(this, input.text.toString())
                runCatching { fs?.close() }
                fs = null
                conn = null
                indexByPath.clear()
                toast("密码已加密保存")
                load("")
            }
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnDismissListener {
            listView.post { focusIndex(adapter.currentFocusPosition()) }
        }
        dialog.show()
    }

    private fun askPort() {
        val mode = Prefs.mode(this)
        val input = EditText(this)
        input.inputType = InputType.TYPE_CLASS_NUMBER
        input.setText(Prefs.port(this, mode).toString())
        input.setSelection(input.text.length)

        val wrap = FrameLayout(this)
        val pad = (24 * resources.displayMetrics.density).toInt()
        wrap.setPadding(pad, pad / 2, pad, 0)
        wrap.addView(
            input,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val dialog = AlertDialog.Builder(this)
            .setTitle("${Prefs.modeLabel(this)} 端口")
            .setView(wrap)
            .setPositiveButton("保存") { _, _ ->
                val p = input.text.toString().toIntOrNull()
                if (p == null || p !in 1..65535) {
                    toast("端口要在 1-65535 之间")
                } else {
                    Prefs.setPort(this, mode, p)
                    runCatching { fs?.close() }
                    fs = null
                    conn = null
                    indexByPath.clear()
                    load("")
                }
            }
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnDismissListener {
            listView.post { focusIndex(adapter.currentFocusPosition()) }
        }
        dialog.show()
    }

    /* ---------------------------- 小工具 ---------------------------- */

    private fun showProgress(name: String) {
        progressTitle.text = "正在下载：$name"
        progressBar.isIndeterminate = false
        progressBar.progress = 0
        progressDetail.text = "从 ${Prefs.host(this)} 接收…"
        progressPanel.visibility = View.VISIBLE
        listView.isEnabled = false
    }

    private fun updateProgress(pct: Int, done: Long, total: Long) {
        if (progressPanel.visibility != View.VISIBLE) return
        if (pct >= 0) {
            progressBar.isIndeterminate = false
            progressBar.progress = pct
        } else {
            progressBar.isIndeterminate = true
        }
        progressDetail.text = buildString {
            if (pct >= 0) append("$pct%    ")
            append(Fmt.size(done))
            if (total > 0) append(" / ").append(Fmt.size(total))
        }
    }

    private fun hideProgress() {
        if (progressPanel.visibility != View.GONE) {
            progressPanel.visibility = View.GONE
            listView.isEnabled = true
            listView.post { focusIndex(adapter.currentFocusPosition()) }
        }
    }

    /** 电视上出错别只弹 toast（一闪就没），用对话框让人看清楚 */
    private fun showRetryInfo(title: String, message: String) {
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("知道了", null)
            .create()
        dialog.setOnDismissListener {
            listView.post { focusIndex(adapter.currentFocusPosition()) }
        }
        dialog.show()
    }

    private fun showStatus(text: String) {
        statusView.text = text
        statusView.visibility = View.VISIBLE
        statusView.isClickable = true
        statusView.isFocusable = true
        statusView.setOnClickListener { load(path) }
        statusView.requestFocus()
    }

    private fun hideStatus() {
        if (statusView.visibility != View.GONE) {
            statusView.visibility = View.GONE
            statusView.isClickable = false
            statusView.isFocusable = false
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        super.onDestroy()
        job?.cancel()
        scope.cancel()
        runCatching { fs?.close() }
        fs = null
    }
}
