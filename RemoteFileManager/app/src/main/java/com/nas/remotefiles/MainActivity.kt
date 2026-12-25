package com.nas.remotefiles

import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nas.remotefiles.DownloadManager
import com.nas.remotefiles.data.AppPrefs
import com.nas.remotefiles.data.ConnectionStore
import com.nas.remotefiles.data.ThemeMode
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.Protocol
import com.nas.remotefiles.model.RemoteEntry
import com.nas.remotefiles.ui.AppTheme
import com.nas.remotefiles.ui.BrowseScreen
import com.nas.remotefiles.ui.EditConnectionScreen
import com.nas.remotefiles.ui.HomeScreen
import com.nas.remotefiles.ui.MusicScreen
import com.nas.remotefiles.ui.PlayerScreen
import com.nas.remotefiles.util.isAudioName
import com.nas.remotefiles.ui.TransfersScreen

class MainActivity : ComponentActivity() {

    // 通知权限（Android 13+）：只决定保活通知是否显眼，不决定是否启动前台服务。
    // 未授权时 startForeground 照样把进程钉在 foreground（通知进任务管理器），保活仍生效。
    private val requestNotifPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        Log.i("RfsKeepAlive", "POST_NOTIFICATIONS granted=$granted")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 恢复下载历史（含暂停任务），让「下载管理」页随时能打开看到历史
        DownloadManager.init(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                requestNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (_: Throwable) {
            }
        }
        setContent {
            AppNav()
        }
    }
}

sealed interface Screen {
    data object Home : Screen
    data class Browse(val conn: Connection) : Screen

    /** v1.34 内置播放器页；v1.35 带上同目录条目，用于播放列表与外挂字幕 */
    data class Player(
        val conn: Connection,
        val dirEntries: List<RemoteEntry>,
        val startPath: String
    ) : Screen
}

/** v1.45 底部导航三栏 */
private enum class Tab { FILES, TRANSFERS, MINE }

