# ESP32-S3 RC1 源码与构建材料

本页记录主机源码包归档时的状态。1.0.0 已补齐八项参考产物的重建比对及目标组件清单，详见 [1.0.0 发行材料索引](RELEASE-1.0-SOURCES.md)。

本归档只覆盖 Android 端编译器源码、Arduino Core 3.0.7 和目标库来源清单。它不包含 IDE 整个仓库、Android NDK、Windows 工具包或完整 ESP-IDF 源码。解压时保留隐藏的 .toolchain 目录。文件清单见 SHA256SUMS.txt。

## Android 上运行的工具

在 Linux x86_64 上安装 Android NDK 30.0.16248370，设置 ANDROID_NDK_ROOT 指向该目录。准备 GNU 编译工具、make、patch、tar、xz、Python 3、flex、bison 和 texinfo。使用新的可写构建目录。以下命令从归档根目录运行。

~~~bash
sha256sum -c SHA256SUMS.txt
export ESP32_BUILD_ROOT="$PWD/build-esp32s3"
bash packaging/esp32-android/build-host-tools.sh all
bash packaging/esp32-android/export-host-tools.sh
~~~

六份上游源码的来源与摘要见 packaging/esp32-android/source-lock.json。构建脚本给 Binutils 和 GCC 加入 Espressif 的 S3 overlay，应用 gcc-libcxx-header-order.patch，编译静态依赖、交叉编译器和汇编链接工具。导出脚本构建 dispatch.c，生成 11 个 ARM64 程序和许可目录。可用 inventory/compiler-manifest.json 对照本次 APK 的文件名与哈希。此次未从头重编译这六份源码，尚未验证不同环境的结果可逐字节复现。

## 烧录到 ESP32-S3 的目标代码

- upstream 下是 Arduino Core 3.0.7 原始 ZIP。14 个板载库的 library.properties 和 src 文件来自其中的 libraries 目录。打包时另加 NOTICE.txt 与许可文本。
- packaging/esp32-android/target-lock.json 记录 Core、ESP32 Arduino Lib Builder 预编译 SDK 和 Xtensa 工具包的下载地址、大小与 SHA-256。后两份仅记录来源。inventory/versions.txt 和 inventory/esp32s3/dependencies.lock 均从该 SDK 归档读取。
- Windows 参考构建使用 Arduino CLI 1.2.2、esp32:esp32 3.0.7 和 esp32-probe/examples/UsbHello。安装目录为 .toolchain/esp32-m0/arduino-data/packages/esp32。使用下面的板型参数和 verbose 输出，保留编译数据库、链接行、核心静态库和三个固件文件。

~~~text
esp32:esp32:esp32s3:USBMode=default,CDCOnBoot=cdc,FlashMode=qio,FlashSize=4M,PartitionScheme=default,PSRAM=disabled
~~~

将参考构建输出放入 .toolchain/esp32-m0/reference-build，详细日志放入 .toolchain/esp32-android-port/reference-verbose.log。用 Python 运行 tools/esp32-android 下的 prepare-profile.py 和 prepare-libraries.py。生成的数据包来自锁定版本的头文件、库、编译选项、核心、板型及参考构建产物，目标 .o 和 .a 文件经过 strip --strip-debug 处理。二次打包时 ZIP 时间戳可能改变。

## 复核范围

在具备原始下载缓存及发行 APK 的开发工作区运行 python -I -B tools/esp32-android/rc1-sources.py <Arduino-APK>。对照清单 inventory/profile.json 的每条记录含比较结果和包内文件 SHA-256。generated-or-reference 表示由参考工程构建或脚本生成，这些文件未做独立重建。上游 SDK 锁定 ESP-IDF 632e0c2a9f、Lib Builder 769c168 和 TinyUSB 8b1e40c3e。仍需核对目标静态库与第三方组件的完整对应源码、构建参数和随附声明。仅凭 SDK 版本清单不能认定分发材料已经齐备。
