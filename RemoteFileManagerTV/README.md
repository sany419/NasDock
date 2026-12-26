# NasDock TV

电视 / 电视盒子版，全遥控器操作。NAS 地址、账号、密码首次使用时在设置里填写（菜单键 → 设置），不预置任何个人信息。
和手机版（`../RemoteFileManager`）是同一套 NAS 访问层，界面用原生 View 重写，兼容到 Android 4.4（API 19）。

## 为什么不用手机版那套 Compose

- 电视盒子普遍停在 Android 5.x / 7.x，Compose 在低版本 + 低内存机器上不稳
- 遥控器要的是「原生焦点系统」：RecyclerView + focusable item，DPAD 上下左右天然可用
- 体积：这个版本 7 MB，手机版 20 MB

## 兼容性

| 项 | 值 |
| --- | --- |
| minSdk | 19（Android 4.4） |
| targetSdk | 30（避开老盒子的分区存储 / 包可见性限制） |
| 实测设备 | 小米电视（Android 5.1.1）、RK3528 盒子（Android 14，32 位） |

## 遥控器按键

| 按键 | 行为 |
| --- | --- |
| ↑ ↓ | 上下移动焦点 |
| OK | 进目录 / 播放 / 重试 |
| ←（返回） | 上一级目录；根目录下退出 |
| 菜单键 | 设置（NAS 地址 / 账号 / 密码、WebDAV / WebDAV加密 / SMB、改端口、回根目录） |
| 数字 0 | 刷新 |
| 播放中 ← → | 快退 / 快进 10 秒 |
| 播放中 OK | 播放 / 暂停 |
| 播放中菜单键 | 立即收起信息条（默认开播 5 秒自动隐藏，按任意键短暂重现） |

## 目录结构

```
app/src/main/java/com/nas/remotefiles/model/Models.kt    连接 / 条目模型（与手机版共用源码，直接复制）
app/src/main/java/com/nas/remotefiles/net/*.kt            SMB(jcifs-ng) + WebDAV(OkHttp) + 随机读取
app/src/main/java/com/nas/remotefilestv/
├── Prefs.kt              NAS 配置（地址/账号用户填写、密码加密存储）+ 协议/端口/上次目录
├── Fmt.kt                文件类型 / 大小 / 时间 / 错误文案
├── Installer.kt          下载目录、安装包版本校验、拉起系统安装器
├── FileAdapter.kt        RecyclerView 适配器（焦点即选中）
├── BrowserActivity.kt    主界面：列表、进入、返回、设置弹窗、下载 / 安装
├── PlayerActivity.kt     播放器：VideoView + 本机 HTTP 流
├── ImageActivity.kt      看图：左右翻页，采样解码防 OOM
└── LocalHttpServer.kt    把远端文件挂成 http://127.0.0.1:port/f/<key>，支持 Range
```

## 下载与安装 APK

点 APK 会弹「安装应用包」：`下载并安装` / `只下载` / `取消`（默认焦点在「下载并安装」）。
下载落到 `/sdcard/Download/` 下的应用目录，带进度条和「已下载 / 总大小」，
下完校验字节数与列表里的大小一致才继续。

安装这一步在电视上最容易翻车，两个坑都踩过了：

1. **Android 7.0 以下必须用 `file://`**。小米电视 5.1.1 的 `MiTVPackageInstaller`
   给 `content://` 会静默失败 —— `startActivity` 抛异常，界面起不来，
   App 只能报「这台电视没有安装器」。7.0 以上才走 FileProvider 的 `content://`
   （那时 `file://` 会触发 `FileUriExposedException`）。
2. **不能靠 `Settings.Secure.INSTALL_NON_MARKET_APPS` 判断**。老系统读这个值是只读的，
   而且安装器自己会弹「未知来源」引导；8.0+ 才改用 `canRequestPackageInstalls()`。

另外 `-25 / INSTALL_FAILED_VERSION_DOWNGRADE` 是「装了个比已装版本更旧的包」。
现在下载完会先用 `getPackageArchiveInfo` 读包里的 versionCode，
比已装版本低就直接弹提示，不再让用户对着「安装失败」猜原因。

## 视频为什么能"边播边取"

老盒子上的播放器只认 http / 本地文件，不认 SMB 随机读。所以：

1. `LocalHttpServer` 在 127.0.0.1 上开一个随机端口，把文件注册成 `/f/<key>`
2. 播放器请求 `Range: bytes=a-b`，服务端就从 `RandomAccessSource` 读 a..b 吐回去
   （SMB 走 `SmbRandomAccessFile.seek`，WebDAV 走 Range 分块 + LRU 缓存）
3. 播放器拖进度 → 新的一次 Range 请求 → 立刻响应，不落盘

踩过的坑：读 HTTP 请求头时，`\r\n\r\n` 的判断必须把刚读到的字符算进去，
否则会多等一个字节（GET 没有 body），表现就是播放器一直转圈直到超时。

## 构建

```bash
export JAVA_HOME=<JDK 17+ 路径>
./gradlew assembleDebug
# 产物 app/build/outputs/apk/debug/app-debug.apk
```

## 下载

