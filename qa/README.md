# 验收环境

请在隔离的 Android 模拟器上使用虚拟摄像头、模拟声音和本机接收服务。不要将实际配对码、临时口令、原始 UI 树或设备地址上传至仓库。以下命令在项目根目录执行。

## 本地回归

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assembleRelease
adb -s "$LUMA_EMULATOR" install -r -t app/build/outputs/apk/debug/app-debug.apk
adb -s "$LUMA_EMULATOR" install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s "$LUMA_EMULATOR" shell am instrument -w dev.lumacam.app.test/androidx.test.runner.AndroidJUnitRunner
```

将 `LUMA_EMULATOR` 设为专用模拟器的 adb 序列号。模拟器需有私有 IPv4 的模拟 Wi-Fi，支持 Android Keystore、H.264 解码和本机组播。测试包含 TLS 指纹不匹配、二维码配对、快速关闭后端口复用、ONVIF 发现去重与 RTSP 播放首帧。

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

## 其他场景

- `python3 qa/rtsp_fixture.py 1` 用 FFmpeg 在环回端口 18555 提供合成 H.264 视频。参数 2 和 3 分别使用接下来的两个端口。启动 `python3 qa/onvif_fixture.py` 后可在模拟器手动填写 `10.0.2.2:18880`，导入三路虚拟设备。
- 手机 RTSP 服务开启后，使用类似的环回中继指向 8554，保持服务面板可见，执行 `python3 qa/rtsp_check.py`。需要 FFprobe。
- 持续录像需覆盖通知禁用、熄屏超过 10 分钟、通知停止、逐段解码与低空间中断。推流需用环回接收器分别验证 RTMP 和 SRT 的 H.264 帧，离开前台后确认接收停止。
- 模拟器测试不能覆盖所有厂商的后台策略、温控、扬声器回声与真实网络抖动。
