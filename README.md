# NasDock

Android 端 NAS 文件管理器，包含手机版与电视版两个独立工程：

| 目录 | 说明 | 技术栈 | 最低系统 |
| --- | --- | --- | --- |
| [`RemoteFileManager/`](RemoteFileManager/) | 手机版 **NasDock** | Kotlin + Jetpack Compose + Media3 ExoPlayer + OkHttp | Android 7.0 (API 24) |
| [`RemoteFileManagerTV/`](RemoteFileManagerTV/) | 电视 / 盒子版 **远程文件管理TV** | 原生 View + RecyclerView focus 系统 | Android 5.0 (API 21) |

两个工程共用同一套 NAS 访问层（`com.nas.remotefiles.net`：SMB / WebDAV / 随机读取），
界面与构建各自独立，分别打包。

## 功能概览

- 局域网 / 公网（WebDAV、WebDAV HTTPS、SMB）浏览 NAS 文件
- 上传、下载（断点续传）、新建 / 重命名 / 移动 / 复制 / 删除
- 内置播放器（ExoPlayer / VideoView），本机 HTTP 代理按 Range 流式取数，拖动秒响应
- 视频、图片、音频、文档分类与搜索
- 加密保存连接密码（Android Keystore），首次启动不预置任何连接与密码
- 从 NAS 指定目录检查新版本 APK 并拉起系统安装器（电视版 / 手机版均支持）

## 快速开始

```bash
cd RemoteFileManager   # 或 RemoteFileManagerTV
# local.properties 中写入 sdk.dir=/path/to/android-sdk
./gradlew assembleDebug
```

构建需要 JDK 17+ 与 Android SDK。也可以用 Android Studio 直接打开对应目录。

详细说明见各工程目录下的 `README.md`。

## 安全说明

- 源码中不包含任何真实服务器地址、账号密码或签名密钥
- 连接信息在运行时由用户在 App 内填写，密码经 Android Keystore 加密保存在本机
- `local.properties`、`build/`、`.gradle/`、`dist/` 均已忽略

## License

待定。
