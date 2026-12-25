package com.nas.remotefiles.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.Protocol
import com.nas.remotefiles.net.RemoteFsFactory
import com.nas.remotefiles.util.friendlyError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditConnectionScreen(
    initial: Connection,
    onDismiss: () -> Unit,
    onSave: (Connection) -> Unit
) {
    var protocol by remember { mutableStateOf(initial.protocol) }
    var name by remember { mutableStateOf(initial.name) }
    var host by remember { mutableStateOf(initial.host) }
    var port by remember { mutableStateOf(initial.port.toString()) }
    var share by remember { mutableStateOf(initial.share) }
    var user by remember { mutableStateOf(initial.user) }
    var password by remember { mutableStateOf(initial.password) }
    var https by remember { mutableStateOf(initial.https) }
    var domain by remember { mutableStateOf(initial.domain) }
    var useSmb1 by remember { mutableStateOf(initial.useSmb1) }
    var trustSelfSigned by remember { mutableStateOf(initial.trustSelfSigned) }
    var showPassword by remember { mutableStateOf(false) }

    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testOk by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun current(): Connection = initial.copy(
        protocol = protocol,
        name = name.trim(),
        host = host.trim(),
        port = port.toIntOrNull() ?: Connection.defaultPort(protocol, https),
        share = share.trim(),
        user = user.trim(),
        password = password,
        useSmb1 = if (protocol == Protocol.SMB) useSmb1 else false,
        domain = if (protocol == Protocol.SMB) domain.trim() else "",
        https = https,
        trustSelfSigned = trustSelfSigned
    )

    val canSave = host.isNotBlank() && (port.toIntOrNull() ?: 0) in 1..65535

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                if (initial.host.isBlank() && initial.name.isBlank()) "新建连接" else "编辑连接",
                                fontWeight = FontWeight.SemiBold
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Filled.Close, contentDescription = "关闭")
                            }
                        },
                        actions = {
                            Button(
                                onClick = { onSave(current()) },
                                enabled = canSave,
                                modifier = Modifier.padding(end = 8.dp),
                                shape = RoundedCornerShape(10.dp)
                            ) { Text("保存") }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background
                        )
                    )
                }
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 6.dp)
                ) {
                    FormCard(title = "连接") {
                    Text(
                        "协议",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilterChip(
                            selected = protocol == Protocol.WEBDAV,
                            onClick = {
                                if (protocol != Protocol.WEBDAV) {
                                    protocol = Protocol.WEBDAV
                                    if (port == "445") port = Connection.defaultPort(Protocol.WEBDAV, https).toString()
                                    testResult = null
                                }
                            },
                            label = { Text("WebDAV") }
                        )
                        FilterChip(
                            selected = protocol == Protocol.SMB,
                            onClick = {
                                if (protocol != Protocol.SMB) {
                                    protocol = Protocol.SMB
                                    if (port == "5005" || port == "5006") port = "445"
                                    testResult = null
                                }
                            },
                            label = { Text("SMB") }
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (protocol == Protocol.SMB)
                            "SMB 2/3（445 端口，局域网直连 NAS 共享文件夹）"
                        else
                            "WebDAV（5005 端口，局域网 / 域名双通道）",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("名称") },
                        leadingIcon = { Icon(Icons.Filled.Storage, contentDescription = null) },
                        placeholder = { Text("例如：我的 NAS") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = host,
                        onValueChange = {
                            host = it
                            testResult = null
                        },
                        label = { Text("IP / 域名") },
                        leadingIcon = { Icon(Icons.Filled.Language, contentDescription = null) },
                        placeholder = { Text("192.168.1.100 或 nas.example.com（也可填 IPv6）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = port,
                            onValueChange = { v -> if (v.all { it.isDigit() } && v.length <= 5) port = v },
                            label = { Text("端口") },
                            leadingIcon = { Icon(Icons.Filled.Tag, contentDescription = null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(120.dp)
                        )
                        OutlinedTextField(
                            value = share,
                            onValueChange = { share = it },
                            label = { Text(if (protocol == Protocol.SMB) "共享名 / 路径" else "WebDAV 路径（可留空）") },
                            leadingIcon = { Icon(Icons.Filled.Folder, contentDescription = null) },
                            placeholder = { Text(if (protocol == Protocol.SMB) "例如 video（留空列出全部共享）" else "例如 /dav") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    }
                    Spacer(Modifier.height(14.dp))
                    FormCard(title = "账号") {
                    OutlinedTextField(
                        value = user,
                        onValueChange = { user = it },
                        label = { Text("用户名") },
                        leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("密码") },
                        leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Text(if (showPassword) "隐藏" else "显示", fontSize = 11.sp)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (protocol == Protocol.SMB) {
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = domain,
                            onValueChange = { domain = it },
                            label = { Text("域 / 工作组（可选）") },
                            leadingIcon = { Icon(Icons.Filled.Language, contentDescription = null) },
                            placeholder = { Text("家用 NAS 一般留空") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    }
                    Spacer(Modifier.height(14.dp))
                    FormCard(title = "安全") {
                    if (protocol == Protocol.SMB) {
                        SwitchRow(
                            title = "兼容 SMB1",
                            subtitle = "老设备只支持 SMB1 时打开；默认 SMB 2/3，更安全也更快",
                            checked = useSmb1,
                            onChange = {
                                useSmb1 = it
                                testResult = null
                            }
                        )
                    } else {
                    SwitchRow(
                        title = "使用 HTTPS",
                        subtitle = "NAS 开了 WebDAV 的 SSL 时打开（群晖 5006 端口）",
                        checked = https,
                        onChange = {
                            https = it
                            if (port == "5005" || port == "5006") port = if (it) "5006" else "5005"
                            testResult = null
                        }
                    )

                    // NAS 自带的 WebDAV 证书基本都是自签的，系统默认拒绝；
                    // 这里按连接单独放行，只影响这一条连接
                    if (https) {
                        Spacer(Modifier.height(10.dp))
                        SwitchRow(
                            title = "信任自签名证书",
                            subtitle = "自签 HTTPS 连不上时打开；只对这一条连接放行，其它连接不受影响",
                            checked = trustSelfSigned,
                            onChange = {
                                trustSelfSigned = it
                                testResult = null
                            }
                        )
                    }
                    }

                    }
                    Spacer(Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = {
                                testing = true
                                testResult = null
                                val c = current()
                                scope.launch {
                                    // 建连、列目录、关连接全都必须在 IO 线程：
                                    // jcifs 的 SmbFile / close() 都会发网络包，主线程会抛 NetworkOnMainThreadException
                                    val res = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val fs = RemoteFsFactory.create(c)
                                            try {
                                                fs.list("")
                                            } finally {
                                                runCatching { fs.close() }
                                            }
                                        }
                                    }
                                    res.onSuccess { items ->
                                        testOk = true
                                        testResult = if (items.isEmpty()) {
                                            "连接成功，但根目录没有可见的文件夹（账号可能没有权限）"
                                        } else {
                                            "连接成功，发现 ${items.size} 个：" +
                                                items.take(6).joinToString("、") { it.name } +
                                                if (items.size > 6) " …" else ""
                                        }
                                    }.onFailure { e ->
                                        testOk = false
                                        testResult = "失败：" + friendlyError(e)
                                    }
                                    testing = false
                                }
                            },
                            enabled = !testing && canSave,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            if (testing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(if (testing) "正在连接…" else "测试连接")
                        }
                    }

                    testResult?.let { r ->
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (testOk) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.errorContainer,
                                    RoundedCornerShape(10.dp)
                                )
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                if (testOk) Icons.Filled.CheckCircle else Icons.Filled.Error,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = if (testOk) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.error
                            )
                            Spacer(Modifier.width(9.dp))
                            Text(
                                r,
                                fontSize = 12.5.sp,
                                color = if (testOk) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }

                    Spacer(Modifier.height(40.dp))
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** v1.45 表单分组卡片 */
@Composable
private fun FormCard(title: String, content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}
