# 镜泊 LumaCam

[![Android](https://github.com/xiaobiG/LumaCam/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/xiaobiG/LumaCam/actions/workflows/android.yml)
[![Release](https://img.shields.io/github/v/release/xiaobiG/LumaCam)](https://github.com/xiaobiG/LumaCam/releases/latest)
[![License](https://img.shields.io/badge/license-GPL--3.0--only-11705a)](LICENSE)
![Android 8+](https://img.shields.io/badge/Android-8.0%2B-11705a)

用一台 Android 手机拍摄，在另一台手机或电脑浏览器上查看。通过附近发现或扫码配对，用 WebRTC 直连观看。离线人形侦测、事件时间轴、录像加密和空间管理都在手机上完成。无需注册账号，默认只在本机预览。

[下载正式版](https://github.com/xiaobiG/LumaCam/releases/latest) · [使用说明](docs/guide.md) · [签名核验](docs/releasing.md) · [隐私与权限](docs/privacy.md) · [更新记录](CHANGELOG.md)

![镜泊网页端的配对界面](docs/viewer.png)

## 第一次连接

1. 两台设备接入同一个可信 Wi-Fi。在拍摄手机上进入「取景」，允许使用相机，点「开启局域网分享」。
2. 两台手机都使用 1.4.0 时，在分享面板点「允许附近发现」。观看手机点「查找附近设备」或打开「设备」，选择目标，逐组核对两边的标识。也可以直接用「扫码连接镜泊」。
3. 使用电脑时，打开分享面板上的 HTTPS 地址，先核对自签名证书的完整 SHA-256 指纹。无法核对时请改用镜泊扫码。
4. 确认无误后输入手机显示的 8 位一次性配对码。取景端离开前台会停止分享。要使用网页对讲，请在分享前进入拍摄设置，允许本次对讲。

正式版支持 Android 8.0 及以上，1.3.0 正式版可直接升级。正式包与早期调试包可以并存，数据独立。卸载旧版本前请先导出需要保留的内容。

## 能做什么

| 场景 | 操作与限制 |
| --- | --- |
| 附近发现 | 只在取景手机授权本次分享可见后公布服务。观看手机无需相机权限。核对标识不一致时请停止配对。 |
| 临时查看 | 通过 HTTPS 配对，支持暂停、镜像、全屏和网页抓图。二维码不含配对码。 |
| 低延迟观看 | 浏览器配对后点「低延迟视频」。每次限一个直连，默认静音。允许本次对讲后可选实时收音。直连失败自动恢复普通画面。 |
| 网页对讲 | 手机逐次授权，网页主动加入。按住说话，松开收听。每次限一名对讲用户。 |
| 记录移动事件 | 本机分析亮度变化、噪声与连通区域。可选中心区域和灵敏度，保存事件照片和短片。 |
| 离线人形侦测 | 拍摄设置中开启，再点「人形」。使用随包模型在手机上判断画面是否有人。无需联网，不识别身份。 |
| 事件时间轴 | 「回看 → 事件时间轴」按日期、类型和小时查找，同一事件中的照片和视频可分别打开。 |
| 本机加密 | 拍摄设置中启用后，新照片和录像按文件加密。旧文件保持原状。**卸载或清除数据会丢失密钥，重要内容请先导出。** |
| 循环录像 | 选择分段时长和保留段数。可以保护重要片段。达到上限会删除最早的未保护循环片段。 |
| 熄屏录像 | 从「更多」开启持续录像。每 10 分钟或约 1.9 GB 另存一段，静音，通知栏可停止。默认保留历史文件。 |
| 管理空间 | 「回看 → 存储空间」查看占用，按天数、录像总量或预留空间预览清理范围。自动清理默认关闭，循环录像按段数轮换仍生效。 |
| 回看与保护 | 横滑筛选分类，按日期查看。打开循环或持续录像后点盾牌保护。已保护、手动、照片和事件不参与自动清理。 |
| 连接摄像头 | ONVIF 发现与配置导入，RTSP 单路播放或两到四路同屏。 |
| 接入录像机或推流服务器 | 通过 RTSP/TCP 输出 H.264，或向指定服务器推送 RTMP、SRT 单视频轨。 |

请确保拍摄对象知情同意。RTSP、RTMP 和当前 SRT 配置没有传输加密。仅在可信网络使用，不要在地址中填写密码或密钥，不要将服务端口暴露到公网。详见[安全说明](SECURITY.md)。

## 从源码构建

准备 JDK 17、Android SDK Platform 36 和 Build Tools 35.0.0，配置 `ANDROID_HOME` 或直接用 Android Studio 打开项目。首次构建需要联网下载依赖。

```sh
git clone https://github.com/xiaobiG/LumaCam.git
cd LumaCam
./gradlew testDebugUnitTest lintDebug assembleDebug
```

调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。运行 `./gradlew assembleRelease` 可生成未签名正式包。项目使用固定版本的 Gradle Wrapper 和 Android Gradle Plugin，JitPack 仅用于 RootEncoder。

| 代码入口 | 职责 |
| --- | --- |
| [CameraSession](app/src/main/java/dev/lumacam/app/CameraSession.java)、[Motion](app/src/main/java/dev/lumacam/app/Motion.java)、[RecordingService](app/src/main/java/dev/lumacam/app/RecordingService.java) | 取景、事件侦测与持续录像 |
| [StreamServer](app/src/main/java/dev/lumacam/app/StreamServer.java)、[Intercom](app/src/main/java/dev/lumacam/app/Intercom.java)、[网页端](app/src/main/assets/) | HTTPS 分享、配对与对讲 |
| [RtcLink](app/src/main/java/dev/lumacam/app/RtcLink.java)、[RtcSignal](app/src/main/java/dev/lumacam/app/RtcSignal.java) | WebRTC 音视频和局域网直连 |
| [PersonDetector](app/src/main/java/dev/lumacam/app/PersonDetector.java)、[Timeline](app/src/main/java/dev/lumacam/app/Timeline.java) | 离线推理与事件分组 |
| [VaultFile](app/src/main/java/dev/lumacam/app/VaultFile.java)、[Vault](app/src/main/java/dev/lumacam/app/Vault.java) | 分块加密、设备密钥与录像写入 |
| [RtspServer](app/src/main/java/dev/lumacam/app/RtspServer.java)、[Publisher](app/src/main/java/dev/lumacam/app/Publisher.java) | H.264 输出与推流 |
| [Nearby](app/src/main/java/dev/lumacam/app/Nearby.java)、[LanPeer](app/src/main/java/dev/lumacam/app/LanPeer.java)、[LinkActivity](app/src/main/java/dev/lumacam/app/LinkActivity.java) | 附近发现、记录校验与配对 |
| [ArchivePanel](app/src/main/java/dev/lumacam/app/ArchivePanel.java)、[Retention](app/src/main/java/dev/lumacam/app/Retention.java)、[StorageJobs](app/src/main/java/dev/lumacam/app/StorageJobs.java) | 回看、清理预演与文件保护 |
| [Onvif](app/src/main/java/dev/lumacam/app/Onvif.java)、[WallActivity](app/src/main/java/dev/lumacam/app/WallActivity.java) | 设备接入与多路播放 |
| [QA](qa/README.md)、[Actions](.github/workflows/android.yml) | 自动化检查、模拟器验收、签名与发布 |

## 贡献与授权

欢迎提交带复现步骤的问题和测试充分的改进。请先阅读[贡献指南](CONTRIBUTING.md)。请通过 [GitHub 私密漏洞报告](https://github.com/xiaobiG/LumaCam/security/advisories/new) 提交安全问题。

镜泊采用 [GNU GPL 3.0 单一版本](LICENSE)（SPDX `GPL-3.0-only`）。分发修改后的程序时须遵守相同许可证的要求，并按规定向接收者提供对应源码。依赖的授权见[第三方声明](THIRD_PARTY.md)。

## English

LumaCam is an Android camera and LAN viewer with opt-in local discovery, HTTPS pairing, direct WebRTC streaming, optional push-to-talk, offline person detection, an event timeline, encrypted local recording, ONVIF discovery and RTSP playback. Compare the four groups on both phones before entering the one-time pairing code. The viewer can discover nearby cameras without camera access. The adaptive Android UI includes a storage breakdown and a cleanup preview. Automatic cleanup is off by default. Loop recording has its own clip count limit. Protect clips you want to keep. Export important recordings before uninstalling or clearing app data. Encrypted recordings depend on a device-bound key. It can also send H.264 video to an RTMP or SRT server. The current UI is in Simplified Chinese. Use these unencrypted transports only on trusted networks. The [latest release](https://github.com/xiaobiG/LumaCam/releases/latest) contains the signed APK, matching source and checksums.
