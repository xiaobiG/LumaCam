# Licensing and source

LumaCam is distributed under [GPL-3.0-only](LICENSE). The matching source, including build scripts, is published with each signed APK at https://github.com/xiaobiG/LumaCam/releases. The original licenses of dependencies continue to apply. The APK includes this notice and the license texts under its assets directory.

| Component | Use | License |
| --- | --- | --- |
| [AndroidX](https://android.googlesource.com/platform/frameworks/support/) including CameraX, Activity, Lifecycle and Core | Camera, recording, lifecycle and file sharing | Apache-2.0 |
| [AndroidX Media3](https://github.com/androidx/media) | RTSP playback and video UI | Apache-2.0 |
| [WebRTC SDK for Android 150.7871.10](https://github.com/webrtc-sdk/android/tree/v150.7871.10) and [WebRTC](https://webrtc.googlesource.com/src/) | Browser audio and video | [SDK MIT](licenses/WebRTC-SDK.txt), [WebRTC BSD-3-Clause](licenses/WebRTC.txt), [bundled notices](licenses/WebRTC-Third-Party.txt) |
| [LiteRT 2.5.0](https://github.com/google-ai-edge/LiteRT) | CPU inference | Apache-2.0. The build collects the AAR's LICENSE and THIRD_PARTY_NOTICE.txt under assets/licenses/LiteRT. |
| [EfficientDet-Lite0 int8](https://huggingface.co/litert-community/MediaPipe-ObjectDetector-EfficientDet-Lite0) | Offline detection of the COCO person class | Apache-2.0 |
| [ZXing](https://github.com/zxing/zxing) | QR encoding and decoding | Apache-2.0 |
| [RootEncoder](https://github.com/pedroSG94/RootEncoder/tree/2.6.6) common, RTMP and SRT | Video transport | Apache-2.0 |
| [Kotlin](https://github.com/JetBrains/kotlin), kotlinx libraries, JetBrains annotations and [Ktor](https://github.com/ktorio/ktor) | Transport dependencies | Apache-2.0 |
| [Google Auto](https://github.com/google/auto), [Guava](https://github.com/google/guava), [JSpecify](https://github.com/jspecify/jspecify) | Annotations and API support | Apache-2.0 |
| [SLF4J](https://www.slf4j.org/) | Logging API | MIT |
| [Gradle Wrapper](https://github.com/gradle/gradle), Android Gradle Plugin | Build tooling | Apache-2.0 |
| AndroidX Test, Truth, Playwright, JUnit 4 | Testing only | Apache-2.0, JUnit 4 uses EPL-1.0 |

See the [Apache License](licenses/Apache-2.0.txt) and [SLF4J permission notice](licenses/SLF4J.txt). Run `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` to inspect all resolved runtime modules. Test frameworks, the Android SDK, FFmpeg and MediaMTX are not bundled into the application.

## Model provenance

The original [Google MediaPipe EfficientDet-Lite0 int8 version 1 model](https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/int8/1/efficientdet_lite0.tflite) is included without modification as `app/src/main/assets/person.tflite`. Its SHA-256 is `0720bf247bd76e6594ea28fa9c6f7c5242be774818997dbbeffc4da460c723bb`. The source tree check enforces this digest. No training images or evaluation photographs are distributed. The [WebRTC third-party notices](https://github.com/webrtc-sdk/android/blob/v150.7871.10/Licenses/WEBRTC.md) are reproduced as text with HTML entities decoded and trailing whitespace removed.
