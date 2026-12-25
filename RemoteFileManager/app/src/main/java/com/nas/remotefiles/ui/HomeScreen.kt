package com.nas.remotefiles.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nas.remotefiles.data.ThemeMode
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.StorageInfo
import com.nas.remotefiles.net.RemoteFsFactory
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * v1.45「我的」页：品牌卡 + 我的连接（当前连接绿色徽标）+ 设置
 * （外观 / 检查更新 / 连接提示 / 关于）。原首页大段连接提示收进设置。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    connections: List<Connection>,
    currentId: String?,
    themeMode: ThemeMode,
    versionName: String,
    onOpen: (Connection) -> Unit,
    onAdd: () -> Unit,
    onEdit: (Connection) -> Unit,
    onDelete: (Connection) -> Unit,
    onThemeMode: (ThemeMode) -> Unit,
    onCheckUpdate: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current = connections.firstOrNull { it.id == currentId } ?: connections.firstOrNull()
    val systemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    var storage by remember { mutableStateOf<StorageInfo?>(null) }
    var storageLoading by remember { mutableStateOf(false) }
    var cacheBytes by remember { mutableStateOf<Long?>(null) }
    var cacheDialog by remember { mutableStateOf(false) }

    // 当前连接的真实存储空间（WebDAV quota / SMB 剩余空间；拿不到就不显示进度条）
    LaunchedEffect(current?.id, current?.protocol, current?.host, current?.port, current?.share, current?.domain) {
        storage = null
        if (current != null && current.password.isNotEmpty()) {
            storageLoading = true
            storage = runCatching {
                RemoteFsFactory.create(current).use { it.storageInfo() }
            }.getOrNull()
            storageLoading = false
        }
    }
    LaunchedEffect(Unit) {
        cacheBytes = withContext(Dispatchers.IO) { cacheSizeBytes(context) }
    }

    var pendingDelete by remember { mutableStateOf<Connection?>(null) }
    var themeDialog by remember { mutableStateOf(false) }
    var tipDialog by remember { mutableStateOf(false) }
    var aboutDialog by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "我的",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            item {
                StatusCard(
                    current = current,
                    storage = storage,
                    loading = storageLoading,
                    onAdd = onAdd
                )
            }

            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        SettingRow(
                            icon = Icons.Filled.Link,
                            iconBg = Color(0xFF2563EB),
                            title = "我的连接",
                            subtitle = if (connections.isEmpty()) "还没有连接"
                            else "${connections.size} 条连接" +
                                (current?.let { " · 当前 ${it.name.ifBlank { it.host }}" } ?: ""),
                            value = ""
                        ) { if (current != null) onOpen(current) else onAdd() }
                        SettingDivider()
                        SettingRow(
                            icon = Icons.Filled.AddCircle,
                            iconBg = Color(0xFF0D9488),
                            title = "添加连接",
                            subtitle = "新建一条 NAS 连接",
                            value = ""
                        ) { onAdd() }
                        SettingDivider()
                        SettingRow(
                            icon = Icons.Filled.DarkMode,
                            iconBg = Color(0xFF334155),
                            title = "深色模式",
                            subtitle = when (themeMode) {
                                ThemeMode.SYSTEM -> "跟随系统（点行可改）"
                                ThemeMode.LIGHT -> "已关闭（点行可改）"
                                ThemeMode.DARK -> "已开启（点行可改）"
                            },
                            value = "",
                            trailing = {
                                Switch(
                                    checked = isDark,
                                    onCheckedChange = { on ->
                                        onThemeMode(if (on) ThemeMode.DARK else ThemeMode.LIGHT)
                                    }
                                )
                            }
                        ) { themeDialog = true }
                        SettingDivider()
                        SettingRow(
                            icon = Icons.Filled.CleaningServices,
                            iconBg = Color(0xFFF97316),
                            title = "缓存管理",
                            subtitle = cacheBytes?.let { "缓存占用 ${formatBytes(it)}，点按清理" }
                                ?: "正在统计缓存…",
                            value = ""
                        ) { cacheDialog = true }
                        SettingDivider()
                        SettingRow(
                            icon = Icons.Filled.SystemUpdate,
                            iconBg = Color(0xFF059669),
                            title = "检查更新",
                            subtitle = "当前版本 v$versionName",
                            value = ""
                        ) { onCheckUpdate() }
                        SettingDivider()
                        SettingRow(
                            icon = Icons.Filled.Lightbulb,
                            iconBg = Color(0xFF7C3AED),
                            title = "连接提示",
                            subtitle = "局域网 / 域名双通道说明",
                            value = ""
                        ) { tipDialog = true }
                        SettingDivider()
                        SettingRow(
                            icon = Icons.Filled.Info,
                            iconBg = Color(0xFF64748B),
                            title = "关于 NasDock",
                            subtitle = "版本 $versionName",
                            value = ""
                        ) { aboutDialog = true }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "我的连接",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onAdd, modifier = Modifier.height(36.dp)) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(2.dp))
                        Text("添加", fontSize = 13.sp)
                    }
                }
            }

            if (connections.isEmpty()) {
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Filled.Storage,
                                contentDescription = null,
                                modifier = Modifier.size(36.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(10.dp))
                            Text("还没有连接", fontWeight = FontWeight.SemiBold)
                            Text(
                                "点右上角「添加」建一个 NAS 连接",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            items(connections, key = { it.id }) { c ->
                ConnectionCard(
                    connection = c,
                    isCurrent = c.id == currentId,
                    onClick = { onOpen(c) },
                    onEdit = { onEdit(c) },
                    onDelete = { pendingDelete = c }
                )
            }

        }
    }

    if (cacheDialog) {
        AlertDialog(
            onDismissRequest = { cacheDialog = false },
            title = { Text("缓存管理") },
            text = {
                Text(
                    "当前缓存占用 ${cacheBytes?.let { formatBytes(it) } ?: "统计中"}。" +
                        "清理只删 App 缓存（临时文件/图片缓存），不影响连接配置和已下载文件。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    cacheDialog = false
                    scope.launch {
                        cacheBytes = withContext(Dispatchers.IO) {
                            clearCache(context)
                            cacheSizeBytes(context)
                        }
                    }
                }) { Text("清理缓存") }
            },
            dismissButton = {
                TextButton(onClick = { cacheDialog = false }) { Text("取消") }
            }
        )
    }

    pendingDelete?.let { c ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除连接") },
            text = { Text("确定要删除「${c.name.ifBlank { c.host }}」吗？只删除本机保存的配置，不会动 NAS 上的文件。") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(c)
                    pendingDelete = null
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            }
        )
    }

    if (themeDialog) {
        AlertDialog(
            onDismissRequest = { themeDialog = false },
            title = { Text("外观") },
            text = {
                Column {
                    listOf(
                        ThemeMode.SYSTEM to "跟随系统",
                        ThemeMode.LIGHT to "浅色",
                        ThemeMode.DARK to "深色"
                    ).forEach { (mode, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onThemeMode(mode)
                                    themeDialog = false
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = themeMode == mode,
                                onClick = {
                                    onThemeMode(mode)
                                    themeDialog = false
                                }
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(label, fontSize = 15.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { themeDialog = false }) { Text("关闭") }
            }
        )
    }

    if (tipDialog) {
        AlertDialog(
            onDismissRequest = { tipDialog = false },
            title = { Text("连接提示") },
            text = {
                Text(
                    "· 在家建议建一条局域网连接（NAS 内网 IP，WebDAV 5005 或 SMB 445），直连最快\n" +
                        "· 出门在外可再建一条域名连接（DDNS 域名指向 NAS 公网 IPv6），不用开 Tailscale\n" +
                        "· 密码只加密保存在本机，不预置、不上传\n" +
                        "· 域名换宽带只改 DNS、客户端不用重装\n" +
                        "· 也可自己填 IP / 域名 / IPv6；支持 WebDAV（5005）与 SMB（445，填共享名）",
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { tipDialog = false }) { Text("知道了") }
            }
        )
    }

    if (aboutDialog) {
        AlertDialog(
            onDismissRequest = { aboutDialog = false },
            title = { Text("关于 NasDock") },
            text = {
                Text(
                    "版本 $versionName\n\n" +
                        "通过 WebDAV / SMB 访问局域网 / 公网上的 NAS：浏览、上传下载、内置播放，一站搞定。"
                )
            },
            confirmButton = {
                TextButton(onClick = { aboutDialog = false }) { Text("知道了") }
            }
        )
    }
}

@Composable
private fun StatusCard(
    current: Connection?,
    storage: StorageInfo?,
    loading: Boolean,
    onAdd: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.linearGradient(listOf(Color(0xFF1D4ED8), Color(0xFF2563EB), Color(0xFF0891B2))),
                RoundedCornerShape(18.dp)
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(Color.White.copy(alpha = 0.2f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Storage,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(23.dp)
                    )
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (current != null) "NAS 已连接" else "尚未连接 NAS",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (current != null) {
                            Spacer(Modifier.width(7.dp))
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .background(Color(0xFF34D399), CircleShape)
                            )
                        }
                    }
                    Text(
                        current?.let {
                            "${it.name.ifBlank { it.host }} · ${it.address}"
                        } ?: "添加一条连接开始使用",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (current == null) {
                    TextButton(onClick = onAdd) {
                        Text("添加", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            val used = storage?.usedBytes
            val total = storage?.totalBytes
            val available = storage?.availableBytes
            when {
                loading -> {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "正在读取存储空间…",
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 12.sp
                    )
                }
                used != null && total != null && total > 0 -> {
                    val pct = (used * 100 / total).toInt()
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "存储空间",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "已用 ${formatBytes(used)} / ${formatBytes(total)} · $pct%",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { (used.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = Color.White,
                        trackColor = Color.White.copy(alpha = 0.28f)
                    )
                    Spacer(Modifier.height(7.dp))
                    Row {
                        Text(
                            "剩余可用 ${available?.let { formatBytes(it) } ?: "—"}",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                        storage?.rootFolderCount?.let {
                            Text(
                                "共享文件夹 $it 个",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
                current != null && storage != null && available != null -> {
                    Spacer(Modifier.height(9.dp))
                    Row {
                        Text(
                            "剩余可用 ${formatBytes(available)}",
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        storage.rootFolderCount?.let {
                            Text(
                                "共享文件夹 $it 个",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
                current != null && storage != null -> {
                    Spacer(Modifier.height(9.dp))
                    Row {
                        Text(
                            "连接正常 · 服务端未提供存储配额",
                            color = Color.White.copy(alpha = 0.8f),
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                        storage.rootFolderCount?.let {
                            Text(
                                "共享文件夹 $it 个",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var u = -1
    while (v >= 1024 && u < units.lastIndex) {
        v /= 1024
        u++
    }
    return if (v >= 100) "%.0f %s".format(v, units[u]) else "%.1f %s".format(v, units[u])
}

private fun dirSize(file: File?): Long {
    if (file == null || !file.exists()) return 0L
    if (file.isFile) return file.length()
    return file.listFiles()?.sumOf { dirSize(it) } ?: 0L
}

private fun cacheSizeBytes(context: android.content.Context): Long =
    dirSize(context.cacheDir) + dirSize(context.externalCacheDir)

private fun clearCache(context: android.content.Context) {
    listOf(context.cacheDir, context.externalCacheDir).forEach { dir ->
        dir?.listFiles()?.forEach { it.deleteRecursively() }
    }
}

@Composable
private fun ConnectionCard(
    connection: Connection,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(15.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 2.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .background(
                        Color(0xFF2563EB).copy(alpha = 0.12f),
                        RoundedCornerShape(11.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Cloud,
                    contentDescription = null,
                    tint = Color(0xFF2563EB),
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        connection.name.ifBlank { connection.host },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(7.dp))
                    Box(
                        modifier = Modifier
                            .background(
                                (if (connection.protocol == com.nas.remotefiles.model.Protocol.SMB)
                                    Color(0xFF0D9488) else Color(0xFF2563EB)).copy(alpha = 0.13f),
                                RoundedCornerShape(6.dp)
                            )
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    ) {
                        Text(
                            connection.protocolLabel,
                            fontSize = 10.sp,
                            color = if (connection.protocol == com.nas.remotefiles.model.Protocol.SMB)
                                Color(0xFF0D9488) else Color(0xFF2563EB),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (isCurrent) {
                        Spacer(Modifier.width(7.dp))
                        Box(
                            modifier = Modifier
                                .background(Color(0xFF059669).copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            Text(
                                "当前",
                                fontSize = 10.sp,
                                color = Color(0xFF059669),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    if (connection.password.isEmpty()) {
                        Spacer(Modifier.width(7.dp))
                        WarnBadge("未填密码")
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    "${connection.address} · ${connection.user.ifBlank { "匿名" }}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = "更多",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("编辑") },
                        leadingIcon = { Icon(Icons.Filled.Edit, null) },
                        onClick = {
                            menu = false
                            onEdit()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("删除") },
                        leadingIcon = { Icon(Icons.Filled.Delete, null) },
                        onClick = {
                            menu = false
                            onDelete()
                        }
                    )
                }
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SettingRow(
    icon: ImageVector,
    iconBg: Color,
    title: String,
    subtitle: String = "",
    value: String,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .background(iconBg, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
            if (subtitle.isNotEmpty()) {
                Text(
                    subtitle,
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (value.isNotEmpty()) {
            Text(
                value,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(4.dp))
        }
        if (trailing != null) {
            trailing()
        } else {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SettingDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 55.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    )
}

@Composable
private fun WarnBadge(text: String) {
    Box(
        modifier = Modifier
            .background(
                MaterialTheme.colorScheme.errorContainer,
                RoundedCornerShape(6.dp)
            )
            .padding(horizontal = 6.dp, vertical = 1.dp)
    ) {
        Text(
            text,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onErrorContainer,
            fontWeight = FontWeight.SemiBold
        )
    }
}
