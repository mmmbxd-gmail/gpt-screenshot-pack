# 0.7.1 验证记录

2026-11-29。版本 0.7.1，versionCode 9。发行 APK 内记录的应用源码提交为 `912dece8800a3295f41f6c8fc91242c975b555f4`。

## 构建与签名

- 使用 JDK 17、Gradle 8.13、Android SDK 36 r02 和 Build Tools 35.0.0 构建 Release APK 和 Android 测试 APK。
- Debug 和 Release 各通过同一套 26 项单元测试。新增覆盖 Windows 文件名字符和大小写重名，并验证 JPG 和 PDF 的独立默认质量。两种变体的 Android Lint 均为零问题。
- APK 通过 v2 签名及 16 KiB ZIP 对齐检查。签名证书 SHA-256 与 0.7.0 一致，为 `e6026d6cf3d969afe91ca9a266d879d379ad8299dda863190a2c5c3fa082d354`。

## Android 15 模拟器

- 从 0.7.0 覆盖安装签名版 0.7.1 成功。设备报告版本号 0.7.1，versionCode 9。
- 13 项设备测试全部通过，涵盖 ZIP 和 PDF 分享导出、已保存的 JPG 质量、PNG 和 HEIC 往返、超长 JPEG、输出清理和竖屏布局。
- Android PdfRenderer 逐页验证三页 PDF。Google Drive 打开该文件，像素检测确认第一页已显示。[设备测试记录](https://github.com/mmmbxd-gmail/gpt-screenshot-pack/actions/runs/46233538015)

发行附件包含签名 APK、源码 ZIP 和 SHA-256 校验文件。
