package com.nas.remotefiles.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nas.remotefiles.DownloadManager
import com.nas.remotefiles.DownloadTask
import com.nas.remotefiles.UploadManager
import com.nas.remotefiles.UploadState
import com.nas.remotefiles.UploadTask

/**
 * v1.45 传输页：底部导航一级页。下载（断点续传，暂停/继续/重试）与
 * 上传（进度展示，WebDAV PUT 不支持暂停）分段切换。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransfersScreen() {
    val context = LocalContext.current
    val downloads by DownloadManager.tasks.collectAsState()
    val uploads by UploadManager.tasks.collectAsState()
    var tab by remember { mutableStateOf(0) } // 0 下载 1 上传
    var deleteTarget by remember { mutableStateOf<DownloadTask?>(null) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(
                    "传输",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
            },
            actions = {
                val hasFinished = if (tab == 0) downloads.any { it.isFinished }
                else uploads.any { it.isFinished }
                if (hasFinished) {
                    TextButton(onClick = {
                        if (tab == 0) DownloadManager.clearFinishedRecords()
                        else UploadManager.clearFinished()
                    }) { Text("清除记录", fontSize = 13.sp) }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background
            )
        )

        // 分段切换：下载 · N / 上传 · N
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                .padding(4.dp)
        ) {
            SegmentTab(
                text = "下载" + if (downloads.isNotEmpty()) " · ${downloads.size}" else "",
                selected = tab == 0,
                modifier = Modifier.weight(1f)
            ) { tab = 0 }
            SegmentTab(
                text = "上传" + if (uploads.isNotEmpty()) " · ${uploads.size}" else "",
                selected = tab == 1,
                modifier = Modifier.weight(1f)
            ) { tab = 1 }
        }
        Spacer(Modifier.height(12.dp))

        if (tab == 0) {
            if (downloads.isEmpty()) {
                TransferEmpty(
                    icon = { Icon(Icons.Filled.CloudDownload, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline) },
                    title = "还没有下载任务",
                    hint = "在文件右侧「⋮」→「下载到手机」即可开始"
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(downloads, key = { it.id }) { t ->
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
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(14.dp)) {
                                Text(
                                    "下载保存在手机 Download 目录",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    "断点续传 · 暂停后可继续，不用重新下载",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                }
            }
        } else {
            if (uploads.isEmpty()) {
                TransferEmpty(
                    icon = { Icon(Icons.Filled.CloudUpload, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline) },
                    title = "还没有上传任务",
                    hint = "在文件页点顶栏的上传图标即可开始"
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(uploads, key = { it.id }) { t ->
                        UploadTaskCard(t = t, onRemove = { UploadManager.remove(t.id) })
                    }
                }
            }
        }
    }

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
private fun SegmentTab(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .background(
                if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                RoundedCornerShape(9.dp)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun TransferEmpty(icon: @Composable () -> Unit, title: String, hint: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            icon()
            Spacer(Modifier.height(10.dp))
            Text(title, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Text(hint, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun UploadTaskCard(t: UploadTask, onRemove: () -> Unit) {
    val statusColor = when (t.state) {
        UploadState.RUNNING -> MaterialTheme.colorScheme.primary
        UploadState.DONE -> Color(0xFF059669)
        UploadState.FAILED -> MaterialTheme.colorScheme.error
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(Color(0xFF2563EB).copy(alpha = 0.12f), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.CloudUpload, contentDescription = null,
                        modifier = Modifier.size(21.dp), tint = Color(0xFF2563EB)
                    )
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        t.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        t.detail(), fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                if (t.state == UploadState.RUNNING && t.size > 0) {
                    Text(
                        "${t.percent}%", fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold, color = statusColor
                    )
                }
                if (t.isFinished) {
                    TextButton(
                        onClick = onRemove,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            Icons.Filled.Delete, contentDescription = "移除记录",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            }
            Spacer(Modifier.height(9.dp))
            if (t.state == UploadState.RUNNING && t.size <= 0) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = statusColor
                )
            } else {
                LinearProgressIndicator(
                    progress = if (t.state == UploadState.DONE) 1f else t.fraction,
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = statusColor
                )
            }
        }
    }
}
