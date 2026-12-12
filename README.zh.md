<div align="center">

# KiraAI 手机版

面向 ARM64 手机的 KiraAI 社区版 Android 宿主。

[English](README.md) | [简体中文](README.zh.md)

[手机版源码](https://github.com/fcll32/KiraAI-Android/tree/main/android-kira-host) · [发行下载](https://github.com/fcll32/KiraAI-Android/releases) · [KiraAI 文档](https://docs.kira-ai.top)

</div>

## 本次更新

**KiraAI 手机版 v1.0.2（构建号 23）** 适用于 Android 9 及以上的 ARM64 手机。首次启动需要联网准备 Debian PRoot 环境。

- 打开「KiraAI 备份管理 → 导入备份」，选择手机版 TAR 或官方面板 ZIP。导入后需要手动确认恢复。TAR 可恢复程序和数据，ZIP 合并数据并保留现有核心。请只恢复来源可信的备份。
- 首页默认显示 HUD。轻点状态条可以展开或收起运行详情，也可以切回经典版。应用会记住你的选择。
- 首次安装使用内置的 [KiraAI v3.4.2](https://github.com/xxynet/KiraAI/releases/tag/v3.4.2)。更新 APK 会保留已安装的核心。应用可在后台读取运行状态，面板首次加载时会显示进度。
- 本机 QQ 桥接改用 SnowLuma v2.4.3。旧版 NapCat 数据保留在原目录。SnowLuma 使用独立的 QQ 登录目录，请重新登录并检查 OneBot v11 连接设置。

## 下载与安装

[下载 ARM64 安装包](https://github.com/fcll32/KiraAI-Android/releases/download/v1.0.2-code23/KiraAI-Host-v1.0.2-code23-arm64.apk) · [发布说明](https://github.com/fcll32/KiraAI-Android/releases/tag/v1.0.2-code23)

建议更新前先备份数据。若已安装相同构建号的早期版本，请手动下载本版 APK 覆盖安装。已安装更高构建版本的用户请保留当前版本。若 Android 提示签名不一致，请保留原有应用。

### 应用内更新

使用构建号 22 的用户可在应用内选择「检查更新」。若旧版仍使用失效的官方地址，请在「APK 更新清单（HTTPS）」中填写下方地址并重新检查。使用自定义更新源时可保留原设置。

```text
https://raw.githubusercontent.com/fcll32/KiraAI-Android/main/android-host-update.json
```

## 源码与构建

[对应源码](https://github.com/fcll32/KiraAI-Android/tree/v1.0.2-code23) · [构建说明](BUILDING.md) · [本机运行指南](ANDROID_LINUX_RUNTIME.md)

工程使用 Android SDK 36、JDK 21、Gradle 9.2.1 和 Chaquopy 17.2.0。构建前需要单独准备运行时归档及上游源码。发布页另附依赖源码和构建记录。

## 许可证

宿主原创源码采用 [MIT 许可证](LICENSE)。KiraAI 本体及其他第三方组件保留各自许可证；说明和许可原文见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 上游项目

- [KiraAI](https://github.com/xxynet/KiraAI)
- [KiraAI 官方文档](https://github.com/KiraAI-Dev/kira-ai-docs)

- [SnowLuma v2.4.3](https://github.com/xxynet/SnowLuma/releases/tag/v2.4.3)
