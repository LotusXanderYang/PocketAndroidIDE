package org.pocketide.esp32;

/** Horizontal coordinates are indices in an immutable frame. Y is automatic until manually scaled. */
public final class PlotViewport {
    private double width=256,offset;
    private int total;
    private double low,high,initial;
    public int start(){return (int)Math.round(offset);}
    public int size(){return Math.min(total,(int)Math.round(width));}
    public int end(){return start()+size();}
    public boolean manualY(){return initial>0;}
    public double low(){return low;}
    public double high(){return high;}
    public void reset(){width=256;initial=0;follow(total);}
    public void follow(int count){
        total=count;offset=total-size();
    }
    private static double clamp(double n,double min,double max){return Math.max(min,Math.min(n,max));}
    public void panX(double fraction){
        offset=clamp(offset+fraction*Math.max(1,size()-1),0,total-size());
    }
    public void zoomX(double factor,double anchor){
        if(total<2||factor<=0||!Double.isFinite(factor))return;
        int old=size();
        width=clamp(Math.min(width,total)/factor,Math.min(8,total),SerialPlot.CAPACITY);
        offset=clamp(offset+(old-size())*clamp(anchor,0,1),0,total-size());
    }
    public void zoomY(double factor,double anchor,double autoLow,double autoHigh){
        if(factor<=0||!Double.isFinite(factor))return;
        if(!manualY()){
            if(!(autoHigh>autoLow))return;
            initial=autoHigh-autoLow;low=autoLow;high=autoHigh;
        }
        double span=high-low;
        double next=clamp(span/factor,initial/128,initial*16);
        double bottom=low+(span-next)*clamp(anchor,0,1);
        if(bottom+next>bottom){low=bottom;high=bottom+next;}
    }
    public void panY(double fraction){
        if(!manualY())return;
        double delta=fraction*(high-low);
        if(high+delta>low+delta){low+=delta;high+=delta;}
    }
    public void autoY(){initial=0;}
}
