package org.pocketide.esp32;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Hardware-independent protocol regression; synthetic firmware is never a device fixture. */
public final class ProtocolTest {
    private static int checks;
    private static void check(boolean value, String message) {
        checks++; if (!value) throw new AssertionError(message);
    }
    private interface Checked { void run() throws Exception; }
    private static void fails(Checked operation, String reason) throws Exception {
        try { operation.run(); throw new AssertionError("Expected failure: " + reason); }
        catch (IOException | CancellationException expected) { checks++; }
    }
    private static void put(byte[] data, int at, int value) {
        System.arraycopy(EspRom.words(value), 0, data, at, 4);
    }
    private static byte[] image() {
        byte[] b = new byte[80]; b[0] = (byte) 0xe9; b[1] = 1; b[3] = 0x20;
        b[12] = 9; b[23] = 1; put(b, 28, 4);
        b[32] = (byte) 0xc0; b[33] = (byte) 0xdb; b[34] = 0x55; b[35] = 0x33;
        b[47] = (byte) (0xef ^ 0xc0 ^ 0xdb ^ 0x55 ^ 0x33);
        System.arraycopy(MergedFirmware.digest("SHA-256", Arrays.copyOf(b, 48)), 0, b, 48, 32);
        return b;
    }
    private static byte[] merged() {
        byte[] b = new byte[0x10000 + 80]; Arrays.fill(b, (byte) 255);
        System.arraycopy(image(), 0, b, 0, 80);
        System.arraycopy(image(), 0, b, 0x10000, 80);
        int p = 0x8000; Arrays.fill(b, p, p + 64, (byte) 0);
        b[p] = (byte) 0xaa; b[p + 1] = 0x50; put(b, p + 4, 0x10000); put(b, p + 8, 0x100000);
        b[p + 32] = (byte) 0xeb; b[p + 33] = (byte) 0xeb;
        System.arraycopy(MergedFirmware.digest("MD5", Arrays.copyOfRange(b, p, p + 32)), 0, b, p + 48, 16);
        return b;
    }
    private static byte[] decode(byte[] wire) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); boolean escape = false;
        check(wire[0] == (byte) 0xc0 && wire[wire.length - 1] == (byte) 0xc0, "frame delimiters");
        for (int i = 1; i < wire.length - 1; i++) {
            int v = wire[i] & 255;
            if (escape) { if (v != 0xdc && v != 0xdd) throw new IOException("escape");
                out.write(v == 0xdc ? 0xc0 : 0xdb); escape = false;
            } else if (v == 0xdb) escape = true;
            else out.write(v);
        }
        return out.toByteArray();
    }
    private static final class Rom implements SerialTransport {
        final ArrayDeque<Byte> incoming = new ArrayDeque<>();
        final ByteArrayOutputStream flash = new ByteArrayOutputStream();
        long magic = 9, console = 3, crypt = 0, secure = 0, octal = 0;
        int errorOpcode = -1, disconnectOpcode = -1, lastSequence = -1, begins;
        boolean wrongMd5, malformed, closed;
        private void reply(int op, long value, byte[] data) {
            byte[] response = new byte[12 + data.length]; response[0] = 1; response[1] = (byte) op;
            response[2] = (byte) (data.length + 4); response[3] = (byte) ((data.length + 4) >>> 8);
            put(response, 4, (int) value); System.arraycopy(data, 0, response, 8, data.length);
            if (op == errorOpcode) { response[response.length - 4] = 1; response[response.length - 3] = 8; }
            if (malformed) response[2]++;
            for (byte b : EspRom.slip(response)) incoming.add(b);
        }
        @Override public void write(byte[] bytes, int timeout) throws IOException {
            byte[] p = decode(bytes); int op = p[1] & 255;
            check(p[0] == 0 && MergedFirmware.u16(p, 2) == p.length - 8, "request header");
            long value = 0; byte[] result = new byte[0];
            if (op == 0x08) {
                check(Arrays.equals(Arrays.copyOfRange(p, 8, 12), new byte[]{7,7,0x12,0x20}), "sync prefix");
                // ROM returns 8 SYNC responses; later commands must drain stale packets.
                for (int i = 0; i < 7; i++) reply(op, 0, result);
            } else if (op == 0x0a) {
                long addr = MergedFirmware.u32(p, 8);
                value = addr == 0x40001000L ? magic : addr == 0x3fcef14cL ? console
                        : addr == 0x60007034L ? crypt : addr == 0x60007038L ? secure
                        : addr == 0x6000703cL ? octal : 0;
            } else if (op == 0x02) {
                check(p.length == 28 && MergedFirmware.u32(p, 16) == 1024
                        && MergedFirmware.u32(p, 20) == 0 && MergedFirmware.u32(p, 24) == 0, "S3 ROM flash begin");
                begins++;
            } else if (op == 0x03) {
                int sequence = (int) MergedFirmware.u32(p, 12);
                check(sequence == ++lastSequence && MergedFirmware.u32(p, 8) == 1024, "ordered blocks");
                int checksum = 0xef;
                for (int i = 24; i < p.length; i++) checksum ^= p[i] & 255;
                check(checksum == MergedFirmware.u32(p, 4), "block checksum");
                flash.write(p, 24, p.length - 24);
            } else if (op == 0x13) {
                int len = (int) MergedFirmware.u32(p, 12);
                result = MergedFirmware.hex(MergedFirmware.digest("MD5", Arrays.copyOf(flash.toByteArray(), len)))
                        .getBytes(StandardCharsets.US_ASCII);
                if (wrongMd5) result[0] ^= 1;
            } else check(op == 0x0b || op == 0x0d || op == 0x09, "supported command only");
            if (op == disconnectOpcode) { closed = true; return; }
            reply(op, value, result);
        }
        @Override public int read(byte[] bytes, int timeout) throws IOException {
            if (closed) throw new IOException("simulated USB detach");
            int n = 0; while (n < Math.min(7, bytes.length) && !incoming.isEmpty()) bytes[n++] = incoming.remove();
            return n;
        }
        @Override public void close() { closed = true; }
    }
    public static void main(String[] args) throws Exception {
        byte[] source = merged(); MergedFirmware firmware = new MergedFirmware(source);
        // Arduino's official merge recipe pads the complete Flash, including empty OTA slots.
        byte[] padded = new byte[4 * 1024 * 1024]; Arrays.fill(padded, (byte) 255);
        System.arraycopy(merged(), 0, padded, 0, firmware.length());
        int second = 0x8020; Arrays.fill(padded, second, second + 64, (byte) 0);
        padded[second] = (byte) 0xaa; padded[second + 1] = 0x50;
        put(padded, second + 4, 0x110000); put(padded, second + 8, 0x100000);
        padded[second + 32] = (byte) 0xeb; padded[second + 33] = (byte) 0xeb;
        System.arraycopy(MergedFirmware.digest("MD5", Arrays.copyOfRange(padded, 0x8000, second + 32)),
                0, padded, second + 48, 16);
        check(new MergedFirmware(padded).length() == padded.length, "official padded merge with empty OTA slot");
        byte[] oversized = new byte[16 * 1024 * 1024 + 1];
        fails(() -> new MergedFirmware(oversized), "bounded import");
        check(firmware.flashSize == 4 * 1024 * 1024, "flash capacity");
        source[0] = 0; check(firmware.copyBytes()[0] == (byte) 0xe9, "immutable firmware");
        fails(() -> new MergedFirmware(new byte[0]), "empty");
        fails(() -> new MergedFirmware(image()), "app-only");
        byte[] badChip = merged(); badChip[12] = 0; fails(() -> new MergedFirmware(badChip), "wrong image chip");
        byte[] badTable = merged(); badTable[0x8008] ^= 1; fails(() -> new MergedFirmware(badTable), "table MD5");
        byte[] badHash = merged(); badHash[48] ^= 1; fails(() -> new MergedFirmware(badHash), "image SHA");
        byte[] badChecksum = merged(); badChecksum[0x10000 + 32] ^= 1;
        fails(() -> new MergedFirmware(badChecksum), "app checksum");
        fails(() -> new MergedFirmware(Arrays.copyOf(merged(), 0x10000 + 40)), "truncated app");
        Rom rom = new Rom(); new EspRom(rom, () -> false).flash(firmware, (s,d,t) -> {});
        check(Arrays.equals(firmware.copyBytes(), Arrays.copyOf(rom.flash.toByteArray(), firmware.length())), "written bytes");
        check(rom.begins == 1 && rom.lastSequence >= 0, "one download");
        Rom jtag = new Rom(); jtag.console = 4;
        check(new EspRom(jtag, () -> false).identify().contains("Serial-JTAG"), "JTAG path");
        Rom wrong = new Rom(); wrong.magic = 0;
        fails(() -> new EspRom(wrong, () -> false).flash(firmware, (s,d,t) -> {}), "wrong target");
        check(wrong.begins == 0, "wrong chip no erase");
        for (int protection = 0; protection < 4; protection++) {
            Rom protectedRom = new Rom();
            if (protection == 0) protectedRom.crypt = 1 << 18;
            if (protection == 1) protectedRom.secure = 1 << 20;
            if (protection == 2) protectedRom.octal = 1 << 9;
            if (protection == 3) protectedRom.console = 1;
            fails(() -> new EspRom(protectedRom, () -> false).flash(firmware, (s,d,t) -> {}), "unsupported target");
            check(protectedRom.begins == 0, "unsupported no erase");
        }
        Rom corrupt = new Rom(); corrupt.wrongMd5 = true;
        fails(() -> new EspRom(corrupt, () -> false).flash(firmware, (s,d,t) -> {}), "flash MD5 mismatch");
        Rom failure = new Rom(); failure.errorOpcode = 0x03;
        fails(() -> new EspRom(failure, () -> false).flash(firmware, (s,d,t) -> {}), "ROM status failure");
        check(failure.lastSequence == 0, "abort first failed write");
        Rom malformed = new Rom(); malformed.malformed = true;
        fails(() -> new EspRom(malformed, () -> false).identify(), "malformed length");
        AtomicBoolean cancel = new AtomicBoolean(); Rom interrupted = new Rom();
        fails(() -> new EspRom(interrupted, cancel::get).flash(firmware,
                (s,d,t) -> { if (s.equals("写入固件")) cancel.set(true); }), "cancel mid-write");
        check(interrupted.lastSequence == 0, "no writes after cancel");
        Rom cancelledBeforeErase = new Rom();
        fails(() -> new EspRom(cancelledBeforeErase, () -> true).flash(firmware, (s,d,t) -> {}), "cancel before erase");
        check(cancelledBeforeErase.begins == 0, "cancel before erase performs no flash begin");
        Rom detached = new Rom(); detached.disconnectOpcode = 0x03;
        fails(() -> new EspRom(detached, () -> false).flash(firmware, (s,d,t) -> {}), "detach during write");
        check(detached.lastSequence == 0, "no unconfirmed write replay on detach");
        Rom recovered = new Rom(); recovered.console = 4;
        new EspRom(recovered, () -> false).flash(firmware, (s,d,t) -> {});
        check(recovered.begins == 1 && Arrays.equals(firmware.copyBytes(), Arrays.copyOf(recovered.flash.toByteArray(), firmware.length())), "fresh JTAG session can flash after detach");
        FirmwareSelection selected = new FirmwareSelection();
        long revision = selected.revision();
        check(selected.selectBuilt(firmware, revision) && selected.get() == firmware, "current build selectable");
        selected.edited(); check(selected.get() == null, "editing removes older build");
        check(!selected.selectBuilt(firmware, revision) && selected.get() == null, "late obsolete build cannot replace draft");
        selected.selectImported(firmware); selected.edited();
        check(selected.get() == null, "editing also invalidates imported firmware");
        check(selected.selectBuilt(firmware, selected.revision()), "new revision build selectable");
        selected.clear(); check(selected.get() == null, "failed build or import starts without fallback image");
        System.out.println("ESP32-S3 ROM protocol: " + checks + " checks passed (simulated, no hardware)");
    }
}
