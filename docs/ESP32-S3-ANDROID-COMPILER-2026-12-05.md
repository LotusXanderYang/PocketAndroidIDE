# ESP32-S3 Android 本机编译器开发与续作记录

> 最新开发已进入可编辑草稿阶段，当前状态以 [2026-12-13 M1 记录](ESP32-S3-M1-2026-12-13.md) 为准。本文保留 M0 工具链和实机证据。

## 当前结论

用户已提供 `0.2.0-m0` 手机实测日志。本机编译、链接、镜像生成、烧录校验、启动输出与回显均通过，编译 ID 为 `1796462145285`。固定示例的 M0 基础流程验收通过，详见 [实机记录](ESP32-S3-DEVICE-TEST-2026-12-05.md)。

此前用户确认“烧录成功，定时发送正常，回显正常”，对应旧版 `0.1.0-m0` APK 与电脑参考固件。该证据继续有效，但不扩展到新版 Android 编译器。连接条件保持 ESP32-S3、开发板 USB-OTG Type-C、C-to-C 数据线。完整板型、实际 Flash/PSRAM 容量、手机型号和系统版本仍未收集。

本次新增日志明确对应手机生成固件，摘要为 `d15ca18576e6e8ea7270b20a5036fc419e996f222858ebaa121fcce4ddf0ace0`。实际 ROM 下载通道识别为 USB Serial/JTAG。用户说明最后关闭会话为手动操作，未将该行记为运行故障。`0.2.1-m0` 单独修正停止提示，实测通过的 `0.2.0-m0` APK 保留原样。

修正版构建、Lint、签名和组件摘要检查已通过，产物路径与摘要见实机记录。当前仅剩修正版停止提示的手机确认和异常恢复验收；没有对编译器原生组件或目标库做改动。所有代码与记录仍未提交，专用容器保持停止状态。

## 本轮改动

- 将 Espressif GCC 12.2.0、binutils 2.39、GMP/MPFR/MPC 移植为 Android ARM64 静态 Bionic/libc++ 程序。固定源码提交、归档摘要、NDK 版本，保存在 `packaging/esp32-android/source-lock.json`。
- 修正 libc++ 头文件顺序、NDK 静态符号探测误报、Libtool 全静态链接及 Canadian GCC 构建时子工具执行问题。构建脚本和补丁均保留。
- 11 个原生程序安装到 APK 系统管理的 `nativeLibraryDir`。新增 `dispatch.c` 映射 GCC 子工具、建立独立进程组和响应取消；避免从应用可写目录执行编译器。测试用 QEMU 环境变量只接受固定 `/usr/bin/qemu-aarch64` 路径。
- `NativeCompiler.java` 校验内置资产 SHA-256、限制 ZIP 解压路径/大小、使用应用私有任务目录，依次编译、链接、校验 ELF、生成合并镜像。单阶段最长 10 分钟，支持前台停止、日志上限和子进程清理。
- `Esp32S3Image.java` 从 Xtensa ELF32 生成 ESP 应用镜像，处理段对齐、应用描述符 ELF 摘要、校验和和镜像 SHA-256，再合并固定启动程序及分区数据。最终复用原有固件导入校验。
- 界面新增“本机编译示例”。每次编译将时间戳 ID 写入示例串口输出，成功后自动选中刚生成的固件，便于区分旧参考固件。
- 模块版本升级为 `0.2.0-m0`，versionCode 2，仅 ARM64。现有 IDE/API v1 与正式语言包尚未改动。

当前是固定示例验证：Core 3.0.7、USB-OTG TinyUSB CDC、4 MiB Quad Flash、默认分区、关闭 PSRAM。Core/SDK 使用预编译缓存，只现场编译示例并链接；尚不支持任意工程、`.ino` 预处理、库管理、不同板型配置、LTO 或 Core 完整重编译。

## 验证证据

