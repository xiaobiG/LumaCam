# Licensing and source

LumaCam is distributed under [GPL-3.0-only](LICENSE). The matching source, including build scripts, is published with each signed APK at https://github.com/xiaobiG/LumaCam/releases. The original licenses of dependencies continue to apply. The APK includes this notice and the license texts under its assets directory.

| Component | Use | License |
| --- | --- | --- |
| [AndroidX](https://android.googlesource.com/platform/frameworks/support/) including CameraX, Activity, Lifecycle and Core | Camera, recording, lifecycle and file sharing | Apache-2.0 |
| [AndroidX Media3](https://github.com/androidx/media) | RTSP playback and video UI | Apache-2.0 |
| [ZXing](https://github.com/zxing/zxing) | QR encoding and decoding | Apache-2.0 |
| [RootEncoder](https://github.com/pedroSG94/RootEncoder/tree/2.6.6) common, RTMP and SRT | Video transport | Apache-2.0 |
| [Kotlin](https://github.com/JetBrains/kotlin), kotlinx libraries, JetBrains annotations and [Ktor](https://github.com/ktorio/ktor) | Transport dependencies | Apache-2.0 |
| [Google Auto](https://github.com/google/auto), [Guava](https://github.com/google/guava), [JSpecify](https://github.com/jspecify/jspecify) | Annotations and API support | Apache-2.0 |
| [SLF4J](https://www.slf4j.org/) | Logging API | MIT |
| [Gradle Wrapper](https://github.com/gradle/gradle), Android Gradle Plugin | Build tooling | Apache-2.0 |
| AndroidX Test, Truth, Playwright, JUnit 4 | Testing only | Apache-2.0, JUnit 4 uses EPL-1.0 |

See the [Apache License](licenses/Apache-2.0.txt) and [SLF4J permission notice](licenses/SLF4J.txt). Run `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` to inspect all resolved runtime modules. Test frameworks, the Android SDK, FFmpeg and MediaMTX are not bundled into the application.
