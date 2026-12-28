package org.pocketide.esp32;

import java.io.IOException;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** 4 MiB Arduino-ESP32 3.0.7 presets. Sizes and offsets are checked against gen_esp32part.py. */
public enum S3Partition {
    DEFAULT("default","默认",0x140000,true,"8807fc85d24207bc0855235f904eed44aad870119313467834486a590269e2bb"),
    MIN_SPIFFS("min_spiffs","小文件系统",0x1e0000,true,"b8a824e922b03fadfce11e868d3ebdd3080f4bf09ea24f81106712d62c3ae228"),
    HUGE_APP("huge_app","大应用",0x300000,false,"e25380f724c4b61c6ce0325d02d4fbfeca1324b342ebd939e30987e598417553");

    public final String key,title;
    public final int appSize,fsStart,fsSize;
    public final boolean dual;
    private final String prefix;
    S3Partition(String key,String title,int size,boolean dual,String prefix){
        this.key=key;this.title=title;appSize=size;this.dual=dual;this.prefix=prefix;
        fsStart=0x10000+appSize*(dual?2:1);
        fsSize=0x3f0000-fsStart;
    }
    public static S3Partition parse(String key)throws IOException{
        for(S3Partition p:values())if(p.key.equals(key))return p;
        throw new IOException("不支持的 ESP32-S3 分区方案");
    }
    @Override public String toString(){return title+" · "+appSize/1024+" KiB";}
    public String details(){
        return "应用 "+appSize/1024+" KiB × "+(dual?2:1)+"  ·  SPIFFS "+fsSize/1024+" KiB\n"
                +(dual?"保留第二个应用分区":"无第二个应用分区，不支持双分区 OTA");
    }
    static S3Partition identify(byte[] data){
        String digest=MergedFirmware.hex(MergedFirmware.digest("SHA-256",Arrays.copyOf(data,0x10000)));
        for(S3Partition p:values())if(p.prefix.equals(digest))return p;
        return null;
    }
    private static void entry(ByteBuffer b,int type,int subtype,int offset,int size,String name){
        b.putShort((short)0x50aa).put((byte)type).put((byte)subtype).putInt(offset).putInt(size);
        b.put(Arrays.copyOf(name.getBytes(StandardCharsets.US_ASCII),16)).putInt(0);
    }
    public byte[] table(){
        byte[] table=new byte[0xc00];Arrays.fill(table,(byte)0xff);
        ByteBuffer b=ByteBuffer.wrap(table).order(ByteOrder.LITTLE_ENDIAN);
        entry(b,1,2,0x9000,0x5000,"nvs");
        entry(b,1,0,0xe000,0x2000,"otadata");
        entry(b,0,16,0x10000,appSize,"app0");
        if(dual)entry(b,0,17,0x10000+appSize,appSize,"app1");
        entry(b,1,130,fsStart,fsSize,"spiffs");
        entry(b,1,3,0x3f0000,0x10000,"coredump");
        byte[] md5=MergedFirmware.digest("MD5",Arrays.copyOf(table,b.position()));
        b.putShort((short)0xebeb);
        b.position(b.position()+14);b.put(md5);
        return table;
    }
}
