# Embedded Build v1 可选扩展

## 范围

本扩展为语言包增加嵌入式固件构建能力。原 `ILanguagePack` v1 方法、接口描述符和文本输出协议保持不变。扩展位于 `org.pocketide.pack.embedded.v1`，使用独立 Binder 接口和版本号。

M2 仅支持 `esp32s3-arduino-3.0.7-usbotg-4m` 配置：ESP32-S3、Arduino Core 3.0.7、USB-OTG CDC、4 MiB Quad Flash 和关闭 PSRAM。工作区采用单文件 C++；Core/SDK 使用预编译缓存。

编译器二进制和目标库位于语言包 APK。IDE 保留工作区文件授权、USB 授权、烧录确认、传输和串口会话。语言包只接收本次源码的只读 FD，不接收 SAF URI、工作区树或 USB FD。

## 发现与验证

语言包继续通过 `org.pocketide.pack.v1.LANGUAGE_PACK` 服务及原 manifest 元数据发现。需声明 `initialize`、`cancel` 和 `embeddedBuild`，并提供对应 `selfTests`。嵌入式配置示例：

```json
{
  "embeddedWorkspace": {
    "protocolVersion": 1,
    "sourceFormat": "arduino-project-v1",
    "maxProjectFiles": 256,
    "partitionSchemes": ["default", "min_spiffs", "huge_app"],
    "libraryLayout": "libraries-src-v1",
    "buildOptions": "arduino-options-v1",
    "sketchFormat": "arduino-ino-v1",
    "cacheControl": "objects-v1",
    "profileId": "esp32s3-arduino-3.0.7-usbotg-4m",
    "firmwareFormat": "esp32s3-merged-v1",
    "service": "org.pocketide.arduino.ArduinoPackService"
  }
}
```

服务名必须等于已发现的 `entryService`。宿主只接受已实现的配置和固件格式，语言包不能提供可执行 UI 或任意界面布局。旧宿主不认识 `embeddedBuild` 时会忽略该包。

`minHostVersion` 仍沿用现有 v1 兼容基线。M2 通过新增能力和独立接口识别本扩展，不修改旧包的兼容条件。`selfTests.embeddedBuild.source` 是验证草稿；宿主真实调用构建扩展并检查返回固件。此验证不连接开发板，也不代替实际烧录测试。

## Binder 方法

使用 action `org.pocketide.pack.embedded.v1.BUILD` 显式绑定已确认的服务。该服务的 `onBind` 按 action 返回不同 Binder。

```text
IEmbeddedBuild.getProtocolVersion() -> 1
IEmbeddedBuild.build(request, source, firmware, callback)
IEmbeddedBuild.cancel(taskId)

IEmbeddedCallback.progress(taskId, message)
IEmbeddedCallback.finished(result)
```

`source` 是只读 FD。请求省略 `sourceFormat` 时传输单文件 UTF-8 源码，最大 128 KiB。宿主移除开头 BOM 并统一为 LF 换行，禁止空字符和无效 UTF-8。源文件由普通 C++ 编译，函数需要先声明再调用，不自动生成 `.ino` 原型。

### M3 多文件输入

声明 `embeddedWorkspace.sourceFormat` 为 `arduino-project-v1` 的包必须同时支持单文件输入。M3 宿主用包含两个编译单元和一个头文件的内置工程验证该能力。未声明时沿用 M2 单文件自测。用户开启多文件模式后，宿主在请求 Bundle 中加入同值的 `sourceFormat`，原有 AIDL 方法不变。

工程 FD 以 ASCII `PAJ1` 开头，随后为文件数量。每个文件依次写入路径字节数、相对路径、源码字节数、规范化源码。所有整数均为 32 位大端，文本均为 UTF-8。普通工程的路径按 Java String 自然顺序排序，规范化序列的 SHA-256 用作 `sourceSha256`。禁止尾随数据。参考实现为 `esp32-core` 中的 `SketchProject`。

工程默认最多 128 个文件。M9 引入可选的 `maxProjectFiles`，新版语言包可声明 256。合计源码最多 2 MiB，单文件最多 128 KiB。路径以 `/` 分隔，最多 512 字节，每段至多 100 个 UTF-16 码元。拒绝隐藏路径、空段、控制字符、反斜杠、冒号、双引号、重复路径和文件与目录冲突。基础格式允许 `.cpp`、`.h` 和 `.hpp`，至少一个 `.cpp`。开启草图扩展时可用根目录 `.ino` 作为入口。

构建失败时，`errorPath` 为工程相对路径，配合从 1 开始的 `line` 和 `column`。宿主核对文件成员和行号后才提供跳转。无法定位的链接错误保留日志。宿主在接收固件后、实际烧录前分别复核工程摘要。

`firmware` 是写入端管道 FD。v1 固定输出 4,194,304 字节、从地址 0 合并的 ESP32-S3 固件，不以 Base64 或大 Bundle 传输。语言包异步读取源码、构建、写入并关闭管道，再发送完成回调。接收方必须同时读取管道，避免管道缓冲区填满后双方等待。

### 工程级 C++ 库

声明 `embeddedWorkspace.libraryLayout` 为 `libraries-src-v1` 的包，在原有工程格式中识别 `libraries/<名称>/src/`。每个目录按名称排序后作为额外的头文件搜索路径。库的 `.cpp` 和工程其他单元一起编译，诊断路径保留完整的 `libraries/` 前缀。宿主用主程序、库头文件和独立库实现进行验证。