| 检查 | 结果及边界 |
| --- | --- |
| GMP/MPFR/MPC Android 程序 | QEMU 计算结果 42，通过 |
| GCC/binutils 构建及 GCC 构建自检 | 通过 |
| APK 原生输入 | 11 个 ELF64 AArch64，无动态解释器，LOAD 段对齐至少 16 KiB |
| 原生安装路径的编译/链接 | QEMU 下通过实际 Arduino 示例 |
| APK 重命名程序及 dispatch 调度 | `replay-profile.py --packaged-tools` 下编译和链接均通过 |
| ELF 到 ESP 镜像 | 官方 esptool 接受生成镜像，checksum 与 SHA-256 均有效 |
| 与官方参考镜像的加载内存比较 | 参考 ELF 生成镜像的非填充加载内容一致；不要求段排列与文件摘要相同 |
| Android 编译器生成的 ELF | Java 生成应用镜像 389,296 字节，esptool 两项校验通过 |
| 协议回归 | 731 项模拟检查通过，无硬件参与 |
| assembleDebug / lintDebug | 通过；Lint 0 错误、5 警告 |
| APK 签名与元数据 | v2 签名有效，原调试证书，包名/版本正确 |
| APK 内数据与原生程序摘要 | 与资产 manifest 一致，无 Windows EXE/DLL |
| 手机编译、新版烧录及串口 | 用户提供 0.2.0 实机日志，编译 ID 一致、烧录校验通过、连续计数和 hello 回显正常 |

Lint 提示为 target SDK、compile SDK、ChromeOS ABI、备份规则和应用图标。未压制新增 ABI 提示，当前仅提供 ARM64。

使用 NDK r30（30.0.16248370），编译命令指定 API 26；静态 CRT 的 Android ELF note 显示 API 37。不能仅凭编译参数或 QEMU 结果承诺 Android 8 起可用。最低 Android 版本、内核/SELinux 下原生进程执行与 16 KiB 页设备均需实测；对齐预检不能代替设备验证。

## 交付产物

- 新 APK：`artifacts/esp32-m0/esp32-s3-native-compiler-m0-debug.apk`。
- 大小：119,642,428 字节，约 114 MiB。
- APK SHA-256：`6f17a64ee82029941dcc47f5f12fc8bb6b09aa757b47a61ea3580c9f69c3877d`。
- 调试证书 SHA-256：`f1fa1170a83b9ac5d8436b25d9c163a07b68ad9a5567492d568906edeaa888e6`。
- 验证清单：`artifacts/esp32-m0/native-compiler-verification.json`，根据用户日志更新实机编译标记。内部 `dataManifest` 保留 APK 构建时原始值，不能修改已签名 APK 的内置清单。
- 数据 ZIP：47,762,196 字节，解压 171,163,098 字节、3,916 个文件。
- 数据 ZIP SHA-256：`a0d98e69591b1181b7e175517a68cb501b9e744753ba3a70b327df92edf6296b`。
- 原生程序总大小：54,738,952 字节。
- QEMU 编译与生成镜像：`.toolchain/esp32-android-port/emulated-build/`；这是开发校验产物，不作为手机现场编译的证据。
- 构建日志：`.toolchain/esp32-android-port/apk-build.log`，原生构建日志在同目录 `logs/`。
- 旧硬件测试 APK `artifacts/esp32-m0/esp32-s3-usb-m0-debug.apk` 与参考固件保持原样。

安装时需要编译器资产和临时产物空间，建议预留至少 600 MiB。首次解压需保持前台。APK 使用原调试签名，可以覆盖安装原型应用；不要卸载现有 IDE。

## 本轮实机验收步骤

1. 在 ARM64 Android 手机上覆盖安装新版 APK。点击“本机编译示例”，等待完成，保存日志中的编译 ID 与固件摘要。此步可以先不连接开发板。
2. 用原数据线连接开发板 USB-OTG 口，手动 BOOT/RESET 进入下载模式，刷新并授权，识别 ESP32-S3。
3. 编译成功后新固件已经选中。确认 4 MiB 配置及覆盖范围，再烧录，等待 Flash MD5 验证通过。
4. 按 RESET 启动，刷新设备并打开串口。输出应包含 `Pocket ESP32-S3 Android M0 <刚才的编译ID> <递增计数>`。发送文本，检查回显。
5. 保存手机型号、系统版本、板型与日志。若编译失败，优先提供完整阶段错误；不要把旧参考固件的成功当成本次成功。

