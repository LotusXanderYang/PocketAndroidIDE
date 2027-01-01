# 1.0.0 发行材料索引

四个 APK 各自沿用通过 RC1 实机验收的代码。Arduino 的 Android 编译程序、ESP32 目标程序、Python 和普通 C/C++ 运行时各有独立来源。以下三份 ZIP 分开保存，根目录的 SHA256SUMS.txt 列出各自包含的文件。完整上游包可能还含未被本项目选中的文件。

| 归档 | 内容与核对方法 |
| --- | --- |
| esp32-host-sources-1.0.0-rc.1.zip | Android 端编译工具的六份上游源码、补丁和构建脚本、Arduino Core 3.0.7 原始归档、14 个库的来源与目标文件索引。沿用 RC1 的原因是 1.0.0 的编译器和固件数据没有变化。 |
| esp32-target-inputs-*.zip | SDK 上游快照、21 个 IDF 一级子模块、两个 Git 依赖、27 个组件注册表归档及其文件校验表、八份参考产物的哈希、更新的参考构建脚本以及上游声明。与第一包重名的 prepare-profile.py 以本包为准。 |
| python-cpp-inputs-*.zip | 两份 Termux 构建配方仓库、30 份原料和补丁、NDK r30 声明、项目构建脚本、依赖锁及文件来源清单。 |

## ESP32-S3

目标 SDK 来自 esp32-arduino-libs-idf-release_v5.1-632e0c2a。SDK 自带的 versions.txt 与 esp32s3/dependencies.lock 位于主机源码包的 inventory 目录。各 Git 快照的完整提交和下载哈希见 packaging/release/inputs.json。其来源包括 [ESP-IDF](https://github.com/espressif/esp-idf/commit/632e0c2a9fc7c754db4135dabb67f7fc6aa9fb87)、[Arduino Lib Builder](https://github.com/espressif/esp32-arduino-lib-builder/commit/769c1681dd1393c0e386b42f287c78988ba28c40)、[TinyUSB](https://github.com/hathach/tinyusb/commit/8b1e40c3e2447de5b4a86bbcdcc0344946a4793d)、[Espressif Newlib](https://github.com/espressif/newlib-esp32/commit/ff0b7d937917fd4847d9eb1a12d709a1cb651938) 和 [crosstool-NG](https://github.com/espressif/crosstool-NG/commit/e7aaa146ea0247b24cf94cfea9c3b05a49aaa8c7)。注册表中的版本和 component_hash 与 SDK 记录一致，3426 个成员通过大小和 SHA-256 核对。

参考重建使用 Arduino CLI 1.2.2、Core 3.0.7、USB-OTG CDC、QIO、4 MB、默认分区和禁用 PSRAM。用原板型参数在临时目录重新编译 UsbHello。chip-debug-report.cpp 与 firmware_msc_fat.c 含编译时间宏。脚本对这两个翻译单元分别使用原构建的 2026-12-05 15:47:53 和 15:47:51 作为 GCC 的 SOURCE_DATE_EPOCH 时间来源，再重新归档和剥离调试信息。八份生成文件与候选版字节一致。

这项检查从锁定的 Arduino SDK 和 Xtensa 工具包开始，未从源码重建全部 SDK 静态库。部分上游仓库提供厂商预编译对象。Git 快照不自动展开多级子模块。清单中的归档哈希用于重查当前文件，不能视为上游对全部二进制出具的来源证明。

## Python 和 C/C++

Python 基础包采用 [Termux 6be420e](https://github.com/termux/termux-packages/tree/6be420e7536d1e228f3ffee2eb74ca2736a73fc1)，含 CPython 3.14.6。构建前应用 prefix.patch。Python 运行时从原单体包中选取标准库和所需动态库，以 prepare_runtime.py 替换同长度包名前缀并加入项目桥接脚本。终端面板库来自 ncurses-ui-libs。证书集合的 SHA-256 同时匹配 ca-certificates 配方与锁定的 Debian 包。

C/C++ 运行时从锁定的 Termux aarch64 包中选取 Clang、LLD、LLDB 和相关文件。LLDB 附带 Python 3.14.8。所附 [Termux c66db11](https://github.com/termux/termux-packages/tree/c66db1167dc68df6fe8d966d0b2e5a2cc15b4592) 提供匹配 3.14.8 的构建配方，无法从已下载的二进制中确认构建服务器当时的完整仓库状态。构建工具参考 packs/cpp 的两个锁文件及解包、重定位脚本。NDK 30.0.16248370 为外部构建输入，随附其 NOTICE 与 NOTICE.toolchain，未包含整套 NDK。

inventory/origins.json 列出两包的文件与匹配的上游包内路径。核对从已锁定的 .deb 开始，由内存读取并替换安装路径前缀后比较哈希。多个文件内容一样时列出所有候选路径，不假定唯一来源。Python 的 683 项来自 16 个包，另有项目桥接脚本。普通 C/C++ 的 4405 项工具链内容和 5 个原生文件匹配 28 个包，依赖锁中的另外两个包 ca-certificates 与 llvm 没有匹配选入内容。项目自行编写的加载器及包装器另附源码。

三份材料可从 [v1.0.0 发布页](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/tag/v1.0.0) 下载。请使用发布页的 SHA256SUMS.txt 核对归档文件，再使用各压缩包内的同名清单核对成员。第三方组件的声明与来源见 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)。
