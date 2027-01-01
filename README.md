**English** | [简体中文](README.zh-CN.md)

# Pocket Android IDE

An ARM64 Android workspace for phones and tablets. Compile and flash Arduino projects on an ESP32-S3, plot serial output, or run and debug Python and C/C++ locally.

**[Download 1.0.0 installer ZIP](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v1.0.0/Pocket-Android-IDE-1.0.0.zip)** · [Stable release](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/tag/v1.0.0) · [Setup and migration (中文)](docs/RELEASE-1.0.md) · [Data and permissions (中文)](docs/PRIVACY.md)

> **Back up before updating.** M23, M2 and other debug-signed previews require migration. Export projects, drafts and firmware and verify the copies elsewhere before removing any installation. Officially signed M27 and RC1 builds support in-place updates.

## Quick start

1. Install the [IDE](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v1.0.0/ide-1.0.0.apk) on ARM64 Android 8.0 or later. If using the ZIP, extract it first.
2. Choose the [Arduino ESP32-S3](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v1.0.0/arduino-esp32-1.0.0.apk), [Python](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v1.0.0/python-1.0.0.apk) or [C/C++](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v1.0.0/cpp-1.0.0.apk) pack. For the board, the IDE and Arduino pack are sufficient.
3. Open **Settings → Language pack manager** (设置 → 语言包管理). Run **Verify and Enable**, then enable the capabilities that passed. Check the [SHA-256 list](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v1.0.0/SHA256SUMS.txt) before installation.

## ESP32-S3

Use an Android USB Host device and the board’s native USB-OTG data port. The profile uses Arduino Core 3.0.7, a 4 MiB flash layout and disabled PSRAM. Back up the board before a full write, which replaces the first 4 MiB. If the serial monitor stays silent after reconnecting the board, stop monitoring, press RESET and reopen it.

Build multi-tab .ino and multi-file C/C++ projects with incremental compilation, cross-file diagnostics, project libraries and 14 bundled libraries. Compare firmware, update the application partition, archive builds and export serial logs and plots. Project ZIP imports create independent copies. See [pack builds](packs/arduino-esp32/README.md) and the [embedded build API](docs/language-pack-api/embedded-v1/README.md).

> [Pocket PyTorch Lab is a separate project](https://github.com/LotusXanderYang/PocketPyTorchLab). It is an offline CPU training app and does not require this IDE.

## Highlights

- **Install only the languages you need.** The base IDE APK is about 379 KiB and contains no Python, PyTorch, or C/C++ toolchain. Before enabling a language pack, the IDE checks its identity, signature, permissions, declared capabilities, and on-device self-tests.
- **Edit and debug in one workspace.** A file tree, tabs, search, output, problems, build logs, and task status sit alongside debugging controls. Debugging supports breakpoints, stepping, continue, pause, variables, call stacks, and source locations for errors.
- **Designed for touch and physical keyboards.** Long-press a file to delete it or tap a completion suggestion. The editor also supports indentation, paired delimiters, save shortcuts, imported fonts, and custom syntax colors.
- **Choose your own project folder.** Grant a writable folder through Android's system file picker. Runs use a project snapshot; before writing results back, the IDE checks for external edits to avoid overwriting them.
- **Open language-pack API.** Third-party developers can build standalone APKs with [Language Pack API v1](docs/language-pack-api/v1/README.md) and the [SDK](pack-sdk/README.md). The [static pack index](docs/language-pack-index.json) lists only published, verified packages.

## What this version supports

| Component | Available now | Scope |
| --- | --- | --- |
| IDE | Project editing, SAF workspaces, appearance settings, task and debug UI, image preview | Cannot execute code on its own |
| [Arduino pack](packs/arduino-esp32/README.md) | On-device compilation, flashing and serial monitoring | ESP32-S3 native USB |
| [Python pack](packs/python/README.md) | CPython 3.14.6 execution, completion, diagnostics, DAP debugging, cancellation | This release excludes NumPy, Matplotlib, general `pip install` support and PyTorch |
| [C/C++ pack](packs/cpp/README.md) | Clang/LLD builds and execution, completion, diagnostics, LLDB debugging | Single-target course projects; multi-file projects use `.pocket-cpp.json` |
| [Echo sample pack](sample-pack/README.md) | API and permission-boundary example | For pack developers and testing |

Device tests passed for the RC1 to 1.0.0 upgrade, data retention, ESP32 compilation and flashing, Python file writeback, C++ breakpoint debugging and restart. External SD hardware, API 26 and 16 KB page devices still need physical testing. See the [release materials](docs/RELEASE-1.0-SOURCES.md).

## Build from source

You need JDK 17, Android SDK Platform 35, and Gradle 8.13. A Gradle wrapper is included. Large language runtimes and toolchains are prepared from their pinned manifests rather than committed to Git.

```powershell
git clone https://github.com/LotusXanderYang/PocketAndroidIDE.git
cd PocketAndroidIDE
.\build-local.ps1 -Product ide
.\build-local.ps1 -Product python
.\build-local.ps1 -Product sample
```

See the [C/C++ pack guide](packs/cpp/README.md) for its pinned toolchain and build steps, the [third-party source guide](docs/THIRD-PARTY-SOURCE.md) for archive and license provenance, and the [Lab repository](https://github.com/LotusXanderYang/PocketPyTorchLab) for its independent build. The former combined source remains available in the `v0.2.0-alpha.1` tag and earlier commits.

Project-owned source is under the [MIT License](LICENSE). Bundled tools and language-pack dependencies retain their own licenses; see the [third-party notices](THIRD_PARTY_NOTICES.md).

## Python libraries and images in earlier previews

These preview extensions are outside the 1.0.0 bundle. Their compatibility with the new signing identity has not been tested.

Install a library APK, then open **Language Packs → Python Library Extensions** to review, verify, and enable it. Choose either standalone NumPy or the self-contained Matplotlib + NumPy bundle. Before switching native libraries, disable the previous selection and restart the Python process. If an old NumPy module still causes a conflict, keep standalone NumPy disabled and restart the device.

Matplotlib uses the Agg backend to save PNG files. Tap a generated image in the IDE file tree to preview it, zoom, pan, fit, or refresh. PNG, JPEG, WebP, BMP, and the first GIF frame are supported. Large images are downsampled; the source file stays unchanged.

NumPy calculations, repeated runs, and debugging were confirmed by the tablet user; Matplotlib image output also succeeded. Full Matplotlib debugging/uninstall regression, API 26, and 16 KB page devices remain untested. See the [preview record](docs/IMAGE-PREVIEW-2026-11-24.md).

For extension authors, the earlier preview includes [Extension-APIs-v1.zip](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v0.3.0-alpha.1/Extension-APIs-v1.zip): both [Language Pack API v1](docs/language-pack-api/v1/README.md) and [Python Library APK API v1](docs/python-library-api/v1/README.md), their AI prompts, schemas, SDK, and templates. It is a reference kit for a matching repository checkout.