到仓库 [Releases](https://github.com/sany419/NasDock/releases) 下载 `NasDock-TV-vX.Y.apk`。

## 版本记录

- **v1.3.2**：新增检查更新。菜单键 → 检查更新，通过当前连接（WebDAV/SMB）扫描更新目录（默认 NAS 根下 `/NasDock`，与手机版一致，可在菜单里修改），发现更高版本的 `NasDock-TV-vX.Y.Z.apk` 时提示下载并安装；已是最新、目录不存在、未设置连接时给出明确提示。播放器遥控器左右键改为一次快退/快进 30 秒（带进度提示），无倍速播放。
- **v1.3.1**：文件排列可切换（大图标网格 / 小图标网格 / 列表），遥控器数字键 1 循环切换，偏好持久化。
- **v1.3.0**：改名 NasDock TV，换船锚图标；NAS 地址/账号改为设置里填写，不再写死、不预置连接。

- **v1.1.9**：修复「按 OK 要两次以上才能进目录」。v1.1.2 起为防误触把文件夹改成双击（要求同目录两次 OK 间隔 < 700ms），但和 300ms 的 keycode 去重窗口冲突：连按过快两下都被去重吞掉、按太慢又超 700ms，导致经常要按三次才偶尔进得去。现改回**单击一次 OK 即进目录**，300ms 去重只保留用于吞掉电视 ROM 一次物理 OK 派发的第二个 keycode（DPAD_CENTER+ENTER），不会重复触发 load。播放 / 看图 / 装 APK / 下载 / 设置逻辑不变。
- **v1.1.6**：根治「拖动进度条后只播几秒又卡」（v1.1.4 / v1.1.5 均未触及真正根因）。先用真实 NAS 排除服务端：seek 形态（非对齐 offset、开区间 `Range: bytes=X-`、连续拖动、并发、30 次重复）全部 206、0.02~0.12s、从不忽略 Range。真因是取数层把「补齐整块」的多次续读、最长 45 秒循环塞进了本机转发层的一次 read，公网偶发静默 stall 时播放器等待写数据被拖到 8~32 秒而判定流损坏停播。两端共用的 `net/RandomAccess.kt` 重构为「前台有界取数 + 后台续读预取」：前台只发一次带 `callTimeout` 硬上限的 Range、读到任意字节立刻返回；补齐残块 / 多次续读 / 退避重试 / 预取下一块全移到 `dav-prefetch` 后台线程，seek 后自动跟随新位置；`LocalHttpServer` 承诺的固定长度仍保证写满。内存仿真验证 seek 乱序读 + 残块续补 + 注入失败下逐字节 MD5 正确、无假 EOF。加诊断日志（logcat 过滤 `TvHttp`）。局域网同样受益。
- **v1.1.5**：再次修复「用公网播放大视频仍会播几秒就断」（v1.1.4 未根治）。诊断排除网络本身（真实 NAS 公网单流 76MB/s、分块 285/285 全完整），真因是取数层把网络抖动变成了播放器眼里的「流损坏 / 文件结束」。两端共用的 `net/RandomAccess.kt`：`fetchBlock` 改为**有进展就无限续读**、残缺块记住有效长度并从缺口断点续补、只有连续 12 次零进展/单块 45 秒预算才停，绝不因固定重试次数用尽而抛错；手机 `StreamProvider.onRead` 把异常/`0` 全部在内部消化、只有真 EOF 才返回 0；电视 `LocalHttpServer` 承诺的固定长度一定写满，读失败不再提前关连接被播放器判流损坏。已用内存注入 5 种掐断模式读取整个文件，MD5 逐字节一致。局域网同样受益。

- **v1.1.4**：修复「用公网连接播放大视频只播几秒就断」（电视连接若改成 NAS 公网 IPv6 时）。两端共用的 `net/RandomAccess.kt` 里 `WebDavRandomSource.fetchBlock` 改为手动读满 + 块内续读 + 最多 5 次重试，公网掐断自动补齐不再整块丢弃；单次 read 最多一次网络拉取；后台预取下一块 + 缓存 16→24 块（4→6MB）；退化顺序流断流后从断点续读。`LocalHttpServer` 读失败改为重试而非提前关连接（已发 Content-Length，提前断会被播放器判流损坏）。已用真实 NAS 注入连续 3 次中途掐断验证，续读补齐后 MD5 与完整拉取一致。局域网播放同样受益。
- **v1.1.3**：去掉单击文件夹时的「再按一次 OK 打开」提示，单击只静默选中，双击逻辑不变（同目录、间隔 < 0.7s 才进入）。
- **v1.1.2**：打开文件夹改成双击。单击文件夹只选中（v1.1.2 曾提示「再按一次 OK 打开」，v1.1.3 已去掉），连按两次 OK（同目录、间隔 < 0.7s）才真正进入；视频 / 图片 / APK / 下载仍单击触发。另加 300ms 点击去重，规避这台电视一次 OK 派发 DPAD_CENTER+ENTER 两次事件被当两次点击。
- **v1.1.1**：播放信息条不再常驻。开播 5 秒后自动隐藏；按 OK / 方向键会短暂重现 5 秒；暂停时也自动隐藏；菜单键可立即收起。加载中与出错提示仍常驻，避免黑屏看不出状态。
- **v1.1**：电视上直接装 APK（下载并安装 / 只下载 / 取消），任意文件可下载到本机；安装前校验版本，避免 `-25` 降级报错；老 Android 用 `file://` 拉起安装器。
- **v1.0**：首个电视版。
