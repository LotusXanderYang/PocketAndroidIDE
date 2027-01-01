package org.pocketide.esp32;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/** Feed 100 three-channel readings/s for two hours. Default runs the byte volume without delays. */
public final class SerialEnduranceTest {
    static final int SAMPLES=720000;
    static final class Source implements SerialTransport {
        final SerialPlot plot;
        final boolean realtime;
        final long start=System.nanoTime();
        int row, frameCount;
        long bytes, version=-1;
        Source(SerialPlot plot,boolean realtime){this.plot=plot;this.realtime=realtime;}
        public int read(byte[] buffer,int timeout)throws IOException{
            if(realtime){
                long wait=(start+row*10000000L-System.nanoTime())/1000000;
                try{if(wait>0)Thread.sleep(wait);}
                catch(InterruptedException e){throw new IOException(e);}
            }
            if(row>0&&row%100==0){
                SerialPlot.Frame frame=plot.snapshot(version);
                if(frame==null||frame.size()!=Math.min(row,4096)||frame.count!=row||
                        frame.values[0][frame.size()-1]!=row||frame.values[2][0]!=row-frame.size()+3)
                    throw new AssertionError("plot order "+row);
                version=frame.version;
                frameCount++;
            }
            ++row;
            byte[] packet=("red:"+row+" green:"+(row+1)+" blue:"+(row+2)+"\r\n").getBytes(StandardCharsets.UTF_8);
            System.arraycopy(packet,0,buffer,0,packet.length);
            bytes+=packet.length;
            return packet.length;
        }
        public void write(byte[] data,int timeout){throw new AssertionError("unexpected transmit");}
        public void close(){}
    }

    public static void main(String[] args)throws Exception{
        boolean realtime=args.length==1&&args[0].equals("--realtime");
        SerialMonitor.Options options=new SerialMonitor.Options(115200,false,SerialMonitor.Ending.LF,false,false,true);
        SerialPlot plot=new SerialPlot();
        SerialLog log=new SerialLog();
        Source input=new Source(plot,realtime);
        AtomicInteger updates=new AtomicInteger();
        String[] last={""};
        SerialMonitor.run(input,()->input.row==SAMPLES,()->options,()->null,()->0L,(epoch,value)->{
            if(value.length()>24000)throw new AssertionError("display overflow");
            last[0]=value;updates.incrementAndGet();
        },plot,log);
        SerialLog.Snapshot stored=log.snapshot();
        String tail="blue:"+(SAMPLES+2);
        if(stored.received!=input.bytes||stored.bytes()!=1048576||!stored.clippedText||
                !stored.text.endsWith(tail+"\n")||!last[0].endsWith(tail+"\n")||
                !new String(stored.raw(),StandardCharsets.UTF_8).endsWith(tail+"\r\n"))
            throw new AssertionError("log retention");
        if(input.frameCount!=7199||plot.snapshot(-1).count!=SAMPLES)throw new AssertionError("samples");
        System.out.printf("M26 serial %s: %d packets, %d bytes, %d snapshots, %d display batches, heap limit %d MiB, elapsed %.2fs%n",
            realtime?"wall-clock":"accelerated",input.row,input.bytes,input.frameCount+1,updates.get(),
            Runtime.getRuntime().maxMemory()/1048576,(System.nanoTime()-input.start)/1e9);
    }
}
