package org.pocketide.esp32;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.*;

/** Formatting and transport for the interactive monitor, separate from ROM traffic. */
public final class SerialMonitor {
    public static final List<Integer> BAUDS = Collections.unmodifiableList(Arrays.asList(
            9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600));
    public static final int DEFAULT_BAUD = 115200;
    private static final int MAX_SEND = 1024, CHUNK = 4096;
    private static final String HEX = "0123456789ABCDEF";
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss.SSS",Locale.ROOT);
    public enum Ending {
        NONE(""), LF("\n"), CR("\r"), CRLF("\r\n");
        private final String text;
        Ending(String text) { this.text=text; }
    }
    public static final class Options {
        public final int baud;
        public final boolean sendHex, receiveHex, timestamp, follow;
        public final Ending ending;

        public Options(int baud, boolean sendHex, Ending ending, boolean receiveHex, boolean timestamp, boolean follow) {
            this.baud=BAUDS.contains(baud)?baud:DEFAULT_BAUD;
            this.sendHex=sendHex;
            this.ending=ending;
            this.receiveHex=receiveHex;
            this.timestamp=timestamp;
            this.follow=follow;
        }

        public byte[] encode(String text) throws IOException {
            if (sendHex) return parseHex(text);
            if (text.length()>MAX_SEND || text.getBytes(StandardCharsets.UTF_8).length>MAX_SEND)
                throw new IOException("单条文本不能超过 1024 个 UTF-8 字节");
            if (text.isEmpty() && ending==Ending.NONE) throw new IOException("请输入要发送的内容");
            return (text+ending.text).getBytes(StandardCharsets.UTF_8);
        }
    }

    static byte[] lineCoding(int baud) {
        if (!BAUDS.contains(baud)) throw new IllegalArgumentException("不支持的波特率");
        return new byte[]{(byte)baud,(byte)(baud>>>8),(byte)(baud>>>16),(byte)(baud>>>24),0,0,8};
    }

    private static byte[] parseHex(String value) throws IOException {
        byte[] data=new byte[MAX_SEND];
        int size=0, high=-1;
        for(int i=0;i<value.length();i++){
            char c=value.charAt(i);
            if(Character.isWhitespace(c) && high==-1)continue;
            int digit=HEX.indexOf(c>='a' && c<='f' ? Character.toUpperCase(c) : c);
            if(digit<0)throw new IOException("第 "+(i+1)+" 个字符无效，请按字节输入，例如 00 FF 0D 0A");
            if(high<0)high=digit;
            else {
                if(size==MAX_SEND)throw new IOException("单次最多发送 1024 个字节");
                data[size++]=(byte)((high<<4)|digit);
                high=-1;
            }
        }
        if(high!=-1 || size==0)throw new IOException("每个字节需要两位十六进制数字，例如 00 FF");
        return Arrays.copyOf(data,size);
    }

    // A USB packet can end partway through a character or a CRLF pair.
    static final class Receiver {
        private final CharsetDecoder decoder=StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE);
        private final ByteBuffer bytes=ByteBuffer.allocate(CHUNK+4);
        private final CharBuffer chars=CharBuffer.allocate(CHUNK+4);
        private boolean hex, afterCR, lineStart=true;
        private int column;

        void append(byte[] data,int length,Options options,StringBuilder out){
            if(hex!=options.receiveHex){
                if(!lineStart)out.append('\n');
                reset();
                hex=options.receiveHex;
            }
            String stamp=options.timestamp?"["+CLOCK.format(LocalTime.now())+"] ":"";
            if(hex){
                for(int i=0;i<length;i++){
                    if(column==0)out.append(stamp);
                    else out.append(' ');
                    int b=data[i]&255;
                    out.append(HEX.charAt(b>>>4)).append(HEX.charAt(b&15));
                    if(++column==16){out.append('\n');column=0;}
                }
                lineStart=column==0;
                return;
            }
            bytes.put(data,0,length).flip();
            chars.clear();
            decoder.decode(bytes,chars,false);
            bytes.compact();
            chars.flip();
            while(chars.hasRemaining()){
                char c=chars.get();
                if(c=='\n' && afterCR){afterCR=false;continue;}
                afterCR=c=='\r';
                if(lineStart)out.append(stamp);
                lineStart=afterCR || c=='\n';
                out.append(lineStart?'\n':c);
            }
        }

        void reset(){
            decoder.reset();bytes.clear();afterCR=false;column=0;lineStart=true;
        }
    }

    public static void run(SerialTransport port, BooleanSupplier cancelled, Supplier<Options> settings,
            Supplier<byte[]> send, LongSupplier epoch, BiConsumer<Long,String> display) throws IOException {
        run(port,cancelled,settings,send,epoch,display,null);
    }

    public static void run(SerialTransport port, BooleanSupplier cancelled, Supplier<Options> settings,
            Supplier<byte[]> send, LongSupplier epoch, BiConsumer<Long,String> display, SerialPlot plot) throws IOException {
        run(port,cancelled,settings,send,epoch,display,plot,null);
    }
    public static void run(SerialTransport port, BooleanSupplier cancelled, Supplier<Options> settings,
            Supplier<byte[]> send, LongSupplier epoch, BiConsumer<Long,String> display, SerialPlot plot, SerialLog log) throws IOException {
        Receiver receiver=new Receiver();
        byte[] bytes=new byte[CHUNK];
        StringBuilder pending=new StringBuilder();
        long generation=epoch.getAsLong(),last=0;
        try {
            while(!cancelled.getAsBoolean()){
                byte[] packet=send.get();
                if(packet!=null)port.write(packet,1000);
                int n=port.read(bytes,100);
                long current=epoch.getAsLong();
                if(current!=generation){
                    receiver.reset();pending.setLength(0);generation=current;
                }
                if(n>0){
                    if(plot!=null)plot.accept(generation,bytes,n);
                    int start=pending.length();
                    receiver.append(bytes,n,settings.get(),pending);
                    if(log!=null)log.accept(generation,bytes,n,pending,start);
                }
                if(pending.length()>24000)pending.delete(0,pending.length()-24000);
                long now=System.nanoTime();
                if(pending.length()>0 && (last==0||now-last>=100_000_000L)){
                    display.accept(generation,pending.toString());pending.setLength(0);last=now;
                }
            }
        }finally{
            if(pending.length()>0)display.accept(generation,pending.toString());
        }
    }
}
