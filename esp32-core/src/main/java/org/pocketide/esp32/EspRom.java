package org.pocketide.esp32;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** Independent implementation of the documented ROM protocol; no stub or compression. */
public final class EspRom {
    private final SerialTransport transport;
    private final BooleanSupplier cancelled;
    private final byte[] buffer = new byte[4096];
    private int next, available;
    public interface Progress { void update(String stage, int done, int total); }

    public EspRom(SerialTransport transport, BooleanSupplier cancelled) {
        this.transport = transport;
        this.cancelled = cancelled;
    }
    private void checkCancelled() {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())
            throw new CancellationException("任务已取消，如已开始擦除或写入，请按原方式重试");
    }
    public static byte[] words(int... values) {
        ByteBuffer b = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int v : values) b.putInt(v);
        return b.array();
    }
    public static byte[] slip(byte[] packet) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0xc0);
        for (byte item : packet) {
            int v = item & 255;
            if (v == 0xc0) { out.write(0xdb); out.write(0xdc); }
            else if (v == 0xdb) { out.write(0xdb); out.write(0xdd); }
            else out.write(v);
        }
        out.write(0xc0);
        return out.toByteArray();
    }
    private byte[] frame(long deadline) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        boolean started = false, escaped = false;
        while (System.nanoTime() < deadline) {
            checkCancelled();
            if (next >= available) {
                available = transport.read(buffer, 200);
                next = 0;
                if (available <= 0) continue;
            }
            int value = buffer[next++] & 255;
            if (value == 0xc0) {
                if (escaped) throw new IOException("SLIP 转义截断");
                if (started && out.size() > 0) return out.toByteArray();
                started = true;
            } else if (started) {
                if (escaped) {
                    if (value != 0xdc && value != 0xdd) throw new IOException("SLIP 转义错误");
                    value = value == 0xdc ? 0xc0 : 0xdb;
                    escaped = false;
                } else if (value == 0xdb) { escaped = true; continue; }
                out.write(value);
                if (out.size() > 65543) throw new IOException("ROM 响应超限");
            }
        }
        throw new IOException("ROM 响应超时；请按住 BOOT，按一下 RESET，释放 BOOT 后重新连接");
    }
    private byte[] command(int op, byte[] data, int checksum, int timeout) throws IOException {
        checkCancelled();
        ByteBuffer packet = ByteBuffer.allocate(8 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        packet.put((byte) 0).put((byte) op).putShort((short) data.length).putInt(checksum).put(data);
        transport.write(slip(packet.array()), 3000);
        long deadline = System.nanoTime() + timeout * 1_000_000L;
        while (true) {
            byte[] reply = frame(deadline);
            if (reply.length < 8 || reply[0] != 1 || (reply[1] & 255) != op) continue;
            int count = MergedFirmware.u16(reply, 2);
            if (count < 4 || reply.length != 8 + count) throw new IOException("ROM 响应长度错误");
            int status = reply[reply.length - 4] & 255;
            if (status != 0) throw new IOException(String.format(java.util.Locale.ROOT,
                    "ROM 命令 0x%02x 失败：status=%d error=0x%02x", op, status, reply[reply.length - 3] & 255));
            return reply;
        }
    }
    private long readRegister(int address) throws IOException {
        return MergedFirmware.u32(command(0x0a, words(address), 0, 3000), 4);
    }
    private void writeRegister(int address, int value) throws IOException {
        command(0x09, words(address, value, -1, 0), 0, 3000);
    }
    public String identify() throws IOException {
        byte[] sync = new byte[36];
        Arrays.fill(sync, (byte) 0x55);
        sync[0] = 7; sync[1] = 7; sync[2] = 0x12; sync[3] = 0x20;
        command(0x08, sync, 0, 3000);
        if (readRegister(0x40001000) != 9) throw new IOException("芯片标识不匹配：只允许 ESP32-S3");
        long console = readRegister(0x3fcef14c) & 255;
        if (console != 3 && console != 4) throw new IOException("当前不是 S3 ROM 原生 USB 下载通道");
        // Read-only eFuse shadow registers: reject encryption/secure boot and octal Flash.
        long crypt = (readRegister(0x60007034) >> 18) & 7;
        if ((Long.bitCount(crypt) & 1) != 0 || (readRegister(0x60007038) & (1 << 20)) != 0)
            throw new IOException("不支持启用 Flash 加密或 Secure Boot 的设备");
        if ((readRegister(0x6000703c) & (1 << 9)) != 0)
            throw new IOException("尚未支持 Octal Flash，已停止操作");
        if (console == 4) {
            // Serial/JTAG does not automatically service the ROM watchdogs.
            writeRegister(0x600080b0, 0x50d83aa1);
            writeRegister(0x60008098, 0);
            writeRegister(0x600080b0, 0);
            writeRegister(0x600080b8, 0x8f1d312a);
            writeRegister(0x600080b4, (int) readRegister(0x600080b4) | 0x80000000);
            writeRegister(0x600080b8, 0);
        }
        return console == 3 ? "ESP32-S3 / USB-OTG ROM CDC" : "ESP32-S3 / USB Serial-JTAG";
    }
    public static final class DeviceInfo {
        public final String channel, mac, jedec;
        public final int flashBytes;
        private DeviceInfo(String channel, long mac, int id) {
            this.channel = channel;
            this.mac = String.format(Locale.ROOT, "%02X:%02X:%02X:%02X:%02X:%02X",
                    mac >>> 40, mac >>> 32 & 255, mac >>> 24 & 255, mac >>> 16 & 255, mac >>> 8 & 255, mac & 255);
            int maker = id & 255, type = id >>> 8 & 255, capacity = id >>> 16 & 255;
            jedec = String.format(Locale.ROOT, "%02X %02X %02X", maker, type, capacity);
            // esptool DETECTED_FLASH_SIZES has a second set of density codes for some vendors.
            if (capacity >= 0x34 && capacity <= 0x3a) capacity -= 0x20;
            if (capacity >= 0x20 && capacity <= 0x22) capacity -= 6;
            flashBytes = maker == 0 || maker == 255 || capacity < 0x14 || capacity > 0x1c ? 0 : 1 << capacity;
        }
        public String summary() {
            return channel + "\nMAC " + mac + "\nFlash " + (flashBytes == 0 ? "容量未知" : (flashBytes >> 20) + " MiB")
                    + " · JEDEC " + jedec;
        }
        public String compatibility(int required) {
            if (flashBytes == 0) return "无法确定 Flash 容量，请检查连接并重新进入下载模式";
            if (flashBytes < required) return "Flash 容量不足，固件要求 " + (required >> 20) + " MiB";
            return "容量符合 " + (required >> 20) + " MiB 固件要求";
        }
    }
    // ESP32-S3 SPI1 user transaction. Only issue JEDEC RDID (9F), never WREN or status writes.
    private int readFlashId() throws IOException {
        final int cmd = 0x60002000, user = cmd + 0x18, user2 = cmd + 0x20, miso = cmd + 0x28, w0 = cmd + 0x58;
        final int start = 1 << 18;
        int savedUser = (int) readRegister(user), savedUser2 = (int) readRegister(user2);
        int savedMiso = (int) readRegister(miso), savedData = (int) readRegister(w0);
        try {
            writeRegister(miso, 23);
            writeRegister(user, (1 << 31) | (1 << 28));
            writeRegister(user2, (7 << 28) | 0x9f);
            writeRegister(w0, 0);
            writeRegister(cmd, start);
            for (int poll = 0; poll < 10; poll++) {
                if ((readRegister(cmd) & start) == 0) return (int) readRegister(w0) & 0xffffff;
            }
            throw new IOException("读取 Flash ID 超时，请重新进入下载模式");
        } finally {
            writeRegister(user, savedUser);
            writeRegister(user2, savedUser2);
            writeRegister(miso, savedMiso);
            writeRegister(w0, savedData);
        }
    }
    public DeviceInfo inspect() throws IOException {
        String channel = identify();
        long mac = readRegister(0x60007044) | ((readRegister(0x60007048) & 65535L) << 32);
        command(0x0d, words(0, 0), 0, 3000);
        return new DeviceInfo(channel, mac, readFlashId());
    }
    private void prepare(MergedFirmware firmware, Progress progress) throws IOException {
        progress.update("识别芯片与 Flash", 0, 1);
        DeviceInfo info = inspect(); // Do not reuse information from an earlier connection.
        progress.update(info.summary(), 0, 1);
        if (info.flashBytes < firmware.flashSize)
            throw new IOException(info.compatibility(firmware.flashSize) + "，未擦除或写入");
        command(0x0b, words(0, firmware.flashSize, 65536, 4096, 256, 65535), 0, 3000);
    }
    private boolean matches(byte[] image, int offset, int length) throws IOException {
        byte[] result = command(0x13, words(offset, length, 0, 0), 0, 120000);
        if (result.length != 44) throw new IOException("ROM 返回的 Flash MD5 长度错误");
        String actual = new String(result, 8, 32, StandardCharsets.US_ASCII);
        if (!actual.matches("[a-fA-F0-9]{32}")) throw new IOException("ROM 返回的 Flash MD5 格式错误");
        byte[] region = offset == 0 && length == image.length ? image : Arrays.copyOfRange(image, offset, offset + length);
        return actual.equalsIgnoreCase(MergedFirmware.hex(MergedFirmware.digest("MD5", region)));
    }
    public static final class Comparison {
        public final boolean boot, table, ota, app, full;
        private Comparison(boolean boot, boolean table, boolean ota, boolean app, boolean full) {
            this.boot = boot; this.table = table; this.ota = ota; this.app = app; this.full = full;
        }
        private static String mark(boolean same) { return same ? "一致" : "不同"; }
        public String summary() {
            return "启动程序 " + mark(boot) + " · 分区表 " + mark(table) + "\n启动选择数据 " + mark(ota)
                    + " · 应用 " + mark(app) + "\n整份镜像 " + mark(full)
                    + (boot && table && ota && app && !full ? "（其他区域有变化，例如运行时保存的配置）" : "");
        }
    }
    public Comparison compare(MergedFirmware firmware, Progress progress) throws IOException {
        prepare(firmware, progress);
        byte[] image = firmware.copyBytes();
        progress.update("比对启动程序、分区表和启动选择数据", 0, 1);
        boolean boot = matches(image, 0, 0x8000);
        boolean table = matches(image, 0x8000, 0x1000);
        boolean ota = matches(image, 0xe000, 0x2000);
        progress.update("比对应用镜像", 0, 1);
        boolean app = matches(image, 0x10000, firmware.appBytes());
        progress.update("比对完整固件", 0, 1);
        return new Comparison(boot, table, ota, app, matches(image, 0, image.length));
    }
    public void flash(MergedFirmware firmware, Progress progress) throws IOException {
        prepare(firmware, progress);
        writeRegion(firmware.copyBytes(), 0, firmware.length(), progress);
    }
    /** Opt in per operation. Never fall back to a full erase, even on an unsupported layout. */
    public void updateApplication(MergedFirmware firmware, Progress progress) throws IOException {
        firmware.requirePocketS3();
        int count = firmware.appWriteBytes();
        if (count <= 0 || count > firmware.partition.appSize) throw new IOException("应用超出 app0 分区");
        prepare(firmware, progress);
        byte[] image = firmware.copyBytes();
        progress.update("核对板上启动程序、分区表和启动选择数据", 0, 1);
        if (!matches(image, 0, 0x8000)) throw new IOException("启动程序不同，已停止，未擦除");
        if (!matches(image, 0x8000, 0x1000)) throw new IOException("分区表不同，请核对工程设置，未擦除");
        if (!matches(image, 0xe000, 0x2000)) throw new IOException("启动选择数据不同，无法确认从 app0 启动，未擦除");
        progress.update("检查是否需要更新应用", 0, 1);
        if (matches(image, 0x10000, count)) {
            progress.update("应用一致，已跳过擦除和写入", count, count);
            return;
        }
        writeRegion(image, 0x10000, count, progress);
    }
    private void writeRegion(byte[] image, int offset, int count, Progress progress) throws IOException {
        int blocks = (count + 1023) / 1024;
        progress.update(offset == 0 ? "擦除固件覆盖区域" : "擦除 app0 中本次覆盖的扇区", 0, count);
        command(0x02, words(count, blocks, 1024, offset, 0), 0, 120000);
        for (int seq = 0; seq < blocks; seq++) {
            checkCancelled();
            byte[] chunk = new byte[1024];
            Arrays.fill(chunk, (byte) 255);
            int size = Math.min(1024, count - seq * 1024);
            System.arraycopy(image, offset + seq * 1024, chunk, 0, size);
            int checksum = 0xef;
            for (byte b : chunk) checksum ^= b & 255;
            ByteArrayOutputStream payload = new ByteArrayOutputStream();
            payload.write(words(1024, seq, 0, 0));
            payload.write(chunk);
            // Fail on ambiguous acknowledgement; do not silently replay a write.
            command(0x03, payload.toByteArray(), checksum, 5000);
            if (seq % 16 == 0 || seq == blocks - 1)
                progress.update("写入固件", Math.min((seq + 1) * 1024, count), count);
        }
        progress.update("校验 Flash MD5", count, count);
        if (!matches(image, offset, count))
            throw new IOException("Flash MD5 不一致，不能视为烧录成功");
        // Leave ROM in download mode; manual RESET avoids USB-OTG re-enumeration ambiguity.
        progress.update("校验通过，请按 RESET 启动固件", count, count);
    }
}
