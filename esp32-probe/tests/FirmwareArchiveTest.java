package com.example.pocketpythonide;

import org.pocketide.esp32.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class FirmwareArchiveTest {
    private static int checks;
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("archive check "+checks);
        checks++;
    }
    private interface Action { void run() throws Exception; }
    private static void reject(Action action) throws Exception {
        try { action.run(); throw new AssertionError("expected rejection "+checks); }
        catch (IOException expected) { checks++; }
    }
    public static void main(String[] args) throws Exception {
        Path dir=Files.createTempDirectory(Path.of(".toolchain/esp32-m0-tests"),"archive-");
        Path root=dir.resolve("s3-firmware-v1");
        try {
            FirmwareArchive archive=new FirmwareArchive(dir.toFile());
            check(archive.entries().isEmpty());
            byte[] bytes=Files.readAllBytes(Path.of(args[0]));
            MergedFirmware first=MergedFirmware.readPocketS3(new ByteArrayInputStream(bytes));
            byte[] table=S3Partition.HUGE_APP.table();
            System.arraycopy(table,0,bytes,0x8000,table.length);
            MergedFirmware second=MergedFirmware.readPocketS3(new ByteArrayInputStream(bytes));
            for(String label:List.of(""," ","../name","a/b","\\abc","abc\nxyz","foo\u202e","X".repeat(41)))
                reject(()->archive.save(label,first));
            Files.createFile(root.resolve("writing-old.tmp"));
            FirmwareArchive.Entry item=archive.save("  试用 A.1  ",first);
            check(!Files.exists(root.resolve("writing-old.tmp")));
            check(item.name.equals("试用 A.1") && item.sha.equals(first.sha256));
            check(new FirmwareArchive(dir.toFile()).load(item).sha256.equals(first.sha256));
            reject(()->archive.save("重复",first));
            reject(()->archive.save("试用 a.1",second));
            FirmwareArchive.Entry other=archive.save("布局 B",second);
            check(archive.entries().size()==2);
            check(FirmwareArchive.difference(archive.load(item),first).contains("完整固件一致"));
            check(FirmwareArchive.difference(first,archive.load(other)).contains("分区方案不同 · 应用镜像一致"));
            reject(()->archive.rename(item,"布局 B"));
            FirmwareArchive.Entry moved=archive.rename(item,"重命名");
            reject(()->archive.load(item));reject(()->archive.remove(item));
            check(moved.saved==item.saved && archive.load(moved).sha256.equals(item.sha));
            Path payload=root.resolve(moved.filename());
            Files.write(payload,second.copyBytes());
            FirmwareArchive.Entry wrong=archive.entries().stream().filter(e->e.name.equals("重命名")).findFirst().get();
            reject(()->archive.load(wrong));
            reject(()->archive.save("again",first));
            Files.write(payload,new byte[]{1,2,3});
            FirmwareArchive.Entry truncated=archive.entries().stream().filter(e->e.name.equals("重命名")).findFirst().get();
            reject(()->archive.load(truncated));
            archive.remove(truncated);
            check(archive.entries().size()==1 && archive.load(other).sha256.equals(second.sha256));
            for(int i=1;i<FirmwareArchive.LIMIT;i++)Files.createFile(root.resolve(String.format(Locale.ROOT,"%064x_%d.bin",i,i)));
            check(archive.entries().size()==FirmwareArchive.LIMIT);
            reject(()->archive.save("满",first));
            archive.remove(other);
            check(archive.load(archive.save("恢复",first)).sha256.equals(first.sha256));
            System.out.println("Local firmware archive: "+checks+" checks passed");
        } finally {
            if(Files.exists(root))try(DirectoryStream<Path> paths=Files.newDirectoryStream(root)) {
                for(Path path:paths)Files.delete(path);
            }
            Files.deleteIfExists(root);Files.delete(dir);
        }
    }
}
