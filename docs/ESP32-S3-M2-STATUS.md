# Arduino ESP32-S3 M2

当前主 IDE 为 `0.4.2-m2`，Arduino 语言包为 `0.1.0-m2`。源码以同仓库 Gradle 子模块维护，语言包独立安装。现有 Language Pack API v1 不变，新增可选 [Embedded Build v1](language-pack-api/embedded-v1/README.md)。本阶段安装包和 SDK 已公开为 [ESP32 M2 预发布版](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/tag/v0.4.2-esp32-m2)，不替换现有正式版本的 Latest 标记。

用户已通过聊天确认：手机本机编译、USB 烧录、串口收发、源码错误定位、顶部设备菜单、固定发送行、自动滚动、清空、编译和烧录进度，以及[板载 RGB 循环示例](../examples/esp32s3/RgbCycle.cpp)均正常。完整板型、手机系统等资料尚未补齐，不将这些结论扩大到全部外设或所有设备。

## 配置和使用

支持单文件 Arduino C++，固定 ESP32-S3、Core 3.0.7、4 MiB Quad Flash、默认分区、关闭 PSRAM、USB-OTG CDC。连接开发板原生 USB Type-C 数据口，实测 ROM 通道识别为 USB Serial/JTAG。手动 BOOT/RESET 进入下载模式，烧录完成后手动 RESET。固件覆盖完整 4 MiB，取消或断开后需重新完整烧录。

安装主 IDE 与 Arduino 包，在语言包列表验证并启用，然后新建或导入 `.cpp`，编译后烧录。顶部“设备”菜单提供识别、刷新、设备选择、串口与停止；串口发送行固定在设备页标签下方。进度窗口显示阶段与耗时，写入百分比来自已确认字节数，MD5 校验完成后才报告成功。

当前没有 `.ino` 自动函数声明、多文件、第三方库管理、ESP-IDF 或 MicroPython 支持。RGB 示例默认 GPIO48，实际引脚须按板型确认；GPIO/RMT 彩灯正常不能代替 I²C、SPI、ADC、PWM 等验证。

## 源码构建与生成资产

需要 JDK 17、Android SDK 35、Gradle 8.13，及相应固定编译器资产。主 IDE 不包含工具链，Arduino 包才包含 Android ARM64 工具程序和目标库。

```powershell
./build-local.ps1 -Product arduino
```

资产准备链路为 `tools/audit-esp32-android-toolchain.py`、`tools/build-esp32-reference.py`、`tools/esp32-android/prepare-profile.py`、`packaging/esp32-android/build-host-tools.sh`、`export-host-tools.sh` 和 `tools/esp32-android/package-probe.py`。它们是有环境前提的分阶段工具，首次准备需结合 [M0 编译器记录](ESP32-S3-ANDROID-COMPILER-2026-12-05.md)，不是一键全新环境安装脚本。原生构建使用 Linux/NDK；源码归档、补丁与摘要见 `packaging/esp32-android/`。

生成的工具链 ZIP、manifest、ELF 和测试固件均不提交 Git。新检出还需自行生成 `.toolchain/android-user/debug.keystore`；项目拒绝隐式更换已安装应用的签名。自行生成的证书不能覆盖作者签名的 APK，分发私钥不在仓库中。

## 验证及后续

最近一次自动验证：主 IDE 与测试 APK 构建通过，Lint 0 错误、1 项原有警告；86 项 IPC/UI 检查通过，横竖屏、深浅主题和 200% 字体四组布局各 49 项通过。ROM 协议和源码处理此前分别通过 1,072 项及 24 项检查。模拟器使用禁止 USB 的夹具，真实硬件结论来自用户反馈。

异常恢复、原语言包真实设备回归、API 26、16 KiB 页设备和更多板型尚需补充。工具链源码锁定清单、补丁及构建脚本位于匹配提交的 `packaging/esp32-android/`，APK 附带工具许可文本。更多设备的兼容矩阵仍需补充；本次为实验性预发布版本。阶段记录见 [M2 集成](ESP32-S3-M2-2026-12-13.md)、[界面](ESP32-S3-M2-UI-2026-12-13.md)和[进度](ESP32-S3-M2-PROGRESS-2026-12-13.md)。
