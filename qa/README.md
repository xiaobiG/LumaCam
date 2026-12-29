# 验收环境

请在隔离的 Android 模拟器上使用虚拟摄像头、模拟声音和本机接收服务。不要将实际配对码、临时口令、原始 UI 树或设备地址上传至仓库。以下命令在项目根目录执行。

## 本地回归

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assembleRelease
adb -s "$LUMA_EMULATOR" install -r -t app/build/outputs/apk/debug/app-debug.apk
adb -s "$LUMA_EMULATOR" install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s "$LUMA_EMULATOR" shell am instrument -w dev.lumacam.app.test/androidx.test.runner.AndroidJUnitRunner
```

将 `LUMA_EMULATOR` 设为专用模拟器的 adb 序列号。模拟器需有私有 IPv4 的模拟 Wi-Fi，支持 Android Keystore、H.264 解码和本机组播。测试包含 TLS 指纹不匹配、二维码配对、快速关闭后端口复用、ONVIF 发现去重、RTSP 播放首帧、LiteRT 负例、Android Keystore、加密代理文件回填、片段保护和 Media3 跨块跳读。

### 发现、清理与界面

- 未授权相机、未开启自动清理时运行整套测试，核对 `NearbyUiTest`、`ArchiveUiTest` 与 `LocalShareTest` 中的窗口关闭测试均实际执行。满足不了前提时它们会跳过。只使用专用测试环境。首次进入设备页应自动搜索，停留约 12 秒后刷新按钮恢复。检查未确认标识前没有配对码输入框。
- `NearbyTest` 在同一模拟器注册和发现真实系统服务，验证证书和合成帧。另用两台已获授权的测试手机验证跨设备组播、重连、关闭发现、访客网络和切换网络。模拟器自发现不能代替跨设备验收。
- `ArchiveAndroidTest` 用独立的临时目录和偏好测试真实清理队列，覆盖默认关闭、保存规则、读取占用、范围变化和关闭。JVM 测试还覆盖候选清单变化、受保护片段、符号链接、时间与空间边界。只在专用合成文件上确认永久删除。
- 在竖屏、横屏和宽屏上检查取景、设备、回看和时间轴。用 320 dp 窗口和 1.5 倍字号复测按钮和筛选。开启加密后进行一次持续录像，切到桌面再返回。停止、播放、保护，确认该片段从「持续」移到「已保护」，且缩略图只显示锁。
- 对照「存储空间」的分类数量和预览清单，取消后确认文件不变。升级前后检查旧版手动和持续视频依然归为普通录像。保留循环段数与自动清理同时开启的回归用例。

若要同时验证正例，可在安装调试包后、运行测试前，将 Google MediaPipe 的公开测试图从本地送入专用模拟器的调试缓存。先核对 SHA-256。样图和模拟器数据均不应提交。若没有安装该文件，模型测试只验证合成负例。

```sh
curl -fLsS https://storage.googleapis.com/mediapipe-assets/pose.jpg -o "${TMPDIR:-/tmp}/pose-fixture.jpg"
echo "c8a830ed683c0276d713dd5aeda28f415f10cd6291972084a40d0d8b934ed62b  ${TMPDIR:-/tmp}/pose-fixture.jpg" | shasum -a 256 -c - &&
  adb -s "$LUMA_EMULATOR" shell 'run-as dev.lumacam.app sh -c "cat > cache/pose-fixture.jpg"' < "${TMPDIR:-/tmp}/pose-fixture.jpg"
```

## 网页与对讲

需要 Node.js、Playwright、Chromium、adb 和模拟器中的 toybox nc。让 Node.js 能找到 `playwright` 模块。在取景端开启分享并保持面板可见。使用标准 AVD 网络，将 `LUMA_IP` 设为模拟器自身的 Wi-Fi 地址，`LUMA_RELAY` 设为未占用的高位端口。在独立终端启动仅供本机使用的转发。

```sh
adb -s "$LUMA_EMULATOR" forward "tcp:$LUMA_RELAY" "tcp:$LUMA_RELAY"
adb -s "$LUMA_EMULATOR" shell "toybox nc -s 127.0.0.1 -p $LUMA_RELAY -L toybox nc $LUMA_IP 8443"
```

另一终端使用同一组环境变量。脚本在输入配对码前核对手机指纹。Chromium 使用模拟麦克风，不请求真实输入设备。

```sh
mkdir -p verification/browser
LUMA_TEST_BACKGROUND=1 node qa/viewer-e2e.cjs verification/browser
```

首次运行使用默认关闭对讲的分享。再次从取景设置允许对讲，重新开启分享并加上 `LUMA_TEST_TALK=1`，检查授权、独占会话、PCM 双向收发、松开、挂断和 Home 断连。截图与下载仅用于本地验收。完成后停止 nc 并运行 `adb -s "$LUMA_EMULATOR" forward --remove "tcp:$LUMA_RELAY"`。

### WebRTC 直连

仅在使用标准模拟网络的独立 AVD 上运行。模拟器的控制台 UDP 转发指向虚拟以太网接口，脚本通过模拟器内的 toybox nc 将数据送到模拟 Wi-Fi。测试端将收到的候选地址映射到本机环回端口。请指定一组空闲高位端口的起始值，保持分享面板可见。

```sh
mkdir -p verification/rtc
LUMA_TEST_RTC=1 LUMA_ICE_PORT=19628 LUMA_TEST_BACKGROUND=1 node qa/viewer-e2e.cjs verification/rtc
```

重新开启允许对讲的分享，另加 `LUMA_TEST_TALK=1` 再运行一次。测试要求浏览器实际显示画面且解码至少 10 帧。静音连接不得有音轨，收音连接需收到超过 3 个音频包。检查错误会话不能挂断、收音时不能开启对讲、拒绝心跳后恢复普通画面。脚本结束会撤销本次 UDP 映射。中断后用 `adb -s "$LUMA_EMULATOR" emu redir list` 复核。模拟音频只验证传输，无法证明真实音质。

重新配对后，前后台切换测试需先等新的视频响应和实际帧统计，再按 Home。浏览器报告中断时立即检查 HTTPS 监听已关闭。设备测试还会在分享窗口移除时核对会话已失效。

## 其他场景

- `python3 qa/rtsp_fixture.py 1` 用 FFmpeg 在环回端口 18555 提供合成 H.264 视频。参数 2 和 3 分别使用接下来的两个端口。启动 `python3 qa/onvif_fixture.py` 后可在模拟器手动填写 `10.0.2.2:18880`，导入三路虚拟设备。
- 手机 RTSP 服务开启后，使用类似的环回中继指向 8554，保持服务面板可见，执行 `python3 qa/rtsp_check.py`。需要 FFprobe。
- 先保留一张普通照片，再启用加密，分别抓拍、手动录像、开启循环录像与持续录像。检查旧照片、密文回放和定位，确认导出提醒，使用 FFmpeg 对导出副本完整解码。只在合成数据上测试。
- 时间轴需核对跨天、筛选、无事件、单独照片与短片、成对的同类事件。检查横竖屏和放大字体。
- 持续录像需覆盖通知禁用、熄屏超过 10 分钟、通知停止、逐段解码与低空间中断。推流需用环回接收器分别验证 RTMP 和 SRT 的 H.264 帧，离开前台后确认接收停止。
- 模拟器测试不能覆盖所有厂商的后台策略、温控、扬声器回声与真实网络抖动。
