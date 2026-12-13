# Arduino ESP32-S3 语言包

本模块是同仓库内的 Gradle 子项目，生成独立安装的语言包 APK。编译器和目标库由该包提供，主 IDE 负责文件、编辑器、USB 烧录和串口。包名为 `org.pocketide.arduinoesp32`，当前版本为 `0.1.0-m2`。

固定配置为 ESP32-S3、Arduino Core 3.0.7、4 MiB Quad Flash、默认分区、关闭 PSRAM 和 USB-OTG CDC。实际下载通道由 ROM 识别，用户原设备识别为 USB Serial/JTAG。当前支持单文件 C++，没有 `.ino` 自动函数声明、多文件构建或第三方库管理。

## 安装与使用

1. 安装 M2 主 IDE 和本语言包。主 IDE 继续使用 `com.example.pocketandroidide` 和原调试证书，保留现有数据。旧 ESP32 原型应用可继续保留。
2. 在主 IDE 的“语言包”中选择 Arduino，查看包名、签名、权限和能力，验证后启用。首次验证会解压组件并构建测试固件，请保持前台。
3. 工作区切换为编译、烧录和设备入口。新建 `sketch.cpp`，修改默认程序，点击编译。
4. 在设备面板连接并授权开发板，手动 BOOT/RESET 进入下载模式。确认固件与覆盖范围后烧录，完成后手动 RESET，再启动串口监视。

语言包安装后可打开其说明页并进入主 IDE。若系统不允许冷绑定，宿主会使用包内 NoDisplay Activity 做一次启动；该入口不运行用户代码，也不操作设备。

M1 修改程序和错误定位已由用户确认通过。M2 独立服务编译、主 IDE 烧录及串口收发也已由用户确认通过。新的主 IDE 设备界面修订需要另行验收，语言包仍沿用本版本。本地测试情况见 [M2 开发记录](../../docs/ESP32-S3-M2-2026-12-13.md)。

## 构建

```powershell
./build-local.ps1 -Product arduino
```

该入口生成主 IDE 和语言包，`Product=all` 暂不包含实验 Arduino 包。输出分别位于 `ide/build/outputs/apk/debug/` 和本模块 `build/outputs/apk/debug/`。

生成的 `src/main/assets/esp32-compiler.zip`、`compiler-manifest.json` 和 `src/main/jniLibs/arm64-v8a/libesp_*.so` 被 Git 忽略。工具链构建、摘要锁定和数据准备沿用 M0 记录。`export-host-tools.sh` 与 `package-probe.py` 现已输出到本模块目录，ESP32 原型应用从此目录复用组件。

协议与宿主扩展见 [Embedded Build v1](../../docs/language-pack-api/embedded-v1/README.md)。本包通过原 v1 接口提供初始化和取消自测，通过独立嵌入式接口传递固件，不把二进制写入 v1 文本输出。

## 发布方式与限制

源码继续放在当前仓库中。主 IDE 和语言包按独立 APK 发布，用户按需安装。工具链大文件作为对应版本资产分发，不放入 Git，也不另建一份完整 IDE 仓库。正式发布前仍需整理完整匹配源码、构建环境和第三方许可材料。

使用原调试签名，以 [ESP32 M2 实验性预发布版](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/tag/v0.4.2-esp32-m2)公开下载，语言包索引尚未更新。最低 Android 版本、16 KiB 页设备及更多板型尚未验收。烧录会覆盖完整 4 MiB；取消、拔线或退后台后需要重新完整烧录。
