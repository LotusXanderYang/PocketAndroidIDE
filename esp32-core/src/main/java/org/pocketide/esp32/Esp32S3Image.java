package org.pocketide.esp32;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Fixed, unsigned S3 M0 image format. No security, custom partitions or OTA updates. */
public final class Esp32S3Image {
    private static final class Segment {
        final long address;
        byte[] data;
        Segment(long address, byte[] data) { this.address = address; this.data = data; }
    }
    private static long word(byte[] b, int p) throws IOException {
        if (p < 0 || p > b.length - 4) throw new IOException("ELF 字段截断");
        return MergedFirmware.u32(b, p);
    }
    private static void put(byte[] b, int p, long v) {
        for (int i = 0; i < 4; i++) b[p + i] = (byte) (v >>> (8 * i));
    }
    private static int flashRegion(long address) {
        if (address >= 0x3c000000L && address < 0x3e000000L) return 1;
        if (address >= 0x42000000L && address < 0x44000000L) return 2;
        return 0;
    }
    public static byte[] application(byte[] elf, byte[] templateHeader) throws IOException {
        if (elf.length < 52 || elf.length > 64 * 1024 * 1024
                || elf[0] != 0x7f || elf[1] != 'E' || elf[2] != 'L' || elf[3] != 'F'
                || elf[4] != 1 || elf[5] != 1 || MergedFirmware.u16(elf, 16) != 2
                || MergedFirmware.u16(elf, 18) != 94)
            throw new IOException("要求已链接的 Xtensa ELF32 小端文件");
        if (templateHeader.length != 24 || templateHeader[0] != (byte) 0xe9
                || MergedFirmware.u16(templateHeader, 12) != 9 || templateHeader[23] != 1)
            throw new IOException("ESP32-S3 镜像模板无效");
        long table = word(elf, 32);
        int entrySize = MergedFirmware.u16(elf, 46), count = MergedFirmware.u16(elf, 48);
        if (entrySize < 40 || count == 0 || table + (long) count * entrySize > elf.length)
            throw new IOException("ELF 节表无效");
        List<Segment> sections = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int at = (int) (table + (long) i * entrySize);
            long type = word(elf, at + 4), flags = word(elf, at + 8), address = word(elf, at + 12);
            long offset = word(elf, at + 16), size = word(elf, at + 20);
            if ((flags & 2) == 0 || type == 8 || size == 0 || address == 0) continue;
            if (size > 4 * 1024 * 1024 || offset + size > elf.length || address + size > 0x1_0000_0000L)
                throw new IOException("ELF 加载节截断或超限");
            sections.add(new Segment(address, Arrays.copyOfRange(elf, (int) offset, (int) (offset + size))));
        }
        sections.sort(Comparator.comparingLong(s -> s.address));
        List<Segment> segments = new ArrayList<>();
        for (Segment section : sections) {
            if (!segments.isEmpty()) {
                Segment last = segments.get(segments.size() - 1);
                long gap = section.address - last.address - last.data.length;
                if (gap < 0) throw new IOException("ELF 加载节重叠");
                boolean sameFlash = flashRegion(last.address) != 0
                        && flashRegion(last.address) == flashRegion(section.address);
                if (gap == 0 || (sameFlash && gap <= 65536)) {
                    int old = last.data.length;
                    last.data = Arrays.copyOf(last.data, old + (int) gap + section.data.length);
                    System.arraycopy(section.data, 0, last.data, old + (int) gap, section.data.length);
                    continue;
                }
            }
            segments.add(section);
        }
        if (segments.isEmpty() || flashRegion(segments.get(0).address) != 1
                || (segments.get(0).address & 65535) != 32 || segments.get(0).data.length < 176
                || word(segments.get(0).data, 0) != 0xabcd5432L)
            throw new IOException("M0 要求首个 DROM 节包含默认位置的应用描述符");
        Segment first = segments.get(0);
        for (int i = 144; i < 176; i++) {
            if (first.data[i] != 0) throw new IOException("应用 ELF 摘要预留字段非空");
        }
        System.arraycopy(MergedFirmware.digest("SHA-256", elf), 0, first.data, 144, 32);
        byte[] header = templateHeader.clone();
        put(header, 4, word(elf, 24));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(header);
        List<byte[]> payloads = new ArrayList<>();
        for (Segment segment : segments) {
            if (flashRegion(segment.address) != 0 && ((out.size() + 8) & 65535) != (segment.address & 65535)) {
                int padding = (int) ((segment.address - out.size() - 16) & 65535);
                writeSegment(out, 0, new byte[padding], payloads);
            }
            byte[] data = Arrays.copyOf(segment.data, (segment.data.length + 3) & ~3);
            if (flashRegion(segment.address) != 0) {
                int remainder = (out.size() + 8 + data.length) & 65535;
                if (remainder < 0x24) data = Arrays.copyOf(data, data.length + 0x24 - remainder);
            }
            writeSegment(out, segment.address, data, payloads);
        }
        if (payloads.size() > 16) throw new IOException("镜像段数超出 ROM 限制");
        int checksum = 0xef;
        for (byte[] data : payloads) for (byte value : data) checksum ^= value & 255;
        while ((out.size() & 15) != 15) out.write(0);
        out.write(checksum);
        byte[] image = out.toByteArray();
        image[1] = (byte) payloads.size();
        out.reset(); out.write(image); out.write(MergedFirmware.digest("SHA-256", image));
        return out.toByteArray();
    }
    private static void writeSegment(ByteArrayOutputStream out, long address, byte[] bytes,
            List<byte[]> payloads) throws IOException {
        if (out.size() + bytes.length > S3Partition.HUGE_APP.appSize) throw new IOException("应用超过最大 3 MiB 分区");
        byte[] head = new byte[8]; put(head, 0, address); put(head, 4, bytes.length);
        out.write(head); out.write(bytes); payloads.add(bytes);
    }
    public static byte[] merged(byte[] elf, Path profile) throws IOException {
        return merged(elf,profile,S3Partition.DEFAULT);
    }
    public static byte[] merged(byte[] elf,Path profile,S3Partition scheme)throws IOException{
        byte[] image = application(elf, Files.readAllBytes(profile.resolve("image-header.bin")));
        if(!Arrays.equals(S3Partition.DEFAULT.table(),Files.readAllBytes(profile.resolve("partitions.bin"))))
            throw new IOException("语言包默认分区与预设不一致");
        byte[] partitions=scheme.table();
        int appLimit=scheme.appSize;
        if(image.length>appLimit)throw new IOException("应用 "+image.length+" 字节超过 "+scheme.title+" 分区的 "+appLimit+" 字节，请调整工程设置");
        byte[] merged = new byte[4 * 1024 * 1024]; Arrays.fill(merged, (byte) 255);
        copy(merged, Files.readAllBytes(profile.resolve("bootloader.bin")), 0, 0x8000);
        copy(merged, partitions, 0x8000, 0xe000);
        copy(merged, Files.readAllBytes(profile.resolve("boot_app0.bin")), 0xe000, 0x10000);
        copy(merged, image, 0x10000, 0x10000 + (int) appLimit);
        if(new MergedFirmware(merged).partition!=scheme)throw new IOException("生成的启动区与所选分区不匹配");
        return merged;
    }
    private static void copy(byte[] into, byte[] bytes, int offset, int limit) throws IOException {
        if (offset + bytes.length > Math.min(limit, into.length)) throw new IOException("固件组件重叠或越界");
        System.arraycopy(bytes, 0, into, offset, bytes.length);
    }
}
