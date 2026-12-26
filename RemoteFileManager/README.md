# NasDock

一款安卓端 NAS 文件管理器：通过 **WebDAV / SMB** 在局域网或公网访问你的 NAS，
浏览、上传下载、内置播放影音，像船靠进码头一样把文件停靠在手机里。

- 包名：`com.nas.remotefiles`
- 最低系统：Android 7.0 (API 24)
- 技术栈：Kotlin + Jetpack Compose + Media3 ExoPlayer + OkHttp

<!-- 截图占位：把截图放进 docs/screenshots/ 后取消注释
<p align="center">
  <img src="docs/screenshots/files.png" width="260" alt="文件页" />
  <img src="docs/screenshots/transfers.png" width="260" alt="传输页" />
  <img src="docs/screenshots/mine.png" width="260" alt="我的页" />
</p>
-->

## 功能

- **多连接管理**：保存多条 WebDAV / SMB 连接（局域网 IP / DDNS 域名 / IPv6 字面量），
  启动自动进入上次使用的连接；密码经 Android Keystore 加密保存在本机，不预置、不上传
- **底部导航三栏**：文件 / 传输 / 我的
  - 文件页：连接状态卡、视频/照片/音乐/文档快捷分类、面包屑、
    当前目录搜索、按名称/时间/大小排序、列表与网格两种排列（偏好持久化）
  - 传输页：下载/上传分段，进度条，下载支持暂停/继续/重试（断点续传）
  - 我的页：连接管理、外观（跟随系统/浅色/深色）、检查更新、连接提示
- **文件操作**：新建文件夹、重命名、复制、移动、删除
- **上传**：系统文件选择器流式直传，不先落本地临时文件；传输页看进度
- **下载**：保存到手机 Download 目录，Android 10+ 走 MediaStore，无需存储权限
- **内置播放器**（ExoPlayer）：手势调亮度/音量、横滑拖进度、双击快退快进、
  长按临时加速、倍速、画面比例、上一集/下一集、音轨与字幕轨切换、
  同目录外挂字幕（.srt / .ass / .ssa / .vtt）、记忆续播、锁屏、定时关闭；
  播放数据走本机 HTTP 代理无状态 Range 取数，拖动与续播都快
- **外部播放转交**：可把文件交给 MX Player / VLC 等手机应用打开（流式，不落盘）
- **连接测试**：保存前先测试，中文报错（认证失败 / 端口不通 / 超时）
- **检查更新**：从 NAS 的检查更新目录（默认根目录下 `/NasDock`，可配置）扫描新版本 APK 并调起系统安装器；把新版 APK 放进该目录即可

## 下载

到本仓库的 [Releases](https://github.com/sany419/NasDock/releases) 页面下载最新 APK：
手机版 `NasDock-vX.Y.apk`，电视版 `NasDock-TV-vX.Y.apk`（电视盒子选 armv7 兼容包）。

## 使用

1. 在 NAS 上开启 WebDAV（群晖等常见 NAS 默认为 5005 端口，HTTPS 为 5006）或 SMB 服务
2. 打开 NasDock → 我的 → 添加连接，选协议，填 NAS 的 IP 或域名、端口、用户名、密码
3. 建议建两条连接：在家用局域网 IP 直连最快；出门在外用 DDNS 域名
   （域名 AAAA 指向 NAS 公网 IPv6 时无需 VPN / Tailscale）

> 安全建议：外网访问请优先使用 HTTPS；不要把 NAS 管理员账号当作日常文件账号，
> 建议为 WebDAV 单独建一个低权限账号。

## 构建

需要 JDK 17+ 与 Android SDK（compileSdk 34）。

```bash
# 在 local.properties 里写 sdk.dir=/path/to/android-sdk
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

也可以直接用 Android Studio 打开本工程运行。

## 说明

- 支持 WebDAV 与 SMB 两种协议，添加连接时可选
- 电视版见 `../RemoteFileManagerTV`（NasDock TV，全遥控器操作，兼容老盒子）
- 首次启动不预置任何连接与密码，全部由用户自行添加
- 删除为递归删除且无回收站，操作前请确认

## License

[MIT](../LICENSE)（仓库根目录 LICENSE 文件）。
