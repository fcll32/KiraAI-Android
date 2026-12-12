<div align="center">

# KiraAI for Android

A community Android host for running KiraAI on ARM64 phones.

[English](README.md) | [简体中文](README.zh.md)

[Android source](https://github.com/fcll32/KiraAI-Android/tree/main/android-kira-host) · [Releases](https://github.com/fcll32/KiraAI-Android/releases) · [KiraAI documentation](https://docs.kira-ai.top)

</div>

## What's new

**KiraAI for Android v1.0.2 (code 24)** runs on ARM64 phones with Android 9 or later. The first launch requires internet access to prepare the Debian PRoot environment.

- Choose **Import backup** in KiraAI backup management. Mobile TAR files restore the program and data. Panel ZIP files merge data and keep the installed core. Select **Restore** and confirm only if you trust the file.
- The HUD home screen is now the default. Tap the status bar for details or switch back to the classic layout. The app remembers your choice.
- New installations use the bundled [KiraAI v3.4.2](https://github.com/xxynet/KiraAI/releases/tag/v3.4.2), verified against the latest stable release at publication. An APK upgrade preserves your installed core. The host reads runtime status in the background and shows progress while a panel loads.
- SnowLuma v2.4.3 replaces NapCat for local QQ connections. Existing NapCat data stays in its original directory. Sign in to QQ separately in SnowLuma and check your OneBot v11 settings.

## Download and install

[Download the ARM64 APK](https://github.com/fcll32/KiraAI-Android/releases/download/v1.0.2-code24/KiraAI-Host-v1.0.2-code24-arm64.apk) · [Release notes and checksums](https://github.com/fcll32/KiraAI-Android/releases/tag/v1.0.2-code24)

The package ID and signing certificate match codes 22 and 23. Back up your data before updating. If Android reports a signature mismatch, keep the existing installation and check its certificate first.

**APK SHA-256**

```text
a2cb4ac34cc375330c42c2e56080d6f8e19eb98c93c0326c91acda77592a8dbd
```

### In-app updates

On code 22 or 23, check for updates in the app. If an older build still uses a retired official URL, set the APK update manifest to the following URL and check again. You can keep a custom update source.

```text
https://raw.githubusercontent.com/fcll32/KiraAI-Android/main/android-host-update.json
```

## Source and build

[Tagged source](https://github.com/fcll32/KiraAI-Android/tree/v1.0.2-code24) · [Build instructions](BUILDING.md) · [Validation](RELEASE_STATUS.md) · [Runtime guide](ANDROID_LINUX_RUNTIME.md)

The project uses Android SDK 36, JDK 21, Gradle 9.2.1 and Chaquopy 17.2.0. Prepare the external runtime archives and upstream source before building. The release includes dependency sources, build records and checksums.

## Licensing

The host's original source code is licensed under [MIT](LICENSE). KiraAI itself and other third-party components retain their own licenses; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for notices and original texts.

## Upstream projects

- [KiraAI](https://github.com/xxynet/KiraAI)
- [KiraAI documentation](https://github.com/KiraAI-Dev/kira-ai-docs)

- [SnowLuma v2.4.3](https://github.com/xxynet/SnowLuma/releases/tag/v2.4.3)
