package com.example.pocketpythonide;

import android.app.*;
import android.content.*;
import android.hardware.usb.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import com.example.pocketpythonide.ide.R;
import org.json.JSONObject;
import org.pocketide.esp32.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

/** Host-owned USB sessions and firmware selection. Compiler packs never receive USB handles. */
final class EmbeddedPanel {
    private final Activity host;
    private final Consumer<String> output;
    private final Consumer<Boolean> editorBusy;
    private final Consumer<Integer> jump;
    private final BooleanSupplier editorTask;
    private final Supplier<PackRegistry.Descriptor> enabledPack;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final UsbManager usb;
    private final int textColor;
    private final Context uiContext;
    private final List<UsbDevice> devices=new ArrayList<>();
    private final AtomicBoolean busy=new AtomicBoolean();
    private final AtomicLong revision=new AtomicLong();
    private volatile AtomicBoolean cancelled=new AtomicBoolean();
    private volatile PackRegistry.Descriptor pack;
    private volatile MergedFirmware selected;
    private volatile long builtRevision;
    private volatile String document="",sourceSha="",operation="",activeDevice;
    private volatile boolean closed;
    private volatile SerialTransport port;
    private volatile String outgoing;
    private volatile Thread taskThread;
    private LinearLayout view;
    private ScrollView serialScroll;
    private TextView firmwareState,serialOutput;
    private String serialBuffer="";
    private final AtomicLong outputEpoch=new AtomicLong();
    private int selectedDevice;
    private EditText sendText;
    private Button sendButton,jumpButton;
    private int errorLine;
    private long errorRevision;
    private final AtomicLong progressEpoch=new AtomicLong();
    private AlertDialog progressDialog;
    private ProgressBar taskProgress;
    private TextView progressStage,progressTime;
    private long progressStarted;
    private final Runnable progressClock=new Runnable(){@Override public void run(){
        if(progressDialog!=null&&progressDialog.isShowing()){
            progressTime.setText(host.getString(R.string.embedded_elapsed,(SystemClock.elapsedRealtime()-progressStarted)/1000));
            progressTime.postDelayed(this,1000);
        }
    }};
    private final String permissionAction;
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            if(UsbManager.ACTION_USB_DEVICE_DETACHED.equals(intent.getAction())){
                UsbDevice device=intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if(device!=null&&device.getDeviceName().equals(activeDevice)){stop();say("设备已拔出，若已开始烧录，请重新完整烧录。");}
            }else if(permissionAction.equals(intent.getAction())){
                UsbDevice device=currentDevice();say(device!=null&&usb.hasPermission(device)?"USB 已授权，请重新点击所需操作。":"USB 权限未通过或设备已断开。");
            }
            if(!busy.get())scan();
        }
    };
    EmbeddedPanel(Activity host,int textColor,Consumer<String> output,Consumer<Boolean> editorBusy,
            Consumer<Integer> jump,BooleanSupplier editorTask,Supplier<PackRegistry.Descriptor> enabledPack){
        this.host=host;this.textColor=textColor;this.output=output;this.editorBusy=editorBusy;this.jump=jump;this.editorTask=editorTask;
        this.enabledPack=enabledPack;
        boolean light=android.graphics.Color.red(textColor)+android.graphics.Color.green(textColor)+android.graphics.Color.blue(textColor)<384;
        uiContext=new ContextThemeWrapper(host,light?android.R.style.Theme_Material_Light_NoActionBar:android.R.style.Theme_Material_NoActionBar);
        usb=(UsbManager)host.getSystemService(Context.USB_SERVICE);permissionAction=host.getPackageName()+".USB_PERMISSION";
        IntentFilter filter=new IntentFilter(permissionAction);filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if(Build.VERSION.SDK_INT>=33)host.registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED);else registerLegacy(filter);
    }
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerLegacy(IntentFilter filter){host.registerReceiver(receiver,filter,host.getPackageName()+".USB_INTERNAL",null);}
    private int dp(int value){return (int)(value*host.getResources().getDisplayMetrics().density+.5f);}
    private TextView label(String value){TextView item=new TextView(host);item.setText(value);item.setTextColor(textColor);item.setTextSize(14);item.setPadding(0,dp(4),0,dp(4));return item;}
    private LinearLayout row(LinearLayout parent){LinearLayout line=new LinearLayout(host);line.setPadding(0,dp(4),0,dp(4));parent.addView(line);return line;}
    private Button button(LinearLayout row,String text,Runnable action){
        Button item=new Button(uiContext);item.setText(text);item.setMinHeight(dp(48));item.setOnClickListener(v->action.run());
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-2,1);params.setMargins(dp(4),0,dp(4),0);row.addView(item,params);return item;
    }
    View view(){
        if(view!=null){ViewParent parent=view.getParent();if(parent instanceof ViewGroup)((ViewGroup)parent).removeView(view);return view;}
        view=new LinearLayout(host);view.setOrientation(LinearLayout.VERTICAL);
        LinearLayout line=row(view);line.setTag("embedded.serial.sender");line.setGravity(Gravity.CENTER_VERTICAL);line.setPadding(dp(8),0,dp(8),0);
        line.addView(label("串口"));
        sendText=new EditText(uiContext);sendText.setSingleLine(true);sendText.setTextSize(14);sendText.setMinHeight(dp(48));sendText.setTextColor(textColor);
        sendText.setHint("发送内容");sendText.setContentDescription("串口发送内容，UTF-8，追加换行");
        sendText.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        line.addView(sendText,new LinearLayout.LayoutParams(0,-2,1));
        sendButton=new Button(uiContext);sendButton.setText("发送");sendButton.setTextSize(14);sendButton.setMinHeight(dp(48));sendButton.setMinimumWidth(0);sendButton.setMinWidth(0);
        line.addView(sendButton,new LinearLayout.LayoutParams(-2,-2));sendButton.setOnClickListener(v->send());
        sendText.setOnEditorActionListener((v,action,event)->{if(action==android.view.inputmethod.EditorInfo.IME_ACTION_SEND){send();return true;}return false;});
        serialScroll=new ScrollView(host);serialScroll.setTag("embedded.serial.scroll");serialScroll.setFillViewport(true);
        LinearLayout body=new LinearLayout(host);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(12),0,dp(12),dp(8));serialScroll.addView(body);
        view.addView(serialScroll,new LinearLayout.LayoutParams(-1,0,1));
        firmwareState=label("未选择固件，请编译当前草稿");body.addView(firmwareState);
        jumpButton=button(row(body),"跳到编译错误",()->{if(errorLine>0&&errorRevision==revision.get())jump.accept(errorLine);});jumpButton.setVisibility(View.GONE);
        serialOutput=label("");serialOutput.setTag("embedded.serial.output");serialOutput.setTypeface(android.graphics.Typeface.MONOSPACE);serialOutput.setTextIsSelectable(true);body.addView(serialOutput);
        serialScroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(r-l!=or-ol||b-t!=ob-ot)followOutput();});
        body.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(b-t!=ob-ot)followOutput();});
        render();scan();return view;
    }
    void showActions(View anchor){
        PopupMenu menu=new PopupMenu(uiContext,anchor);
        boolean idle=!busy.get()&&!editorTask.getAsBoolean();
        boolean hardware=idle&&pack!=null&&!pack.manifest.optBoolean("testOnly");
        menu.getMenu().add(0,1,0,"串口监视").setEnabled(hardware);
        menu.getMenu().add(0,2,1,"刷新设备").setEnabled(idle);
        menu.getMenu().add(0,3,2,"选择 USB 设备").setEnabled(idle);
        menu.getMenu().add(0,4,3,"识别芯片").setEnabled(hardware);
        menu.getMenu().add(0,5,4,"停止任务").setEnabled(busy.get());
        menu.getMenu().add(0,6,5,"设备信息与连接说明");
        menu.setOnMenuItemClickListener(item->{switch(item.getItemId()){
            case 1:monitor();break;
            case 2:scan();say("USB 设备数："+devices.size());break;
            case 3:chooseDevice();break;
            case 4:usbTask("识别",device->{try(SerialTransport current=open(device)){say(new EspRom(current,cancelled::get).identify());}});break;
            case 5:stop();break;
            case 6:showInfo();break;
            default:return false;
        }return true;});menu.show();
    }
    private void showInfo(){
        UsbDevice device=currentDevice();MergedFirmware image=selected;
        new AlertDialog.Builder(uiContext).setTitle("Arduino ESP32-S3")
            .setMessage("单文件 C++ · 4 MiB · PSRAM 关闭\n设备："+(device==null?"未连接":deviceName(device))+
                "\n"+(image==null?"未选择固件，请编译当前草稿":"固件 SHA-256 "+image.sha256)+
                "\n\n连接板上 Type-C 数据口。按住 BOOT，按 RESET，再释放 BOOT。烧录后手动 RESET。\n串口发送 UTF-8 文本并追加 LF，单条不超过 1024 字节。")
            .setPositiveButton("确定",null).show();
    }
    private String deviceName(UsbDevice device){return String.format(Locale.ROOT,"%04x:%04x %s · %s",device.getVendorId(),device.getProductId(),device.getDeviceName(),UsbCdcTransport.candidate(device)?"原生 CDC":"不支持的接口");}
    private void chooseDevice(){
        if(busy.get())return;scan();
        if(devices.isEmpty()){say(usb==null?"此设备没有 USB Host 服务":"未发现 USB 设备");return;}
        List<UsbDevice> choices=new ArrayList<>(devices);
        String[] names=new String[choices.size()];for(int i=0;i<names.length;i++)names[i]=deviceName(choices.get(i));
        new AlertDialog.Builder(uiContext).setTitle("选择 USB 设备").setSingleChoiceItems(names,selectedDevice,(dialog,which)->{
            if(!busy.get()){
                scan();String path=choices.get(which).getDeviceName();boolean found=false;
                for(int i=0;i<devices.size();i++)if(path.equals(devices.get(i).getDeviceName())){selectedDevice=i;found=true;break;}
                say(found?"已选择 "+names[which]:"所选设备已断开，请重新选择。");
            }dialog.dismiss();
        }).setNegativeButton("取消",null).show();
    }
    private void send(){
        String value=sendText.getText().toString();
        if(!"串口".equals(operation)||!busy.get()||outgoing!=null||value.getBytes(StandardCharsets.UTF_8).length>1024){say("请在监视时发送不超过 1024 字节的文本，并等待上一条完成。");return;}
        outgoing=value+"\n";
    }
    void configure(PackRegistry.Descriptor value){
        String old=pack==null?"":pack.packId()+pack.apkSha256;
        String next=value==null?"":value.packId()+value.apkSha256;
        if(!old.equals(next)){stop();pack=value;revision.incrementAndGet();selected=null;errorLine=0;}
        render();
    }
    void document(String key,String source){
        String sha;
        try{sha=SketchSource.sha256(source);}catch(IOException invalid){sha="";}
        if(!key.equals(document)||!sha.equals(sourceSha)){
            document=key;sourceSha=sha;revision.incrementAndGet();selected=null;errorLine=0;
        }
        render();
    }
    private void render(){host.runOnUiThread(()->{
        if(closed||firmwareState==null)return;
        firmwareState.setText(selected==null?"未选择固件，请编译当前草稿":"当前草稿固件 · SHA-256 "+selected.sha256.substring(0,12));
        sendButton.setEnabled(busy.get()&&"串口".equals(operation));
        jumpButton.setVisibility(errorLine>0&&errorRevision==revision.get()?View.VISIBLE:View.GONE);
    });}
    private void say(String message){output.accept(message);appendSerial(message+"\n");}
    private void appendSerial(String message){long epoch=outputEpoch.get();host.runOnUiThread(()->{
        if(closed||serialOutput==null||epoch!=outputEpoch.get())return;
        String value=serialBuffer+message;serialBuffer=value.length()>24000?value.substring(value.length()-24000):value;
        // Keep stream separators in the buffer; do not spend a short viewport on a final empty line.
        int end=serialBuffer.length();if(end>0&&serialBuffer.charAt(end-1)=='\n'){end--;if(end>0&&serialBuffer.charAt(end-1)=='\r')end--;}
        serialOutput.setText(serialBuffer.substring(0,end));
        followOutput();
    });}
    private void followOutput(){if(serialScroll!=null)serialScroll.post(()->{
        if(!closed&&serialScroll.getChildCount()>0)serialScroll.scrollTo(0,Math.max(0,serialScroll.getChildAt(0).getHeight()-serialScroll.getHeight()));
    });}
    void clearOutput(){outputEpoch.incrementAndGet();host.runOnUiThread(()->{if(!closed&&serialOutput!=null){serialBuffer="";serialOutput.setText("");serialScroll.scrollTo(0,0);}});}
    private boolean trusted(){
        PackRegistry.Descriptor enabled=enabledPack.get();
        if(enabled==null||pack==null||!enabled.apkSha256.equals(pack.apkSha256)){
            configure(enabled);say("语言包已禁用或发生变化，请重新验证。");return false;
        }
        return true;
    }
    private boolean enter(String kind){
        if(closed||!busy.compareAndSet(false,true))return false;
        operation=kind;cancelled=new AtomicBoolean();taskThread=Thread.currentThread();
        host.runOnUiThread(()->{if(!closed)editorBusy.accept(true);});
        if("编译".equals(kind)||"烧录".equals(kind))beginProgress(kind);
        render();return true;
    }
    private void leave(){port=null;outgoing=null;activeDevice=null;operation="";taskThread=null;busy.set(false);
        endProgress();
        host.runOnUiThread(()->{if(!closed){editorBusy.accept(false);render();scan();}});
    }
    private void dismissProgress(){
        if(progressTime!=null)progressTime.removeCallbacks(progressClock);
        if(progressDialog!=null){progressDialog.dismiss();progressDialog=null;}
    }
    private long beginProgress(String kind){
        long token=progressEpoch.incrementAndGet(),started=SystemClock.elapsedRealtime();
        host.runOnUiThread(()->{
            if(closed||host.isFinishing()||token!=progressEpoch.get())return;dismissProgress();progressStarted=started;
            LinearLayout body=new LinearLayout(uiContext);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(24),dp(8),dp(24),dp(8));
            progressStage=label("编译".equals(kind)?"连接 Arduino 编译服务……":"连接设备，准备烧录……");progressStage.setMaxLines(2);progressStage.setEllipsize(android.text.TextUtils.TruncateAt.END);body.addView(progressStage);
            taskProgress=new ProgressBar(uiContext,null,android.R.attr.progressBarStyleHorizontal);taskProgress.setMax(100);taskProgress.setIndeterminate(true);
            taskProgress.setContentDescription(kind+"进度");body.addView(taskProgress,new LinearLayout.LayoutParams(-1,dp(16)));
            progressTime=label("");progressTime.setTextSize(12);body.addView(progressTime);
            ScrollView scroll=new ScrollView(uiContext);scroll.addView(body);
            progressDialog=new AlertDialog.Builder(uiContext).setTitle(kind+"中").setView(scroll)
                .setNegativeButton("烧录".equals(kind)?"停止烧录":"停止编译",null).create();
            progressDialog.setCanceledOnTouchOutside(false);progressDialog.setOnCancelListener(dialog->stop());progressDialog.show();
            progressDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v->{
                stop();progressStage.setText("烧录".equals(kind)?R.string.embedded_stopping_flash:R.string.embedded_stopping_compile);
                taskProgress.setIndeterminate(true);progressDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
            });progressClock.run();
        });return token;
    }
    private void updateProgress(long token,String phase,int percent){host.runOnUiThread(()->{
        if(closed||token!=progressEpoch.get()||progressDialog==null||cancelled.get())return;
        boolean measured=percent>=0;taskProgress.setIndeterminate(!measured);
        if(measured)taskProgress.setProgress(Math.min(100,percent));
        progressStage.setText(measured?host.getString(R.string.embedded_percent,phase,Math.min(100,percent)):phase);
    });}
    private void endProgress(){long token=progressEpoch.incrementAndGet();host.runOnUiThread(()->{if(token==progressEpoch.get())dismissProgress();});}
    private void buildProgress(long token,String message){
        say(message);
        for(String prefix:new String[]{"校验本机编译组件","首次解压编译组件","编译 Arduino","链接 Arduino","生成 ESP32-S3","接收并校验固件"})
            if(message.startsWith(prefix)){updateProgress(token,message.split("\n",2)[0],-1);break;}
    }
    private void flashProgress(long token,String stage,int done,int total){
        int percent="写入固件".equals(stage)&&total>0?(int)Math.min(100,100L*done/total):-1;
        updateProgress(token,"校验 Flash MD5".equals(stage)?"写入完成，校验 Flash MD5……":stage,percent);
        if(done==0||done==total)say(stage);
    }
    JSONObject compile(PackRegistry.Descriptor target,String source) throws Exception {
        if(!enter("编译"))throw new IOException("设备任务正在运行，请先停止");
        long progressToken=progressEpoch.get();
        long token=revision.get();selected=null;errorLine=0;render();
        try{
            if(pack==null||!pack.apkSha256.equals(target.apkSha256)||!SketchSource.sha256(source).equals(sourceSha))throw new IOException("工作区或语言包已变化，请重试");
            say("正在通过 Arduino 语言包编译当前草稿……");
            MergedFirmware built=EmbeddedPackClient.build(host,target,source,cancelled::get,message->buildProgress(progressToken,message));
            if(cancelled.get()||Thread.currentThread().isInterrupted())throw new InterruptedException("编译已取消");
            boolean current=revision.get()==token&&pack!=null&&pack.apkSha256.equals(target.apkSha256);
            if(current){selected=built;builtRevision=token;render();}
            return new JSONObject().put("ok",true).put("stdout",current?"编译完成，新固件已选中。\nSHA-256 "+built.sha256:"编译完成，但源码已变化，请重新编译。");
        }catch(InterruptedException stopped){
            Thread.currentThread().interrupt();throw new InterruptedException("编译已取消");
        }catch(EmbeddedPackClient.BuildFailure failure){
            if(revision.get()==token){errorLine=failure.line;errorRevision=token;render();}
            return new JSONObject().put("ok",false).put("stdout",failure.getMessage()).put("line",failure.line).put("column",failure.column);
        }finally{leave();}
    }
    private void scan(){
        if(closed||busy.get())return;
        String previous=selectedDevice>=0&&selectedDevice<devices.size()?devices.get(selectedDevice).getDeviceName():null;
        devices.clear();if(usb!=null)devices.addAll(usb.getDeviceList().values());devices.sort(Comparator.comparing(UsbDevice::getDeviceName));
        selectedDevice=0;for(int i=0;i<devices.size();i++)if(devices.get(i).getDeviceName().equals(previous)){selectedDevice=i;break;}
    }
    private UsbDevice currentDevice(){if(usb==null||selectedDevice<0||selectedDevice>=devices.size())return null;return usb.getDeviceList().get(devices.get(selectedDevice).getDeviceName());}
    private interface DeviceJob{void run(UsbDevice device)throws Exception;}
    private void usbTask(String kind,DeviceJob job){
        if(!trusted())return;
        if(pack!=null&&pack.manifest.optBoolean("testOnly")){say("IPC 测试包不提供 USB 操作");return;}
        if(pack==null||busy.get()||editorTask.getAsBoolean()){say("请先停止其他任务，并启用嵌入式语言包。");return;}
        UsbDevice device=currentDevice();
        if(device==null||!UsbCdcTransport.candidate(device)){say("请连接 Espressif 原生 USB CDC 设备并刷新。");return;}
        if(!usb.hasPermission(device)){
            Intent callback=new Intent(permissionAction).setPackage(host.getPackageName());
            usb.requestPermission(device,PendingIntent.getBroadcast(host,0,callback,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));return;
        }
        if(!enter(kind))return;activeDevice=device.getDeviceName();
        worker.execute(()->{
            taskThread=Thread.currentThread();
            try{if(cancelled.get())throw new CancellationException();job.run(device);}
            catch(Exception failure){say(cancelled.get()?kind+"已停止"+("烧录".equals(kind)?"；请重新完整烧录":""):kind+"失败："+failure.getMessage());}
            finally{SerialTransport current=port;if(current!=null)try{current.close();}catch(IOException ignored){}leave();}
        });
    }
    private SerialTransport open(UsbDevice device)throws IOException{
        if(cancelled.get())throw new IOException("已取消");SerialTransport current=new UsbCdcTransport(usb,device);port=current;
        if(cancelled.get()){current.close();throw new IOException("已取消");}return current;
    }
    void flash(){
        if(!trusted())return;
        if(pack!=null&&pack.manifest.optBoolean("testOnly")){say("IPC 测试包不提供 USB 操作");return;}
        if(busy.get()||editorTask.getAsBoolean()){say("请先停止当前任务。");return;}
        MergedFirmware image=selected;long token=revision.get();UsbDevice device=currentDevice();
        if(image==null||builtRevision!=token){say("请先编译当前草稿，旧固件不能继续烧录。");return;}
        if(device==null){say("请先在设备面板连接并选择开发板。");return;}
        String name=device.getDeviceName();
        new AlertDialog.Builder(host).setTitle("烧录到 ESP32-S3")
            .setMessage("设备："+name+"\n覆盖地址 0 至 "+image.length()+"，包括现有分区数据。\nSHA-256 "+image.sha256+"\n中断后需重新完整烧录。")
            .setNegativeButton("取消",null).setPositiveButton("烧录",(d,w)->{
                UsbDevice now=currentDevice();if(selected!=image||revision.get()!=token||now==null||!now.getDeviceName().equals(name)){say("源码、固件或设备已变化，请重新确认。");return;}
                usbTask("烧录",target->{long progressToken=progressEpoch.get();try(SerialTransport current=open(target)){
                    new EspRom(current,cancelled::get).flash(image,(stage,done,total)->flashProgress(progressToken,stage,done,total));
                    say("烧录并校验通过。请按 RESET，再启动串口监视。");
                }});
            }).show();
    }
    private void monitor(){usbTask("串口",device->{
        try(SerialTransport current=open(device)){
            CharsetDecoder decoder=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE);
            ByteBuffer pending=ByteBuffer.allocate(8192);CharBuffer chars=CharBuffer.allocate(8192);byte[] bytes=new byte[4096];
            StringBuilder display=new StringBuilder();long last=0;
            try{while(!cancelled.get()){
                String send=outgoing;if(send!=null){current.write(send.getBytes(StandardCharsets.UTF_8),1000);outgoing=null;}
                int n=current.read(bytes,200);
                if(n>0){pending.put(bytes,0,n).flip();chars.clear();decoder.decode(pending,chars,false);pending.compact();chars.flip();display.append(chars);if(display.length()>24000)display.delete(0,display.length()-24000);}
                if(display.length()>0&&System.nanoTime()-last>100_000_000L){appendSerial(display.toString());display.setLength(0);last=System.nanoTime();}
            }}finally{if(display.length()>0)appendSerial(display.toString());}
            say("串口监视已停止。");
        }
    });}
    boolean stop(){
        if(!busy.get())return false;cancelled.set(true);SerialTransport current=port;if(current!=null)try{current.close();}catch(IOException ignored){}
        Thread thread=taskThread;if(thread!=null&&thread!=Thread.currentThread())thread.interrupt();return true;
    }
    boolean active(){return busy.get();}
    void close(){closed=true;stop();endProgress();worker.shutdownNow();host.unregisterReceiver(receiver);selected=null;}
}
