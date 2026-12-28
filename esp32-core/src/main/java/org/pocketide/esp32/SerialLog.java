package org.pocketide.esp32;

import java.nio.charset.StandardCharsets;

/** Bounded RAM-only capture of received bytes and their presentation at receive time. */
public final class SerialLog {
    private static final int RAW_LIMIT=1024*1024, TEXT_LIMIT=256*1024;
    private byte[] raw;
    private char[] text;
    private long generation,received,formatted;

    public synchronized void reset(long epoch){
        generation=epoch;
        received=formatted=0;
        raw=null;text=null;
    }
    synchronized void accept(long epoch,byte[] bytes,int length,StringBuilder display,int from){
        if(epoch!=generation||length<=0)return;
        if(raw==null){raw=new byte[RAW_LIMIT];text=new char[TEXT_LIMIT];}
        int start=(int)(received%RAW_LIMIT),n=Math.min(length,RAW_LIMIT-start);
        System.arraycopy(bytes,0,raw,start,n);
        if(n<length)System.arraycopy(bytes,n,raw,0,length-n);
        received+=length;
        int chars=display.length()-from;
        start=(int)(formatted%TEXT_LIMIT);
        n=Math.min(chars,TEXT_LIMIT-start);
        display.getChars(from,from+n,text,start);
        if(n<chars)display.getChars(from+n,display.length(),text,0);
        formatted+=chars;
    }

    public synchronized Snapshot snapshot(){
        byte[] data=new byte[(int)Math.min(received,RAW_LIMIT)];
        char[] chars=new char[(int)Math.min(formatted,TEXT_LIMIT)];
        if(raw!=null){
            int start=(int)((received-data.length)%RAW_LIMIT),n=Math.min(data.length,RAW_LIMIT-start);
            System.arraycopy(raw,start,data,0,n);
            System.arraycopy(raw,0,data,n,data.length-n);
            start=(int)((formatted-chars.length)%TEXT_LIMIT);
            n=Math.min(chars.length,TEXT_LIMIT-start);
            System.arraycopy(text,start,chars,0,n);
            System.arraycopy(text,0,chars,n,chars.length-n);
        }
        int skip=chars.length>0&&Character.isLowSurrogate(chars[0])?1:0;
        return new Snapshot(received,data,new String(chars,skip,chars.length-skip),formatted>chars.length);
    }

    public static final class Snapshot {
        public final long received;
        public final String text;
        public final boolean clippedText;
        private final byte[] data;
        Snapshot(long received,byte[] data,String text,boolean clippedText){
            this.received=received;this.data=data;this.text=text;this.clippedText=clippedText;
        }
        public int bytes(){return data.length;}
        public byte[] raw(){return data.clone();}
        public byte[] utf8(){return text.getBytes(StandardCharsets.UTF_8);}
        public byte[] matchingLines(String keyword){
            if(keyword.isEmpty())return utf8();
            StringBuilder lines=new StringBuilder();
            for(int start=0;start<text.length();){
                int end=text.indexOf('\n',start);
                if(end<0)end=text.length();
                String line=text.substring(start,end);
                if(line.contains(keyword))lines.append(line).append(end<text.length()?"\n":"");
                start=end+1;
            }
            return lines.toString().getBytes(StandardCharsets.UTF_8);
        }
    }
}
