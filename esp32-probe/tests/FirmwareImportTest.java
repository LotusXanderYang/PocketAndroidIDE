package org.pocketide.esp32;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;

/** Run against a real merged image from the fixed S3 Arduino profile. */
public final class FirmwareImportTest {
    private static int checks;
    private static void check(boolean ok) {
        if(!ok)throw new AssertionError("Firmware import check "+(checks+1));
        checks++;
    }
    private static void reject(byte[] data) throws IOException {
        try {
            MergedFirmware.readPocketS3(new ByteArrayInputStream(data));
            throw new AssertionError("Accepted invalid firmware at check "+(checks+1));
        } catch(IOException expected) { checks++; }
    }
    public static void main(String[] args) throws Exception {
        byte[] original=Files.readAllBytes(Path.of(args[0]));
        ByteArrayInputStream shortReads=new ByteArrayInputStream(original){
            @Override public int read(byte[] b,int offset,int len){
                return super.read(b,offset,Math.min(773,len));
            }
        };
        MergedFirmware image=MergedFirmware.readPocketS3(shortReads);
        check(image.partition==S3Partition.DEFAULT&&image.appBytes()>0&&image.appBytes()<=image.partition.appSize);
        for(S3Partition scheme:S3Partition.values()){
            byte[] changed=original.clone(),table=scheme.table();
            System.arraycopy(table,0,changed,0x8000,table.length);
            MergedFirmware variant=MergedFirmware.readPocketS3(new ByteArrayInputStream(changed));
            check(variant.partition==scheme&&variant.appBytes()==image.appBytes());
            check(variant.usage().contains(scheme.title));
            ProtocolTest.applicationChecks(variant);
            if(scheme!=S3Partition.DEFAULT)ProtocolTest.flashImported(variant);
            changed[0x8010]^=1;
            reject(changed);
        }
        check(image.flashSize==4194304&&image.length()==4194304);
        check(image.sha256.equals(MergedFirmware.hex(MergedFirmware.digest("SHA-256",original))));
        check(Arrays.equals(original,image.copyBytes()));
        reject(new byte[0]);
        reject(Arrays.copyOf(original,original.length-1));
        reject(Arrays.copyOf(original,original.length+1));
        reject(Arrays.copyOfRange(original,0x10000,original.length));
        for(int at:new int[]{0,12,0x7fff,0x8000,0x80d0,0x9000,0xe000,0x10000+12,
                0x10000+23,0x10100,0x150000,original.length-1}){
            byte[] changed=original.clone();
            changed[at]^=1;
            reject(changed);
        }
        check(Arrays.equals(original,image.copyBytes()));
        ProtocolTest.flashImported(image);
        System.out.println("Pocket S3 BIN: "+checks+" checks and simulated flash passed, SHA-256 "+image.sha256);
    }
}
