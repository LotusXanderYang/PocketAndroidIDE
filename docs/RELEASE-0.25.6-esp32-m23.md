# ESP32-S3 M23 · Android 本机 Arduino 开发预发布版

## 下载与安装

- 首次使用建议下载[完整 ZIP](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v0.25.6-esp32-m23/PocketIDE-ESP32S3-M23-0.25.6.zip)，含两个 APK、示例工程和库、测试固件、离线串口检查页及操作说明。
- 也可单独下载[主 IDE 0.25.6-m23](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v0.25.6-esp32-m23/pocket-android-ide-0.25.6-m23-debug.apk) 和 [Arduino 语言包 0.9.1-m23](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v0.25.6-esp32-m23/arduino-esp32s3-0.9.1-m23-debug.apk)。两者均为调试签名。安装后在语言包页验证并启用 Arduino ESP32-S3，首次解压请保持前台。
- [SHA-256 校验清单](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v0.25.6-esp32-m23/SHA256SUMS.txt) · [安装与 S3Bench 自检](https://github.com/LotusXanderYang/PocketAndroidIDE/blob/v0.25.6-esp32-m23/docs/ESP32-S3-M23-TEST-2026-12-27.md)

## 从 M2 到 M23

- 支持 C++ 多文件工程、多标签 `.ino`、C17 混合编译、增量编译、智能补全和跨文件错误定位。
- 新增 14 个内置库、离线依赖管理和工程 ZIP 导入导出。导入后编辑独立副本。
- 支持 BIN 导入导出、固件存档和比对、仅更新应用分区、串口文本与 HEX 收发、日志及可缩放的波形绘图器。

## 升级和使用范围

**升级**　已装 0.9.1-m23 的用户只需覆盖安装主 IDE 0.25.6-m23（46）。保留原有工程、语言包及固件。使用相同签名，勿先卸载。

**普通拔插**　移除断线自动重连开关、倒计时、无数据重试、额外的 DTR/RTS 握手、USB 接口等待和模式切换逻辑。旧版保存的自动重连选项不再生效。串口断开时停止监视。接回设备后，请按 RESET，再手动打开串口监视。

**保留功能**　本次烧录校验通过后，仍可按确认框内的单次选项，在用户按 RESET 后启动监视。原有编译、烧录、工程库、固件管理、串口日志和绘图器继续保留。

**适用范围**　Android ARM64、ESP32-S3 原生 USB-OTG、Arduino Core 3.0.7、4 MiB Quad Flash 布局、PSRAM 关闭。完整烧录覆盖前 4 MiB，操作前先备份。外接 SD 卡未实测。本版不承诺免复位恢复。

**实机反馈**　M23 阶段已验证手机编译、烧录、串口收发、绘图、工程库、应用区更新、NVS 保留、板载 RGB 和 Wi-Fi 扫描。I²C 外设应答未单独确认。

**USB 兼容性提示**　在一套 OTG 转接头和 A 转 C 线组合上，开发板端一个插入方向可能在重接后出现串口已打开却无数据的情况。原因待确认。请关闭监视，短按 RESET，待设备重新出现后再打开监视。写入和校验期间请勿拔线或复位。
