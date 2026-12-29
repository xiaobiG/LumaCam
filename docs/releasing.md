# 发布与验证

## 下载者如何核对

从[同一个发布页](https://github.com/xiaobiG/LumaCam/releases)取得 APK、对应源码 ZIP 和 `SHA256SUMS`，放在同一目录。以下示例使用 1.3.0，签名工具随 Android SDK Build Tools 提供。

```sh
sha256sum -c SHA256SUMS
apksigner verify --verbose --print-certs LumaCam-1.3.0.apk
```

macOS 可用 `shasum -a 256 -c SHA256SUMS`。核对签名者证书的 SHA-256 摘要，后续正式版应保持一致。

```text
5a0a3699f15daa12479df4c015e182cc63a829ddede7c378248b674daaa79bad
```

校验文件用于发现下载错误。签名证书用于核对发布者，和手机局域网分享的 TLS 证书用途不同。安装包名为 `dev.lumacam.app.release`，调试包为 `dev.lumacam.app`。两者数据隔离。

## 维护者发布流程

1. 递增 `app/build.gradle` 的 `versionCode` 和 `versionName`。同步更新 [CHANGELOG](../CHANGELOG.md) 和 [发布正文](release-notes.md)。确认依赖授权、测试结果、暂存文件及提交署名。
2. 将审核过的提交合并到 `main`，等待 [Android 工作流](../.github/workflows/android.yml) 通过。检查 tag 指向的提交，尤其是工作流、Gradle Wrapper 和依赖变更。
3. 在该提交创建与版本名一致的标签并推送。例如发布 1.3.0 时使用 `git tag -a v1.3.0 -m "LumaCam 1.3.0"` 和 `git push origin v1.3.0`。已发布的标签和制品保持不变。
4. 下载实际发布文件，复核证书与摘要，并从源码 ZIP 重建。出现问题时，先核对 Release 是否已经存在。临时网络故障可重跑原工作流，修改代码需递增版本。

工作流在推送、PR 与手动运行时进行 JVM 测试、Android lint、源码检查及 APK 构建。发布标签还需与实际 APK 的包名和版本匹配。独立签名任务只下载无签名制品，执行 zipalign、签名与证书核验。单独的发布任务具有写入 Release 的权限，不能读取签名环境中的秘密。设备与浏览器回归需另行执行。

## 独立分支与密钥

独立发行时请使用自己的包名和专用密钥，并用自己的证书摘要替换工作流和文档中的值。创建 `release` 环境，将部署来源限制为标签 `v*.*.*`。限制仓库写入和标签创建权限，只允许可信维护者发布。

| 环境 Secret | 用途 |
| --- | --- |
| `LUMA_KEYSTORE_BASE64` | 单行 Base64 编码的 PKCS#12，别名为 `lumacam` |
| `LUMA_STORE_PASSWORD` | 同时用于密钥库和密钥条目的密码 |

仅使用环境加密 Secrets 存储 CI 所需材料。请另行保管受保护的离线备份。不要将密钥库、密码、Base64 内容或调试签名放入 Git。
