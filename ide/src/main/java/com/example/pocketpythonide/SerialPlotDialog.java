package com.example.pocketpythonide;

import android.app.Dialog;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import com.example.pocketpythonide.ide.R;
import org.pocketide.esp32.SerialPlot;
import org.pocketide.esp32.PlotViewport;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** A frozen frame is independent of both the USB reader and the scrolling text buffer. */
final class SerialPlotDialog extends Dialog {
    private final SerialPlot plot;
    private final BooleanSupplier monitoring;
    private final boolean light;
    private final int[] colors;
    private final int ink,muted,surface;
    private final boolean[] hidden=new boolean[SerialPlot.CHANNELS];
    private final DecimalFormat decimal=new DecimalFormat("0.####",DecimalFormatSymbols.getInstance(Locale.ROOT));
    private final DecimalFormat scientific=new DecimalFormat("0.###E0",DecimalFormatSymbols.getInstance(Locale.ROOT));
    private TextView status,empty;
    private Button pause,axes,export;
    private final PlotViewport window=new PlotViewport();
    private final PlotExport writer;
    private LinearLayout legend;
    private Chart chart;
    private SerialPlot.Frame frame;
    private boolean paused,lastLive,choosing;
    private final Runnable tick=new Runnable(){
        @Override public void run(){
            refresh();
            chart.postDelayed(this,100);
        }
    };

