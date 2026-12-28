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
        int jedec=0x1640ef, attached, md5Reads;
        int writeOffset, eraseSize;
        byte[] storage;
        boolean stuck, negativeRead, invalidMd5;
        final Map<Integer,Integer> registers=new HashMap<>(Map.of(
                0x60002018, 0x40, 0x60002020, 0x90, 0x60002028, 0x1f, 0x60002058, 0x1111,
                0x60007044, 0xc0db0100, 0x60007048, 0xfeedaabb));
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
                        : addr == 0x6000703cL ? octal : registers.getOrDefault((int)addr,0);
            } else if (op == 0x0d) {
                attached++;
            } else if (op == 0x09) {
                int reg=(int)MergedFirmware.u32(p,8), data=(int)MergedFirmware.u32(p,12);
                if(reg==0x60002000){
                    check(attached>0&&data==1<<18,"SPI read after attach");
                    check(registers.get(0x60002018)==0x90000000&&registers.get(0x60002020)==0x7000009f
                            &&registers.get(0x60002028)==23&&registers.get(0x60002058)==0,"only RDID 24 bits");
                    registers.put(0x60002058,jedec);
                    if(!stuck)data=0;
                }
                registers.put(reg,data);
            } else if (op == 0x02) {
                writeOffset=(int)MergedFirmware.u32(p,20);
                eraseSize=(int)MergedFirmware.u32(p,8);
                check(p.length == 28 && MergedFirmware.u32(p, 16) == 1024
                        && writeOffset == (storage==null?0:0x10000) && MergedFirmware.u32(p, 24) == 0, "S3 ROM flash begin");
                if(storage!=null){
                    check(eraseSize%4096==0&&eraseSize/1024==MergedFirmware.u32(p,12),"sector-aligned update");
                    Arrays.fill(storage,writeOffset,writeOffset+eraseSize,(byte)255);
                }
                begins++;
            } else if (op == 0x03) {
                int sequence = (int) MergedFirmware.u32(p, 12);
                check(sequence == ++lastSequence && MergedFirmware.u32(p, 8) == 1024, "ordered blocks");
                int checksum = 0xef;
                for (int i = 24; i < p.length; i++) checksum ^= p[i] & 255;
                check(checksum == MergedFirmware.u32(p, 4), "block checksum");
                flash.write(p, 24, p.length - 24);
                if(storage!=null)System.arraycopy(p,24,storage,writeOffset+sequence*1024,1024);
            } else if (op == 0x13) {
                int off=(int)MergedFirmware.u32(p,8),len = (int) MergedFirmware.u32(p, 12);
                md5Reads++;
                byte[] contents=storage==null?flash.toByteArray():storage;
                check(off>=0&&len>0&&off+len<=contents.length,"MD5 reads inside programmed flash");
                result = MergedFirmware.hex(MergedFirmware.digest("MD5", Arrays.copyOfRange(contents, off,off+len)))
                        .getBytes(StandardCharsets.US_ASCII);
                if (wrongMd5) result[0] = (byte)(result[0]=='0'?'1':'0');
                if (invalidMd5) result[0]='?';
            } else check(op == 0x0b, "supported command only");
            if (op == disconnectOpcode) { closed = true; return; }
            reply(op, value, result);
        }
        @Override public int read(byte[] bytes, int timeout) throws IOException {
            if (closed) throw new IOException("simulated USB detach");
            if (negativeRead) { negativeRead=false; return -1; }
            int n = 0; while (n < Math.min(7, bytes.length) && !incoming.isEmpty()) bytes[n++] = incoming.remove();
            return n;
        }
        @Override public void close() { closed = true; }
    }
    static void flashImported(MergedFirmware firmware) throws IOException {
        Rom device = new Rom();
        device.console = 4;
        new EspRom(device, () -> false).flash(firmware, (phase,done,total) -> {});
        check(device.begins == 1 && Arrays.equals(device.flash.toByteArray(), firmware.copyBytes()),
                "all bytes from the imported image reach simulated flash");
    }
    static void applicationChecks(MergedFirmware firmware) throws Exception {
        int before=checks;
        EspRom.Progress quiet=(s,d,t)->{};
        Rom board=new Rom();
        board.storage=firmware.copyBytes();
        int count=firmware.appWriteBytes();
        check(count>=firmware.appBytes()&&count-firmware.appBytes()<4096&&count<=firmware.partition.appSize,"round app only");
        for(int at:new int[]{0x9000,0xdfff,0x10000+count,firmware.partition.fsStart,0x3f0010})board.storage[at]=42;
        byte[] expected=board.storage.clone();
        EspRom loader=new EspRom(board,()->false);
        loader.updateApplication(firmware,quiet);
        check(board.begins==0&&board.md5Reads==4&&Arrays.equals(expected,board.storage),"skip unchanged application");
        board.storage[0x10100]^=1;
        loader.updateApplication(firmware,quiet);
        check(board.begins==1&&board.eraseSize==count&&board.writeOffset==0x10000
                &&board.flash.size()==count&&board.md5Reads==9&&Arrays.equals(expected,board.storage),"only app sectors, no collateral changes");
        for(int at:new int[]{0,0x8000,0xe000}){
            Rom other=new Rom();other.storage=firmware.copyBytes();other.storage[at]^=1;other.storage[0x10100]^=1;
            fails(()->new EspRom(other,()->false).updateApplication(firmware,quiet),"incompatible prefix");
            check(other.begins==0&&other.lastSequence==-1,"never fall back to full write");
        }
        Rom abort=new Rom();abort.storage=firmware.copyBytes();abort.storage[0x10100]^=1;
        AtomicBoolean cancel=new AtomicBoolean();
        fails(()->new EspRom(abort,cancel::get).updateApplication(firmware,(stage,d,t)->{
            if(stage.startsWith("擦除"))cancel.set(true);
        }),"cancel after verification");
        check(abort.begins==0,"no erase after cancel");
        fails(()->new EspRom(abort,()->false).updateApplication(firmware,(stage,d,t)->{
            if(stage.equals("校验 Flash MD5"))abort.storage[0x10100]^=1;
        }),"post-update corruption");
        check(abort.begins==1&&abort.lastSequence==count/1024-1,"post-write failure never retries");
        System.out.println("App update "+firmware.partition.key+": "+(checks-before)+" checks passed");
    }
    public static void rejectLayout(MergedFirmware installed,MergedFirmware changed) throws Exception {
        Rom board=new Rom();
        board.storage=installed.copyBytes();
        EspRom loader=new EspRom(board,()->false);
        EspRom.Progress quiet=(s,d,t)->{};
        check(!loader.compare(changed,quiet).table,"mismatched partition table");
        fails(()->loader.updateApplication(changed,quiet),"different layout must stop");
        check(board.begins==0&&board.lastSequence==-1&&Arrays.equals(installed.copyBytes(),board.storage),"layout mismatch preserved board");
    }
    public static void upgradePair(MergedFirmware first, MergedFirmware second) throws Exception {
        check(first.partition==second.partition&&!first.sha256.equals(second.sha256),"upgrade fixture pair");
        Rom board=new Rom();board.storage=first.copyBytes();
        board.storage[0x9000]=42;
        board.storage[first.partition.fsStart]=17;
        EspRom loader=new EspRom(board,()->false);
        EspRom.Progress quiet=(s,d,t)->{};
        EspRom.Comparison before=loader.compare(second,quiet);
        check(before.boot&&before.table&&before.ota&&!before.app&&!before.full,"same layout, changed app");
        loader.updateApplication(second,quiet);
        EspRom.Comparison after=loader.compare(second,quiet);
        check(after.boot&&after.table&&after.ota&&after.app&&!after.full,"application updated, other data differs");
        check(board.storage[0x9000]==42&&board.storage[first.partition.fsStart]==17,"keep user data");
        loader.updateApplication(second,quiet);
        check(board.begins==1,"second update skipped");
        System.out.println("Simulated A -> B -> B passed, app update "+board.eraseSize+" bytes");
    }
    private static void deviceChecks(MergedFirmware firmware) throws Exception {
        EspRom.Progress quiet=(s,d,t)->{};
        Rom board=new Rom();
        board.negativeRead=true;
        Map<Integer,Integer> initial=new HashMap<>(board.registers);
        EspRom loader=new EspRom(board,()->false);
        fails(()->loader.updateApplication(firmware,quiet),"reject untrusted prefix");
        check(board.attached==0,"invalid update rejected before attach");
        for(int size:new int[]{0x16,0x17,0x18,0x36,0x38,0x20}){
            board.jedec=(size<<16)|0x40ef;
            EspRom.DeviceInfo info=loader.inspect();
            check(info.mac.equals("AA:BB:C0:DB:01:00")&&info.channel.contains("OTG"),"MAC order and channel");
            check(info.flashBytes==(1<<(size==0x20?26:size&31))&&info.jedec.startsWith("EF 40"),"JEDEC density");
            for(int reg:initial.keySet())check(initial.get(reg).equals(board.registers.get(reg)),"restored register");
        }
        for(int id:new int[]{0,0xffffff,0x1640ff,0x164000,0x1540ef,0x4040ef}){
            board.jedec=id;
            fails(()->loader.flash(firmware,quiet),"unsafe flash size or invalid ID");
            check(board.begins==0&&board.flash.size()==0,"no stale capacity or erase");
        }
        board.jedec=0x1640ef;board.stuck=true;
        fails(()->loader.flash(firmware,quiet),"SPI timeout");
        check(board.begins==0&&board.registers.get(0x60002018)==0x40,"timeout restores controller and prevents erase");
        for(int offset:new int[]{-1,0x400,0x8000,0x9000,0xe000,0x10000}){
            Rom device=new Rom();device.console=4;
            byte[] data=firmware.copyBytes();
            if(offset>=0)data[offset]^=1;
            device.flash.write(data);
            EspRom.Comparison c=new EspRom(device,()->false).compare(firmware,quiet);
            check(c.boot==(offset!=0x400)&&c.table==(offset!=0x8000)&&c.ota==(offset!=0xe000)
                    &&c.app==(offset!=0x10000)&&c.full==(offset<0),"independent region comparison");
            check(device.md5Reads==5&&device.begins==0&&device.lastSequence==-1&&Arrays.equals(data,device.flash.toByteArray()),"read-only comparison");
        }
        Rom invalid=new Rom();invalid.flash.write(firmware.copyBytes());invalid.invalidMd5=true;
        fails(()->new EspRom(invalid,()->false).compare(firmware,quiet),"invalid MD5 is not a mismatch");
        check(invalid.md5Reads==1&&invalid.begins==0,"failed comparison stops safely");
    }
    public static void main(String[] args) throws Exception {
        if(args.length==2){
            try(InputStream a=new FileInputStream(args[0]);InputStream b=new FileInputStream(args[1])){
                upgradePair(MergedFirmware.readPocketS3(a),MergedFirmware.readPocketS3(b));
            }
            return;
        }
        byte[] source = merged(); MergedFirmware firmware = new MergedFirmware(source);
        deviceChecks(firmware);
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
