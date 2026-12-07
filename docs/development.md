# 开发与验证

构建环境见[项目 README](../README.md#本地构建)。应用是独立的 Kotlin / Jetpack Compose 项目，构建只需要本仓库和 Gradle 声明的依赖。

## 代码入口

应用代码位于 [`app/src/main/java/cn/qingheng/local/`](../app/src/main/java/cn/qingheng/local/)。

| 文件 | 职责 |
| --- | --- |
| `MainActivity.kt` | Compose 界面、成员和记录管理、文件导入导出 |
| `ScaleBle.kt` | BLE 扫描、GATT 连接与操作队列、测量接收和诊断 |
| `ScaleProtocol.kt` | 27 协议子集、V2 分包与校验、体重解析 |
| `Store.kt` | SQLite、成员外键、测量去重、备份验证和事务合并 |
| `Trends.kt`、`TrendChart.kt`、`TrendTimeline.kt` | 趋势筛选、时间轴、缩放和读数 |

## 测试

- `:app:testDebugUnitTest` 在开发电脑上测试协议和时间轴逻辑。
- `:app:lintDebug` 检查 Android 资源、清单和代码。
- `StoreInstrumentedTest` 需在 Android 设备或模拟器里运行。连接一台专用测试设备，使用下面的命令。Windows 请用 `.\gradlew.bat` 替换 `./gradlew`。

```sh
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=cn.qingheng.local.StoreInstrumentedTest
```

`PreviewSeedTest` 是测试 APK 中供界面检查使用的合成数据生成器。只有显式运行该类并传入 instrumentation 参数 `preview=true` 才会写入示例数据。用于界面截图时请选择专用测试设备，使用合成记录。

## Git 收录范围

| 文件 | 处理方式 |
| --- | --- |
| Android 源码、资源、测试、Gradle 配置与 Wrapper | 提交。`gradle-wrapper.jar` 随 Wrapper 保留，供新环境直接构建。 |
| README、产品与设计说明、开发及测试文档、GitHub Actions | 提交。公开文档中的设备样本、截图或日志应使用合成或脱敏数据。 |
| SDK 路径、Gradle 缓存、IDE 状态、模拟器镜像、临时脚本和日志 | 留在本机，由 `.gitignore` 排除。 |
| 第三方 APK、提取的 DEX、反编译文件、调研笔记、临时工具依赖 | 留在本机，由 `.gitignore` 排除。 |
| 轻衡 APK、AAB 和构建输出 | 调试 APK 由 GitHub Actions 提供，正式 APK 可附在 GitHub Release。 |
| 签名密钥、签名配置、用户备份与 CSV 导出 | 留在本机，放在相应的忽略路径。 |

`analysis/` 和 `tools/` 用于存放旧分析材料和本机工具缓存。临时脚本可放在 `.local/`。清理空间时，可重新生成的 `app/build/`、Gradle 构建缓存和调试截图可以按需清理。历史交付 APK 和原始研究材料按需归档。

## 签名与发布

推送 `main` 或提交 Pull Request 会执行检查并上传调试 APK。要预先验证签名构建，在 Actions 中选择 **Android build**，从 `main` 手动运行并勾选 `build_release`。签名 APK 和 SHA-256 校验文件会出现在 `qingheng-release-apk`。

签名构建使用以下 GitHub Actions 仓库 Secrets：

- `ANDROID_KEYSTORE_BASE64` 为 JKS 文件的 Base64 内容。
- `ANDROID_KEYSTORE_PASSWORD` 为 JKS 密码。
- `ANDROID_KEY_ALIAS` 为签名密钥的别名。
- `ANDROID_KEY_PASSWORD` 为签名密钥的密码。

发布时递增 `app/build.gradle.kts` 中的 `versionCode`，更新 `versionName` 并将版本提交推送到 `main`。为该提交推送 `v<versionName>` 标签后，工作流会创建 GitHub Release，附上签名 APK 和 SHA-256 校验文件。

本地签名可复制 [keystore.properties.example](../keystore.properties.example) 为 `keystore.properties`，填写本地 JKS 路径和签名配置，然后运行 `./gradlew :app:assembleRelease`。Windows 请用 `.\gradlew.bat`。签名 APK 位于 `app/build/outputs/apk/release/app-release.apk`。请备份 JKS 和密码，后续发布沿用这把密钥。