@Composable
private fun AppNav() {
    val context = LocalContext.current
    val store = remember(context) { ConnectionStore(context) }
    val prefs = remember(context) { AppPrefs(context) }
    val connections = remember { mutableStateListOf<Connection>() }
    var initialized by remember { mutableStateOf(false) }
    var autoEntered by remember { mutableStateOf(false) }
    var themeMode by remember { mutableStateOf(prefs.themeMode()) }
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    AppTheme(dark = dark) {
        LaunchedEffect(Unit) {
            if (!initialized) {
                connections.clear()
                connections.addAll(store.load())
                initialized = true
            }
        }

        var tab by remember { mutableStateOf(Tab.FILES) }
        var player by remember { mutableStateOf<Screen.Player?>(null) }
        // 当前（或上次）浏览的连接
        var browseConn by remember { mutableStateOf<Connection?>(null) }
        var editing by remember { mutableStateOf<Connection?>(null) }
        var lastBackAt by remember { mutableStateOf(0L) }
        // 「我的 → 检查更新」触发浏览页的检查逻辑（复用其 fs 与弹框）
        var updateTrigger by remember { mutableStateOf(0) }

        /** 双按返回退出：第一次提示，2 秒内再按一次才真正退出 */
        fun requestExit() {
            val now = System.currentTimeMillis()
            if (now - lastBackAt in 1L..2000L) {
                (context as? Activity)?.finish()
            } else {
                lastBackAt = now
                Toast.makeText(context, "再按一次返回键退出程序", Toast.LENGTH_SHORT).show()
            }
        }

        fun openConnection(c: Connection) {
            browseConn = c
            prefs.setLastConnId(c.id)
            tab = Tab.FILES
        }

        // 启动后直接登录上次使用的连接（没有则用第一条），跳过连接列表
        LaunchedEffect(initialized, connections.size) {
            if (initialized && !autoEntered && connections.isNotEmpty()) {
                autoEntered = true
                val last = prefs.lastConnId()
                val target = connections.firstOrNull { it.id == last } ?: connections.first()
                openConnection(target)
            }
        }

        val currentPlayer = player
        if (currentPlayer != null) {
            val startEntry = currentPlayer.dirEntries
                .firstOrNull { it.path == currentPlayer.startPath }
            if (startEntry != null && isAudioName(startEntry.name)) {
                MusicScreen(
                    conn = currentPlayer.conn,
                    dirEntries = currentPlayer.dirEntries,
                    startPath = currentPlayer.startPath,
                    onBack = { player = null }
                )
            } else PlayerScreen(
                conn = currentPlayer.conn,
                dirEntries = currentPlayer.dirEntries,
                startPath = currentPlayer.startPath,
                onBack = { player = null }
            )
        } else {
            val activeDownloads by DownloadManager.tasks.collectAsState()
            val activeUploads by UploadManager.tasks.collectAsState()
            val activeCount = activeDownloads.count { it.state == DownloadState.RUNNING } +
                activeUploads.count { it.state == UploadState.RUNNING }

            // 传输 / 我的页返回键先回文件页
            BackHandler(enabled = tab != Tab.FILES) { tab = Tab.FILES }

            Scaffold(
                bottomBar = {
                    NavigationBar {
                        NavigationBarItem(
                            selected = tab == Tab.FILES,
                            onClick = { tab = Tab.FILES },
                            icon = { Icon(Icons.Filled.Folder, contentDescription = "文件") },
                            label = { Text("文件") }
                        )
                        NavigationBarItem(
                            selected = tab == Tab.TRANSFERS,
                            onClick = { tab = Tab.TRANSFERS },
                            icon = {
                                BadgedBox(badge = {
                                    if (activeCount > 0) Badge { Text("$activeCount") }
                                }) {
                                    Icon(Icons.Filled.SwapHoriz, contentDescription = "传输")
                                }
                            },
                            label = { Text("传输") }
                        )
                        NavigationBarItem(
                            selected = tab == Tab.MINE,
                            onClick = { tab = Tab.MINE },
                            icon = { Icon(Icons.Filled.Person, contentDescription = "我的") },
                            label = { Text("我的") }
                        )
                    }
                }
            ) { padding ->
                Box(Modifier.padding(padding)) {
                    when (tab) {
                        Tab.FILES -> {
                            val conn = browseConn ?: connections.firstOrNull()
                            if (conn == null) {
                                // 还没有连接：文件页先落到「我的」添加
                                LaunchedEffect(initialized) {
                                    if (initialized) tab = Tab.MINE
                                }
                            } else {
                                BrowseScreen(
                                    conn = conn,
                                    updateTrigger = updateTrigger,
                                    onExitApp = { requestExit() },
                                    onManageConnections = { tab = Tab.MINE },
                                    onEditConnection = { editing = conn },
                                    onOpenTransfers = { tab = Tab.TRANSFERS },
                                    onOpenPlayer = { list, e ->
                                        player = Screen.Player(conn, list, e.path)
                                    }
                                )
                            }
                        }

                        Tab.TRANSFERS -> TransfersScreen()

                        Tab.MINE -> HomeScreen(
                            connections = connections,
                            currentId = browseConn?.id,
                            themeMode = themeMode,
                            versionName = remember {
                                runCatching {
                                    context.packageManager
                                        .getPackageInfo(context.packageName, 0).versionName
                                }.getOrNull() ?: ""
                            },
                            onOpen = { openConnection(it) },
                            onAdd = {
                                editing = Connection(
                                    name = "",
                                    protocol = Protocol.WEBDAV,
                                    host = "",
                                    port = 5005,
                                    share = "",
                                    user = "",
                                    password = ""
                                )
                            },
                            onEdit = { editing = it },
                            onDelete = { c ->
                                connections.removeAll { it.id == c.id }
                                store.save(connections.toList())
                                if (browseConn?.id == c.id) {
                                    browseConn = connections.firstOrNull()
                                }
                            },
                            onThemeMode = { mode ->
                                themeMode = mode
                                prefs.setThemeMode(mode)
                            },
                            onCheckUpdate = {
                                tab = Tab.FILES
                                updateTrigger++
                            }
                        )
                    }
                }
            }
        }

        val editingConn = editing
        if (editingConn != null) {
            EditConnectionScreen(
                initial = editingConn,
                onDismiss = { editing = null },
                onSave = { updated ->
                    val idx = connections.indexOfFirst { it.id == updated.id }
                    if (idx >= 0) connections[idx] = updated else connections.add(updated)
                    store.save(connections.toList())
                    editing = null
                    // 如果正在浏览同一条连接，用新配置重建一次浏览页
                    if (browseConn?.id == updated.id) {
                        browseConn = updated
                        prefs.setLastConnId(updated.id)
                    }
                }
            )
        }
    }
}
