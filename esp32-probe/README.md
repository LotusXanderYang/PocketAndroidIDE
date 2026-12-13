# ESP32-S3 Arduino 原型

M1 的修改程序和错误定位已获用户实测确认。后续已进入 [M2 主 IDE/语言包集成](../docs/ESP32-S3-M2-2026-12-13.md)。本模块保留原型，公共代码已提取至 `esp32-core`，生成的编译器资产由 `packs/arduino-esp32` 提供。

当前版本 `0.3.0-m1` 支持单文件 Arduino C++ 草稿编辑、自动保存、UTF-8 导入导出、本机编译、错误行定位、USB 烧录和串口收发。界面分为草稿、设备和日志三页。源码变更或编译失败后，旧固件会取消选择。包名为 `org.pocketide.esp32probe`，与现有 IDE 独立安装。

最新产物和使用步骤见 [M1 开发记录](../docs/ESP32-S3-M1-2026-12-13.md)。配置固定为 ESP32-S3、USB-OTG CDC、4 MiB Quad Flash 和关闭 PSRAM，Core/SDK 使用预编译缓存。草稿按 C++ 编译，函数需先声明再调用；暂不支持多文件、自动生成 `.ino` 函数声明、第三方库管理或完整 Core 重编译。

用户已提供 `0.2.0-m0` 实机日志，手机编译、烧录校验、定时输出和回显均通过，实际下载通道为 USB Serial/JTAG。详见 [M0 实机记录](../docs/ESP32-S3-DEVICE-TEST-2026-12-05.md)。后续又确认 M1 修改程序运行和错误定位正常。工具链移植命令见 [编译器记录](../docs/ESP32-S3-ANDROID-COMPILER-2026-12-05.md)。

## 连接方式

Android 作为 USB Host，开发板作为 USB Device。优先使用 ESP32-S3 ROM 的 USB-OTG CDC 下载通道，也识别原生 USB Serial/JTAG 通道。应用根据 CDC 接口描述符选择端点，握手后读取芯片标识和 ROM 控制台编号。Type-C 外形和接口旁的 USB-OTG 标注都不能替代这一步核验。

烧录部分直接实现官方公开的 ROM 串口协议，使用纯 Java 验证 USB 通道。新版附带 Android 原生 GCC/binutils 编译组件；烧录部分未引入第三方烧录器二进制。后续可用官方 `esp-serial-flasher` 替换协议后端，`SerialTransport` 边界可继续复用。

先支持手动进入下载模式：按住 BOOT，按一下 RESET/EN，再释放 BOOT。随后刷新设备并申请 USB 权限。DFU 接口、USB 转 UART 芯片、非 Espressif VID 和多 CDC 组合接口均不在本原型支持范围内。运行中的 TinyUSB 固件能枚举 CDC，不代表它已经进入 ROM 下载模式。

## 构建与测试

在仓库根目录执行：

```powershell
.\tools\test-esp32-m0.ps1
.\build-local.ps1 -Product esp32-probe
```

APK 位于 `esp32-probe/build/outputs/apk/debug/esp32-probe-debug.apk`。使用 Android 默认调试签名，仅用于原型测试。原有 IDE 与语言包的签名配置保持不变。`Product=all` 暂不包含实验模块。

新版构建要求先生成被 Git 忽略的编译器原生文件与数据资产。已有本地缓存时可直接构建；全新检出需先按编译器记录执行源码构建、数据准备与打包脚本。ARM64 是当前唯一支持的 Android ABI；APK 声明 API 26 起，但尚未实测最低系统版本或 16 KiB 页设备。

模拟测试使用合成镜像和 ROM 模拟器，覆盖 SLIP 分包与转义、连续 SYNC 响应、S3 芯片识别、两类原生 USB 控制台、错误响应、损坏镜像、分区 MD5、Flash MD5、写入中取消和未使用 OTA 分区填充。合成镜像只用于测试，不能烧录到硬件。

M1 另覆盖写入中断开后重新完整烧录、旧固件失效、UTF-8 和大小限制、错误行号映射。`tools/test-esp32-ui.ps1` 仅在专用模拟器运行，使用去掉 ARM64 可执行文件的 UI 副本；它验证编辑与布局，不验证编译器或 USB。完整构建和运行方法见 M1 记录。

## 固件输入

只接受从地址 `0` 合并的 ESP32-S3 固件，分区表位于 `0x8000`，初始应用位于 `0x10000`。允许官方配方生成的尾部 `0xFF` 填充和空 OTA 槽。拒绝单独的应用 `.bin`、其他芯片镜像、截断镜像和第二个非空应用槽。

导入时核对镜像 chip ID、段长度、校验和、可选 SHA-256、分区地址及分区表 MD5。固件最多 16 MiB。镜像头声明的容量仅是固件配置，本原型尚未读取物理 Flash 的 JEDEC 容量。必须保证开发板实际容量不小于构建配置。

烧录前重新识别目标，拒绝启用 Secure Boot、Flash 加密或使用 Octal Flash 的设备。协议不提供 eFuse 写入、整片擦除、加密或签名操作。Serial/JTAG 通道在识别时会临时配置 RTC/SWD 看门狗，以避免下载期间复位；不会写入 eFuse。

烧录会擦除和写入合并镜像覆盖的完整地址范围。官方配方的 4 MiB 填充镜像会覆盖整个 4 MiB，包括 NVS、OTA 数据等现有内容。界面在写入前显示目标、覆盖范围和固件 SHA-256，并要求确认。

M0 采用 ROM 非压缩写入，块大小为 1024 字节。写入后要求 Flash MD5 匹配，才报告成功。烧录结束保留在下载模式，手动按 RESET 启动。中途取消、拔线或响应不明确时，停止任务并要求重新完整烧录，不尝试自动重放未确认写入。

