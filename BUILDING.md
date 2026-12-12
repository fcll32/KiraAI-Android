# Building the Android host / 构建手机版

## Status / 现状

The application source is published, but a fresh clone is **not yet a self-contained build environment**. Existing scripts require prepared runtime archives, manifests, toolchains and an upstream Git checkout. Pinned inputs are recorded in `build-inputs/`. Automated provisioning and a clean-machine build remain to be completed.

应用源码已公开，但新克隆的仓库**还不能直接一键构建**。现有脚本依赖预先准备的归档、清单、工具链和上游 Git 副本；固定输入见 `build-inputs/`，自动准备流程及干净环境构建仍待补齐。

## External workspace / 外部工作目录

On this maintainer's machine, tools, dependencies, caches, temporary files and build outputs must be under `D:\BaiduNetdiskDownload\kira这是缓存之类` (WSL: `/mnt/d/BaiduNetdiskDownload/kira这是缓存之类`). Build only in an external copy there. `.gitignore` does not permit creating generated files in the authoritative source checkout.

本机所有测试和构建资料必须放入上述固定根目录。既有 `Prepare-KiraTestWorkspace.ps1` 默认同步原项目，是本机工具，不是此公开仓库的新机器安装器。

Set `TEMP`, `TMP`, `TMPDIR`, `XDG_CACHE_HOME`, `PIP_CACHE_DIR`, `npm_config_cache`, `GRADLE_USER_HOME`, `ANDROID_USER_HOME`, `ANDROID_AVD_HOME` and `PYTHONPYCACHEPREFIX` to subdirectories of that root before running anything; set `PYTHONDONTWRITEBYTECODE=1`. Browser downloads/profiles must use that root too. Stop if it is unavailable.

## Prerequisites / 前置输入

The root of the external build copy must contain `android-kira-host/` and this prepared layout, as expected by `build.ps1` and `prepare_assets.py`:

```text
.runtime/
  android-sdk/                       # Android SDK platform 36 and build tools
  jdk21/jdk-21.0.12.1+1/              # JDK 21
  gradle-9.2.1/                      # no Gradle wrapper is shipped
  gradle-home/
  android-python-probe/
    cross-tools/python311/python.exe
    android-home/                   # private signing inputs
  android-linux-runtime/artifacts/
    native-runtime-manifest.json
    node-runtime-manifest.json
    pip-progress-manifest.json
    aarch64/extracted/...
    x86_64/extracted/...
    arm64v8/debian-bookworm-slim-rootfs.tar.gz
    amd64/debian-bookworm-slim-rootfs.tar.gz
    node/...
    pip/...
    licenses/...
  official-kira/
    v3.4.2/                         # pinned Git checkout
    artifacts/dist-v3.4.2.zip
```

- Gradle declares Android Gradle Plugin `9.0.1`, Chaquopy `17.2.0`, Python `3.11` and `certifi==2026.10.23`.
- KiraAI seed: `v3.4.2`, commit `06545ae5db496d808d5c67d1201e5cace6329455`. The Git checkout must be at this commit. The frontend ZIP must be 2,662,845 bytes, SHA-256 `9d57a3a6f5d0ec26112a6eab192a88b3c1419086af9ecec032bc92ab9b7ee806`.
- Copy the three runtime manifests from `build-inputs/` into the external artifacts directory. Native `source` paths are relative to the external build-copy root; run packaging from that root. Other manifests record upstream URLs and checksums.
- `prepare_assets.py` currently requires **both ARM64 and x86_64 inputs**, even for an ARM64-only APK.
- Runtime source archives and Termux recipes are available as a Release attachment; this attachment does not include SDKs or prebuilt runtime payloads. See [third-party notices](THIRD_PARTY_NOTICES.md).

## Build / 构建

After preparing the inputs, run from the external build-copy root:

```powershell
# Development build; the default BuildType is debug.
.\android-kira-host\build.ps1 -Abi arm64

# Release build; requires private signing configuration.
.\android-kira-host\build.ps1 -Abi arm64 -BuildType release
```

Provide `ORG_GRADLE_PROJECT_hostReleaseKeystore`, `ORG_GRADLE_PROJECT_hostReleaseStorePassword`, `ORG_GRADLE_PROJECT_hostReleaseKeyPassword` and optionally `ORG_GRADLE_PROJECT_hostReleaseKeyAlias` through the process environment. Without these inputs the release APK is unsigned. Never commit keys/passwords. A new key cannot update an installation signed with the published certificate.

脚本默认生成 debug 包；正式签名通过进程环境变量提供。缺少签名配置时 release 包未签名，自建密钥不能覆盖发布者签名的安装。

Outputs are under `android-kira-host/app/build/outputs/apk/` in the external copy. Before publishing to Release, check package ID, version, ABI, signature, size, SHA-256 and the APK/source relationship. Physical-device acceptance is a separate check.

## Code 24 publication build / 本次打包

Code 24 used AAPT2, javac and D8. The build recompiled the Java host and all 21 Python runtime modules, using previously prepared Chaquopy dependencies from a checksum-verified APK. The build records include the assembly script, dependency identifiers, source file hashes and signature verification. A clean Gradle build has not been verified.

For the integration tests, set `KIRA_RUNTIME_BUILD` to the prepared `android-kira-host/build/runtime` directory and `KIRA_PIP_WHEEL` to the pinned pip wheel. Run `python3 -m unittest discover -s tests -v` from the host directory in the external build workspace.

本次发布使用 AAPT2、javac 和 D8 重编宿主及 21 个 Python 模块，复用经摘要校验的 Chaquopy 依赖。完整构建记录在发布附件中。全新环境的 Gradle 构建尚未验证。

### Release verification / 发布前核验

From the prepared host workspace, run the following command with GitHub access.

    python3 verify_apk.py <apk> --expected-abis arm64-v8a --require-latest

The check fails if the stable tag, commit, panel size or panel SHA-256 differs from the pin, prepared assets or package. Update the pin and rebuild before publishing if the upstream release changes. Omit the flag for offline verification of a historical build.

发布前联网核验上游正式版、源码提交和面板摘要。首装只使用 APK 内置的固定版本，覆盖安装保留已有核心。普通离线核验无需此选项。