    SerialPlotDialog(Context context,boolean light,SerialPlot plot,BooleanSupplier monitoring,PlotExport writer){
        super(context);
        this.writer=writer;
        this.light=light;this.plot=plot;this.monitoring=monitoring;
        ink=light?0xff152942:0xffedf4ff;
        muted=light?0xff526580:0xffa9bdd4;
        surface=light?0xfff5f8fc:0xff101923;
        colors=light?new int[]{0xffc33347,0xff047853,0xff165fd4,0xff9044b0,0xffac5504,0xff007580}
                    :new int[]{0xffff7888,0xff49e1a1,0xff69b2ff,0xffd99cff,0xffffbb65,0xff40ddeb};
    }
    private int dp(float value){return Math.round(value*getContext().getResources().getDisplayMetrics().density);}
    private TextView text(int size,int color){
        TextView v=new TextView(getContext());
        v.setTextSize(size);v.setTextColor(color);v.setGravity(Gravity.CENTER_VERTICAL);return v;
    }
    private Button action(LinearLayout row,int title,Runnable click){
        Button b=new Button(getContext(),null,android.R.attr.borderlessButtonStyle);
        b.setText(title);b.setTextColor(ink);b.setMinHeight(dp(48));b.setTextSize(14);b.setSingleLine();
        b.setPadding(dp(2),0,dp(2),0);
        b.setAutoSizeTextTypeUniformWithConfiguration(dp(11),dp(18),1,android.util.TypedValue.COMPLEX_UNIT_PX);
        b.setOnClickListener(v->click.run());row.addView(b,new LinearLayout.LayoutParams(0,-2,1));return b;
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout body=new LinearLayout(getContext());
        body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(14),dp(8),dp(14),dp(4));body.setBackgroundColor(surface);
        LinearLayout top=new LinearLayout(getContext());top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=text(17,ink);title.setText(R.string.plot_title);title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        status=text(12,muted);status.setTag("plot.status");top.addView(status);
        body.addView(top,new LinearLayout.LayoutParams(-1,-2));
        HorizontalScrollView strip=new HorizontalScrollView(getContext());
        legend=new LinearLayout(getContext());legend.setGravity(Gravity.CENTER_VERTICAL);
        strip.addView(legend);body.addView(strip,new LinearLayout.LayoutParams(-1,-2));
        FrameLayout area=new FrameLayout(getContext());
        chart=new Chart(getContext());chart.setTag("plot.chart");area.addView(chart);
        empty=text(14,muted);empty.setGravity(Gravity.CENTER);empty.setTag("plot.empty");
        area.addView(empty);
        body.addView(area,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout actions=new LinearLayout(getContext());
        pause=action(actions,R.string.plot_pause,()->setPaused(!paused));
        axes=action(actions,R.string.plot_axes,this::axisMenu);
        export=action(actions,R.string.plot_export,this::exportMenu);
        action(actions,R.string.plot_clear,()->{
            plot.clear();frame=null;window.reset();setPaused(false);
        });
        action(actions,R.string.plot_close,this::dismiss);
        body.addView(actions);
        setContentView(body);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(surface));
        getWindow().setLayout(-1,-1);
    }
    @Override protected void onStart(){super.onStart();tick.run();}
    @Override protected void onStop(){chart.removeCallbacks(tick);super.onStop();}

    private String value(double v){
        double a=Math.abs(v);
        return (a>=100000||(a!=0&&a<0.0001)?scientific:decimal).format(v);
    }
    private void refresh(){
        if(choosing)return;
        boolean live=monitoring.getAsBoolean();
        SerialPlot.Frame update=paused?null:plot.snapshot(frame==null?-1:frame.version);
        if(update==null&&live==lastLive)return;
        lastLive=live;
        if(update!=null){
            boolean changed=frame==null||!Arrays.equals(frame.names,update.names);
            if(changed||update.count<frame.count)window.reset();
            frame=update;
            window.follow(frame.size());
            if(changed)rebuildLegend();
        }
        present();
    }
    private void present(){
        for(int i=0;i<frame.names.length;i++){
            TextView item=(TextView)legend.getChildAt(i);
            String label=getContext().getString(R.string.plot_value,frame.names[i],value(frame.values[i][window.end()-1]));
            if(!label.contentEquals(item.getText()))item.setText(label);
        }
        chart.invalidate();
        boolean blank=frame.size()==0;
        pause.setEnabled(!blank);axes.setEnabled(!blank);export.setEnabled(!blank);
        empty.setVisibility(blank?View.VISIBLE:View.GONE);
        if(blank)empty.setText(lastLive?R.string.plot_waiting:R.string.plot_start);
        int state=paused?(window.end()<frame.size()?R.string.plot_history:R.string.plot_paused)
                :lastLive?R.string.plot_live:R.string.plot_stopped;
        String summary=getContext().getString(R.string.plot_status,
                getContext().getString(state),window.size());
        if(!summary.contentEquals(status.getText()))status.setText(summary);
    }
    private void setPaused(boolean freeze){
        paused=freeze;
        pause.setText(paused?R.string.plot_resume:R.string.plot_pause);
        if(!paused){
            refresh();
            window.follow(frame.size());
        }
        present();
    }
    private void resetView(){window.reset();setPaused(false);}
    private void zoomX(double scale,double anchor){
        if(!paused)setPaused(true);
        window.zoomX(scale,anchor);present();
    }
    private void axisMenu(){
        PopupMenu menu=new PopupMenu(getContext(),axes);
        String[] options={"横轴放大 ×2","横轴缩小 ×2","纵轴放大 ×2","纵轴缩小 ×2","纵轴自动","复位并跟随最新"};
        for(int i=0;i<options.length;i++)menu.getMenu().add(0,i,i,options[i]);
        menu.setOnMenuItemClickListener(item->{
            switch(item.getItemId()){
                case 0:zoomX(2,.5);break;
                case 1:zoomX(.5,.5);break;
                case 2:chart.zoomY(2,.5);break;
                case 3:chart.zoomY(.5,.5);break;
                case 4:window.autoY();chart.invalidate();break;
                case 5:resetView();break;
            }
            return true;
        });
        menu.show();
    }

    private void exportMenu(){
        choosing=true;
        PopupMenu menu=new PopupMenu(getContext(),export);
        menu.getMenu().add(0,1,0,"当前窗口 CSV · 可见通道");
        menu.getMenu().add(0,2,1,"全部缓存 CSV · 所有通道");
        menu.getMenu().add(0,3,2,"当前视图 PNG");
        menu.setOnDismissListener(m->{choosing=false;refresh();});
        menu.setOnMenuItemClickListener(item->{
            SerialPlot.Frame selected=frame;
            if(item.getItemId()==3){
                Bitmap image=picture();
                writer.save("png",()->{
                    try(ByteArrayOutputStream output=new ByteArrayOutputStream()){
                        if(!image.compress(Bitmap.CompressFormat.PNG,100,output))throw new IOException("图像编码失败");
                        return output.toByteArray();
                    }finally{image.recycle();}
                });
            }else{
                boolean all=item.getItemId()==2;
                int start=all?0:window.start(),end=all?selected.size():window.end();
                boolean[] hide=all?null:hidden.clone();
                writer.save("csv",()->selected.csv(start,end,hide));
            }
            return true;
        });
        menu.show();
    }

    // Draw the viewport with a complete, unscrolled legend. No dialog buttons or other app UI.
    Bitmap picture(){
        int visible=0;
        for(int i=0;i<frame.names.length;i++)if(!hidden[i])visible++;
        int header=dp(32+visible*20);
        int w=chart.getWidth()+dp(24),h=chart.getHeight()+header+dp(12);
        float scale=Math.min(1f,2048f/Math.max(w,h));
        Bitmap bitmap=Bitmap.createBitmap(Math.round(w*scale),Math.round(h*scale),Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(bitmap);canvas.drawColor(surface);canvas.scale(scale,scale);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(ink);p.setTextSize(dp(15));p.setTypeface(Typeface.DEFAULT_BOLD);
        canvas.drawText(getContext().getString(R.string.plot_title)+"   #"+frame.index(window.start())+" – "+frame.index(window.end()-1),dp(12),dp(21),p);
        int row=0;
        for(int c=0;c<frame.names.length;c++)if(!hidden[c]){
            p.setColor(colors[c]);p.setTextSize(dp(13));
            String label=frame.names[c]+"   "+value(frame.values[c][window.end()-1]);
            if(p.measureText(label)>w-dp(24))p.setTextSize(p.getTextSize()*(w-dp(24))/p.measureText(label));
            canvas.drawText(label,dp(12),dp(43+row++*20),p);
        }
        canvas.translate(dp(12),header);chart.draw(canvas);
        return bitmap;
    }
    private void rebuildLegend(){
        legend.removeAllViews();Arrays.fill(hidden,false);
        for(int i=0;i<frame.names.length;i++){
            final int channel=i;
            TextView chip=text(13,colors[i]);chip.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
            chip.setTag("plot.channel."+i);chip.setPadding(dp(10),0,dp(10),0);chip.setMinimumHeight(dp(48));
            chip.setMinWidth(dp(70));chip.setGravity(Gravity.CENTER);
            chip.setSingleLine();chip.setClickable(true);chip.setFocusable(true);
            chip.setTooltipText(getContext().getString(R.string.plot_toggle));
            GradientDrawable badge=new GradientDrawable();badge.setCornerRadius(dp(10));
            badge.setColor((colors[i]&0xffffff)|0x18000000);chip.setBackground(badge);
            chip.setOnClickListener(v->{
                int visible=0;
                for(int c=0;c<frame.names.length;c++)if(!hidden[c])visible++;
                if(!hidden[channel]&&visible==1){
                    Toast.makeText(getContext(),R.string.plot_keep_one,Toast.LENGTH_SHORT).show();return;
                }
                hidden[channel]=!hidden[channel];
                chip.setAlpha(hidden[channel]?.55f:1);
                chip.setPaintFlags(hidden[channel]?chip.getPaintFlags()|Paint.STRIKE_THRU_TEXT_FLAG
                        :chip.getPaintFlags()&~Paint.STRIKE_THRU_TEXT_FLAG);
                chart.invalidate();
            });
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.setMargins(0,dp(8),dp(7),dp(8));legend.addView(chip,p);
        }
    }

    private final class Chart extends View {
        final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path=new Path();
        final String[] labels=new String[13];
        private double lastLow,lastHigh;
        private int lastLines;
        private float left,top,right,bottom;
        private final ScaleGestureDetector pinch;
        private final GestureDetector drag;
        private boolean multi;
        Chart(Context context){
            super(context);brush.setTypeface(Typeface.MONOSPACE);
            setContentDescription(context.getString(R.string.plot_hint));
            pinch=new ScaleGestureDetector(context,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
                private boolean horizontal;
                @Override public boolean onScaleBegin(ScaleGestureDetector d){
                    horizontal=d.getCurrentSpanX()>=d.getCurrentSpanY();
                    return right>left&&bottom>top;
                }
                @Override public boolean onScale(ScaleGestureDetector d){
                    if(horizontal)zoomX(d.getScaleFactor(),(d.getFocusX()-left)/(right-left));
                    else zoomY(d.getScaleFactor(),(bottom-d.getFocusY())/(bottom-top));
                    return true;
                }
            });
            pinch.setQuickScaleEnabled(false);
            drag=new GestureDetector(context,new GestureDetector.SimpleOnGestureListener(){
                @Override public boolean onDown(MotionEvent e){return true;}
                @Override public boolean onDoubleTap(MotionEvent e){resetView();return true;}
                @Override public boolean onSingleTapConfirmed(MotionEvent e){return performClick();}
                @Override public boolean onScroll(MotionEvent a,MotionEvent b,float dx,float dy){
                    if(multi||right<=left||bottom<=top)return false;
                    if(Math.abs(dx)>=Math.abs(dy)&&frame.size()>window.size()){
                        if(!paused)setPaused(true);
                        window.panX(dx/(right-left));present();
                    }else if(window.manualY()){
                        window.panY(-dy/(bottom-top));invalidate();
                    }
                    return true;
                }
            });
        }
        @Override public boolean performClick(){
            super.performClick();
            Toast.makeText(getContext(),R.string.plot_hint,Toast.LENGTH_SHORT).show();
            return true;
        }
        // GestureDetector calls performClick only after ruling out a double tap.
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent event){
            if(frame==null||frame.size()==0)return false;
            if(event.getActionMasked()==MotionEvent.ACTION_DOWN)multi=false;
            if(event.getPointerCount()>1)multi=true;
            pinch.onTouchEvent(event);drag.onTouchEvent(event);
            return true;
        }
        void zoomY(double factor,double anchor){
            window.zoomY(factor,anchor,lastLow,lastHigh);
            invalidate();
        }
        @Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);
            if(frame==null||frame.size()==0)return;
            int start=window.start(),n=window.size();
            double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
            for(int c=0;c<frame.names.length;c++)if(!hidden[c]){
                for(int i=start;i<window.end();i++){
                    double sample=frame.values[c][i];min=Math.min(min,sample);max=Math.max(max,sample);
                }
            }
            if(max==min){
                double padding=Math.max(1,Math.abs(max)*.1);
                min-=padding;max+=padding;
            }
            top=dp(12);bottom=getHeight()-dp(32);right=getWidth()-dp(8);
            brush.setTextSize(dp(11));brush.setStrokeCap(Paint.Cap.ROUND);brush.setStrokeJoin(Paint.Join.ROUND);
            // Keep ticks on round values so that small changes in the data don't shift every label.
            int target=Math.max(2,Math.min(6,(int)((bottom-top)/dp(46))));
            double ideal=Math.max((max-min)/target,Double.MIN_NORMAL);
            double magnitude=Math.pow(10,Math.floor(Math.log10(ideal)));
            double ratio=ideal/magnitude;
            double step=magnitude*(ratio<1.5?1:ratio<3?2:ratio<7.5?5:10);
            double low=Math.floor(min/step)*step,high=Math.ceil(max/step)*step;
            if(high<=low){low=min;high=max;}
            int lines=Math.max(1,Math.min(12,(int)Math.round((high-low)/step)));
            if(window.manualY()){
                low=window.low();high=window.high();lines=target;step=(high-low)/lines;
            }
            if(lastLow!=low||lastHigh!=high||lastLines!=lines){
                lastLow=low;lastHigh=high;lastLines=lines;
                left=dp(22);
                for(int i=0;i<=lines;i++){
                    double tick=high-(high-low)*i/lines;
                    labels[i]=value(Math.abs(tick)<step*1e-8?0:tick);
                    left=Math.max(left,brush.measureText(labels[i])+dp(10));
                }
            }
            if(right<=left||bottom<=top)return;
            float dx=(right-left)/Math.max(1,n-1);
            int grid=light?0xffd6e1ed:0xff2a394b;
            brush.setStrokeWidth(dp(1));brush.setStyle(Paint.Style.FILL);
            for(int i=0;i<=lines;i++){
                float y=top+(bottom-top)*i/lines;
                brush.setColor(grid);canvas.drawLine(left,y,right,y,brush);
                brush.setTextAlign(Paint.Align.RIGHT);brush.setColor(muted);
                canvas.drawText(labels[i],left-dp(6),y+dp(4),brush);
            }
            for(int i=0;i<=4;i++){
                float x=left+(right-left)*i/4;
                brush.setColor(grid);canvas.drawLine(x,top,x,bottom,brush);
            }
            brush.setColor(muted);brush.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(Long.toString(frame.index(start)),left,bottom+dp(18),brush);
            brush.setTextAlign(Paint.Align.CENTER);canvas.drawText(getContext().getString(R.string.plot_index),(left+right)/2,bottom+dp(18),brush);
            brush.setTextAlign(Paint.Align.RIGHT);
            if(n>1)canvas.drawText(Long.toString(frame.index(window.end()-1)),right,bottom+dp(18),brush);
            if(n<frame.size()){
                float unit=(right-left)/frame.size(),rail=bottom+dp(28);
                brush.setStrokeWidth(dp(3));brush.setColor(grid);canvas.drawLine(left,rail,right,rail,brush);
                brush.setColor(muted);canvas.drawLine(left+start*unit,rail,left+window.end()*unit,rail,brush);
            }
            canvas.save();
            canvas.clipRect(left-dp(3),top,right+dp(3),bottom);
            for(int c=0;c<frame.names.length;c++)if(!hidden[c]){
                brush.setStyle(Paint.Style.STROKE);brush.setStrokeWidth(dp(2));brush.setColor(colors[c]);
                path.reset();float y=0;
                for(int i=0;i<n;i++){
                    y=(float)(top+(bottom-top)*(high-frame.values[c][start+i])/(high-low));
                    if(i==0)path.moveTo(left,y);else path.lineTo(left+i*dx,y);
                }
                canvas.drawPath(path,brush);brush.setStyle(Paint.Style.FILL);
                canvas.drawCircle(left+(n-1)*dx,y,dp(3),brush);
            }
            canvas.restore();
        }
    }
}
