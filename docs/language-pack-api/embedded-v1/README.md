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

`source` 是只读、UTF-8 源码 FD，最大 128 KiB。宿主移除开头 BOM 并统一换行，禁止空字符和无效 UTF-8。源文件由普通 C++ 编译，函数需要先声明再调用，不自动生成 `.ino` 原型。

`firmware` 是写入端管道 FD。v1 固定输出 4,194,304 字节、从地址 0 合并的 ESP32-S3 固件，不以 Base64 或大 Bundle 传输。语言包异步读取源码、构建、写入并关闭管道，再发送完成回调。接收方必须同时读取管道，避免管道缓冲区填满后双方等待。

## 请求与结果

| 字段 | 请求 | 成功结果 |
| --- | --- | --- |
| `taskId` | UUID 字符串 | 同一 UUID |
| `protocolVersion` | 1 | 1 |
| `profileId` | 固定配置 ID | 同一配置 ID |
| `sourceSha256` | 规范化 UTF-8 源码摘要 | 同一源码摘要 |
| `status` | 无 | `ok` |
| `firmwareFormat` | 无 | `esp32s3-merged-v1` |
| `firmwareSha256` | 无 | 完整二进制摘要 |

失败使用 v1 的 `error` 或 `cancelled` 状态，提供 `message`、`errorCode`，有源文件坐标时提供 `line`、`column`。坐标从 1 开始；列号保留 GCC 的显示列含义。宿主跳到错误行开头，不直接把显示列当成 UTF-16 光标位置。

宿主检查任务、版本、配置、格式、源码摘要、固件大小及摘要，再验证镜像头、校验和、分区表和芯片。缺失、损坏或过量输出都不会成为可烧录固件。包更新或重装后需要重新验证。

## 生命周期与取消

当前一次只执行一个嵌入式任务。语言包按调用 UID 和 taskId 取消任务，监听回调 Binder 死亡，并关闭输入输出 FD。宿主提供 10 分钟任务上限，取消后最多等待 2 秒完成回调，再释放绑定和管道。

宿主在停止、退后台或关闭页面时取消编译和 USB 会话。编译器原生子进程使用独立进程组清理。源码、文件或语言包改变后，旧固件选择失效；烧录确认提交时再次检查快照。烧录中止后需要重新完整烧录。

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
