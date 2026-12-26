# NasDock

安卓端 NAS 文件管理器：通过 **WebDAV / SMB** 访问你的 NAS，浏览、上传下载、内置播放影音。

- **手机版**（`RemoteFileManager/`）：Kotlin + Jetpack Compose，Android 7.0+，多连接、快捷分类、传输管理、内置视频/音乐播放器。详见 [RemoteFileManager/README.md](RemoteFileManager/README.md)
- **电视版 NasDock TV**（`RemoteFileManagerTV/`）：原生 View + 全遥控器操作，兼容 Android 4.4 老盒子。详见 [RemoteFileManagerTV/README.md](RemoteFileManagerTV/README.md)

<!-- 截图占位：把截图放进 docs/screenshots/ 后取消注释
<p align="center">
  <img src="docs/screenshots/files.png" width="260" alt="文件页" />
  <img src="docs/screenshots/transfers.png" width="260" alt="传输页" />
  <img src="docs/screenshots/mine.png" width="260" alt="我的页" />
</p>
-->

## 下载

到 [Releases](https://github.com/sany419/NasDock/releases) 下载最新 APK：
手机版 `NasDock-vX.Y.apk`，电视版 `NasDock-TV-vX.Y.apk`。

## 安全说明

- 不预置任何连接、地址与密码，全部由用户自行添加
- 连接密码经 Android Keystore 加密保存在本机
- 外网访问建议使用 HTTPS，并为文件访问单独建低权限账号

## License

[MIT](LICENSE)
