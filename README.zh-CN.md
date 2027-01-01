[English](README.md) | **简体中文**

# Pocket Android IDE

面向 ARM64 Android 手机和平板的编程工作台。连接 ESP32-S3 即可在本机编译、烧录和查看串口波形。Python 与普通 C/C++ 通过独立语言包运行和调试。

**[下载 1.0.0 完整安装包](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v1.0.0/Pocket-Android-IDE-1.0.0.zip)** · [正式发布页](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/tag/v1.0.0) · [安装与迁移](docs/RELEASE-1.0.md) · [数据与权限](docs/PRIVACY.md)

> **旧版用户请先备份。** M23、M2 等调试签名版不能直接覆盖安装。请先导出工程、草稿和固件，在其他设备或独立环境验证副本。正式签名的 M27 和 RC1 可以备份后原地更新。

## 快速开始

1. 在 Android 8.0 及以上 ARM64 设备上安装[主 IDE](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v1.0.0/ide-1.0.0.apk)。从完整 ZIP 安装时先解压，逐个打开 APK。
2. 按需安装 [Arduino ESP32-S3](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v1.0.0/arduino-esp32-1.0.0.apk)、[Python](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v1.0.0/python-1.0.0.apk) 或 [C/C++](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v1.0.0/cpp-1.0.0.apk)。只使用开发板时，主 IDE 和 Arduino 包即可。
3. 在「设置 → 语言包管理」中选择对应的包，点击「验证并启用」，查看结果后选择「启用通过的能力」。安装或升级时可核对 [SHA-256 校验表](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v1.0.0/SHA256SUMS.txt)。

## ESP32-S3

使用支持 USB Host 的安卓设备和开发板的 USB-OTG 数据口。当前配置为 Arduino Core 3.0.7、4 MiB Flash 布局和关闭 PSRAM。完整烧录会覆盖前 4 MiB，请先备份。开发板端拔插后若串口无输出，停止监视，按 RESET 后重开。

支持多标签 .ino、C/C++ 多文件、工程库、14 个内置库、增量编译、跨文件错误定位、固件存档及比对、应用区更新、串口收发与绘图导出。导入工程 ZIP 后编辑的是独立副本。参见[语言包构建](packs/arduino-esp32/README.md)和[嵌入式接口](docs/language-pack-api/embedded-v1/README.md)。

> [Python · PyTorch Lab 已拆分为独立项目](https://github.com/LotusXanderYang/PocketPyTorchLab)。Lab 面向离线 CPU 小模型训练，不需要安装本 IDE。

## 亮点

- **按需安装语言能力**：IDE 基础 APK 约 379 KiB，不捆绑 Python、PyTorch 或 C/C++ 工具链。安装语言包后，IDE 会检查签名、权限与能力并运行自检，通过后才开放对应操作。
- **从编辑到调试都在工作台内**：文件树、标签页、搜索、输出/问题/构建记录和任务状态集中显示。调试支持断点、单步、继续、暂停、变量与调用栈；失败和异常能定位到源码。
- **适合触屏，也支持实体键盘**：长按文件可删除，补全可点选；支持缩进、括号配对、保存快捷键、自定义字体及代码高亮配色。
- **工作区由用户选择**：通过 Android 系统文件选择器授权可写文件夹。运行前复制项目快照，写回时检测外部修改，避免覆盖用户同时编辑的文件。
- **开放语言包接口**：第三方可按 [Language Pack API v1](docs/language-pack-api/v1/README.md) 和 [SDK](pack-sdk/README.md) 制作独立 APK；[静态目录](docs/language-pack-index.json)只列真实发布并校验过的语言包。

## 当前版本的能力

| 组件 | 已提供 | 范围 |
| --- | --- | --- |
| IDE | 文件与项目编辑、SAF 工作区、主题/背景/字体/高亮设置、任务与调试界面、图像预览 | 本体不运行代码 |
| [Arduino 包](packs/arduino-esp32/README.md) | 本机编译、固件烧录与串口监视 | ESP32-S3 原生 USB 数据口 |
| [Python 包](packs/python/README.md) | CPython 3.14.6 运行、补全、诊断、DAP 调试、取消 | 本批未包含 NumPy、Matplotlib、PyTorch 或通用 `pip install` |
| [C/C++ 包](packs/cpp/README.md) | Clang/LLD 构建运行、补全、诊断、LLDB 调试 | 面向单目标课程项目；多文件配置使用 `.pocket-cpp.json` |
| [Echo 示例包](sample-pack/README.md) | 语言包接口与权限边界示例 | 供接口开发和测试 |

RC1 到 1.0.0 的四包覆盖升级、数据保留、ESP32 编译烧录、Python 文件写回、C++ 断点调试与重启均已通过真机验收。外接 SD 卡、API 26 和 16 KB 页设备仍缺实机验证。参见[发行材料索引](docs/RELEASE-1.0-SOURCES.md)。

## 从源码构建

需要 JDK 17、Android SDK Platform 35 和 Gradle 8.13。仓库含 Gradle wrapper；语言包运行时与工具链按各自锁定清单准备，不提交大型二进制到 Git。

```powershell
git clone https://github.com/LotusXanderYang/PocketAndroidIDE.git
cd PocketAndroidIDE
.\build-local.ps1 -Product ide
.\build-local.ps1 -Product python
.\build-local.ps1 -Product sample
```

C/C++ 包的固定工具链与构建步骤见[组件说明](packs/cpp/README.md)；第三方组件的归档、源码与许可线索见[第三方源码指引](docs/THIRD-PARTY-SOURCE.md)。独立 Lab 的构建方法见[Lab 仓库](https://github.com/LotusXanderYang/PocketPyTorchLab)。旧一体化源码保留在 `v0.2.0-alpha.1` 标签和原提交历史中。

本项目自有源码采用 [MIT License](LICENSE)。语言包及内嵌工具链的第三方许可证见各包声明；各版本的组件与来源见[第三方声明](THIRD_PARTY_NOTICES.md)。

## 早期预览版的 Python 库与图像

以下是预览版记录。1.0.0 不附带这些扩展，旧版扩展与正式签名的组合未经本轮验证。

安装库 APK 后，进入“语言包 → Python 库扩展”，核对来源并验证启用。独立 NumPy 与 Matplotlib + NumPy 组合包二选一。切换原生库前，先禁用旧选择，再重启 Python 进程。若旧 NumPy 仍导致冲突，保持独立 NumPy 禁用并重启设备。

Matplotlib 使用 Agg 后端保存 PNG。点击文件树中的图片，可在 IDE 内预览、缩放、拖动和刷新。支持 PNG、JPEG、WebP、BMP 和 GIF 首帧；大图会降采样，原文件内容保持不变。

用户已确认 NumPy 计算、连续运行和调试正常，Matplotlib 已成功生成图像。Matplotlib 完整调试及卸载回归、API 26 和 16 KB 页设备仍未验证。详见[预览记录](docs/IMAGE-PREVIEW-2026-11-24.md)。

旧版 Release 提供 [Extension-APIs-v1.zip](https://github.com/LotusXanderYang/PocketAndroidIDE/releases/download/v0.3.0-alpha.1/Extension-APIs-v1.zip)，包含语言包 API v1、Python 库扩展 API v1、各自的 Prompt、Schema、SDK 和模板。它是配合对应仓库源码使用的参考包。
