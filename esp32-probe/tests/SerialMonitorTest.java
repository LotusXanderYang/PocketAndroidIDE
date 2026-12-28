package org.pocketide.esp32;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.*;
import org.pocketide.esp32.SerialMonitor.*;

public final class SerialMonitorTest {
    private static int checks;
    private static void check(boolean ok, String test) {
        if(!ok)throw new AssertionError(test);
        checks++;
    }
    private static Options options(boolean tx,Ending ending,boolean rx,boolean timestamp) {
        return new Options(115200,tx,ending,rx,timestamp,true);
    }
    private static void reject(Options settings,String input)throws IOException{
        try{
            settings.encode(input);
            throw new AssertionError("Sent invalid input: "+input);
        }catch(IOException expected){checks++;}
    }
    private static byte[] utf8(String text){return text.getBytes(StandardCharsets.UTF_8);}
    private static void append(SerialMonitor.Receiver receiver,byte[] data,Options settings,StringBuilder log){
        receiver.append(data,data.length,settings,log);
    }
    public static void main(String[] args)throws Exception{
        Options text=options(false,Ending.LF,false,false), hex=options(true,Ending.CRLF,true,false);
        check(Arrays.equals(SerialMonitor.lineCoding(115200),new byte[]{0,(byte)0xc2,1,0,0,0,8}),"ROM 8N1 unchanged");
        for(int baud:SerialMonitor.BAUDS)
            check(MergedFirmware.u32(SerialMonitor.lineCoding(baud),0)==baud,"CDC line coding "+baud);
        check(new Options(0,false,Ending.LF,false,false,true).baud==115200,"invalid saved rate");
        check(Arrays.equals(text.encode("中文"),utf8("中文\n")),"UTF-8 LF");
        check(Arrays.equals(options(false,Ending.NONE,false,false).encode("X"),utf8("X")),"no newline");
        check(Arrays.equals(options(false,Ending.CR,false,false).encode("X"),utf8("X\r")),"CR only");
        check(Arrays.equals(options(false,Ending.CRLF,false,false).encode("X"),utf8("X\r\n")),"CRLF");
        check(text.encode("").length==1,"empty LF");
        reject(options(false,Ending.NONE,false,false),"");
        reject(text,"中".repeat(342));
        check(text.encode("x".repeat(1024)).length==1025,"preserve 1024 byte payload plus ending");
        check(Arrays.equals(hex.encode("00ff 0D 0a"),new byte[]{0,-1,13,10}),"HEX exact bytes");
        check(hex.encode("ff ".repeat(1024)).length==1024,"max binary payload");
        for(String bad:new String[]{""," ","a","A B","aG","00 0","0xff","ＦＦ","01".repeat(1025)})reject(hex,bad);

        SerialMonitor.Receiver receiver=new SerialMonitor.Receiver();
        StringBuilder log=new StringBuilder();
        byte[] packet=utf8("A中😃\r\nB\rC\n");
        for(byte b:packet)append(receiver,new byte[]{b},text,log);
        check(log.toString().equals("A中😃\nB\nC\n"),"split UTF8 and CRLF");
        log.setLength(0);
        Options stamp=options(false,Ending.NONE,false,true);
        append(receiver,utf8("12"),stamp,log);
        append(receiver,utf8("3\r"),stamp,log);
        append(receiver,utf8("\n4\n"),stamp,log);
        String clock="\\[\\d\\d:\\d\\d:\\d\\d\\.\\d{3}\\] ";
        check(log.toString().matches(clock+"123\n"+clock+"4\n"),"one timestamp per line "+log);
        log.setLength(0);
        append(receiver,hex.encode("00 0D 0A FF"),hex,log);
        append(receiver,hex.encode("ab".repeat(12)),hex,log);
        check(log.toString().equals("00 0D 0A FF"+" AB".repeat(12)+"\n"),"16-byte rows");
        append(receiver,utf8("hello"),text,log);
        append(receiver,new byte[]{1},hex,log);
        check(log.toString().endsWith("\nhello\n01"),"format switch");
        receiver.reset();log.setLength(0);
        append(receiver,new byte[]{(byte)0xc3},text,log);
        receiver.reset();
        append(receiver,utf8("new"),text,log);
        check(log.toString().equals("new"),"clear drops decoder state");

        AtomicInteger step=new AtomicInteger();
        AtomicLong epoch=new AtomicLong();
        AtomicReference<byte[]> request=new AtomicReference<>(hex.encode("00 0D 0A FF"));
        SerialTransport fake=new SerialTransport(){
            @Override public void write(byte[] bytes,int timeout){
                check(Arrays.equals(bytes,new byte[]{0,13,10,-1}),"actual sender path");
            }
            @Override public int read(byte[] bytes,int timeout){
                int index=step.incrementAndGet();
                if(index==3) epoch.incrementAndGet();
                bytes[0]=(byte)index;
                return 1;
            }
            @Override public void close(){}
        };
        log.setLength(0);
        SerialMonitor.run(fake,()->step.get()==4,()->hex,()->request.getAndSet(null),
                epoch::get,(generation,message)->{if(generation==1)log.append(message);});
        check(request.get()==null&&log.toString().equals("03 04"),"clear drops pending display, stop flushes");
        SerialLog capture=new SerialLog();
        byte[] data=utf8("A中😃\r\nB\0C\nA2");
        step.set(0);
        SerialTransport split=new SerialTransport(){
            public void write(byte[] b,int timeout){throw new AssertionError("unexpected write");}
            public int read(byte[] b,int timeout){b[0]=data[step.getAndIncrement()];return 1;}
            public void close(){}
        };
        SerialMonitor.run(split,()->step.get()==data.length,()->text,()->null,()->0,(g,m)->{},null,capture);
        SerialLog.Snapshot frozen=capture.snapshot();
        check(Arrays.equals(frozen.raw(),data)&&frozen.received==data.length,"raw log before display conversion");
        check(frozen.text.equals("A中😃\nB\0C\nA2"),"formatted log preserves received lines");
        check(Arrays.equals(frozen.matchingLines("A"),utf8("A中😃\nA2")),"match full lines");
        check(frozen.matchingLines("a").length==0,"case sensitivity");
        capture.reset(1);
        capture.accept(0,data,data.length,new StringBuilder("late"),0);
        check(capture.snapshot().received==0,"reject stale generation");
        check(Arrays.equals(frozen.raw(),data),"immutable export after clear");
        byte[] block=new byte[4096];
        byte[] whole=new byte[4096*260+31];
        new java.util.Random(42).nextBytes(whole);
        StringBuilder expanded=new StringBuilder();
        for(int pos=0;pos<whole.length;pos+=4096){
            int n=Math.min(4096,whole.length-pos);
            System.arraycopy(whole,pos,block,0,n);
            StringBuilder fragment=new StringBuilder("skip").append("😀").append("a".repeat(4094));
            capture.accept(1,block,n,fragment,4);expanded.append(fragment,4,fragment.length());
        }
        SerialLog.Snapshot ring=capture.snapshot();
        check(Arrays.equals(ring.raw(),Arrays.copyOfRange(whole,whole.length-1048576,whole.length)),"raw ring wraps");
        check(ring.clippedText&&ring.text.equals(expanded.substring(expanded.length()-262144)),"text ring wraps");
        capture.accept(1,block,1,new StringBuilder("x"),0);
        check(capture.snapshot().text.startsWith("a")&&capture.snapshot().text.endsWith("x"),"no orphan surrogate");
        System.out.println("Serial monitor: "+checks+" checks passed");
    }
}
