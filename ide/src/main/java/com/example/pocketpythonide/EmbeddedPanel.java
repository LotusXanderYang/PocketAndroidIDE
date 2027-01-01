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
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

/** Host-owned USB sessions and firmware selection. Compiler packs never receive USB handles. */
final class EmbeddedPanel {
    private final Activity host;
    private final Consumer<String> output;
    private final Consumer<Boolean> editorBusy;
    private final BiConsumer<String,Integer> jump;
    private final Runnable refreshDiagnostic;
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
    private volatile String importedName;
    private volatile long builtRevision;
    private volatile Callable<SketchProject> projectReader;
    private volatile String projectSha;
    private volatile String document="",sourceSha="",operation="",activeDevice;
    private volatile boolean closed;
    private volatile SerialTransport port;
    private final AtomicReference<byte[]> outgoing=new AtomicReference<>();
    private final SerialSettings serialSettings;
    private final SerialPlot plot=new SerialPlot();
    private final SerialLog serialLog=new SerialLog();
    private SerialPlotDialog plotDialog;
    final PlotExport plotExport;
    private final boolean light;
    private volatile SerialMonitor.Options serialOptions;
    private volatile Thread taskThread;
    private LinearLayout view;
    private ScrollView serialScroll;
    private TextView firmwareState,serialOutput,sendMode;
    private String serialBuffer="";
    private final SerialDisplayQueue displayQueue=new SerialDisplayQueue();
    private final Runnable flushSerial=()->displaySerial(displayQueue.take(true));
    private final AtomicLong outputEpoch=new AtomicLong();
    private int selectedDevice;
    private EditText sendText;
    private Button sendButton,jumpButton;
    private volatile int errorLine;
    private volatile String errorPath="",errorSourceSha="";
    private volatile long errorRevision;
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
    private final UsbFlow flow=new UsbFlow();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable checkUsb=this::continueUsb;
    private final Runnable watchMonitor=this::checkMonitor;
    private boolean monitorOpen,monitorLost;
    private final Consumer<String> status;
    private final UsbFlow.ResetNotice resetNotice=new UsbFlow.ResetNotice();
    private final Runnable watchReturn=this::checkBoardReturn;
    private PendingIntent permissionRequest;
    private boolean foreground=true;
    private long requestedRevision;
    private long uploadGeneration;
    private Runnable afterMonitor;
    private AlertDialog flashDialog;
    private String confirmationPath;
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            if(closed)return;
            if(UsbManager.ACTION_USB_DEVICE_DETACHED.equals(intent.getAction())){
                UsbDevice device=intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if(device!=null){
                    String path=device.getDeviceName();
                    resetNotice.detached(path);
                    if(path.equals(activeDevice)&&afterMonitor==null&&!cancelled.get()){
                        if("串口".equals(operation))monitorDisconnected();
                        else{
                            stop();say("烧录".equals(operation)?"烧录时设备断开，如已开始写入，请按原方式重试。":"USB 设备已断开。");
                        }
                    }
                    if(flow.waiting()){
                        flow.unplug(path);
                        if(!flow.waiting()){clearRequest();say(flow.message());}
                    }
                    if(flashDialog!=null && path.equals(confirmationPath)){
                        flashDialog.dismiss();say("设备已断开，请重新确认烧录。");
                    }
                }
            }else if(permissionAction.equals(intent.getAction())){
                if(!flow.answer(intent.getStringExtra("requestId")))return;
            }
            if(flow.waiting())continueUsb();
            else if(!busy.get()){scan();checkBoardReturn();}
        }
    };
    EmbeddedPanel(Activity host,int textColor,Consumer<String> output,Consumer<Boolean> editorBusy,
            BiConsumer<String,Integer> jump,Runnable refreshDiagnostic,BooleanSupplier editorTask,
            Supplier<PackRegistry.Descriptor> enabledPack,Consumer<String> status){
        this.status=status;
        this.host=host;this.textColor=textColor;this.output=output;this.editorBusy=editorBusy;this.jump=jump;this.editorTask=editorTask;
        this.enabledPack=enabledPack;
        this.refreshDiagnostic=refreshDiagnostic;
        light=android.graphics.Color.red(textColor)+android.graphics.Color.green(textColor)+android.graphics.Color.blue(textColor)<384;
        uiContext=new ContextThemeWrapper(host,light?android.R.style.Theme_Material_Light_NoActionBar:android.R.style.Theme_Material_NoActionBar);
        serialSettings=new SerialSettings(uiContext);
        plotExport=new PlotExport(host);
        serialOptions=serialSettings.read();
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
        sendMode=label("");sendMode.setMinWidth(dp(48));sendMode.setMinHeight(dp(48));
        sendMode.setGravity(Gravity.CENTER);sendMode.setOnClickListener(v->showCommands());
        sendMode.setContentDescription("常用命令");line.addView(sendMode);
        sendText=new EditText(uiContext);sendText.setSingleLine(true);sendText.setTextSize(14);sendText.setMinHeight(dp(48));sendText.setTextColor(textColor);
        updateSenderHint();
        sendText.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        line.addView(sendText,new LinearLayout.LayoutParams(0,-2,1));
        sendButton=new Button(uiContext);sendButton.setText("发送");sendButton.setTextSize(14);sendButton.setMinHeight(dp(48));sendButton.setMinimumWidth(0);sendButton.setMinWidth(0);
        line.addView(sendButton,new LinearLayout.LayoutParams(-2,-2));sendButton.setOnClickListener(v->send());
        sendText.setOnEditorActionListener((v,action,event)->{if(action==android.view.inputmethod.EditorInfo.IME_ACTION_SEND){send();return true;}return false;});
        serialScroll=new ScrollView(host);serialScroll.setTag("embedded.serial.scroll");serialScroll.setFillViewport(true);
        LinearLayout body=new LinearLayout(host);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(12),0,dp(12),dp(8));serialScroll.addView(body);
        view.addView(serialScroll,new LinearLayout.LayoutParams(-1,0,1));
        firmwareState=label(host.getString(R.string.firmware_empty));body.addView(firmwareState);
        jumpButton=button(row(body),"跳到编译错误",this::jumpToError);jumpButton.setVisibility(View.GONE);
        serialOutput=label("");serialOutput.setTag("embedded.serial.output");serialOutput.setTypeface(android.graphics.Typeface.MONOSPACE);serialOutput.setTextIsSelectable(true);body.addView(serialOutput);
        serialScroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(r-l!=or-ol||b-t!=ob-ot)followOutput();});
        body.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(b-t!=ob-ot)followOutput();});
        render();scan();return view;
    }
    void showActions(View anchor,Runnable buildAndUpload){
        PopupMenu menu=new PopupMenu(uiContext,anchor);
        boolean idle=!active()&&!editorTask.getAsBoolean();
        boolean hardware=idle&&pack!=null&&!pack.manifest.optBoolean("testOnly");
        menu.getMenu().add(0,1,0,"串口监视").setEnabled(hardware);
        menu.getMenu().add(0,2,1,"刷新设备").setEnabled(idle);
        menu.getMenu().add(0,3,2,"选择 USB 设备").setEnabled(idle);
        menu.getMenu().add(0,4,3,"识别芯片").setEnabled(hardware);
        menu.getMenu().add(0,10,3,"比对板上固件").setEnabled(hardware&&selected!=null&&builtRevision==revision.get());
        menu.getMenu().add(0,5,4,"停止任务").setEnabled(active());
        menu.getMenu().add(0,7,5,R.string.serial_settings).setEnabled(idle||"串口".equals(operation));
        menu.getMenu().add(0,8,6,"编译并烧录").setEnabled(idle||("串口".equals(operation)&&!cancelled.get()));
        menu.getMenu().add(0,9,7,R.string.plot_title).setEnabled(idle||"串口".equals(operation));
        menu.getMenu().add(0,11,7,"串口日志").setEnabled(idle||"串口".equals(operation));
        menu.getMenu().add(0,12,7,"常用命令").setEnabled(idle||"串口".equals(operation));
        menu.getMenu().add(0,6,8,"设备信息与连接说明");
        menu.setOnMenuItemClickListener(item->{switch(item.getItemId()){
            case 1:requestUsb(UsbFlow.Action.MONITOR);break;
            case 2:scan();say("USB 设备数："+devices.size());break;
            case 3:chooseDevice();break;
            case 4:requestUsb(UsbFlow.Action.IDENTIFY);break;
            case 10:requestUsb(UsbFlow.Action.COMPARE);break;
            case 5:stop();break;
            case 6:showInfo();break;
            case 7:showSerialSettings();break;
            case 8:buildAndUpload.run();break;
            case 9:showPlot();break;
            case 11:new SerialLogDialog(uiContext,serialLog,plotExport).show();break;
            case 12:showCommands();break;
            default:return false;
        }return true;});menu.show();
    }
    void showPlot(){
        if(closed||plotDialog!=null)return;
        plotDialog=new SerialPlotDialog(uiContext,light,plot,()->monitorOpen&&!cancelled.get(),plotExport);
        plotDialog.setOnDismissListener(dialog->{if(plotDialog==dialog)plotDialog=null;});
        plotDialog.show();
    }
    boolean hasFirmware(){return selected!=null&&builtRevision==revision.get();}
    String firmwareSummary(){
        MergedFirmware image=selected;
        return image==null?"未选择固件":firmwareOrigin()+"\n"+image.usage()+"\nSHA-256  "+image.sha256.substring(0,12)+"…";
    }
    boolean monitoring(){return monitorOpen&&!cancelled.get();}
    String serialSummary(){return serialOptions.baud+" · 8N1 · 接收 "+(serialOptions.receiveHex?"HEX":"UTF-8");}
    void showSerialSettings(){serialSettings.show(serialOptions,this::applySerialSettings);}
    String connectionStatus(){
        if(usb==null)return "USB Host 不可用";
        if(monitoring())return "串口监视中";
        UsbDevice device=currentDevice();
        if(device==null)return candidates().size()>1?"选择 USB 设备":"USB 未连接";
        if(!UsbCdcTransport.candidate(device))return "接口不支持";
        return usb.hasPermission(device)?"USB 已授权":"USB 待授权";
    }
    void showInfo(){
        UsbDevice device=currentDevice();MergedFirmware image=selected;
        new AlertDialog.Builder(uiContext).setTitle("Arduino ESP32-S3")
            .setMessage("Arduino C++ · 4 MiB · PSRAM 关闭\n设备："+(device==null?"未连接":deviceName(device))+
                "\n"+(image==null?host.getString(R.string.firmware_empty):firmwareOrigin()+"\nSHA-256 "+image.sha256)+
                "\n\n连接板上 Type-C 数据口。按住 BOOT，按 RESET，再释放 BOOT。在下载模式下可识别 Flash 容量，或比对板上固件与已选 BIN。完成后按 RESET 启动。\n长按“烧录”可编译当前源码并进入烧录确认。单击可直接烧录已选固件。\n通过“设备 → 串口设置”调整收发格式。")
            .setPositiveButton("确定",null).show();
    }
    private String deviceName(UsbDevice device){return String.format(Locale.ROOT,"%04x:%04x %s · %s",device.getVendorId(),device.getProductId(),device.getDeviceName(),UsbCdcTransport.candidate(device)?"原生 CDC":"不支持的接口");}
    void chooseDevice(){
        if(busy.get())return;scan();
        if(devices.isEmpty()){say(usb==null?"此设备没有 USB Host 服务":"未发现 USB 设备");return;}
        List<UsbDevice> choices=new ArrayList<>(devices);
        String[] names=new String[choices.size()];for(int i=0;i<names.length;i++)names[i]=deviceName(choices.get(i));
        new AlertDialog.Builder(uiContext).setTitle("选择 USB 设备").setSingleChoiceItems(names,selectedDevice,(dialog,which)->{
            if(!busy.get()){
                scan();String path=choices.get(which).getDeviceName();boolean found=false;
                for(int i=0;i<devices.size();i++)if(path.equals(devices.get(i).getDeviceName())){selectedDevice=i;found=true;break;}
                status.accept(connectionStatus());
                say(found?"已选择 "+names[which]:"所选设备已断开，请重新选择。");
            }dialog.dismiss();
        }).setNegativeButton("取消",null).show();
    }
    private void updateSenderHint(){
        SerialMonitor.Options options=serialOptions;
        String ending=host.getResources().getStringArray(R.array.serial_endings)[options.ending.ordinal()];
        String hint=options.sendHex?host.getString(R.string.serial_input_hex):host.getString(R.string.serial_input_text,ending);
        sendMode.setText(options.sendHex?R.string.serial_mode_hex:R.string.serial_mode_text);
        sendText.setHint(hint);
        sendText.setContentDescription("串口发送内容，"+hint);
    }
    private void applySerialSettings(SerialMonitor.Options next){
        SerialMonitor.Options previous=serialOptions;
        serialOptions=next;
        if(sendText!=null){sendText.setError(null);updateSenderHint();}
        if(next.follow&&!previous.follow)followOutput();
        if("串口".equals(operation)&&previous.baud!=next.baud)
            Toast.makeText(host,"波特率将在下次启动串口监视时生效",Toast.LENGTH_SHORT).show();
    }
    private void showCommands(){
        if(closed||sendText==null)return;
        new SerialCommands(uiContext,sendText.getText().toString(),serialOptions,item->{
            if(closed)return;
            applySerialSettings(serialSettings.selectCommand(item));
            sendText.setText(item.text);sendText.setSelection(sendText.length());
        }).show();
    }
    private void send(){
        if(!monitorOpen||!"串口".equals(operation)||!busy.get()||cancelled.get())return;
        try{
            byte[] bytes=serialOptions.encode(sendText.getText().toString());
            if(!outgoing.compareAndSet(null,bytes))sendText.setError("请等待上一条发送完成");
            else sendText.setError(null);
        }catch(IOException error){sendText.setError(error.getMessage());}
    }
    void configure(PackRegistry.Descriptor value){
        String old=pack==null?"":pack.packId()+pack.apkSha256;
        String next=value==null?"":value.packId()+value.apkSha256;
        if(!old.equals(next)){stop();clearResetNotice();pack=value;invalidateBuild();}
        render();
    }
    void document(String key,String source){
        String sha;
        try{sha=SketchSource.sha256(source);}catch(IOException invalid){sha="";}
        if(!key.equals(document)||!sha.equals(sourceSha)){
            document=key;sourceSha=sha;invalidateBuild();
        }
    }
    synchronized void invalidateBuild(){
        revision.incrementAndGet();selected=null;importedName=null;projectReader=null;projectSha=null;clearDiagnostic();
    }
    String firmwareOrigin(){
        if(importedName!=null)return "导入固件 · "+importedName;
        return projectReader==null?"当前草稿固件":"当前工程固件";
    }
    boolean imported(){return selected!=null && importedName!=null;}

    // Selection is a separate action from flashing. Discard the prior selection
    // before reading a replacement, even if validation fails or preview is dismissed.
    long beginImport(){
        if(closed||active()||editorTask.getAsBoolean()||!trusted())return -1;
        invalidateBuild();
        return revision.get();
    }
    boolean selectImport(long token,String name,MergedFirmware image){
        if(closed||active()||editorTask.getAsBoolean()||!trusted()||revision.get()!=token)return false;
        builtRevision=revision.incrementAndGet();
        importedName=name;
        selected=image;
        render();
        say("已选择"+firmwareOrigin()+"\nSHA-256 "+image.sha256+"\n点击工具栏“烧录”并确认后才会写入开发板。");
        return true;
    }
    void dismissImport(){
        if(imported()&&!active()){
            invalidateBuild();
            say("已取消选择导入固件。");
        }
    }
    void clearDiagnostic(){errorLine=0;errorPath="";errorSourceSha="";render();}
    String diagnosticLabel(){
        if(errorLine<1||errorRevision!=revision.get())return null;
        return "跳到编译错误 · "+(errorPath.isEmpty()?"当前文件":errorPath)+" · 第 "+errorLine+" 行";
    }
    void jumpToError(){
        if(diagnosticLabel()==null)return;
        String path=errorPath,expected=errorSourceSha;
        int line=errorLine;
        jump.accept(path,line);
        // Loading another tab invalidates the old document and its firmware.
        // Keep the manual jump only for the exact source the compiler saw.
        if(!path.isEmpty() && document.endsWith("/"+path) && expected.equals(sourceSha)){
            errorPath=path;errorLine=line;errorSourceSha=expected;errorRevision=revision.get();render();
        }
    }
    private void render(){host.runOnUiThread(()->{
        if(closed||firmwareState==null)return;
        MergedFirmware image=selected;
        firmwareState.setText(image==null?host.getString(R.string.firmware_empty):firmwareOrigin()+" · SHA-256 "+image.sha256.substring(0,12));
        renderSender();
        jumpButton.setVisibility(errorLine>0&&errorRevision==revision.get()?View.VISIBLE:View.GONE);
        refreshDiagnostic.run();
    });}
    private void renderSender(){
        if(closed||sendButton==null)return;
        sendButton.setEnabled(monitorOpen&&!cancelled.get());
    }
    private void say(String message){output.accept(message);appendSerial(message+"\n");}
    private void appendSerial(String message){appendSerial(outputEpoch.get(),message);}
    private void appendSerial(long epoch,String message){
        if(closed||epoch!=outputEpoch.get())return;
        if(Looper.myLooper()==Looper.getMainLooper()){
            displaySerial(displayQueue.take(false)+message);
        }else if(displayQueue.offer(epoch,message))main.post(flushSerial);
    }
    private void displaySerial(String message){
        if(closed||serialOutput==null||message.isEmpty())return;
        serialBuffer=SerialDisplayQueue.append(serialBuffer,message);
        // Keep stream separators in the buffer; do not spend a short viewport on a final empty line.
        int end=serialBuffer.length();if(end>0&&serialBuffer.charAt(end-1)=='\n'){end--;if(end>0&&serialBuffer.charAt(end-1)=='\r')end--;}
        serialOutput.setText(serialBuffer.substring(0,end));
        followOutput();
    }
    private void followOutput(){if(serialScroll!=null)serialScroll.post(()->{
        if(!closed&&serialOptions.follow&&serialScroll.getChildCount()>0)serialScroll.scrollTo(0,Math.max(0,serialScroll.getChildAt(0).getHeight()-serialScroll.getHeight()));
    });}
    void clearOutput(){
        long epoch=outputEpoch.incrementAndGet();displayQueue.reset(epoch);serialLog.reset(epoch);plot.reset(epoch);
        host.runOnUiThread(()->{if(!closed&&serialOutput!=null){serialBuffer="";serialOutput.setText("");serialScroll.scrollTo(0,0);}});
    }
    private boolean trusted(){
        PackRegistry.Descriptor enabled=enabledPack.get();
        if(enabled==null||pack==null||!enabled.apkSha256.equals(pack.apkSha256)){
            configure(enabled);say("语言包已禁用或发生变化，请重新验证。");return false;
        }
        return true;
    }
    private synchronized boolean enter(String kind){
        if(closed||flow.waiting()||!busy.compareAndSet(false,true))return false;
        outgoing.set(null);operation=kind;cancelled=new AtomicBoolean();taskThread=Thread.currentThread();
        host.runOnUiThread(()->{if(!closed)editorBusy.accept(true);});
        if("编译".equals(kind)||"烧录".equals(kind)||"比对".equals(kind))beginProgress(kind);
        render();return true;
    }
    private synchronized void leave(){port=null;outgoing.set(null);activeDevice=null;operation="";taskThread=null;busy.set(false);
        endProgress();
        host.runOnUiThread(()->{if(!closed&&!busy.get()){editorBusy.accept(false);render();scan();}});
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
            progressStage=label("编译".equals(kind)?"连接 Arduino 编译服务……":"比对".equals(kind)?"连接设备，仅读取 Flash……":"连接设备，准备烧录……");progressStage.setMaxLines(2);progressStage.setEllipsize(android.text.TextUtils.TruncateAt.END);body.addView(progressStage);
            taskProgress=new ProgressBar(uiContext,null,android.R.attr.progressBarStyleHorizontal);taskProgress.setMax(100);taskProgress.setIndeterminate(true);
            taskProgress.setContentDescription(kind+"进度");body.addView(taskProgress,new LinearLayout.LayoutParams(-1,dp(16)));
            progressTime=label("");progressTime.setTextSize(12);body.addView(progressTime);
            ScrollView scroll=new ScrollView(uiContext);scroll.addView(body);
            progressDialog=new AlertDialog.Builder(uiContext).setTitle(kind+"中").setView(scroll)
                .setNegativeButton("停止"+kind,null).create();
            progressDialog.setCanceledOnTouchOutside(false);progressDialog.setOnCancelListener(dialog->stop());progressDialog.show();
            progressDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v->{
                stop();progressStage.setText("烧录".equals(kind)?R.string.embedded_stopping_flash:"比对".equals(kind)?R.string.embedded_stopping_compare:R.string.embedded_stopping_compile);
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
        if(closed||token!=progressEpoch.get()||cancelled.get())return;
        say(message);
        for(String prefix:new String[]{"正在唤醒 Arduino","重新连接 Arduino","校验本机编译组件","首次解压编译组件","检查依赖","复用目标文件","编译 Arduino","链接 Arduino","生成 ESP32-S3","接收并校验固件"})
            if(message.startsWith(prefix)){updateProgress(token,message.split("\n",2)[0],-1);break;}
    }
    private void flashProgress(long token,String stage,int done,int total){
        int percent="写入固件".equals(stage)&&total>0?(int)Math.min(100,100L*done/total):-1;
        updateProgress(token,"校验 Flash MD5".equals(stage)?"写入完成，校验 Flash MD5……":stage,percent);
        if(done==0||done==total)say(stage);
    }
    JSONObject compile(PackRegistry.Descriptor target,String source,Callable<SketchProject> reader,
            String entry,String key) throws Exception {
        if(!enter("编译"))throw new IOException("设备任务正在运行，请先停止");
        long progressToken=progressEpoch.get();
        invalidateBuild();
        long token=revision.get();
        SketchProject project=null;
        try{
            if(pack==null||!pack.apkSha256.equals(target.apkSha256)||!SketchSource.sha256(source).equals(sourceSha)
                    ||!key.equals(document))throw new IOException("工作区或语言包已变化，请重试");
            if(reader!=null){
                updateProgress(progressToken,"读取工程文件……",-1);
                project=reader.call();
                if(!SketchSource.normalize(source).equals(project.files.get(entry)))
                    throw new IOException("当前文件已变化或不在工程内，请重新打开");
                say("Arduino 工程 · "+project.units.size()+" 个编译单元 · "+project.files.size()+" 个文件");
                if(!project.inoTabs.isEmpty())say("草图合并顺序 · "+String.join(" → ",project.inoTabs));
                say("参与编译的源文件\n"+String.join("\n",project.units));
            }else say("正在通过 Arduino 语言包编译当前草稿……");
            java.util.concurrent.atomic.AtomicReference<String> summary=new java.util.concurrent.atomic.AtomicReference<>("");
            MergedFirmware built=EmbeddedPackClient.build(host,target,source,project,cancelled::get,message->{
                if(message.startsWith("增量编译 · "))summary.set(message+"\n");
                buildProgress(progressToken,message);
            });
            if(reader!=null)verifyProject(reader,project.sha256);
            boolean current;
            synchronized(this){
                if(closed||cancelled.get()||Thread.currentThread().isInterrupted())throw new InterruptedException("编译已取消");
                current=revision.get()==token&&pack!=null&&pack.apkSha256.equals(target.apkSha256);
                if(current){projectReader=reader;projectSha=project==null?null:project.sha256;selected=built;builtRevision=token;}
            }
            if(current)render();
            return new JSONObject().put("ok",true).put("hostBuildRevision",current?token:-1)
                    .put("stdout",current?summary.get()+"编译完成，新固件已选中。\n"+built.usage()+"\nSHA-256 "+built.sha256:"编译完成，但源码已变化，请重新编译。");
        }catch(InterruptedException stopped){
            Thread.currentThread().interrupt();throw new InterruptedException("编译已取消");
        }catch(EmbeddedPackClient.BuildFailure failure){
            if(revision.get()==token){
                String failed=project==null?source:project.files.get(failure.path);
                errorSourceSha=failed==null?"":SketchSource.sha256(failed);
                errorPath=failure.path;errorLine=failure.line;errorRevision=token;render();
            }
            String location=failure.path.isEmpty()?"":failure.path+":"+failure.line+":"+failure.column+"\n";
            return new JSONObject().put("ok",false).put("stdout",location+explainLinkFailure(project,failure.getMessage()))
                    .put("path",failure.path).put("line",failure.line).put("column",failure.column);
        }finally{leave();}
    }
    static String explainLinkFailure(SketchProject project,String log){
        if(project==null||log==null)return log;
        java.util.regex.Matcher header=java.util.regex.Pattern.compile(
                "fatal error: ([^:\\r\\n]{1,160}\\.h(?:pp)?): No such file or directory").matcher(log);
        if(header.find())return "找不到头文件 "+header.group(1)+"。请先核对文件名和大小写，再打开“文件 → 工程库 → 检查工程依赖”。"
                +"若库有多级依赖，可使用“离线补齐依赖”。\n\n"+log;
        if(!log.contains("undefined reference"))return log;
        java.util.regex.Matcher missing=java.util.regex.Pattern.compile(
                "undefined reference to [`'\u2018]((?:setup|loop)\\(\\))['\u2019]").matcher(log);
        Set<String> names=new LinkedHashSet<>();
        while(missing.find())names.add(missing.group(1));
        if(names.isEmpty())return log;
        return "链接时找不到 "+String.join(" 和 ",names)+" 的定义。\n"
                +"参与编译的源文件\n"+String.join("\n",project.units)+"\n"
                +"请确认主程序已包含在当前工程中。若打开了独立库，请通过“文件 → 打开 IDE 工程副本”切回主工程，再用“文件 → 工程库”安装库。\n\n"+log;
    }
    static void verifyProject(Callable<SketchProject> reader,String sha) throws Exception {
        if(!reader.call().sha256.equals(sha))throw new IOException("工程文件已变化，请重新编译");
    }
    private void scan(){
        if(closed||busy.get())return;
        String previous=selectedDevice>=0&&selectedDevice<devices.size()?devices.get(selectedDevice).getDeviceName():null;
        devices.clear();if(usb!=null)devices.addAll(usb.getDeviceList().values());devices.sort(Comparator.comparing(UsbDevice::getDeviceName));
        selectedDevice=-1;
        int candidates=0;
        for(int i=0;i<devices.size();i++){
            UsbDevice device=devices.get(i);
            if(device.getDeviceName().equals(previous)){selectedDevice=i;candidates=1;break;}
            if(UsbCdcTransport.candidate(device)){selectedDevice=i;candidates++;}
        }
        if(candidates!=1)selectedDevice=-1;
        status.accept(connectionStatus());
    }
    private UsbDevice currentDevice(){if(usb==null||selectedDevice<0||selectedDevice>=devices.size())return null;return usb.getDeviceList().get(devices.get(selectedDevice).getDeviceName());}
    private UsbFlow.Device snapshot(UsbDevice device){
        if(device==null||!UsbCdcTransport.candidate(device))return null;
        boolean granted=usb.hasPermission(device);
        String serial=null;
        if(granted)try{serial=device.getSerialNumber();}catch(SecurityException ignored){}
        return new UsbFlow.Device(device.getDeviceName(),device.getVendorId(),device.getProductId(),granted,serial);
    }
    private List<UsbFlow.Device> candidates(){
        List<UsbFlow.Device> result=new ArrayList<>();
        for(UsbDevice device:devices){
            UsbFlow.Device info=snapshot(device);
            if(info!=null)result.add(info);
        }
        return result;
    }
    void foreground(boolean visible){
        foreground=visible;
        if(visible&&flow.waiting())continueUsb();
        else if(visible)scan();
        checkBoardReturn();
    }
    private void clearRequest(){
        main.removeCallbacks(checkUsb);
        if(permissionRequest!=null){permissionRequest.cancel();permissionRequest=null;}
        renderSender();
    }
    PendingIntent permissionCallback(String id){
        // The immutable callback only correlates the request. Recheck permission with UsbManager.
        Intent callback=new Intent(permissionAction).setPackage(host.getPackageName()).putExtra("requestId",id);
        return PendingIntent.getBroadcast(host,id.hashCode(),callback,PendingIntent.FLAG_ONE_SHOT|PendingIntent.FLAG_IMMUTABLE);
    }
    private boolean available(){
        if(closed||!trusted())return false;
        if(pack!=null&&pack.manifest.optBoolean("testOnly")){say("IPC 测试包不提供 USB 操作");return false;}
        if(pack==null||active()||editorTask.getAsBoolean()){say("请先停止其他任务，并启用嵌入式语言包。");return false;}
        return true;
    }
    private void requestUsb(UsbFlow.Action action){
        if(!available())return;
        if((action==UsbFlow.Action.CONFIRM_FLASH||action==UsbFlow.Action.COMPARE) && (selected==null||builtRevision!=revision.get())){
            say("请先编译当前草稿或导入固件 BIN。");return;
        }
        scan();
        UsbFlow.Device target=snapshot(currentDevice());
        if(target==null){
            say(candidates().size()>1?"请先通过“设备 → 选择 USB 设备”指定开发板。":"请连接并选择 Espressif 原生 USB CDC 设备。");
            return;
        }
        requestedRevision=revision.get();
        clearResetNotice();
        flow.begin(action,target,SystemClock.elapsedRealtime());
        continueUsb();
    }
    private void continueUsb(){
        main.removeCallbacks(checkUsb);
        if(closed||!flow.waiting())return;
        if(requestedRevision!=revision.get()){
            flow.cancel("工程或固件已变化，请重新操作。");clearRequest();say(flow.message());return;
        }
        scan();
        UsbFlow.Action next=flow.poll(candidates(),SystemClock.elapsedRealtime(),foreground);
        if(next==UsbFlow.Action.REQUEST){
            UsbDevice target=usb.getDeviceList().get(flow.target().path);
            if(!flow.target().samePort(snapshot(target)))next=flow.cancel("USB 设备已断开或接口已变化。");
            else try{
                permissionRequest=permissionCallback(flow.token());
                say("等待 USB 授权。授权后会继续当前操作，烧录前仍需确认。");
                usb.requestPermission(target,permissionRequest);
            }catch(RuntimeException error){next=flow.cancel("无法请求 USB 授权："+error.getMessage());}
        }
        if(flow.waiting()){
            main.postDelayed(checkUsb,flow.target()==null?500:1000);
            return;
        }
        clearRequest();
        if(next==UsbFlow.Action.STOP){say(flow.message());return;}
        if(!available())return;
        for(int i=0;i<devices.size();i++)if(devices.get(i).getDeviceName().equals(flow.target().path)){selectedDevice=i;break;}
        UsbDevice device=currentDevice();
        if(!authorized(flow.target(),device)){say("设备或授权已变化，请重新操作。");return;}
        switch(next){
            case IDENTIFY:
                usbTask("识别",device,target->{try(SerialTransport current=open(target)){
                    EspRom.DeviceInfo info=new EspRom(current,cancelled::get).inspect();
                    say(info.summary()+"\n"+info.compatibility(4*1024*1024));
                }},null);
                break;
            case COMPARE:compareFirmware(device);break;
            case MONITOR: monitor(device);break;
            case CONFIRM_FLASH: confirmFlash(flow.target());break;
            default: throw new IllegalStateException();
        }
    }
    private boolean authorized(UsbFlow.Device expected,UsbDevice device){
        return expected.stillConnected(snapshot(device));
    }
    private interface DeviceJob{void run(UsbDevice device)throws Exception;}
    private void usbTask(String kind,UsbDevice device,DeviceJob job,UsbFlow.Device reconnect){
        if(!enter(kind))return;clearResetNotice();activeDevice=device.getDeviceName();
        worker.execute(()->{
            taskThread=Thread.currentThread();
            boolean completed=false;
            try{if(cancelled.get())throw new CancellationException();job.run(device);completed=true;}
            catch(Exception failure){
                if(!cancelled.get())say(kind+"失败："+failure.getMessage());
                else if(!"串口".equals(kind))say(kind+"已停止"+("烧录".equals(kind)?"，如已开始擦除或写入，请按原方式重试":""));
            }
            finally{
                SerialTransport current=port;if(current!=null)try{current.close();}catch(IOException ignored){}
                boolean verified=completed&&"烧录".equals(kind);
                host.runOnUiThread(()->finishUsb(kind,verified,reconnect));
            }
        });
    }
    private void finishUsb(String kind,boolean verified,UsbFlow.Device reconnect){
        boolean resume=reconnect!=null&&!cancelled.get()&&foreground&&requestedRevision==revision.get();
        boolean serial="串口".equals(kind);
        // A write can fail before Android sends the detach broadcast.
        boolean lost=serial&&(monitorLost||(monitorOpen&&!cancelled.get()&&deviceMissing()));
        if(lost)resetNotice.detached(activeDevice);
        monitorLost=false;monitorOpen=false;
        main.removeCallbacks(watchMonitor);
        leave();
        Runnable next=afterMonitor;
        afterMonitor=null;
        if(closed)return;
        if(serial){
            if(next!=null&&foreground){next.run();return;}
            if(lost)say("\n串口已断开，监视已停止。接回开发板后请短按 RESET，再手动打开串口监视。");
            else if(cancelled.get())say("\n串口监视已停止。");
            checkBoardReturn();
            return;
        }
        if(!verified)return;
        if(resume){
            flow.afterFlash(reconnect,SystemClock.elapsedRealtime());
            say("固件校验通过。请在 45 秒内按 RESET。等待原开发板重新连接，可用“停止任务”取消。");
            continueUsb();
        }else say("固件校验通过。请按 RESET，再启动串口监视。");
    }
    private SerialTransport open(UsbDevice device)throws IOException{
        return open(device,SerialMonitor.DEFAULT_BAUD);
    }
    private SerialTransport open(UsbDevice device,int baud)throws IOException{
        if(cancelled.get())throw new IOException("已取消");
        SerialTransport current=new UsbCdcTransport(usb,device,baud);port=current;
        if(cancelled.get()){current.close();throw new IOException("已取消");}return current;
    }
    java.util.concurrent.Callable<MergedFirmware> exportImage(){
        MergedFirmware image=selected;
        long token=revision.get();
        if(image==null||builtRevision!=token||active()||!trusted())return null;
        Callable<SketchProject> reader=projectReader;
        String sha=projectSha;
        return ()->{
            if(reader!=null)verifyProject(reader,sha);
            if(selected!=image||revision.get()!=token||active())throw new IOException("固件已变化，请重新编译");
            return image;
        };
    }
    long uploadGeneration(){return uploadGeneration;}
    void prepareUpload(Consumer<UsbFlow.Device> build){
        if(closed||!foreground||!trusted())return;
        if(editorTask.getAsBoolean()||flow.waiting()||flashDialog!=null||
                (busy.get()&&(!"串口".equals(operation)||cancelled.get()))){
            say("请先停止当前任务。");return;
        }
        if(!busy.get()){
            build.accept(null);
            return;
        }
        // Close the monitor before saving or compiling. A second Stop cancels the handoff.
        UsbFlow.Device monitored=flow.target();
        long before=revision.get();
        stop();
        afterMonitor=()->{
            if(before==revision.get()&&trusted())build.accept(monitored);
            else say("工程已变化，请重新编译并烧录。");
        };
    }
    void flashBuild(long token,UsbFlow.Device monitored){
        if(!foreground||closed)return;
        if(token<0||token!=revision.get()||token!=builtRevision||selected==null||imported()){
            say("本次编译的固件已失效，请重新编译并烧录。");return;
        }
        if(!available())return;
        scan();
        UsbFlow.Device ready=snapshot(currentDevice());
        requestedRevision=token;
        long now=SystemClock.elapsedRealtime();
        if(monitored==null&&ready!=null)flow.begin(UsbFlow.Action.CONFIRM_FLASH,ready,now);
        else flow.awaitDownload(monitored,now);
        continueUsb();
        if(flow.waiting()&&flow.target()==null){
            String instruction="固件已就绪。请在 90 秒内连接开发板，按住 BOOT，按一下 RESET，再释放 BOOT。可用“停止任务”取消等待。";
            say(instruction);
            Toast.makeText(host,instruction,Toast.LENGTH_LONG).show();
        }
    }
    void flash(){requestUsb(UsbFlow.Action.CONFIRM_FLASH);}
    AlertDialog flashPrompt(String details,int fullSize,int updateSize,boolean canReconnect,BiConsumer<Boolean,Boolean> confirm){
        LinearLayout body=new LinearLayout(uiContext);
        body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(20),dp(10),dp(20),dp(6));
        TextView notice=new TextView(uiContext);notice.setText(details);notice.setTextSize(15);
        body.addView(notice);
        CheckBox appOnly=new CheckBox(uiContext);appOnly.setText(R.string.usb_app_only);
        appOnly.setVisibility(updateSize>0?View.VISIBLE:View.GONE);body.addView(appOnly);
        TextView scope=new TextView(uiContext);scope.setTextSize(14);
        scope.setText(host.getString(R.string.usb_full_scope,fullSize));body.addView(scope);
        CheckBox reconnect=new CheckBox(uiContext);reconnect.setEnabled(canReconnect);
        reconnect.setText(canReconnect?R.string.usb_after_reset:R.string.usb_manual_reset);
        body.addView(reconnect);
        ScrollView scroll=new ScrollView(uiContext);scroll.addView(body);
        AlertDialog prompt=new AlertDialog.Builder(uiContext).setTitle("烧录到 ESP32-S3").setView(scroll)
                .setNegativeButton("取消",null).setPositiveButton(R.string.usb_full_button,(d,w)->
                    confirm.accept(canReconnect&&reconnect.isChecked(),updateSize>0&&appOnly.isChecked())).create();
        appOnly.setOnCheckedChangeListener((v,checked)->{
            scope.setText(checked?host.getString(R.string.usb_app_scope,updateSize):host.getString(R.string.usb_full_scope,fullSize));
            prompt.getButton(AlertDialog.BUTTON_POSITIVE).setText(checked?R.string.usb_app_button:R.string.usb_full_button);
        });
        return prompt;
    }
    private void verifySelection(MergedFirmware image,long token,Callable<SketchProject> reader,String sha,long progressToken)throws Exception{
        if(reader!=null){
            updateProgress(progressToken,"核对工程文件……",-1);
            try{verifyProject(reader,sha);}
            catch(Exception changed){if(revision.get()==token)invalidateBuild();throw changed;}
        }
        if(selected!=image||revision.get()!=token)throw new IOException("工程或固件已变化，请重新编译");
    }
    private void compareFirmware(UsbDevice device){
        MergedFirmware image=selected;long token=revision.get();
        Callable<SketchProject> reader=projectReader;
        String sha=projectSha,origin=firmwareOrigin();
        if(image==null||builtRevision!=token){say("请重新编译或导入固件 BIN。");return;}
        usbTask("比对",device,target->{
            long progressToken=progressEpoch.get();
            verifySelection(image,token,reader,sha,progressToken);
            try(SerialTransport current=open(target)){
                EspRom.Comparison report=new EspRom(current,cancelled::get).compare(image,
                        (stage,done,total)->flashProgress(progressToken,stage,done,total));
                if(selected!=image||revision.get()!=token)throw new IOException("固件已变化，请重新比对");
                say("比对完成 · "+origin+" · "+image.sha256.substring(0,12)+"\n"+report.summary()+"\n未写入 Flash。按 RESET 启动。");
            }
        },null);
    }
    private void confirmFlash(UsbFlow.Device board){
        MergedFirmware image=selected;long token=revision.get();
        Callable<SketchProject> reader=projectReader;
        String sha=projectSha;
        if(image==null||builtRevision!=token){say("请先编译当前草稿或导入固件 BIN。");return;}
        String details=firmwareOrigin()+"\n"+image.usage()+"\n设备："+board.path+"\n请确认已进入下载模式。\nSHA-256 "+image.sha256;
        confirmationPath=board.path;
        flashDialog=flashPrompt(details,image.length(),image.partition==null?0:image.appWriteBytes(),
                !board.serial.isEmpty()&&candidates().size()==1,(follow,appOnly)->{
                if(!foreground||!available())return;
                UsbDevice now=currentDevice();
                if(selected!=image||revision.get()!=token||!authorized(board,now)){say("源码、固件或设备已变化，请重新确认。");return;}
                usbTask("烧录",now,target->{long progressToken=progressEpoch.get();
                    verifySelection(image,token,reader,sha,progressToken);
                    try(SerialTransport current=open(target)){
                        EspRom rom=new EspRom(current,cancelled::get);
                        EspRom.Progress progress=(stage,done,total)->flashProgress(progressToken,stage,done,total);
                        if(appOnly)rom.updateApplication(image,progress);
                        else rom.flash(image,progress);
                    }
                },follow?board:null);
            });
        flashDialog.setOnDismissListener(dialog->{if(flashDialog==dialog)flashDialog=null;});
        flashDialog.show();
    }
    private boolean deviceMissing(){
        if(usb==null||activeDevice==null)return true;
        UsbDevice device=usb.getDeviceList().get(activeDevice);
        UsbFlow.Device expected=flow.target();
        // A fast replug can reuse the USB path and IDs, but lose its grant or change boards.
        return expected==null||!authorized(expected,device);
    }
    private void scheduleMonitorCheck(){
        main.removeCallbacks(watchMonitor);
        if(monitorOpen&&!cancelled.get())main.postDelayed(watchMonitor,1500);
    }
    private void checkMonitor(){
        // USB bulk reads can report the same result for a timeout and a lost connection.
        if(closed||!monitorOpen||cancelled.get())return;
        if(deviceMissing())monitorDisconnected();
        else scheduleMonitorCheck();
    }
    private void clearResetNotice(){
        main.removeCallbacks(watchReturn);
        resetNotice.clear();
    }
    // Some phones only deliver the detach broadcast. Observe presence, never claim or authorize USB.
    private void checkBoardReturn(){
        main.removeCallbacks(watchReturn);
        if(closed||!foreground||usb==null||!resetNotice.pending()||active())return;
        for(UsbDevice board:usb.getDeviceList().values()){
            if(UsbCdcTransport.candidate(board)){showResetNotice();return;}
        }
        main.postDelayed(watchReturn,1500);
    }
    private void showResetNotice(){
        if(closed||active()||!foreground||!resetNotice.consume(true))return;
        main.removeCallbacks(watchReturn);
        String message=host.getString(R.string.serial_reset_notice);
        say("\n"+message);
        Toast.makeText(uiContext,message,Toast.LENGTH_LONG).show();
    }
    private void monitorDisconnected(){
        if(cancelled.get()||!"串口".equals(operation))return;
        monitorLost=true;
        interruptTask();
        renderSender();
    }
    private void monitorReady(int baud){
        if(closed||cancelled.get()||!"串口".equals(operation))return;
        resetNotice.watching(activeDevice);
        monitorOpen=true;renderSender();scheduleMonitorCheck();
        status.accept("监视中 · "+baud);
    }
    private void monitor(UsbDevice board){
        usbTask("串口",board,device->{
            int baud=serialOptions.baud;
            try(SerialTransport current=open(device,baud)){
                plot.clear();
                host.runOnUiThread(()->monitorReady(baud));
                say("串口监视 · USB CDC · "+baud+" · 8N1");
                SerialMonitor.run(current,cancelled::get,()->serialOptions,()->outgoing.getAndSet(null),
                        outputEpoch::get,this::appendSerial,plot,serialLog);
            }
        },null);
    }
    boolean stop(){
        uploadGeneration++;
        afterMonitor=null;
        monitorLost=false;
        main.removeCallbacks(watchMonitor);
        if(flashDialog!=null)flashDialog.dismiss();
        if(flow.waiting()){
            flow.cancel("已停止等待 USB 设备。");clearRequest();if(!closed)say(flow.message());return true;
        }
        return interruptTask();
    }
    private synchronized boolean interruptTask(){
        if(!busy.get())return false;cancelled.set(true);SerialTransport current=port;if(current!=null)try{current.close();}catch(IOException ignored){}
        Thread thread=taskThread;if(thread!=null&&thread!=Thread.currentThread())thread.interrupt();return true;
    }
    boolean active(){return busy.get()||flow.waiting();}
    void close(){closed=true;main.removeCallbacks(flushSerial);clearResetNotice();if(plotDialog!=null)plotDialog.dismiss();stop();endProgress();worker.shutdownNow();host.unregisterReceiver(receiver);selected=null;}
}
