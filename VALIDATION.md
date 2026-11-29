# 0.8.0 验证记录

2026-11-29。版本 0.8.0，versionCode 10。发行 APK 内记录的应用源码提交为 `c4ccd18875410c5c4d014333c1c23555d429875a`。

## 构建与签名

- 使用 JDK 17、Gradle 8.13、Android SDK 36 和 Build Tools 35.0.0 构建 Release APK 和 Android 测试 APK。
- Debug 和 Release 各通过同一套 26 项单元测试。两种变体的 Android Lint 均为零问题。
- APK 通过 v2 签名及 16 KiB ZIP 对齐检查。签名证书 SHA-256 与 0.7.1 一致，为 `e6026d6cf3d969afe91ca9a266d879d379ad8299dda863190a2c5c3fa082d354`。
- OpenJPEG 原生库包含 arm64-v8a、armeabi-v7a、x86 和 x86_64 四种 ABI，各 ABI 的 ELF 加载段支持 16 KiB 对齐。

## Android 15 模拟器

- 从 0.7.1 覆盖安装签名版 0.8.0 成功。设备报告版本号 0.8.0，versionCode 10。
- 14 项设备测试全部通过。两种有损编码均验证了自动比较的结果、图片数量及导出体积。分块长图在启用比较时仍只占一页。
- Android PdfRenderer 按输入顺序渲染三页 JPEG 2000 PDF，同时验证 JPEG 和 Flate 页面。三页样本为 2,856 字节，预处理后的原始 RGB 像素占 2,246,400 字节。Google Drive 打开该样本并显示第一页。[设备测试记录](https://github.com/mmmbxd-gmail/gpt-screenshot-pack/actions/runs/46254113571)
- 回归测试覆盖 ZIP 分享、PNG 和 HEIC 往返、超长 JPEG、输出清理、竖屏布局及分享完成后自动关闭。

发行附件包含签名 APK、源码 ZIP 和 SHA-256 校验文件。
