# 轻衡

轻衡是一款离线 Android 体重记录应用。可以连接沃莱体脂秤同步体重，也可以手动记录，在手机上按家庭成员查看趋势。

## 功能

- 通过低功耗蓝牙接收体重，保存稳定读数，并记住最近连接的秤。
- 手动录入体重，编辑记录的时间、成员和备注，或删除记录。
- 支持多人共用一台秤。只有默认成员「我」时自动归属，多人时可稍后分配。填写身高后可查看按当前身高计算的 BMI。
- 按测量时间查看趋势，支持日期筛选、缩放和横屏全屏。
- 导出 CSV，或通过 JSON 备份和合并导入数据。

## 安装与使用

要求 **Android 8.0（API 26）或以上**。蓝牙同步已用 **Galaxy S25 和沃莱 FG2508WB** 验证。其他秤和固件的兼容性需分别验证。

正式版本发布后，可在 [GitHub Releases](https://github.com/Tediang/qingheng/releases) 下载签名 APK。也可按下方命令构建调试 APK，或从 GitHub Actions 运行的 **Artifacts** 下载 `qingheng-debug-apk`。已安装调试版时，请先在「家人」页导出 JSON 备份，再卸载调试版、安装正式版并导入。正式版本用同一把密钥签名，可以在版本兼容时覆盖更新。

1. 打开手机蓝牙。若其他应用正在连接秤，先关闭该应用，再轻踩唤醒秤。
2. 在轻衡的「设备」页授权、搜索并连接。Android 12 及以上需要「附近设备」权限，较旧系统扫描时需要定位权限。
3. 称重后可查看最近保存的体重。多人共用时，可在「设备」或「记录 → 待分配」为读数选择成员。
4. 在「趋势」查看曲线，在「记录」编辑或补录，在「家人」管理成员和备份。

## 数据与隐私

应用没有账号、广告、联网权限或系统云备份。记录保存在手机本地，备份由你主动导出。轻衡只保留体重作为测量值，升级或导入旧版 JSON 时会移除或忽略旧记录里的体脂率、心率、阻抗和原始测量包。导出的 JSON 和 CSV 可能包含家人的测量和备注，请自行保管。

## 本地构建

需要 JDK 17 或 21、Android SDK Platform 35 和 Build Tools 36.0.0。项目使用自带的 Gradle 8.10.2 Wrapper，首次构建需要联网下载依赖。可用 Android Studio 打开项目，或在命令行环境设置 `ANDROID_HOME` 指向 Android SDK。

macOS / Linux：

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Windows PowerShell：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。连接测试设备并开启 USB 调试后，可以运行：

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

如需在设备或模拟器上运行数据库测试，见[开发与验证](docs/development.md)。

## 项目结构

| 路径 | 内容 |
| --- | --- |
| `app/src/main/` | Compose 界面、蓝牙连接、协议解析和 SQLite 存储 |
| `app/src/test/` | 协议解析和趋势时间轴的 JVM 单元测试 |
| `app/src/androidTest/` | Android 数据库测试和手动启用的预览数据生成器 |
| `gradle/wrapper/` | Gradle Wrapper 和版本配置 |
| `.github/workflows/` | Android 检查、调试 APK 构建和签名发布 |
| `docs/` | 开发与测试文档 |

## 项目文档

- [产品说明](PRODUCT.md)和[设计规范](DESIGN.md)
- [开发与验证](docs/development.md)
- [Android 界面审查记录](docs/testing/android-ui-audit.md)

## 许可证

轻衡源码与项目文档采用 [MIT License](LICENSE)。Gradle Wrapper 和其他第三方依赖遵循各自的许可证。