## 准备 Arduino 参考固件

示例 `examples/UsbHello/UsbHello.ino` 每秒输出计数，并回显收到的串口内容，无需假设板载 LED 引脚。参考配置为 ESP32-S3、USB-OTG TinyUSB、开机启用 CDC、4 MiB Quad Flash、默认分区、关闭 PSRAM。

先在电脑准备 Arduino CLI 和 Core：

```powershell
arduino-cli core install esp32:esp32@3.0.7 --additional-urls https://espressif.github.io/arduino-esp32/package_esp32_index.json
python .\tools\build-esp32-reference.py --cli C:\实际路径\arduino-cli.exe
```

脚本只编译，不连接或烧录设备。输出位于 `artifacts/esp32-m0/reference/`，包含 `UsbHello.ino.merged.bin` 和构建元数据。可用 `--config` 指定已有的 CLI 配置。Core、S3 编译器和配套库的上游归档信息记录在 `reference-lock.json` 中；该文件记录参考及移植输入，并非完整 Android 工具链锁定清单。

参考固件已用 Windows Arduino CLI 1.2.2 和 Core 3.0.7 编译完成，通过 APK 同一套导入校验和官方 esptool 镜像检查。现成文件位于 `artifacts/esp32-m0/reference/UsbHello.ino.merged.bin`，大小为 4 MiB；同目录提供摘要和构建信息。用户已确认该固件烧录成功，定时输出和串口回显正常。4 MiB 配置需要开发板实际容量确认；若模块采用 Octal Flash，当前烧录原型会拒绝继续。

可再次检查真实固件：

```powershell
.\tools\test-esp32-m0.ps1 -Firmware .\artifacts\esp32-m0\reference\UsbHello.ino.merged.bin
```

## 实机验收步骤

M0 基础流程已由用户确认通过，原始日志保存在实机记录中。完整板型、Android 型号与系统版本和实际存储容量尚未收集。新版按以下步骤验收：

1. 覆盖安装 M1 APK。在草稿页修改示例的 `message` 和 `delay(1000)`，保存后退出重开，核对内容恢复。
2. 点击“编译草稿”。成功后确认新固件已选中，记录编译 ID 和摘要。
3. 连接原 C-to-C 数据线，手动进入下载模式。在设备页刷新、授权并识别 ESP32-S3，点击“烧录固件”并确认覆盖范围。
4. 等待 Flash MD5 通过，按 RESET，打开串口监视。检查修改后的消息、对应编译 ID 和计数，再发送文本检查回显。
5. 停止监视，故意写入一处未声明的函数调用。编译应失败，可以跳到错误行；此时点击烧录应提示先编译或导入固件。修复后重新编译、烧录。
6. 另行补拒权、烧录中取消和拔线后的实机恢复。失败时先复制日志，再重新进入下载模式并完整烧录。

旧版 `0.2.0-m0` 的固定示例流程已在用户当前设备上通过，保留原 APK 和参考固件供对照。M1 示例改为输出 `message | build <编译ID> | count <计数>`。

任务只支持前台会话。退到后台、锁屏或旋转导致 Activity 停止时，任务会取消并关闭接口。草稿会保存和恢复，固件选择与未结束任务不会恢复。当前不自动续烧、不后台保持串口；后续设备会话服务再承担这些功能。日志有长度限制，串口显示合并刷新，UTF-8 解码保留跨 USB 包的字符。

## Android 本机编译门槛

锁定版本的官方 S3 主机工具包含 Windows、Linux 和 macOS，没有 Android host。不能把 `aarch64-linux-gnu` 当成 Android ARM64 工具链直接打包。

```powershell
python .\tools\audit-esp32-android-toolchain.py
python .\tools\audit-esp32-android-toolchain.py --root C:\实际路径\候选工具链
```

审计器只读文件，不执行候选程序。它检查驱动和子工具是否存在、ELF 主机架构及动态加载器，失败返回 2。默认检查 `.toolchain/esp32-android`，输出 `.toolchain/esp32-m0/android-toolchain-report.json`。静态通过也不代表能编译，仍需验证动态依赖、安装路径、GCC 子工具查找、16 KiB 页和完整 Arduino 构建。

已将匹配 Core 的 S3 GCC 12.2.0/binutils 2.39 主机部分移植到 Android Bionic。11 个静态 ARM64 程序随 APK 安装到系统管理的原生库目录，目标头文件、静态库和链接脚本作为数据解压到应用私有目录。GCC 子工具由原生调度器定位，避免执行可写目录中的程序；固件生成由 Java 实现。打包工具通过静态 ELF、16 KiB 段对齐和摘要检查；实际打包程序已在 QEMU 下完成示例编译与链接，生成镜像通过官方 esptool。用户当前手机已通过固定示例编译与运行，最低 Android 版本与 16 KiB 页设备仍待实测。

## 资料与许可

- [ESP32-S3 USB-OTG 控制台](https://docs.espressif.com/projects/esp-idf/en/v5.0/esp32s3/api-guides/usb-otg-console.html)。
- [USB Serial/JTAG 控制台](https://docs.espressif.com/projects/esp-idf/en/stable/esp32s3/api-guides/usb-serial-jtag-console.html)。
- [ROM 串口协议](https://docs.espressif.com/projects/esptool/en/latest/esp32s3/advanced-topics/serial-protocol.html)。
- [固定版本 Arduino 构建配方](https://github.com/espressif/arduino-esp32/blob/3.0.7/platform.txt)。

本模块自有实现沿用仓库 MIT 许可。协议实现依据公开命令格式编写，未复制或打包 esptool 实现。参考工具和后续移植工具链按各组件许可分发，不能由仓库 MIT 许可代替。
