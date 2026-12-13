# ESP32-S3 手机实机验证记录

## 结论与范围

用户在本聊天中提供日志，并说明最后一次 USB 会话关闭为手动操作。根据该日志，`0.2.0-m0` 已在用户当前设备组合上完成手机本机编译、链接、固件生成、烧录校验、启动输出和串口回显。固定示例的 M0 基础流程验收通过。

开发板接口标注为 USB-OTG，实际 ROM 识别结果为 `ESP32-S3 / USB Serial-JTAG`。连接方式仍为开发板 Type-C 口和 C-to-C 数据线。接口标注与协议识别结果分别记录，不根据接口名称推断下载通道。

手机型号、Android 版本、完整开发板型号、实际 Flash/PSRAM 容量尚未提供。该结果不代表所有 ESP32-S3 开发板或最低 Android 版本均已验证。示例仍使用固定 4 MiB Quad Flash、关闭 PSRAM 和预编译 Core/SDK。

## 可核对的标识

- 实测 APK：`artifacts/esp32-m0/esp32-s3-native-compiler-m0-debug.apk`，版本 `0.2.0-m0`。
- APK SHA-256：`6f17a64ee82029941dcc47f5f12fc8bb6b09aa757b47a61ea3580c9f69c3877d`。
- 手机编译 ID：`1796462145285`。
- 手机生成固件 SHA-256：`d15ca18576e6e8ea7270b20a5036fc419e996f222858ebaa121fcce4ddf0ace0`。
- 运行输出包含相同编译 ID，计数从 6 连续到 18，中间出现 `hello` 回显。
- 日志中的“烧录并校验通过”表示程序完成 Flash MD5 检查后报告成功。

证据来源为用户提供的运行日志，不是开发端直接采集。用户未上传生成固件文件，固件摘要按日志记录。

## 用户日志

保留原始文字，按用户消息中的分隔符换行：

```text
USB 设备数：0
校验本机编译组件……
首次解压编译组件，保持应用在前台……
Android 本机编译 ID：1796462145285
编译 Arduino 示例……
链接 Arduino 示例……
生成 ESP32-S3 固件镜像……
本机编译完成，固件已选中。串口输出应包含编译 ID 1796462145285
SHA-256 d15ca18576e6e8ea7270b20a5036fc419e996f222858ebaa121fcce4ddf0ace0
USB 设备数：1
USB 已授权，请重新点击所需操作。
ESP32-S3 / USB Serial-JTAG
烧录并校验通过。请按 RESET，再启动串口监视。
USB 设备数：0
USB 设备数：1
USB 已授权，请重新点击所需操作。
Pocket ESP32-S3 Android M0 1796462145285 6
Pocket ESP32-S3 Android M0 1796462145285 7
Pocket ESP32-S3 Android M0 1796462145285 8
Pocket ESP32-S3 Android M0 1796462145285 9
Pocket ESP32-S3 Android M0 1796462145285 10
Pocket ESP32-S3 Android M0 1796462145285 11
Pocket ESP32-S3 Android M0 1796462145285 12
Pocket ESP32-S3 Android M0 1796462145285 13
Pocket ESP32-S3 Android M0 1796462145285 14
Pocket ESP32-S3 Android M0 1796462145285 15
hello
Pocket ESP32-S3 Android M0 1796462145285 16
Pocket ESP32-S3 Android M0 1796462145285 17
Pocket ESP32-S3 Android M0 1796462145285 18
任务未完成：USB 会话已关闭
最后为手动关闭
```

## 后续修正与待验收项

`0.2.1-m0` 修正主动停止提示：串口任务在取消后显示“串口监视已停止”，不再把关闭 USB 引发的异常显示为任务失败。没有取消标记时，USB 错误仍显示失败。取消烧录时继续提示重新完整烧录。

`0.2.1-m0` 单独构建，保留已实测 `0.2.0-m0` APK。本条实机证据只对应 `0.2.0-m0`；提示修正版仍需手机验证。

修正版路径为 `artifacts/esp32-m0/esp32-s3-native-compiler-0.2.1-m0-debug.apk`，versionCode 3。大小 72,990,797 字节，SHA-256 为 `015fd0e692467c0fab89bdcdb31aa59d7bbf3d51f1b12809fbff871bed2340db`。构建和 Lint 通过（0 错误、5 警告），签名与旧版一致，11 个原生组件及数据 ZIP 摘要均通过。手机上主动停止时的提示尚待验证。

后续先补重复编译和烧录、拒绝权限、烧录中取消、拔线恢复及退后台行为。之后开发可编辑草稿与错误定位，再提炼宿主可选能力接口和正式语言包。原型通过固定示例验收，不代表完整 Arduino IDE 已完成。