烧录会覆盖合并镜像包含的完整 4 MiB。取消、拔线或退后台后需重新完整烧录。应用尚不支持后台编译/烧录、自动复位或断点续烧。

## 开发环境与复现命令

先读取本记录、模块 README 与 `git status --short`，不要清理现有未提交改动。Windows 的 `.toolchain`、`artifacts` 与构建产物均被忽略；新检出不会自动携带编译器。

环境使用 WSL `Ubuntu-24.04`，专用容器/卷均名为 `pocketide-esp32-android-build`，基础镜像 `pocketpy-termux-builder:local`。容器用户 1001:1001，仓库挂载 `/workspace`，Linux 构建目录 `/build/esp32s3`，NDK 位于 `/home/builder/lib/android-ndk-r30`。QEMU 已安装在该专用容器内。原有 Python 构建容器未修改。基础镜像尚未导出 Dockerfile，本轮环境不能视为完全可复现发行环境。

```powershell
python tools/esp32-android/fetch-sources.py
wsl -d Ubuntu-24.04 -u root -- docker start pocketide-esp32-android-build
wsl -d Ubuntu-24.04 -u root -- docker exec --user 1001:1001 pocketide-esp32-android-build bash /workspace/packaging/esp32-android/run-stage.sh all
wsl -d Ubuntu-24.04 -u root -- docker exec --user 1001:1001 pocketide-esp32-android-build bash /workspace/packaging/esp32-android/export-host-tools.sh
```

数据准备依赖旧阶段 Core/SDK 与电脑参考构建缓存，需先按模块 README 生成参考构建。配方使用 `.toolchain/esp32-android-port/reference-verbose.log` 中的链接命令，新环境需将参考构建的详细输出保存到此路径。

```powershell
python tools/esp32-android/prepare-profile.py
python tools/esp32-android/package-probe.py
wsl -d Ubuntu-24.04 -u root -- docker exec --user 1001:1001 pocketide-esp32-android-build python3 /workspace/tools/esp32-android/replay-profile.py --packaged-tools
./tools/test-esp32-m0.ps1
./build-local.ps1 -Product esp32-probe
python tools/esp32-android/verify-apk.py artifacts/esp32-m0/esp32-s3-native-compiler-m0-debug.apk
```

QEMU 回放将 ZIP 解压到 Linux 卷；不要从 Windows 挂载逐文件复制 SDK，耗时会显著增加。复现 GCC 构建依赖 qemu-user。WSL 可能在空闲时停止，长构建需维持一次前台 WSL 会话。

## 未提交改动与后续工作

本轮仍未提交或上传。已有修改为 `.gitignore`、`settings.gradle`、`build-local.ps1`；新增 `esp32-probe/`、`packaging/esp32-android/`、`tools/esp32-android/`、三个 ESP32 根工具与两份 ESP32 记录。原有五份其他项目未跟踪记录全部保留，具体清单见旧 M0 记录。

下一步补烧录中取消、拒权、拔线、重复编译/烧录以及生命周期恢复。之后开发可编辑草稿与错误定位，提炼宿主可选设备/构建能力接口、嵌入式工作区布局与正式 Arduino 语言包。仓库继续采用子模块开发；工具链/SDK 大文件作为独立版本资产发布，不直接进入 Git 源码。正式上传前还需补构建环境定义、目标库来源/许可证完整审计与匹配源码分发材料。

当前主要风险为最低 API 与其他手机尚未验证、固定板型/容量假设、预编译 Core 的适用范围和资产体积。完整 ESP-IDF/MicroPython 仍在后续范围。原型尚不支持完整 Arduino IDE 的任意工程能力，实机证据仅对应当前设备组合。

收尾已停止本轮专用容器，保留构建卷和缓存。没有提交、上传或操作用户硬件。收尾额度检查最低窗口剩余约 10%，未触发 5% 中断线；该读数不是对后续可用额度的保证。
