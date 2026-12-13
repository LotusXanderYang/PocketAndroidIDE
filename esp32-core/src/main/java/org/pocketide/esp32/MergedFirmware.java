package org.pocketide.esp32;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.Arrays;

/** M0 accepts the default Arduino partition layout, merged at address zero. */
public final class MergedFirmware {
    private final byte[] bytes;
    public final int flashSize;
    public final String sha256;

    public MergedFirmware(byte[] input) throws IOException {
        if (input.length > 16 * 1024 * 1024) throw new IOException("固件超过 16 MiB");
        bytes = input.clone();
        image(0, 0x8000);
        int sizeCode = (bytes[3] & 0xff) >>> 4;
        if (sizeCode > 4) throw new IOException("M0 仅支持 1–16 MiB Flash 镜像");
        flashSize = (1 << sizeCode) * 1024 * 1024;
        if (bytes.length > flashSize) throw new IOException("固件超出镜像声明的 Flash 容量");
        if (bytes.length < 0x10000 + 24) throw new IOException("请选择从地址 0 合并的完整固件，不能使用单独 app.bin");
        boolean appFound = false;
        int tableEnd = 0;
        long previousEnd = 0x9000;
        for (int p = 0x8000; p < 0x8c00; p += 32) {
            int magic = u16(bytes, p);
            if (magic == 0xffff) break;
            if (magic == 0xebeb) {
                byte[] expected = digest("MD5", Arrays.copyOfRange(bytes, 0x8000, p));
                if (!Arrays.equals(expected, Arrays.copyOfRange(bytes, p + 16, p + 32)))
                    throw new IOException("分区表 MD5 校验失败");
                tableEnd = p + 32;
                break;
            }
            if (magic != 0x50aa) throw new IOException("M0 要求默认 0x8000 分区表");
            long offset = u32(bytes, p + 4), size = u32(bytes, p + 8);
            if (offset < previousEnd || size == 0 || offset + size > flashSize)
                throw new IOException("分区重叠、顺序或容量无效");
            previousEnd = offset + size;
            if ((bytes[p + 2] & 0xff) == 0 && offset < bytes.length) {
                boolean empty = true;
                for (int q = (int) offset; q < Math.min(bytes.length, offset + size); q++) {
                    if (bytes[q] != (byte) 255) { empty = false; break; }
                }
                if (empty) { tableEnd = p + 32; continue; } // Official merged images fill unused OTA slots with FF.
                if (offset != 0x10000 || appFound)
                    throw new IOException("M0 仅接受默认 0x10000 的单个初始应用镜像");
                image((int) offset, (int) (offset + size));
                appFound = true;
            }
            tableEnd = p + 32;
        }
        if (!appFound || tableEnd == 0) throw new IOException("固件缺少有效分区表或应用镜像");
        sha256 = hex(digest("SHA-256", bytes));
    }

    private void image(int start, int limit) throws IOException {
        if (start < 0 || start + 24 > bytes.length || (bytes[start] & 0xff) != 0xe9
                || u16(bytes, start + 12) != 9)
            throw new IOException("固件必须包含 ESP32-S3（chip ID 9）的未加密镜像");
        int segments = bytes[start + 1] & 0xff;
        if (segments < 1 || segments > 16) throw new IOException("镜像段数无效");
        long pos = start + 24;
        int checksum = 0xef;
        for (int i = 0; i < segments; i++) {
            if (pos + 8 > bytes.length) throw new IOException("镜像段头截断");
            long length = u32(bytes, (int) pos + 4);
            pos += 8;
            if (pos + length > Math.min(bytes.length, limit)) throw new IOException("镜像段截断或越界");
            for (long end = pos + length; pos < end; pos++) checksum ^= bytes[(int) pos] & 0xff;
        }
        int checkAt = (int) (((pos - start) / 16) * 16 + 15 + start);
        if (checkAt >= Math.min(bytes.length, limit) || (bytes[checkAt] & 0xff) != checksum)
            throw new IOException("ESP 镜像校验和错误");
        if (bytes[start + 23] == 1) {
            int end = checkAt + 1;
            if (end + 32 > Math.min(bytes.length, limit) || !Arrays.equals(
                    digest("SHA-256", Arrays.copyOfRange(bytes, start, end)),
                    Arrays.copyOfRange(bytes, end, end + 32)))
                throw new IOException("ESP 镜像 SHA-256 错误或截断");
        } else if (bytes[start + 23] != 0) throw new IOException("不支持的镜像摘要标志");
    }

    public byte[] copyBytes() { return bytes.clone(); }
    public int length() { return bytes.length; }
    public static int u16(byte[] b, int p) { return (b[p] & 255) | (b[p + 1] & 255) << 8; }
    public static long u32(byte[] b, int p) {
        return Integer.toUnsignedLong((b[p] & 255) | (b[p+1] & 255) << 8
                | (b[p+2] & 255) << 16 | (b[p+3] & 255) << 24);
    }
    public static byte[] digest(String algorithm, byte[] bytes) {
        try { return MessageDigest.getInstance(algorithm).digest(bytes); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    public static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder();
        for (byte b : bytes) s.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return s.toString();
    }
}
