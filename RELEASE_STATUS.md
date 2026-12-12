# Release audit / 发布核对

Updated 2026-12-12 (Asia/Shanghai)

## v1.0.2 / code 24

- [Release](https://github.com/fcll32/KiraAI-Android/releases/tag/v1.0.2-code24) · [Source](https://github.com/fcll32/KiraAI-Android/tree/v1.0.2-code24) · [Build inputs](BUILDING.md)
- Android 9+, ARM64, `top.kira.pythonprobe`, non-debuggable. The signing certificate matches codes 22 and 23.
- `KiraAI-Host-v1.0.2-code24-arm64.apk` · 84,232,296 bytes
- SHA-256 `a2cb4ac34cc375330c42c2e56080d6f8e19eb98c93c0326c91acda77592a8dbd`
- Certificate SHA-256 `9dc5322c1ffb538ace6202800707c7231aa304e1dce422f46f26e8b7ce76039f`
- All 338 Linux host tests passed, including 24 plugin compatibility checks and 18 SnowLuma tests. Java checks passed for updates (7), backup import (10), backup export (5), runtime status (11) and concurrent file access.
- Verified mobile TAR restore and panel ZIP merge in isolated tests, including cancellation, tampering and interrupted swaps. The Android file picker still needs a physical device check.
- Verified the latest stable tag, commit and panel digest at publication, the APK CRC, ZIP alignment, Android 9 signature, 13 native libraries, 21 Python runtime modules and 677 upstream files from KiraAI v3.4.2.
- Pending validation includes installation and upgrades on a physical ARM64 phone, live QQ sign-in and messaging, and a clean Gradle build.

本版通过 338 项 Python 测试、Java 专项检查及安装包校验。尚未验证真机文件选择、ARM64 真机安装和覆盖升级、QQ 实际登录与收发消息、全新环境的 Gradle 构建。

## Previous releases / 历史版本

- [v1.0.2 · code 23](https://github.com/fcll32/KiraAI-Android/blob/v1.0.2-code23/RELEASE_STATUS.md)
- [v1.0.1 · code 22](https://github.com/fcll32/KiraAI-Android/blob/v1.0.1-code22/RELEASE_STATUS.md)
- [v1.0.0 · code 21](https://github.com/fcll32/KiraAI-Android/releases/tag/v1.0.0-code21)
