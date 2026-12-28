package org.pocketide.esp32;

import java.nio.file.*;
import java.util.*;
import java.io.*;

/** Compare all ROM-image layouts against the vendor CSV generator using the same linked ELF. */
public final class PartitionImageTest {
    public static void main(String[] args)throws Exception{
        byte[] elf=Files.readAllBytes(Path.of(args[0]));
        Path profile=Path.of(args[1]),folder=Path.of(args[2]);
        byte[] app=Esp32S3Image.application(elf,Files.readAllBytes(profile.resolve("image-header.bin")));
        for(S3Partition p:S3Partition.values()){
            byte[] expected=Files.readAllBytes(folder.resolve(p.key+".bin"));
            if(!Arrays.equals(p.table(),expected))throw new AssertionError("vendor table "+p.key);
            byte[] raw=Esp32S3Image.merged(elf,profile,p);
            if(!Arrays.equals(raw,0x10000,0x10000+app.length,app,0,app.length))throw new AssertionError("application bytes");
            MergedFirmware parsed=MergedFirmware.readPocketS3(new ByteArrayInputStream(raw));
            if(parsed.partition!=p||parsed.appBytes()!=app.length)throw new AssertionError("wrong partition");
            ProtocolTest.flashImported(parsed);
            System.out.println(p.key+" · "+parsed.usage()+" · "+parsed.sha256);
        }
    }
}
