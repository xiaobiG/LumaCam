镜泊适用于 Android 8.0 及以上。下载下方 `.apk` 安装，`-source.zip` 为对应源码，`SHA256SUMS` 用于核对两个文件。

### 本版新增

- 静音持续录像，支持熄屏分段保存和通知栏停止。
- 手机逐次授权的网页双向对讲。按住说话，松开收听。
- 将 H.264 视频推送到自有 RTMP / SRT 服务器。
- 基于连通区域和噪声自适应的移动侦测过滤。

正式包 `dev.lumacam.app.release` 与早期调试包并存，数据独立。卸载旧应用前请先导出需要的录像。RTSP、RTMP 和此版本的 SRT 未加密，仅限可信网络。真机长时录制和语音质量可能因设备而异。

[使用说明](https://github.com/xiaobiG/LumaCam/blob/main/docs/guide.md) · [签名核验](https://github.com/xiaobiG/LumaCam/blob/main/docs/releasing.md) · [GPL-3.0-only](https://github.com/xiaobiG/LumaCam/blob/main/LICENSE)
