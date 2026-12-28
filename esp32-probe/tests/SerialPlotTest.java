package org.pocketide.esp32;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class SerialPlotTest {
    static int checks;
    static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
        checks++;
    }
    static void feed(SerialPlot p,String line){
        byte[] raw=line.getBytes(StandardCharsets.UTF_8);p.accept(0,raw,raw.length);
    }
    public static void main(String[] args)throws Exception{
        SerialPlot p=new SerialPlot();
        check(p.snapshot(-1).size()==0,"empty plot");
        byte[] source="温度:25.5,raw:-2.5e1\r\n温度 : +3.5 ; raw = .4\n".getBytes(StandardCharsets.UTF_8);
        for(byte b:source)p.accept(0,new byte[]{b},1);
        SerialPlot.Frame f=p.snapshot(-1);
        check(f.size()==2&&Arrays.equals(f.names,new String[]{"温度","raw"}),"multi-byte labels, split CRLF");
        check(f.values[0][0]==25.5&&f.values[1][0]==-25&&f.values[1][1]==.4,"decimals and exponents");
        check(p.snapshot(f.version)==null,"unchanged");
        for(String bad:new String[]{"123 extra","A:NaN","M5 RGB | build 123 | step 7","1,2,","1,,2","1 2 3 4 5 6 7",
                "X:1 X:2","1e400","0x04","1.2.3","123\u0000","1".repeat(257),"error: sensor missing","", "1; ;2"}){
            feed(p,bad+"\r\n");
            check(p.snapshot(f.version)==null,"ignored invalid row "+bad);
        }
        feed(p,"1 2\t3;4,5,6\n7 8 9 10 11 12\r");
        SerialPlot.Frame six=p.snapshot(-1);
        check(six.size()==2&&six.names.length==6&&six.values[5][1]==12&&six.names[0].equals("CH1"),"six series");
        check(f.values[0][0]==25.5,"unchanged frozen data");
        check(new String(f.csv(1,2,null),StandardCharsets.UTF_8).equals("\ufeffsample,温度,raw\r\n2,3.5,0.4\r\n"),"Unicode CSV");
        for(int i=0;i<4140;i++)feed(p,"x:"+i+",y:"+(-i)+"\n");
        f=p.snapshot(-1);
        check(f.size()==4096&&f.count==4140&&f.values[0][0]==44&&f.values[1][4095]==-4139,"ring order");
        check(new String(f.csv(0,2,new boolean[]{false,true}),StandardCharsets.UTF_8)
                .equals("\ufeffsample,x\r\n45,44.0\r\n46,45.0\r\n"),"visible CSV retains sample numbers");
        String full=new String(f.csv(0,f.size(),null),StandardCharsets.UTF_8);
        check(full.startsWith("\ufeffsample,x,y\r\n45,44.0,-44.0\r\n")&&full.endsWith("4140,4139.0,-4139.0\r\n"),"full CSV");
        try{f.csv(1,4097,null);throw new AssertionError("invalid CSV range");}catch(IllegalArgumentException expected){checks++;}
        PlotViewport view=new PlotViewport();
        view.follow(f.size());
        check(view.start()==3840&&view.end()==4096,"live window");
        view.panX(-.5);
        check(view.start()==3713,"pan backwards");
        view.panX(-100);check(view.start()==0,"stop at first row");
        view.zoomX(2,.5);
        check(view.start()==64&&view.size()==128,"centered zoom");
        view.zoomX(1000,1);
        check(view.end()==192&&view.size()==8,"anchor at last visible point");
        view.panX(1000);check(view.end()==4096,"stop at last row");
        view.zoomX(.0001,0);check(view.start()==0&&view.size()==4096,"fit history");
        view.zoomY(2,.25,-10,30);
        check(view.manualY()&&view.low()==-5&&view.high()==15,"Y anchored zoom");
        view.panY(.5);check(view.low()==5&&view.high()==25,"pan Y");
        view.zoomY(10000,0,0,0);check(view.high()-view.low()==40./128,"limit Y zoom");
        view.autoY();check(!view.manualY(),"Y auto");
        view.reset();check(view.size()==256&&view.end()==4096,"reset follows");
        view.follow(1);view.zoomX(2,.5);check(view.start()==0&&view.size()==1,"single point");
        feed(p,"y:2 x:3\n");
        check(p.snapshot(-1).size()==1,"label order change starts clean");
        feed(p,"partial:5");
        p.clear();feed(p,"9\n");
        check(p.snapshot(-1).values[0][0]==9,"clear discards partial line");
        p.reset(1);feed(p,"1\n");check(p.snapshot(-1).size()==0,"reject stale epoch");
        p.accept(1,new byte[]{'4','\n'},2);
        check(p.snapshot(-1).values[0][0]==4,"new epoch");
        p.reset(0);
        byte[] data="R:1,G:2,B:3\n".getBytes(StandardCharsets.UTF_8);
        class Port implements SerialTransport{
            int pos;
            public void close(){}
            public int read(byte[] b,int timeout){b[0]=data[pos++];return 1;}
            public void write(byte[] b,int timeout){throw new AssertionError("plot never writes");}
        }
        Port port=new Port();
        SerialMonitor.Options hex=new SerialMonitor.Options(115200,false,SerialMonitor.Ending.LF,true,true,true);
        StringBuilder log=new StringBuilder();
        SerialMonitor.run(port,()->port.pos==data.length,()->hex,()->null,()->0,(epoch,text)->log.append(text),p);
        check(log.toString().contains("52 3A 31")&&p.snapshot(-1).values[2][0]==3,"plot before HEX/timestamp");
        System.out.println("Serial plot: "+checks+" checks passed");
    }
}
