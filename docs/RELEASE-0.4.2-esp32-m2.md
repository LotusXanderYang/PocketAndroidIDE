# ESP32-S3 M2 checkpoint

主 IDE `0.4.2-m2` + Arduino 语言包 `0.1.0-m2`。本次公开为实验性预发布版本，供下载安装测试，不替换现有正式版本的 Latest 标记或语言包索引。

主 IDE 提供文件编辑、源码错误定位、原生 USB 烧录和串口收发。Arduino 编译器由独立 ARM64 APK 提供，新增 Embedded Build v1 接口保持原 Language Pack API v1 兼容。设备工具集中于顶部菜单，发送行固定，日志自动下滚并可清空；编译与烧录显示阶段、进度和耗时。

## 附件

- `pocket-android-ide-0.4.2-m2-debug.apk`：主 IDE，沿用原包名与调试签名。
- `arduino-esp32s3-0.1.0-m2-debug.apk`：可选 Arduino 语言包。
- `pack-sdk-embedded-v1-source.zip`：SDK 扩展源码参考，配合仓库使用。
- `esp32s3-rgb-cycle.cpp`：板载单颗 RGB 循环测试，默认 GPIO48，按实际板型修改。
- `progress-0.4.2-verification.json`：精确摘要与验证范围。
- `SHA256SUMS.txt`：以上附件 SHA-256。

覆盖安装主 IDE，Arduino 包验证后启用；不要先卸载以免丢失私有数据。首次验证需要解压组件和真实编译自测，请保持前台。

## 验证与边界

用户确认手机编译、烧录、串口收发、错误定位、设备界面、进度显示与板载 RGB 循环正常。证据为聊天反馈，没有新增完整板型、手机系统或原始日志，不扩大为全部外设通过。

构建通过；Lint 0 错误、1 项原有警告；86 项 IPC/UI 检查通过，四组布局各 49 项；ROM 协议模拟 1,072 项、源码处理 24 项通过。夹具不进行真实 USB 操作。

固定 ESP32-S3、Arduino Core 3.0.7、4 MiB Quad Flash、默认分区、无 PSRAM、USB-OTG CDC。仅单文件 C++；没有 `.ino` 自动声明、多文件或第三方库管理。手动 BOOT/RESET 进入下载模式，烧录后手动 RESET。覆盖完整 4 MiB，取消或断开后需重新完整烧录。

API 26、16 KiB 页设备、更多板型、异常恢复及原语言包设备回归仍需补充。第三方工具链源码归档锁定清单、补丁和原生构建脚本位于匹配提交的 `packaging/esp32-android/`，APK 包含相应工具许可文本。工具链大文件和签名私钥不提交 Git。

源码结构、资产准备链路和测试方法见仓库 `docs/ESP32-S3-M2-STATUS.md`。


Source revision: https://github.com/LotusXanderYang/PocketAndroidIDE/tree/ae0f06f5b0683c5bd79a4ada6cc4b5a835fc4b1e
