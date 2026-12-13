package org.pocketide.esp32;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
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
            throw new CancellationException("任务已取消；写入开始后固件可能不完整，请重新完整烧录");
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
            if (next == available) {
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
        if (readRegister(0x40001000) != 9) throw new IOException("芯片标识不匹配：M0 只允许 ESP32-S3");
        long console = readRegister(0x3fcef14c) & 255;
        if (console != 3 && console != 4) throw new IOException("当前不是 S3 ROM 原生 USB 下载通道");
        // Read-only eFuse shadow registers: reject encryption/secure boot and octal Flash.
        long crypt = (readRegister(0x60007034) >> 18) & 7;
        if ((Long.bitCount(crypt) & 1) != 0 || (readRegister(0x60007038) & (1 << 20)) != 0)
            throw new IOException("M0 不支持启用 Flash 加密或 Secure Boot 的设备");
        if ((readRegister(0x6000703c) & (1 << 9)) != 0)
            throw new IOException("M0 尚未支持 Octal Flash；已停止写入");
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
    public void flash(MergedFirmware firmware, Progress progress) throws IOException {
        progress.update("识别芯片", 0, 1);
        identify(); // Always recheck the actual session immediately before writes.
        command(0x0d, words(0, 0), 0, 3000);
        command(0x0b, words(0, firmware.flashSize, 65536, 4096, 256, 65535), 0, 3000);
        byte[] image = firmware.copyBytes();
        int blocks = (image.length + 1023) / 1024;
        progress.update("擦除固件覆盖区域", 0, image.length);
        command(0x02, words(image.length, blocks, 1024, 0, 0), 0, 120000);
        for (int seq = 0; seq < blocks; seq++) {
            checkCancelled();
            byte[] chunk = new byte[1024];
            Arrays.fill(chunk, (byte) 255);
            int size = Math.min(1024, image.length - seq * 1024);
            System.arraycopy(image, seq * 1024, chunk, 0, size);
            int checksum = 0xef;
            for (byte b : chunk) checksum ^= b & 255;
            ByteArrayOutputStream payload = new ByteArrayOutputStream();
            payload.write(words(1024, seq, 0, 0));
            payload.write(chunk);
            // Fail on ambiguous acknowledgement; do not silently replay a write.
            command(0x03, payload.toByteArray(), checksum, 5000);
            if (seq % 16 == 0 || seq == blocks - 1)
                progress.update("写入固件", Math.min((seq + 1) * 1024, image.length), image.length);
        }
        progress.update("校验 Flash MD5", image.length, image.length);
        byte[] result = command(0x13, words(0, image.length, 0, 0), 0, 120000);
        byte[] hash = Arrays.copyOfRange(result, 8, result.length - 4);
        String actual = hash.length == 32 ? new String(hash, StandardCharsets.US_ASCII)
                : hash.length == 16 ? MergedFirmware.hex(hash) : "";
        if (!actual.equalsIgnoreCase(MergedFirmware.hex(MergedFirmware.digest("MD5", image))))
            throw new IOException("Flash MD5 不一致，不能视为烧录成功");
        // Leave ROM in download mode; manual RESET avoids USB-OTG re-enumeration ambiguity.
        progress.update("校验通过，请按 RESET 启动固件", image.length, image.length);
    }
}
