# 参与镜泊

使用 JDK 17、Android SDK Platform 36 和 Build Tools 35.0.0。首次构建需要下载依赖。修改前请先阅读[使用说明](docs/guide.md)和[隐私说明](docs/privacy.md)。

1. 从最新的 `main` 建立主题分支。一次提交聚焦一个可验证的变化。Java 遵循 Google Java Style，网页使用原生 HTML、CSS 和 JavaScript。
2. 为协议解析、会话生命周期和存储轮换补充回归测试。说明使用了哪些合成输入、设备类型和平台版本。涉及界面的改动请同时验证竖屏、横屏与字体放大。
3. 运行下列检查。最后一项读取 Git 暂存区，先逐项核对要提交的文件。敏感内容一旦提交，后续删除不能消除历史副本。

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assembleRelease
python3 qa/check_public.py
```

设备和浏览器验收见 [QA](qa/README.md)。不要把真实密钥、摄像头地址、用户日志、编译输出或个人路径放进 Git、截图和问题描述。安全问题走[私密报告](SECURITY.md)。

提交即表示你有权按 GPL-3.0-only 提供该贡献。引入依赖请说明用途、来源、版本与许可证，并同步更新 [THIRD_PARTY.md](THIRD_PARTY.md)。
