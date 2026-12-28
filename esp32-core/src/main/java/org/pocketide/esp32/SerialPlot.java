package org.pocketide.esp32;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounded numeric history from raw CDC lines. Monitor timestamps and IDE messages never enter here. */
public final class SerialPlot {
    public static final int CAPACITY=4096, CHANNELS=6;
    private static final Pattern FIELD=Pattern.compile(
            "(?:([\\p{L}_][\\p{L}\\p{N}_.-]{0,19})[ \\t]*[:=][ \\t]*)?"+
            "([+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?)");
    private static final Pattern SEPARATOR=Pattern.compile("[ \\t]*[,;][ \\t]*|[ \\t]+");
    private final byte[] line=new byte[256];
    private final double[][] rows=new double[CAPACITY][CHANNELS];
    private final String[] labels=new String[CHANNELS];
    private final double[] parsed=new double[CHANNELS];
    private int used, width;
    private boolean overflow;
    private String[] names=new String[0];
    private long epoch, count, version;

    public synchronized void reset(long generation){
        epoch=generation;
        clear();
    }
    public synchronized void clear(){
        count=0;used=0;width=0;overflow=false;
        names=new String[0];version++;
    }

    public synchronized void accept(long generation,byte[] chunk,int length){
        if(epoch!=generation)return;
        for(int i=0;i<length;i++){
            byte b=chunk[i];
            if(b=='\r'||b=='\n'){
                if(used>0&&!overflow)parse();
                used=0;overflow=false;
            }else if(used==line.length||(b>=0&&b<32&&b!='\t')){
                overflow=true;
            }else if(!overflow)line[used++]=b;
        }
    }

    private void parse(){
        String text=new String(line,0,used,StandardCharsets.UTF_8).trim();
        if(text.isEmpty())return;
        Matcher field=FIELD.matcher(text),sep=SEPARATOR.matcher(text);
        int pos=0,n=0;
        while(pos<text.length()){
            if(n==CHANNELS||!field.region(pos,text.length()).lookingAt())return;
            String name=field.group(1);
            if(name==null)name="CH"+(n+1);
            for(int k=0;k<n;k++)if(labels[k].equals(name))return;
            double value;
            try{value=Double.parseDouble(field.group(2));}catch(NumberFormatException invalid){return;}
            if(!Double.isFinite(value)||Math.abs(value)>1e30)return;
            labels[n]=name;parsed[n++]=value;
            pos=field.end();
            if(pos==text.length())break;
            if(!sep.region(pos,text.length()).lookingAt())return;
            pos=sep.end();
            if(pos==text.length())return;
        }
        boolean same=width==n;
        for(int k=0;same&&k<n;k++)same=names[k].equals(labels[k]);
        if(!same){
            names=Arrays.copyOf(labels,n);width=n;count=0;
        }
        System.arraycopy(parsed,0,rows[(int)(count%CAPACITY)],0,width);
        count++;version++;
    }

    public static final class Frame {
        public final long version,count;
        public final String[] names;
        public final double[][] values;
        private Frame(long version,long count,String[] names,double[][] values){
            this.version=version;this.count=count;this.names=names;this.values=values;
        }
        public int size(){return (int)Math.min(count,CAPACITY);}
        public long index(int row){return count-size()+row+1;}

        /** UTF-8 BOM lets spreadsheet apps recognize non-ASCII labels. Parser restricts label syntax. */
        public byte[] csv(int start,int end,boolean[] hidden){
            if(start<0||end<=start||end>size())throw new IllegalArgumentException("无效采样范围");
            StringBuilder text=new StringBuilder("\ufeffsample");
            for(int c=0;c<names.length;c++)if(hidden==null||!hidden[c])text.append(',').append(names[c]);
            text.append("\r\n");
            for(int i=start;i<end;i++){
                text.append(index(i));
                for(int c=0;c<names.length;c++)if(hidden==null||!hidden[c])text.append(',').append(values[c][i]);
                text.append("\r\n");
            }
            return text.toString().getBytes(StandardCharsets.UTF_8);
        }
    }

    /** Returns an independent snapshot, or null if nothing has changed since the previous draw. */
    public synchronized Frame snapshot(long previous){
        if(previous==version)return null;
        int size=(int)Math.min(count,CAPACITY);
        double[][] values=new double[width][size];
        for(int i=0;i<size;i++){
            double[] row=rows[(int)((count-size+i)%CAPACITY)];
            for(int c=0;c<width;c++)values[c][i]=row[c];
        }
        return new Frame(version,count,names.clone(),values);
    }
}