此项不改变 AIDL 和 PAJ1 编码，老包仍可编译普通工程。新版 IDE 对含上述路径的工程检查语言包能力。ZIP 解包、库启停、许可文件与备份均由宿主处理，语言包只接收生成固件所需的工程源码。

### M4 工程选项

声明 `embeddedWorkspace.buildOptions` 为 `arduino-options-v1` 的包允许 PAJ1 工程中额外包含根目录文件 `pocket-arduino.properties`。该文件参与文件数、源码总量和摘要核对，不作为独立编译单元。宿主对不声明此能力的语言包拒绝发送带设置的工程，旧工程不附带配置时使用原参数。

配置采用 UTF-8，每行一个 `key=value`，规范化后最多 1024 个 UTF-16 码元。空行和以 `#` 开头的注释行忽略。基础字段分别为 `optimization`（Os、O2、Og）、`warnings`（off、all、extra）、`logLevel`（0 至 5），默认值依次为 Os、off、0。拒绝重复字段、未知字段和非法值。宿主及语言包均解析并检查，仅允许预设值。

M10 允许声明 `partitionSchemes` 的语言包使用可选字段 `partition`。默认配置省略此行，其他配置必须为已支持的 `min_spiffs` 或 `huge_app`。工程宏、FQBN 和实际分区表使用同一选项。宿主依据已知启动区摘要核对返回值，不匹配则丢弃固件。预编译 Core 保持不变。

## 请求与结果

| 字段 | 请求 | 成功结果 |
| --- | --- | --- |
| `taskId` | UUID 字符串 | 同一 UUID |
| `protocolVersion` | 1 | 1 |
| `profileId` | 固定配置 ID | 同一配置 ID |
| `sourceSha256` | 单文件或规范化工程摘要 | 同一源码摘要 |
| `status` | 无 | `ok` |
| `firmwareFormat` | 无 | `esp32s3-merged-v1` |
| `firmwareSha256` | 无 | 完整二进制摘要 |

失败使用 v1 的 `error` 或 `cancelled` 状态，提供 `message`、`errorCode`，有源文件坐标时提供 `line`、`column`。坐标从 1 开始；列号保留 GCC 的显示列含义。宿主跳到错误行开头，不直接把显示列当成 UTF-16 光标位置。

宿主检查任务、版本、配置、格式、源码摘要、固件大小及摘要，再验证镜像头、校验和、分区表和芯片。缺失、损坏或过量输出都不会成为可烧录固件。包更新或重装后需要重新验证。

## 生命周期与取消

当前一次只执行一个嵌入式任务。语言包按调用 UID 和 taskId 取消任务，监听回调 Binder 死亡，并关闭输入输出 FD。宿主提供 10 分钟任务上限，取消后最多等待 2 秒完成回调，再释放绑定和管道。

宿主在停止、退后台或关闭页面时取消编译和 USB 会话。编译器原生子进程使用独立进程组清理。源码、文件或语言包改变后，旧固件选择失效；烧录确认提交时再次检查快照。烧录中止后需要重新完整烧录。

## Arduino 草图扩展

声明 `embeddedWorkspace.sketchFormat` 为 `arduino-ino-v1` 的语言包须同时声明工程能力和扩展名 `.ino`。单个草图也使用工程 FD。对于含草图的工程，PAJ1 第一条记录必须是主标签，其余文件按 Java String 自然顺序排序。主标签或源码变化会改变摘要。纯 C++ 工程编码保持不变。

语言包将主标签和其余按文件名排序的根目录 `.ino` 合成一个 C++ 编译单元，自动包含 Arduino.h，为常见函数生成前置声明，用 `#line` 保留相对路径和行号。其余 `.cpp` 仍分别编译。宿主验证使用主标签调用副标签的函数，再由副标签调用独立 C++ 文件中的函数。编译器返回的诊断路径必须存在于工程快照中。

## 可选缓存管理

声明 `embeddedWorkspace.cacheControl` 为 `objects-v1` 后，宿主可通过原有 `ILanguagePack.submit` 发送 `embeddedCacheInfo` 和 `embeddedCacheClear`。输入为空 ZIP，成功时输出为 UTF-8 十进制剩余字节数。仅管理该语言包的增量编译对象，不接收用户路径。编译中拒绝操作。旧包未声明时宿主提示升级，仍可导出已编译的固件。

## SDK 与实现位置

- SDK：`pack-sdk/src/main/aidl/org/pocketide/pack/embedded/v1/` 和相邻 Java 常量。
- 通用服务生命周期：`embedded-pack-base`。
- Arduino 实现：`packs/arduino-esp32`。
- 宿主客户端与设备面板：`ide`。
- ESP32 协议和源码处理：`esp32-core`。
- 模拟器 IPC 夹具：`embedded-probe`，仅用于测试，宿主禁止其 USB 操作。

生成源码 SDK：

```powershell
python tools/package-pack-sdk.py --embedded
```

输出在 `artifacts/esp32-m2/pack-sdk-embedded-v1-source.zip`。脚本拒绝覆盖已有归档，未修改原 v1 SDK ZIP/AAR。当前扩展未发布 Maven 包，旧预编译 AAR 不含新增接口。
