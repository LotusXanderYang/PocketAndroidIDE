package com.example.pocketpythonide;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import org.pocketide.esp32.*;
import org.pocketide.pack.embedded.v1.EmbeddedContract;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Exercises real Binder/PFD transport and host UI; fixture cannot compile or access USB. */
public final class EmbeddedSmoke extends Instrumentation {
    private int checks;
    private IdeActivity activity;
    private boolean layoutOnly,plotTest,libraryTest,catalogTest,indexUnit,symbolTest,copyTest,serialTest,boardTest;
    private String theme;
    private void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private interface Checked{void run()throws Exception;}
    private void fails(Checked work,String message)throws Exception{try{work.run();throw new AssertionError(message);}catch(IOException expected){checks++;}}
    private void ui(Runnable action){AtomicReference<Throwable> error=new AtomicReference<>();super.runOnMainSync(()->{try{action.run();}catch(Throwable e){error.set(e);}});if(error.get()!=null)throw new AssertionError(error.get());}
    private View find(View view,String text){
        if(view instanceof TextView&&text.equals(((TextView)view).getText().toString())&&view.isShown())return view;
        if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){View found=find(group.getChildAt(i),text);if(found!=null)return found;}}
        return null;
    }
    private View find(String text){return find(activity.getWindow().getDecorView(),text);}
    private boolean contains(View view,String text){
        if(view instanceof TextView&&view.isShown()&&((TextView)view).getText().toString().contains(text))return true;
        if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)if(contains(group.getChildAt(i),text))return true;}
        return false;
    }
    private EditText editor(View view){
        if(view instanceof EditorEditText)return (EditText)view;
        if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){EditText found=editor(group.getChildAt(i));if(found!=null)return found;}}
        return null;
    }
    private void refresh(){activity.onResume();}
    private View tagged(String tag){return activity.getWindow().getDecorView().findViewWithTag(tag);}
    private EmbeddedPanel panel()throws Exception{java.lang.reflect.Field field=IdeActivity.class.getDeclaredField("embeddedPanel");field.setAccessible(true);return (EmbeddedPanel)field.get(activity);}
    private Object progressField(String name)throws Exception{java.lang.reflect.Field field=EmbeddedPanel.class.getDeclaredField(name);field.setAccessible(true);return field.get(panel());}
    private void progressPresentation()throws Exception{
        EmbeddedPanel panel=panel();
        java.lang.reflect.Method begin=EmbeddedPanel.class.getDeclaredMethod("enter",String.class);begin.setAccessible(true);
        java.lang.reflect.Method flash=EmbeddedPanel.class.getDeclaredMethod("flashProgress",long.class,String.class,int.class,int.class);flash.setAccessible(true);
        java.lang.reflect.Method end=EmbeddedPanel.class.getDeclaredMethod("leave");end.setAccessible(true);
        // Start a fresh task so a previous monitor stop cannot suppress the simulated flash progress.
        check((boolean)begin.invoke(panel,"烧录"),"new flash task starts after stop");settle();
        long token=((AtomicLong)progressField("progressEpoch")).get();
        flash.invoke(panel,token,"擦除固件覆盖区域",0,4096);settle();
        ui(()->{try{check(((ProgressBar)progressField("taskProgress")).isIndeterminate(),"erase uses indeterminate progress");}catch(Exception e){throw new AssertionError(e);}});
        flash.invoke(panel,token,"写入固件",2048,4096);settle();
        ui(()->{try{
            AlertDialog dialog=(AlertDialog)progressField("progressDialog");ProgressBar bar=(ProgressBar)progressField("taskProgress");
            TextView stage=(TextView)progressField("progressStage");
            check(dialog.isShowing(),"flash progress dialog visible");check(!bar.isIndeterminate()&&bar.getProgress()==50,"flash percentage comes from acknowledged bytes");
            check(stage.getText().toString().contains("50%"),"flash percentage has readable label");
            android.graphics.Rect visible=new android.graphics.Rect();check(bar.getGlobalVisibleRect(visible)&&visible.height()>=bar.getHeight(),"progress bar visible in current layout");
            check(dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isShown(),"progress offers stop action");
        }catch(Exception e){throw new AssertionError(e);}});
        android.graphics.Bitmap screenshot=getUiAutomation().takeScreenshot();
        try(OutputStream output=new FileOutputStream(new File(getTargetContext().getFilesDir(),"m2-progress.png"))){screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output);}screenshot.recycle();
        flash.invoke(panel,token,"校验 Flash MD5",4096,4096);settle();
        ui(()->{try{check(((ProgressBar)progressField("taskProgress")).isIndeterminate(),"MD5 verification not shown as completed upload");}catch(Exception e){throw new AssertionError(e);}});
        end.invoke(panel);settle();flash.invoke(panel,token,"写入固件",4096,4096);settle();
        check(progressField("progressDialog")==null,"late progress cannot reopen finished dialog");
        check((boolean)begin.invoke(panel,"比对"),"start read-only compare task");settle();
        ui(()->{try{
            AlertDialog dialog=(AlertDialog)progressField("progressDialog");
            check(dialog.isShowing()&&dialog.getButton(AlertDialog.BUTTON_NEGATIVE).getText().toString().equals("停止比对"),"compare has its own cancel action");
            check(((TextView)progressField("progressStage")).getText().toString().contains("仅读取"),"compare is read-only");
        }catch(Exception e){throw new AssertionError(e);}});
        end.invoke(panel);settle();
    }
    private void serialPane()throws Exception{
        UiAutomation automation=getUiAutomation();
        java.lang.reflect.Field field=IdeActivity.class.getDeclaredField("embeddedPanel");field.setAccessible(true);
        EmbeddedPanel panel=(EmbeddedPanel)field.get(activity);
        java.lang.reflect.Method append=EmbeddedPanel.class.getDeclaredMethod("appendSerial",String.class);append.setAccessible(true);
        final int[] senderTop={0};final EditText[] input={null};
        ui(()->{
            View sender=tagged("embedded.serial.sender");ScrollView scroll=(ScrollView)tagged("embedded.serial.scroll");
            check(sender!=null&&sender.isShown(),"fixed send row visible on device tab");
            check(sender.getParent()==scroll.getParent(),"sender outside serial scroll");
            senderTop[0]=sender.getTop();input[0]=(EditText)((ViewGroup)sender).getChildAt(1);input[0].setText("保留发送草稿");
            StringBuilder text=new StringBuilder();for(int i=0;i<600;i++)text.append("串口 UTF-8 测试数据 ").append(i).append(" abcdefghijklmnopqrstuvwxyz\n");
            try{append.invoke(panel,text.toString());}catch(Exception error){throw new AssertionError(error);}
        });settle();
        ui(()->{
            ScrollView scroll=(ScrollView)tagged("embedded.serial.scroll");TextView text=(TextView)tagged("embedded.serial.output");
            int end=scroll.getChildAt(0).getHeight()-scroll.getHeight();
            check(end>0&&Math.abs(scroll.getScrollY()-end)<=2,"new serial output scrolls to latest line");
            check(text.getText().length()<=24000&&text.getText().toString().contains("599"),"serial output bounded and latest message retained");
            check(tagged("embedded.serial.sender").getTop()==senderTop[0],"sender stays fixed as output grows");
            find("清空").performClick();
            check(text.getText().length()==0,"shared clear button clears serial output");
            check(input[0].getText().toString().equals("保留发送草稿"),"clearing output preserves send draft");
            try{append.invoke(panel,"清空后新消息\n");}catch(Exception error){throw new AssertionError(error);}
        });settle();
        ui(()->check(((TextView)tagged("embedded.serial.output")).getText().toString().equals("清空后新消息"),"serial output resumes after clear without empty terminal line"));
        ui(()->{
            try{append.invoke(panel,"追加片段");}catch(Exception error){throw new AssertionError(error);}
            check(((TextView)tagged("embedded.serial.output")).getText().toString().equals("清空后新消息\n追加片段"),"stream newline preserved between serial chunks");
        });settle();
        ui(()->find("设备").performClick());settle();automation.waitForIdle(100,3000);
        android.view.accessibility.AccessibilityNodeInfo root=automation.getRootInActiveWindow();
        check(root!=null,"toolbar device popup opens");
        for(String label:new String[]{"串口监视","刷新设备","识别芯片","比对板上固件","停止任务","选择 USB 设备"})
            check(!root.findAccessibilityNodeInfosByText(label).isEmpty(),"device operation in toolbar: "+label);
        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);settle();
        ui(()->activity.showCompilerOutput());settle();
        ui(()->check(!tagged("embedded.serial.sender").isShown(),"sender hidden outside device tab"));
        ui(()->activity.showDevicePanel());settle();
        ui(()->{
            TextView text=(TextView)tagged("embedded.serial.output");ScrollView scroll=(ScrollView)tagged("embedded.serial.scroll");
            int[] textAt=new int[2],scrollAt=new int[2];text.getLocationOnScreen(textAt);scroll.getLocationOnScreen(scrollAt);
            int baseline=textAt[1]+text.getTotalPaddingTop()+text.getLayout().getLineBaseline(text.getLineCount()-1);
            check(baseline>scrollAt[1]&&baseline<=scrollAt[1]+scroll.getHeight(),"latest serial text actually visible after tab switch");
        });
    }
    private void toolbarBuild()throws Exception{
        ui(()->find("编译").performClick());
        waitForBuild();
    }
    private void waitForBuild()throws Exception{
        long end=SystemClock.uptimeMillis()+15000;
        final boolean[] running={true};
        do{SystemClock.sleep(100);ui(()->running[0]=activity.editorTaskActive());}while(running[0]&&SystemClock.uptimeMillis()<end);
        check(!running[0],"toolbar project build completed");settle();
    }
    private void recreateEditor()throws Exception{
        ActivityMonitor observer=addMonitor(IdeActivity.class.getName(),null,false);
        IdeActivity previous=activity;
        try{
            ui(previous::recreate);
            activity=(IdeActivity)waitForMonitorWithTimeout(observer,10000);
            check(activity!=null&&activity!=previous,"activity recreated");
            settle();
        }finally{removeMonitor(observer);}
    }
    private void recoveryLifecycle()throws Exception{
        File dir=new File(getTargetContext().getFilesDir(),"scripts");
        File file=File.createTempFile("m24draft", ".cpp",dir);
        String original="void setup() {}\nvoid loop() {}\n";
        String edited=original+"// 草稿内容 ".repeat(5200);
        java.nio.file.Files.write(file.toPath(),original.getBytes(StandardCharsets.UTF_8));
        java.lang.reflect.Method load=WorkbenchActivity.class.getDeclaredMethod("loadScript",String.class);
        java.lang.reflect.Method close=WorkbenchActivity.class.getDeclaredMethod("closeFolder");
        load.setAccessible(true);close.setAccessible(true);
        try{
            ui(()->{
                try{close.invoke(activity);load.invoke(activity,file.getName());}catch(Exception e){throw new AssertionError(e);}
                EditText input=editor(activity.getWindow().getDecorView());
                input.setText(edited);input.setSelection(17);
            });
            recreateEditor();
            ui(()->{
                check(activity.currentFilename().equals(file.getName())&&activity.currentSource().equals(edited),"unsaved text survives actual activity restart");
                check(editor(activity.getWindow().getDecorView()).getSelectionStart()==17,"caret restored");
            });
            check(java.util.Arrays.equals(java.nio.file.Files.readAllBytes(file.toPath()),original.getBytes(StandardCharsets.UTF_8)),"no implicit overwrite");
            String external=original+"// changed on disk\n";
            java.nio.file.Files.write(file.toPath(),external.getBytes(StandardCharsets.UTF_8));
            recreateEditor();
            java.lang.reflect.Field pending=WorkbenchActivity.class.getDeclaredField("pendingRecoverySource");
            pending.setAccessible(true);
            check(edited.equals(pending.get(activity)),"changed file requires explicit recovery");
            ui(()->check(activity.currentSource().equals(external),"show disk version on conflict"));
        }finally{
            if(activity!=null)ui(activity::finish);
            waitForIdleSync();
            java.nio.file.Files.deleteIfExists(file.toPath());
        }
    }
    private void editorRecovery()throws Exception{
        File root=getTargetContext().getNoBackupFilesDir();
        EditorRecovery recovery=new EditorRecovery();
        Bundle state=new Bundle();
        String source="草稿🟢".repeat(180000);
        try{
            Bundle clean=new Bundle();
            clean.putByteArray("loadedHash",java.security.MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8)));
            recovery.save(clean,root,source,false);
            check(clean.getBoolean("recovery.unchanged")&&!clean.containsKey("source")&&!clean.containsKey("recovery.file"),"unchanged large file needs no extra copy");
            recovery.save(state,root,source,true);
            state.putString("output",EditorRecovery.preview(source));
            java.util.List<String> tabs=new java.util.ArrayList<>();
            for(int n=0;n<2000;n++)tabs.add("src/"+"x".repeat(60)+n+".cpp");
            state.putStringArrayList("openTabs",EditorRecovery.tabs(tabs));
            Parcel parcel=Parcel.obtain();
            Bundle restored;
            try{
                parcel.writeBundle(state);
                check(parcel.dataSize()<128*1024,"large editor text excluded from saved state IPC");
                parcel.setDataPosition(0);
                restored=parcel.readBundle();
            }finally{parcel.recycle();}
            check(EditorRecovery.pending(restored)&&source.equals(recovery.read(restored,root)),"large pending draft round trip");
            check(restored.getString("output").endsWith("草稿🟢"),"latest output survives");
            check(restored.getStringArrayList("openTabs").contains(tabs.get(1999)),"recent open tabs survive");
            File stored=new File(new File(root,"editor-recovery"),restored.getString("recovery.file"));
            java.nio.file.Files.write(stored.toPath(),new byte[]{1});
            fails(()->recovery.read(restored,root),"damaged draft rejected");
            Bundle small=new Bundle();
            recovery.save(small,root,"",false);
            check("".equals(recovery.read(small,root))&&!stored.exists(),"empty edit retained and old snapshot removed");
            Bundle legacy=new Bundle();
            legacy.putString("source","earlier build");
            check("earlier build".equals(recovery.read(legacy,root)),"can read M23 state");
        }finally{recovery.discard();}
    }
    private void firmwareTransfer()throws Exception{
        File dir=java.nio.file.Files.createTempDirectory(getTargetContext().getCacheDir().toPath(),"ipc-test-").toFile();
        try{
            for(int length:new int[]{0,512,EmbeddedContract.FIRMWARE_BYTES+1}){
                try(FirmwarePipe pipe=new FirmwarePipe(dir);
                    ParcelFileDescriptor source=pipe.start(new byte[]{12})){
                    check(source.getStatSize()==1,"readable draft descriptor");
                    try(OutputStream out=new ParcelFileDescriptor.AutoCloseOutputStream(pipe.writer())){
                        out.write(new byte[length]);
                    }
                    try{
                        pipe.await(System.nanoTime()+TimeUnit.SECONDS.toNanos(5),()->false);
                        throw new AssertionError("invalid firmware length accepted");
                    }catch(IOException failure){
                        check(failure.getMessage().contains(length>EmbeddedContract.FIRMWARE_BYTES?"FIRMWARE_LIMIT":"FIRMWARE_SIZE_MISMATCH"),"length diagnostic");
                    }
                }
            }
            try(FirmwarePipe pipe=new FirmwarePipe(dir);
                    ParcelFileDescriptor source=pipe.start(new byte[]{1});
                    ParcelFileDescriptor heldWriter=pipe.writer().dup()){
                SystemClock.sleep(100);
                fails(()->pipe.await(System.nanoTime(),()->false),"stalled firmware timeout");
                pipe.close();
                long end=SystemClock.uptimeMillis()+1500;
                while(SystemClock.uptimeMillis()<end && readerRunning())SystemClock.sleep(20);
                check(!readerRunning(),"cancelled reader exits even if the remote writer stays open");
            }
            check(dir.list().length==0,"no leaked source files");
        }finally{java.nio.file.Files.delete(dir.toPath());}
    }
    private boolean readerRunning(){
        for(Thread t:Thread.getAllStackTraces().keySet())
            if(t.isAlive()&&t.getName().equals("arduino-firmware-reader"))return true;
        return false;
    }
    private Callable<String> draftBuild(File file,String source){
        AtomicReference<Callable<String>> work=new AtomicReference<>();
        ui(()->work.set(activity.prepareProjectBuild(file.getName(),source,null,file.getParentFile())));
        check(work.get()!=null,"single C++ draft bypasses directory mirror");
        return work.get();
    }
    private void coldBinding(PackRegistry.Descriptor target,String source)throws Exception{
        class ColdContext extends ContextWrapper {
            int calls, releases, warmups;
            final String mode;
            ServiceConnection first;
            ColdContext(String mode){super(getTargetContext());this.mode=mode;}
            @Override public Context getApplicationContext(){return this;}
            @Override public void startActivity(Intent intent){
                warmups++;
                check(intent.getComponent().equals(new ComponentName(target.packId(),target.manifest.optString("warmupActivity"))),"explicit fixture warmup");
                if(mode.equals("blocked"))throw new ActivityNotFoundException();
                super.startActivity(intent);
            }
            @Override public boolean bindService(Intent intent,ServiceConnection conn,int flags){
                calls++;
                check(EmbeddedContract.ACTION.equals(intent.getAction())&&target.component.equals(intent.getComponent()),"only selected compiler bound");
                if(calls==1)first=conn;
                if(mode.equals("always")||(mode.equals("slow")&&calls<3))return false;
                if(calls==1){
                    if(mode.equals("security"))throw new SecurityException();
                    if(mode.equals("timeout")||mode.equals("cancel"))return true;
                    if(mode.equals("null")){conn.onNullBinding(intent.getComponent());return true;}
                    if(mode.equals("died")){conn.onBindingDied(intent.getComponent());return true;}
                    return false;
                }
                check(first!=conn,"fresh callback per bind");
                first.onServiceDisconnected(intent.getComponent());
                return super.bindService(intent,conn,flags);
            }
            @Override public void unbindService(ServiceConnection conn){
                releases++;
                if(conn!=first&&!mode.equals("always")&&(!mode.equals("slow")||calls==3))super.unbindService(conn);
            }
        }
        for(String mode:new String[]{"false","null","died","timeout","blocked","slow"}){
            ColdContext cold=new ColdContext(mode);
            AtomicInteger submits=new AtomicInteger();
            MergedFirmware image=EmbeddedPackClient.build(cold,target,source,()->false,log->{
                if(log.startsWith("IPC TEST FIXTURE"))submits.incrementAndGet();
            });
            check(image.length()==EmbeddedContract.FIRMWARE_BYTES&&submits.get()==1,"one successful submission after "+mode);
            check(cold.calls==(mode.equals("slow")?3:2)&&cold.releases==cold.calls&&cold.warmups==1,"bounded cold recovery "+mode);
        }
        ColdContext refused=new ColdContext("always");
        try{EmbeddedPackClient.build(refused,target,source,()->false,s->{});throw new AssertionError("bind should fail");}
        catch(IOException e){check(e.getMessage().startsWith("PACK_BIND_FAILED:")&&e.getMessage().contains("重新验证"),"actionable bind failure");}
        check(refused.calls==3&&refused.releases==3&&refused.warmups==1,"bounded failed attempts");
        ColdContext denied=new ColdContext("security");
        fails(()->EmbeddedPackClient.build(denied,target,source,()->false,s->{}),"security failure");
        check(denied.calls==1&&denied.warmups==0,"no retry on security failure");
        ColdContext cancel=new ColdContext("cancel");
        try{EmbeddedPackClient.build(cancel,target,source,()->cancel.calls>0,s->{});throw new AssertionError("cancel while binding");}
        catch(InterruptedException expected){check(cancel.calls==1&&cancel.releases==1&&cancel.warmups==0,"cancel stops recovery");}
        ColdContext error=new ColdContext("false");
        try{EmbeddedPackClient.build(error,target,source+"definitely_not_defined();",()->false,s->{});throw new AssertionError("source error");}
        catch(EmbeddedPackClient.BuildFailure expected){check(error.calls==2&&error.releases==2&&expected.line==6,"no retry after compiler diagnostic");}
    }
    private void monitorHandoff()throws Exception{
        EmbeddedPanel panel=panel();
        UsbFlow flow=(UsbFlow)progressField("flow");
        java.lang.reflect.Method enter=EmbeddedPanel.class.getDeclaredMethod("enter",String.class);
        java.lang.reflect.Method finish=EmbeddedPanel.class.getDeclaredMethod("finishUsb",String.class,boolean.class,UsbFlow.Device.class);
        enter.setAccessible(true);finish.setAccessible(true);
        UsbFlow.Device board=new UsbFlow.Device("fixture",0x303a,0x0002,true,"aa:bb:cc:01:23:45");
        AtomicInteger starts=new AtomicInteger();
        ui(()->{
            try{
                for(int attempt=0;attempt<3;attempt++){
                    flow.begin(UsbFlow.Action.MONITOR,board,0);
                    check(flow.poll(java.util.Collections.singletonList(board),1,true)==UsbFlow.Action.MONITOR,"monitor fixture selected");
                    check((boolean)enter.invoke(panel,"串口"),"monitor state entered");
                    panel.prepareUpload(previous->{
                        check(!panel.active()&&previous==board,"serial released and board retained before build");
                        starts.incrementAndGet();
                    });
                    check(starts.get()==(attempt==0?0:1),"never build while port closing");
                    if(attempt==1)panel.stop();
                    if(attempt==2)panel.invalidateBuild();
                    finish.invoke(panel,"串口",false,null);
                    check(starts.get()==1&&!panel.active(),"stop and source change cancel pending build");
                }
            }catch(Exception e){throw new AssertionError(e);}
        });
    }
    private void combinedBuild(String source,String faulty)throws Exception{
        EmbeddedPanel panel=panel();
        long old=(Long)progressField("builtRevision");
        ui(()->{
            editor(activity.getWindow().getDecorView()).setText(source);
            find("设备").performClick();
        });settle();
        clickPopup("编译并烧录");
        waitForBuild();
        check(progressField("selected")!=null&&(Long)progressField("builtRevision")>old,"menu builds fresh image");
        ui(()->{
            check(tagged("embedded.serial.sender").isShown(),"successful build opens device pane");
            check(contains(activity.getWindow().getDecorView(),"IPC 测试包不提供 USB 操作"),"test pack cannot upload");
            panel.flashBuild(old,null);
            check(contains(activity.getWindow().getDecorView(),"本次编译的固件已失效"),"previous build rejected even for same bytes");
            find("清空").performClick();
            editor(activity.getWindow().getDecorView()).setText(faulty);
            check(find("烧录").performLongClick(),"long press handled");
        });
        waitForBuild();
        check(progressField("selected")==null&&progressField("flashDialog")==null&&!panel.active(),"failure never uploads older firmware");
        ui(()->{
            check(editor(activity.getWindow().getDecorView()).getSelectionStart()==faulty.indexOf("definitely_not_defined"),"combined build preserves error jump");
            activity.showDevicePanel();
            check(!contains(activity.getWindow().getDecorView(),"IPC 测试包不提供 USB 操作"),"no USB attempt on failure");
            editor(activity.getWindow().getDecorView()).setText(source);
            find("烧录").performLongClick();
        });
        waitForBuild();
        check(progressField("selected")!=null&&!panel.active(),"retry after failure");
        long built=(Long)progressField("builtRevision");
        ui(()->find("烧录").performClick());settle();
        check(!activity.editorTaskActive()&&(Long)progressField("builtRevision")==built,"short press keeps direct upload");
    }
    private void selectSerialOption(String title,String value)throws Exception{
        UiAutomation automation=getUiAutomation();
        automation.waitForIdle(150,3000);
        android.view.accessibility.AccessibilityNodeInfo root=automation.getRootInActiveWindow();
        for(android.view.accessibility.AccessibilityNodeInfo item:root.findAccessibilityNodeInfosByText(title)){
            if(!title.contentEquals(item.getContentDescription()==null?"":item.getContentDescription()))continue;
            if(item.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)){
                clickPopup(value);
                return;
            }
        }
        throw new AssertionError("serial picker missing "+title);
    }
    private void usbConfirmation()throws Exception{
        EmbeddedPanel panel=panel();
        AtomicReference<Boolean> confirmed=new AtomicReference<>();
        AtomicReference<Boolean> appOnly=new AtomicReference<>();
        java.util.function.BiConsumer<Boolean,Boolean> submit=(monitor,update)->{confirmed.set(monitor);appOnly.set(update);};
        String details="USB fixture · SHA-256 "+new String(new char[64]).replace('\0','a');
        ui(()->{
            AlertDialog prompt=panel.flashPrompt(details,4194304,327680,true,submit);
            prompt.show();
            CheckBox option=(CheckBox)find(prompt.getWindow().getDecorView(),"本次烧录成功后，按 RESET 自动启动串口监视");
            check(option!=null&&option.isEnabled()&&!option.isChecked(),"reset monitor is opt-in");
            check(contains(prompt.getWindow().getDecorView(),details),"flash digest retained");
            CheckBox app=(CheckBox)find(prompt.getWindow().getDecorView(),"仅更新应用，保留板上数据分区");
            check(!app.isChecked()&&contains(prompt.getWindow().getDecorView(),"4194304"),"show full erase extent by default");
            app.performClick();
            check(contains(prompt.getWindow().getDecorView(),"0x10000")&&contains(prompt.getWindow().getDecorView(),"327680")
                    &&prompt.getButton(AlertDialog.BUTTON_POSITIVE).getText().toString().equals("更新应用"),"application address and extent");
            option.performClick();
            prompt.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        });settle();
        check(confirmed.get()==null,"cancel does not start a job");
        ui(()->{
            AlertDialog prompt=panel.flashPrompt(details,4194304,327680,true,submit);
            prompt.show();
            CheckBox option=(CheckBox)find(prompt.getWindow().getDecorView(),"本次烧录成功后，按 RESET 自动启动串口监视");
            check(!option.isChecked(),"choice does not carry over");
            CheckBox app=(CheckBox)find(prompt.getWindow().getDecorView(),"仅更新应用，保留板上数据分区");
            check(!app.isChecked()&&prompt.getButton(AlertDialog.BUTTON_POSITIVE).getText().toString().equals("完整烧录"),"update is per-shot");
            app.performClick();
            option.performClick();
            prompt.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        });settle();
        check(Boolean.TRUE.equals(confirmed.get())&&Boolean.TRUE.equals(appOnly.get()),"opt-in returned only on explicit confirmation");
        ui(()->{
            AlertDialog prompt=panel.flashPrompt(details,4194304,0,false,submit);
            prompt.show();
            View option=find(prompt.getWindow().getDecorView(),"自动监视需要只连接一块可读取 USB 序列号的开发板。请在 RESET 后手动启动监视。");
            check(option!=null&&!option.isEnabled(),"unidentified boards require manual monitoring");
            prompt.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        });settle();
        check(Boolean.FALSE.equals(confirmed.get())&&Boolean.FALSE.equals(appOnly.get()),"manual and full route still available");
        UsbFlow waiting=(UsbFlow)progressField("flow");
        ui(()->{
            waiting.afterFlash(new UsbFlow.Device("fixture",0x303a,0x1001,true,"board"),SystemClock.elapsedRealtime());
            check(panel.active()&&panel.stop()&&!panel.active(),"stop cancels reset wait");
        });
        // Exercise the actual immutable Android callback. An absent device must never become authorized.
        java.lang.reflect.Field requestRevision=EmbeddedPanel.class.getDeclaredField("requestedRevision");
        requestRevision.setAccessible(true);
        requestRevision.setLong(panel,((AtomicLong)progressField("revision")).get());
        UsbFlow.Device absent=new UsbFlow.Device("absent",0x303a,0x1001,false,null);
        ui(()->{
            long now=SystemClock.elapsedRealtime();
            waiting.begin(UsbFlow.Action.CONFIRM_FLASH,absent,now);
            check(waiting.poll(java.util.Collections.singletonList(absent),now,true)==UsbFlow.Action.REQUEST,"permission required");
        });
        panel.permissionCallback("obsolete").send();settle();
        check(waiting.waiting(),"old callback ignored");
        PendingIntent callback=panel.permissionCallback(waiting.token());
        callback.send();
        long deadline=SystemClock.elapsedRealtime()+3000;
        while(waiting.waiting()&&SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(50);
        check(!waiting.waiting()&&waiting.message().contains("断开"),"callback checks real device list");
        check(progressField("flashDialog")==null&&!panel.active(),"no confirmation or task for missing device");
        try{callback.send();throw new AssertionError("callback accepted twice");}
        catch(PendingIntent.CanceledException expected){checks++;}
    }
    private void plotGesture(View chart,boolean pinch,boolean vertical){
        long down=SystemClock.uptimeMillis();
        MotionEvent.PointerProperties[] props=new MotionEvent.PointerProperties[2];
        MotionEvent.PointerCoords[] coords=new MotionEvent.PointerCoords[2];
        for(int i=0;i<2;i++){
            props[i]=new MotionEvent.PointerProperties();props[i].id=i;props[i].toolType=MotionEvent.TOOL_TYPE_FINGER;
            coords[i]=new MotionEvent.PointerCoords();coords[i].pressure=coords[i].size=1;
        }
        int second=1<<MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        int[] actions=pinch?new int[]{MotionEvent.ACTION_DOWN,second|MotionEvent.ACTION_POINTER_DOWN,
                MotionEvent.ACTION_MOVE,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_MOVE,
                second|MotionEvent.ACTION_POINTER_UP,MotionEvent.ACTION_UP}
                :new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP};
        for(int j=0;j<actions.length;j++){
            for(int i=0;i<2;i++){
                float pos=pinch?.5f+(i==0?-1:1)*(.14f+.08f*Math.max(0,Math.min(4,j-1))):j==0?.25f:.75f;
                coords[i].x=chart.getWidth()*(vertical?.5f:pos);
                coords[i].y=chart.getHeight()*(vertical?pos:.5f);
            }
            int pointers=pinch&&j>0&&j<actions.length-1?2:1;
            MotionEvent event=MotionEvent.obtain(down,down+j*45,actions[j],pointers,props,coords,
                    0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);
            chart.dispatchTouchEvent(event);event.recycle();
        }
    }
    private void plotOption(View root,String button,String option)throws Exception{
        ui(()->find(root,button).performClick());settle();clickPopup(option);settle();
    }
    private void testPlotViewport(Dialog dialog,View root,SerialPlot plot)throws Exception{
        java.lang.reflect.Field field=dialog.getClass().getDeclaredField("window");field.setAccessible(true);
        PlotViewport view=(PlotViewport)field.get(dialog);
        ui(()->{
            View chart=root.findViewWithTag("plot.chart");
            plotGesture(chart,false,false);
            check(view.start()<256&&contains(root,"回看"),"drag into history");
            plotGesture(chart,true,false);
            check(view.size()<256&&view.end()<512,"horizontal pinch size="+view.size()+" width="+chart.getWidth());
            plotGesture(chart,true,true);
            check(view.manualY(),"vertical pinch");
            double low=view.low();
            plotGesture(chart,false,true);
            check(view.low()>low,"vertical drag");
        });
        plotOption(root,"缩放","纵轴自动");
        check(!view.manualY(),"auto Y menu");
        plotOption(root,"缩放","复位并跟随最新");
        check(view.size()==256&&view.end()==512,"reset live");
        plotOption(root,"缩放","横轴放大 ×2");
        check(view.start()==320&&view.size()==128,"X menu");
        plotOption(root,"缩放","纵轴放大 ×2");
        check(view.manualY(),"Y menu");
        if(Build.VERSION.SDK_INT>=29){
            ui(()->root.findViewWithTag("plot.channel.0").performClick());
            SerialPlot.Frame f=plot.snapshot(-1);
            check(java.util.Arrays.equals(exportPlot(root,"当前窗口 CSV · 可见通道","csv"),
                    f.csv(320,448,new boolean[]{true,false,false})),"visible CSV on disk");
            check(java.util.Arrays.equals(exportPlot(root,"全部缓存 CSV · 所有通道","csv"),
                    f.csv(0,512,null)),"complete CSV on disk");
            byte[] png=exportPlot(root,"当前视图 PNG","png");
            android.graphics.Bitmap image=android.graphics.BitmapFactory.decodeByteArray(png,0,png.length);
            check(image!=null&&image.getWidth()>200&&image.getHeight()>100,"PNG on disk");image.recycle();
            java.nio.file.Files.write(new File(getTargetContext().getFilesDir(),"m8-export.png").toPath(),png);
            ui(()->root.findViewWithTag("plot.channel.0").performClick());
        }
        ui(()->{
            View chart=root.findViewWithTag("plot.chart");
            long down=SystemClock.uptimeMillis();
            for(int tap=0;tap<2;tap++){
                for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
                    MotionEvent event=MotionEvent.obtain(down,down+action*40,action,
                            chart.getWidth()*.5f,chart.getHeight()*.5f,0);
                    chart.dispatchTouchEvent(event);event.recycle();
                }
                down+=140;
            }
            check(view.end()==512&&view.size()==256&&!view.manualY()&&find(root,"暂停")!=null,"double tap resets both axes");
        });
    }
    private byte[] exportPlot(View root,String label,String ext)throws Exception{
        return exported(root,label,ext,"PocketPlot-");
    }
    private byte[] exported(View root,String label,String ext,String prefix)throws Exception{
        if(Build.VERSION.SDK_INT<29)throw new AssertionError("Requires Android 10");
        ContentResolver resolver=getTargetContext().getContentResolver();
        android.net.Uri downloads=android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        long start=System.currentTimeMillis();
        if(root==null)clickPopup(label);else plotOption(root,"导出",label);
        for(int retry=0;retry<50;retry++){
            try(android.database.Cursor cursor=resolver.query(downloads,new String[]{"_id","_display_name"},
                    "_display_name LIKE ? AND relative_path=? AND is_pending=0 AND owner_package_name=?",
                    new String[]{prefix+"%."+ext,"Download/PocketIDE/",getTargetContext().getPackageName()},"_id DESC")){
                if(cursor!=null&&cursor.moveToFirst()){
                    String name=cursor.getString(1);
                    if(name.matches(prefix+"[0-9]+\\."+ext)&&Long.parseLong(name.substring(prefix.length(),name.length()-4))>=start){
                        android.net.Uri uri=ContentUris.withAppendedId(downloads,cursor.getLong(0));
                        try(InputStream input=resolver.openInputStream(uri)){
                            return ArduinoZip.bytes(input,4*1024*1024);
                        }finally{resolver.delete(uri,null,null);}
                    }
                }
            }
            SystemClock.sleep(100);
        }
        throw new AssertionError("missing export "+label);
    }
    private void plotPresentation()throws Exception{
        EmbeddedPanel panel=panel();
        SerialPlot plot=(SerialPlot)progressField("plot");
        AtomicLong epoch=(AtomicLong)progressField("outputEpoch");
        ui(panel::clearOutput);
        if(layoutOnly)ui(panel::showPlot);
        else{
            ui(()->find("设备").performClick());settle();
            clickPopup("串口绘图器");
        }
        settle();
        Dialog dialog=(Dialog)progressField("plotDialog");
        check(dialog!=null&&dialog.isShowing(),"plot opens");
        View root=dialog.getWindow().getDecorView();
        ui(()->check(root.findViewWithTag("plot.empty").isShown(),"empty plot has instructions"));
        StringBuilder rows=new StringBuilder();
        for(int i=0;i<512;i++)rows.append("R:").append(Math.round(16+16*Math.sin(i*Math.PI/64)))
                .append(",G:").append(32-Math.abs(i%64-32)).append(",B:").append(i%32<16?24:4).append("\r\n");
        byte[] bytes=rows.toString().getBytes(StandardCharsets.UTF_8);
        plot.accept(epoch.get(),bytes,bytes.length);
        SystemClock.sleep(250);settle();
        ui(()->{
            View chart=root.findViewWithTag("plot.chart");
            check(chart.getWidth()>200&&chart.getHeight()>100,"plot area visible");
            check(!root.findViewWithTag("plot.empty").isShown()&&contains(root,"256 点"),"plot refreshed");
            check(find(root,"暂停")!=null&&find(root,"关闭")!=null,"plot controls visible");
        });
        if(layoutOnly){
            android.graphics.Bitmap screenshot=getUiAutomation().takeScreenshot();
            try(OutputStream output=new FileOutputStream(new File(getTargetContext().getFilesDir(),"m8-plot.png"))){
                screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output);
            }screenshot.recycle();
        }
        if(!layoutOnly||plotTest)testPlotViewport(dialog,root,plot);
        ui(()->{
            View red=root.findViewWithTag("plot.channel.0");
            red.performClick();check(red.getAlpha()<1,"channel can be hidden");
            red.performClick();check(red.getAlpha()==1,"channel can be restored");
            find(root,"暂停").performClick();
        });
        byte[] last="R:88,G:0,B:0\n".getBytes(StandardCharsets.UTF_8);
        plot.accept(epoch.get(),last,last.length);
        SystemClock.sleep(180);settle();
        ui(()->{
            check(!contains(root,"88")&&plot.snapshot(-1).count==513,"pause freezes chart while still receiving");
            find(root,"继续").performClick();
            check(contains(root,"88"),"resume shows newest sample");
            find(root,"清图").performClick();
            check(plot.snapshot(-1).size()==0&&root.findViewWithTag("plot.empty").isShown(),"clear graph");
            find(root,"关闭").performClick();
        });settle();
        check(!dialog.isShowing()&&progressField("plotDialog")==null,"plot closes");
        plot.accept(epoch.get(),last,last.length);
        ui(panel::clearOutput);
        check(plot.snapshot(-1).size()==0,"shared clear resets chart");
    }
    private void serialDisconnect()throws Exception{
        EmbeddedPanel panel=panel();
        UsbFlow flow=(UsbFlow)progressField("flow");
        EditText draft=(EditText)progressField("sendText");
        Button send=(Button)progressField("sendButton");
        AtomicReference<?> outgoing=(AtomicReference<?>)progressField("outgoing");
        java.lang.reflect.Method enter=EmbeddedPanel.class.getDeclaredMethod("enter",String.class);
        java.lang.reflect.Method ready=EmbeddedPanel.class.getDeclaredMethod("monitorReady",int.class);
        java.lang.reflect.Method detach=EmbeddedPanel.class.getDeclaredMethod("monitorDisconnected");
        java.lang.reflect.Method watch=EmbeddedPanel.class.getDeclaredMethod("checkMonitor");
        java.lang.reflect.Method returned=EmbeddedPanel.class.getDeclaredMethod("showResetNotice");
        java.lang.reflect.Field path=EmbeddedPanel.class.getDeclaredField("activeDevice");
        java.lang.reflect.Method finish=EmbeddedPanel.class.getDeclaredMethod("finishUsb",String.class,boolean.class,UsbFlow.Device.class);
        for(java.lang.reflect.AccessibleObject member:new java.lang.reflect.AccessibleObject[]{enter,ready,detach,watch,returned,path,finish})
            member.setAccessible(true);
        UsbFlow.ResetNotice notice=(UsbFlow.ResetNotice)progressField("resetNotice");
        ui(()->{
            try{
                String saved=draft.getText().toString();
                draft.setText("00 FF");
                for(int i=0;i<4;i++){
                    UsbFlow.Device board=new UsbFlow.Device("fixture",0x303a,2,true,i==3?"":"s3");
                    flow.begin(UsbFlow.Action.MONITOR,board,0);
                    check(flow.poll(java.util.Collections.singletonList(board),1,true)==UsbFlow.Action.MONITOR,"manual authorization opens once");
                    check((boolean)enter.invoke(panel,"串口")&&!send.isEnabled(),"sender waits for actual open");
                    path.set(panel,board.path);ready.invoke(panel,115200);
                    check(find("监视中 · 115200")!=null,"bottom status shows the active monitor speed");
                    check(send.isEnabled()&&outgoing.get()==null,"manual start has no stale packet");
                    send.performClick();
                    check(outgoing.get()!=null,"outgoing packet queued");
                    if(i==1)watch.invoke(panel);
                    else if(i==2)panel.stop();
                    else detach.invoke(panel);
                    finish.invoke(panel,"串口",false,null);
                    check(find("监视中 · 115200")==null,"stop clears active USB state");
                    check(!panel.active()&&!flow.waiting()&&!send.isEnabled()&&send.isShown(),"no USB wait after disconnect");
                    check(outgoing.get()==null&&draft.getText().toString().equals("00 FF"),"drop unsent packet, retain draft");
                    check(notice.pending()==(i!=2),"only disconnect arms reminder");
                    if(i==2)notice.detached(board.path);
                    returned.invoke(panel);
                    String log=(String)progressField("serialBuffer");
                    check(log.contains("开发板已接回。请短按 RESET")&&!notice.pending(),"visible RESET hint");
                    returned.invoke(panel);
                    check(log.equals(progressField("serialBuffer"))&&!panel.active(),"no duplicate prompt or reopened port");
                }
                draft.setText(saved);
            }catch(Exception e){throw new AssertionError(e);}
        });
    }
    private boolean setField(android.view.accessibility.AccessibilityNodeInfo node,String hint,Bundle args){
        if(node==null)return false;
        if(node.isEditable()&&String.valueOf(node.getHintText()).contains(hint))
            return node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT,args);
        for(int i=0;i<node.getChildCount();i++)if(setField(node.getChild(i),hint,args))return true;
        return false;
    }
    private void dialogInput(String hint,String value)throws Exception{
        Bundle args=new Bundle();
        args.putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value);
        for(int retry=0;retry<10;retry++){
            if(setField(getUiAutomation().getRootInActiveWindow(),hint,args)){settle();return;}
            SystemClock.sleep(150);
        }
        throw new AssertionError("Cannot fill "+hint);
    }
    private void serialTools()throws Exception{
        EmbeddedPanel panel=panel();
        SerialLog log=(SerialLog)progressField("serialLog");
        AtomicLong epoch=(AtomicLong)progressField("outputEpoch");
        ui(panel::clearOutput);
        byte[] data="line 1\r\n日志 2\r\nline 3\n".getBytes(StandardCharsets.UTF_8);
        AtomicBoolean done=new AtomicBoolean();
        SerialTransport fake=new SerialTransport(){
            public void write(byte[] bytes,int timeout){throw new AssertionError("unexpected write");}
            public int read(byte[] bytes,int timeout){System.arraycopy(data,0,bytes,0,data.length);done.set(true);return data.length;}
            public void close(){}
        };
        SerialMonitor.Options options=new SerialSettings(getTargetContext()).read();
        SerialMonitor.run(fake,done::get,()->options,()->null,epoch::get,(g,message)->{},null,log);
        ui(()->find("设备").performClick());settle();clickPopup("串口日志");
        check(java.util.Arrays.equals(exported(null,"导出显示文本 TXT","txt","PocketSerial-"),
                "line 1\n日志 2\nline 3\n".getBytes(StandardCharsets.UTF_8)),"text export normalizes CRLF");
        dialogInput("按行查找","line");clickPopup("筛选");
        check(java.util.Arrays.equals(exported(null,"导出筛选结果 TXT","txt","PocketSerial-"),
                "line 1\nline 3\n".getBytes(StandardCharsets.UTF_8)),"filtered export");
        check(java.util.Arrays.equals(exported(null,"导出原始接收数据 BIN","bin","PocketSerial-"),data),"binary unaffected by filter");
        clickPopup("关闭");
        ui(panel::clearOutput);
        check(log.snapshot().bytes()==0,"device clear resets serial log");
        EditText draft=(EditText)progressField("sendText");
        TextView mode=(TextView)progressField("sendMode");
        String previous=draft.getText().toString();
        String name="Hex"+System.nanoTime();
        ui(()->{draft.setText("00 FF 0D");mode.performClick();});settle();
        clickPopup("收藏当前输入");dialogInput("命令名称",name);clickPopup("按 HEX 发送");
        clickPopup("保存命令");clickPopup("关闭");
        ui(()->{draft.setText("keep");mode.performClick();});settle();
        clickPopup(name+" · HEX");clickPopup("填入发送框");
        check(draft.getText().toString().equals("00 FF 0D")&&"HEX".contentEquals(mode.getText()),"restored HEX command and mode");
        check(((AtomicReference<?>)progressField("outgoing")).get()==null&&!panel.active(),"command never sends or starts USB");
        ui(()->mode.performClick());settle();clickPopup(name+" · HEX");clickPopup("删除");clickPopup("确认删除");clickPopup("关闭");
        ui(()->{draft.setText(previous);find("设备").performClick();});settle();
        clickPopup("串口设置");clickPopup("恢复默认");
    }
    private void serialPreferences()throws Exception{
        SerialSettings saved=new SerialSettings(getTargetContext());
        android.content.SharedPreferences prefs=getTargetContext().getSharedPreferences("arduino_serial",0);
        prefs.edit().putBoolean("reconnect",true).apply();
        EmbeddedPanel panel=panel();
        ui(()->find("设备").performClick());settle();
        clickPopup("串口设置");
        selectSerialOption("波特率","9600");
        selectSerialOption("发送行尾","CRLF");
        selectSerialOption("接收格式","HEX 十六进制");
        selectSerialOption("发送格式","HEX 十六进制");
        clickPopup("显示接收时间戳");
        clickPopup("自动滚动到最新消息");
        clickPopup("应用");
        SerialMonitor.Options options=saved.read();
        check(options.baud==9600&&options.sendHex&&options.receiveHex&&options.timestamp&&!options.follow,"serial settings persisted");
        check(!prefs.contains("reconnect"),"obsolete reconnect setting removed");
        check(options.ending==SerialMonitor.Ending.CRLF&&options.encode("0D 0A").length==2,"HEX ignores stored line ending");
        check(((EditText)progressField("sendText")).getHint().toString().contains("HEX"),"sender shows hex mode");
        check("HEX".contentEquals(((android.widget.TextView)progressField("sendMode")).getText()),"hex mode visible with a draft");
        ScrollView serial=(ScrollView)tagged("embedded.serial.scroll");
        java.lang.reflect.Method append=EmbeddedPanel.class.getDeclaredMethod("appendSerial",String.class);
        append.setAccessible(true);
        ui(()->{
            serial.scrollTo(0,0);
            try{append.invoke(panel,"time series\n".repeat(160));}catch(Exception e){throw new AssertionError(e);}
        });settle();
        check(serial.getScrollY()==0,"monitor respects disabled auto-scroll");
        serialDisconnect();
        ui(()->find("设备").performClick());settle();clickPopup("串口设置");
        selectSerialOption("发送格式","UTF-8 文本");
        clickPopup("应用");
        check(!saved.read().sendHex&&saved.read().receiveHex,"independent receive and send formats");
        check("串口".contentEquals(((android.widget.TextView)progressField("sendMode")).getText()),"text mode label restored");
        check(java.util.Arrays.equals(saved.read().encode("hi"),new byte[]{104,105,13,10}),"text ending restored");
        ui(()->find("设备").performClick());settle();clickPopup("串口设置");
        clickPopup("恢复默认");
        SerialMonitor.Options defaults=saved.read();
        check(!defaults.receiveHex&&!defaults.sendHex&&defaults.baud==115200&&defaults.follow&&!defaults.timestamp
                &&defaults.ending==SerialMonitor.Ending.LF,"serial defaults restored");
        check(serial.getScrollY()>0,"re-enable auto-scroll catches up");
        ui(()->{find("清空").performClick();});
    }
    private void clickPopup(String label)throws Exception{
        UiAutomation automation=getUiAutomation();
        automation.waitForIdle(150,3000);
        // Background I/O may leave the UI idle while the progress dialog is still visible.
        long deadline=SystemClock.uptimeMillis()+7000;
        do{
            android.view.accessibility.AccessibilityNodeInfo root=automation.getRootInActiveWindow();
            if(root!=null)for(android.view.accessibility.AccessibilityNodeInfo item:root.findAccessibilityNodeInfosByText(label)){
                if(!item.isVisibleToUser()||!item.isEnabled()||item.getText()==null
                        ||!label.equalsIgnoreCase(item.getText().toString()))continue;
                android.graphics.Rect bounds=new android.graphics.Rect();
                item.getBoundsInScreen(bounds);
                if(bounds.isEmpty())continue;
                long down=SystemClock.uptimeMillis();
                for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
                    MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,bounds.centerX(),bounds.centerY(),0);
                    event.setSource(InputDevice.SOURCE_TOUCHSCREEN);sendPointerSync(event);event.recycle();
                }
                automation.waitForIdle(250,3000);
                settle();return;
            }
            SystemClock.sleep(100);
        }while(SystemClock.uptimeMillis()<deadline);
        throw new AssertionError("popup missing "+label);
    }
    private void projectFiles(File file,String source,java.lang.reflect.Method load)throws Exception{
        File header=new File(file.getParentFile(),"m3-light.h");
        File unit=new File(file.getParentFile(),"m3-light.cpp");
        String declaration="#pragma once\nvoid light();\n";
        String implementation="#include \"m3-light.h\"\n\nvoid light(){}\n";
        java.nio.file.Files.write(header.toPath(),declaration.getBytes(StandardCharsets.UTF_8));
        java.nio.file.Files.write(unit.toPath(),implementation.getBytes(StandardCharsets.UTF_8));
        getUiAutomation();
        ui(()->{activity.getPreferences(0).edit().remove("arduino_project:"+activity.currentWorkspaceKey()).apply();
            check(find("文件 ▾").performClick(),"file menu opens");});settle();
        clickPopup("多文件工程");
        check(!activity.projectMode(),"project mode requires confirmation");
        clickPopup("启用");
        ui(()->{check(activity.projectMode(),"file menu enables project mode");
            editor(activity.getWindow().getDecorView()).setText("#include \"m3-light.h\"\n"+source);});
        toolbarBuild();
        check(progressField("selected")!=null&&progressField("projectReader")!=null,"project firmware selected");
        String sha=(String)progressField("projectSha");
        ArduinoWorkspace reader=new ArduinoWorkspace(null,file.getParentFile());
        EmbeddedPanel.verifyProject(reader,sha);
        java.nio.file.Files.write(header.toPath(),("#pragma once\nM3_TEST_ERROR\n").getBytes(StandardCharsets.UTF_8));
        fails(()->EmbeddedPanel.verifyProject(reader,sha),"changed header prevents stale upload");
        toolbarBuild();
        check(progressField("selected")==null,"project error removes firmware");
        ui(()->{
            check(activity.currentFilename().equals(header.getName()),"automatically opens header");
            String label="跳到编译错误 · m3-light.h · 第 2 行";
            check(find(label)!=null,"header diagnostic on build tab: "+activity.buildDiagnostic());
            find("问题").performClick();check(find(label)!=null,"header diagnostic on problems tab");
            find(label).performClick();
        });settle();
        ui(()->{
            check(activity.currentFilename().equals(header.getName()),"opens header");
            EditText input=editor(activity.getWindow().getDecorView());
            check(input.getSelectionStart()=="#pragma once\n".length(),"selects header line");
            input.setText(declaration);
        });
        java.nio.file.Files.write(unit.toPath(),(implementation+"M3_TEST_ERROR\n").getBytes(StandardCharsets.UTF_8));
        toolbarBuild();
        ui(()->{
            View jump=find("跳到编译错误 · m3-light.cpp · 第 4 行");
            check(jump!=null,"build from header locates cpp");jump.performClick();
        });settle();
        ui(()->{
            EditText input=editor(activity.getWindow().getDecorView());
            check(activity.currentFilename().equals(unit.getName())&&input.getSelectionStart()==implementation.length(),"opens cpp at error");
            input.setText(implementation);
        });
        toolbarBuild();
        check(progressField("selected")!=null&&activity.buildDiagnostic()==null,"project recovers after fixes");
        ui(()->{find("问题").performClick();check(find("尚无问题")!=null,"success clears old errors");find("文件 ▾").performClick();});settle();
        clickPopup("多文件工程");
        ui(()->{check(!activity.projectMode(),"file menu restores single file mode");
            try{load.invoke(activity,file.getName());activity.showDevicePanel();}
            catch(Exception e){throw new AssertionError(e);}});settle();
    }
    private void readOnlyFolder(File original,java.lang.reflect.Method load)throws Exception{
        if(Build.VERSION.SDK_INT<29)return;
        ReadOnlyProject provider=new ReadOnlyProject(getTargetContext().getCacheDir());
        WorkspaceFiles tree=provider.folder(getTargetContext());
        String header="include/lights.h";
        String clean=provider.tree.get("root/"+header);
        String edited=clean.replace("void light();","#error M3_TEST_ERROR\nvoid light();");
        java.lang.reflect.Method close=WorkbenchActivity.class.getDeclaredMethod("closeFolder");close.setAccessible(true);
        ui(()->{
            activity.getPreferences(0).edit().putBoolean("arduino_project:"+tree.treeUri(),true).apply();
            activity.activateFolder(tree,header);
            check(activity.currentFilename().equals(header),"read-only tree opens nested header");
            editor(activity.getWindow().getDecorView()).setText(edited);
            find("编译").performClick();
        });settle();
        check(provider.attempts==1,"provider refused a write");
        clickPopup("留在原文件");
        ui(()->{
            check(activity.currentSource().equals(edited)&&activity.currentFolderTree()==tree,"cancel keeps unsaved header");
            find("编译").performClick();
        });settle();
        clickPopup("保存为 IDE 工程副本");
        long end=SystemClock.uptimeMillis()+5000;
        AtomicReference<WorkspaceFiles> current=new AtomicReference<>(tree);
        do {SystemClock.sleep(100);ui(()->current.set(activity.currentFolderTree()));}
        while(current.get()==tree && SystemClock.uptimeMillis()<end);
        WorkspaceFiles copy=current.get();
        check(copy.isLocal()&&activity.projectMode(),"switch to local project mode");
        check(provider.attempts==2,"no further writes requested from provider");
        SketchProject snapshot=new ArduinoWorkspace(copy,null).call();
        check(snapshot.files.size()==3&&snapshot.files.containsKey("src/lights.cpp")&&edited.equals(snapshot.files.get(header)),"copy preserves edits and folders");
        check(new ArduinoWorkspace(tree,null).call().files.get(header).equals(clean),"external header unchanged");
        ui(()->{try{load.invoke(activity,"main.cpp");}catch(Exception e){throw new AssertionError(e);}});
        toolbarBuild();
        ui(()->{
            View action=find("跳到编译错误 · include/lights.h · 第 2 行");
            check(action!=null,"jump to nested header from main");action.performClick();
        });settle();
        ui(()->{
            EditText input=editor(activity.getWindow().getDecorView());
            check(activity.currentFilename().equals(header)&&input.getSelectionStart()==edited.indexOf("#error"),"nested header line selected");
            input.setText(clean);
        });
        toolbarBuild();
        check(progressField("selected")!=null,"recovered project builds after fix");
        WorkspaceFiles reopened=WorkspaceFiles.restore(getTargetContext(),copy.treeUri());
        check(new ArduinoWorkspace(reopened,null).call().files.get(header).equals(clean),"reopened project contains saved fix");
        projectArchives(copy,provider);
        newProjectSettings(copy);
        ui(()->{try{close.invoke(activity);load.invoke(activity,original.getName());activity.showDevicePanel();}
            catch(Exception e){throw new AssertionError(e);}});settle();
        WorkspaceFiles.removeMirror(new File(copy.treeUri().getPath()));
    }
    private WorkspaceFiles createdProject(WorkspaceFiles previous)throws Exception{
        AtomicReference<WorkspaceFiles> current=new AtomicReference<>();
        long deadline=SystemClock.uptimeMillis()+8000;
        do{
            ui(()->current.set(activity.currentFolderTree()));
            if(current.get()!=null&&current.get()!=previous){
                settle();
                return current.get();
            }
            SystemClock.sleep(100);
        }while(SystemClock.uptimeMillis()<deadline);
        throw new AssertionError("new project did not open");
    }
    private void newProjectSettings(WorkspaceFiles previous)throws Exception{
        check(!ArduinoProjects.validName("../sketch")&&ArduinoProjects.validName("我的工程_1"),"project name validation");
        ui(()->find("文件 ▾").performClick());settle();
        clickPopup("新建 Arduino 工程");clickPopup("串口计数");clickPopup("板载彩灯 · GPIO 48");clickPopup("创建");
        WorkspaceFiles tree=createdProject(previous);
        check(tree!=previous&&tree.isLocal()&&activity.projectMode()&&activity.currentFilename().equals("main.cpp"),"template opens in new local project");
        fails(()->ArduinoProjects.create(getTargetContext(),tree.name(),ArduinoProjects.Template.BLANK),"existing project preserved");
        ArduinoWorkspace reader=new ArduinoWorkspace(tree,null);
        SketchProject before=reader.call();
        check(before.units.size()==2&&before.files.containsKey("include/lights.h")&&before.options.logLevel==0,"RGB template ready");
        toolbarBuild();
        check(progressField("selected")!=null,"template firmware selected");
        ui(()->find("文件 ▾").performClick());settle();
        clickPopup("工程设置");
        clickPopup("默认 · 1280 KiB");clickPopup("大应用 · 3072 KiB");
        clickPopup("体积优先 (-Os)");clickPopup("速度优先 (-O2)");
        clickPopup("关闭 (-w)");clickPopup("扩展 (-Wall -Wextra)");
        clickPopup("0 · 关闭");clickPopup("3 · 信息");
        clickPopup("保存");settle();
        SketchProject after=reader.call();
        check(after.options.encode().equals(new ProjectOptions(1,2,3,S3Partition.HUGE_APP).encode()),"settings saved on disk");
        check(progressField("selected")==null&&!before.sha256.equals(after.sha256),"options invalidate firmware");
        fails(()->EmbeddedPanel.verifyProject(reader,before.sha256),"check stale firmware before upload");
        fails(()->ArduinoProjects.saveOptions(tree,ProjectOptions.DEFAULT.encode().getBytes(StandardCharsets.UTF_8),ProjectOptions.DEFAULT),"reject stale options editor");
        toolbarBuild();
        check(progressField("selected")!=null,"configured project builds");
        check(((MergedFirmware)progressField("selected")).partition==S3Partition.HUGE_APP,"pack used requested layout");
        File file=File.createTempFile("m4-", ".zip",getTargetContext().getCacheDir());
        java.nio.file.Files.write(file.toPath(),ArduinoProjects.archive(tree).encode());
        check(ArduinoZip.read(file,false).project().sha256.equals(after.sha256),"archive restores settings");
        java.nio.file.Files.delete(file.toPath());
        ui(()->find("文件 ▾").performClick());settle();
        clickPopup("工程设置");clickPopup("恢复默认");clickPopup("取消");
        check(reader.call().sha256.equals(after.sha256),"cancel leaves settings unchanged");
        ui(()->find("文件 ▾").performClick());settle();
        clickPopup("工程设置");clickPopup("恢复默认");clickPopup("保存");settle();
        check(reader.call().sha256.equals(before.sha256),"defaults restored");
        ui(()->find("文件 ▾").performClick());settle();
        clickPopup("新建 Arduino 工程");clickPopup("串口计数");clickPopup("多标签彩灯 · .ino");clickPopup("创建");
        WorkspaceFiles ino=createdProject(tree);
        String primary=ino.name()+".ino";
        check(ino!=tree&&primary.equals(activity.currentFilename()),"opens primary sketch tab");
        SketchProject sketch=new ArduinoWorkspace(ino,null).call();
        check(sketch.inoTabs.equals(java.util.Arrays.asList(primary,"Effects.ino"))&&sketch.units.size()==1,"sketch ordering");
        File backup=File.createTempFile("ino-", ".zip",getTargetContext().getCacheDir());
        java.nio.file.Files.write(backup.toPath(),ArduinoProjects.archive(ino).encode());
        ArduinoZip restored=ArduinoZip.read(backup,false);
        fails(()->ArduinoZip.read(backup,true),"sketch is not a library");
        WorkspaceFiles second=ArduinoProjects.restore(getTargetContext(),restored);
        check(new ArduinoWorkspace(second,null).call().sha256.equals(sketch.sha256)
                &&ArduinoProjects.entry(second).equals(primary),"ZIP copy preserves sketch order");
        java.nio.file.Files.delete(backup.toPath());
        WorkspaceFiles.removeMirror(new File(second.treeUri().getPath()));
        toolbarBuild();
        check(progressField("selected")!=null,"multi-tab sketch builds");
        cacheAndFirmware();
        AtomicReference<Callable<MergedFirmware>> pendingExport=new AtomicReference<>();
        EmbeddedPanel toolsPanel=panel();
        ui(()->pendingExport.set(toolsPanel.exportImage()));
        check(pendingExport.get()!=null,"firmware remains exportable after clearing cache");
        String clean=sketch.files.get("Effects.ino");
        ino.write(ino.find("Effects.ino"),("// test\n#error M3_TEST_ERROR\n"+clean).getBytes(StandardCharsets.UTF_8));
        fails(()->EmbeddedPanel.verifyProject(new ArduinoWorkspace(ino,null),sketch.sha256),"sibling tab invalidates firmware");
        try{
            pendingExport.get().call();
            throw new AssertionError("stale firmware exported after sibling edit");
        }catch(IOException expected){
            check(expected.getMessage().contains("工程文件已变化"),"recheck sibling tabs after picker");
        }
        toolbarBuild();
        ui(()->{
            check(activity.currentFilename().equals("Effects.ino")
                    && editor(activity.getWindow().getDecorView()).getSelectionStart()==8,"automatic secondary tab and line");
            View action=find("跳到编译错误 · Effects.ino · 第 2 行");
            check(action!=null,"secondary tab error");action.performClick();
        });settle();
        ui(()->{
            EditText input=editor(activity.getWindow().getDecorView());
            check(activity.currentFilename().equals("Effects.ino")&&input.getSelectionStart()==8,"sketch line selected");
            input.setText(clean);
        });
        toolbarBuild();
        check(progressField("selected")!=null,"rebuild from secondary sketch tab");
        ui(()->activity.openCopy(previous,"main.cpp"));settle();
        WorkspaceFiles.removeMirror(new File(ino.treeUri().getPath()));
        WorkspaceFiles.removeMirror(new File(tree.treeUri().getPath()));
    }
    @android.annotation.TargetApi(29)
    private void cacheAndFirmware()throws Exception{
        MergedFirmware image=(MergedFirmware)progressField("selected");
        PackRegistry.Descriptor pack=(PackRegistry.Descriptor)progressField("pack");
        check(EmbeddedPackClient.cache(getTargetContext(),pack,false)==345,"cache populated");
        ui(()->find("文件 ▾").performClick());settle();
        clickPopup("编译与固件");clickPopup("清空增量编译缓存");
        boolean emptyShown=false;
        long cacheDeadline=SystemClock.uptimeMillis()+7000;
        while(SystemClock.uptimeMillis()<cacheDeadline){
            android.view.accessibility.AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow();
            if(root!=null&&!root.findAccessibilityNodeInfosByText("缓存为空").isEmpty()){emptyShown=true;break;}
            SystemClock.sleep(100);
        }
        check(emptyShown,"cache dialog shows empty state");
        check(EmbeddedPackClient.cache(getTargetContext(),pack,false)==0,"IDE clears pack cache");
        check(image==progressField("selected"),"clear retains firmware");
        ContentResolver resolver=getTargetContext().getContentResolver();
        ContentValues values=new ContentValues();
        values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,"fixture-"+System.nanoTime()+".bin");
        values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE,"application/octet-stream");
        android.net.Uri uri=resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
        IntentFilter filter=new IntentFilter(Intent.ACTION_CREATE_DOCUMENT);
        filter.addCategory(Intent.CATEGORY_OPENABLE);filter.addDataType("application/octet-stream");
        ActivityMonitor monitor=addMonitor(filter,new ActivityResult(Activity.RESULT_OK,new Intent().setData(uri)),true);
        try{
            // MediaStore.insert alone does not create the empty document supplied by the picker.
            try(OutputStream empty=resolver.openOutputStream(uri,"wt")){empty.flush();}
            clickPopup("导出固件 BIN");
            boolean verified=false;
            long deadline=SystemClock.uptimeMillis()+8000;
            while(SystemClock.uptimeMillis()<deadline){
                android.view.accessibility.AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow();
                if(root!=null&&!root.findAccessibilityNodeInfosByText("固件导出成功").isEmpty()
                        && !root.findAccessibilityNodeInfosByText(image.sha256).isEmpty()){verified=true;break;}
                SystemClock.sleep(100);
            }
            check(monitor.getHits()==1,"firmware picker");
            check(verified,"export confirmation includes the selected firmware SHA-256");
            clickPopup("确定");
            try(InputStream in=resolver.openInputStream(uri)){
                check(java.util.Arrays.equals(image.copyBytes(),ArduinoZip.bytes(in,image.length())),"exact BIN");
            }
            fails(()->ArduinoProjectActions.writeVerified(resolver,uri,new byte[]{1}),"reject overwrite");
            try(InputStream in=resolver.openInputStream(uri)){
                check(java.util.Arrays.equals(image.copyBytes(),ArduinoZip.bytes(in,image.length())),"existing BIN unchanged");
            }
            removeMonitor(monitor);
            monitor=null;
            importRoundTrip(uri,image);
        }finally{if(monitor!=null)removeMonitor(monitor);resolver.delete(uri,null,null);}
    }
    private void pickFirmware(android.net.Uri uri,String expected,String button)throws Exception{
        IntentFilter filter=new IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
        filter.addCategory(Intent.CATEGORY_OPENABLE);filter.addDataType("*/*");
        ActivityMonitor monitor=addMonitor(filter,new ActivityResult(Activity.RESULT_OK,new Intent().setData(uri)),true);
        try{
            ui(()->find("固件").performClick());settle();
            clickPopup("导入固件 BIN");
            long deadline=SystemClock.uptimeMillis()+10000;
            boolean found=false;
            do{
                android.view.accessibility.AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow();
                if(root!=null&&!root.findAccessibilityNodeInfosByText(expected).isEmpty()){found=true;break;}
                SystemClock.sleep(100);
            }while(SystemClock.uptimeMillis()<deadline);
            check(monitor.getHits()==1&&found,"firmware preview or error: "+expected);
            check(progressField("selected")==null,"no automatic selection during preview or after failure");
            clickPopup(button);
        }finally{removeMonitor(monitor);}
    }
    private void importRoundTrip(android.net.Uri uri,MergedFirmware image)throws Exception{
        EmbeddedPanel panel=panel();
        String source=activity.currentSource(),path=activity.currentFilename();
        pickFirmware(uri,image.sha256,"取消");
        check(progressField("selected")==null,"dismissed preview clears prior selection");
        pickFirmware(uri,image.sha256,"选择此固件");
        MergedFirmware imported=(MergedFirmware)progressField("selected");
        check(imported!=null&&imported.sha256.equals(image.sha256)&&panel.imported(),"export and reimport exact firmware");
        check(panel.firmwareOrigin().contains("fixture-")&&progressField("projectReader")==null,"import has independent origin");
        ui(()->find("固件").performClick());settle();
        android.view.accessibility.AccessibilityNodeInfo preview=getUiAutomation().getRootInActiveWindow();
        check(preview!=null&&!preview.findAccessibilityNodeInfosByText(image.sha256.substring(0,12)).isEmpty(),
                "firmware shortcut displays selected digest");
        check(!preview.findAccessibilityNodeInfosByText("核对设备并烧录").isEmpty(),"firmware still requires a separate upload action");
        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);settle();
        check(!panel.active()&&source.equals(activity.currentSource())&&path.equals(activity.currentFilename()),"no USB or editor change on import");
        ui(()->find("文件 ▾").performClick());settle();
        clickPopup("编译与固件");clickPopup("取消选择导入固件");
        check(progressField("selected")==null&&!panel.imported(),"deselect without deleting file");
        pickFirmware(uri,image.sha256,"选择此固件");
        try(OutputStream out=getTargetContext().getContentResolver().openOutputStream(uri,"wt")){
            out.write(new byte[]{1,2,3});
        }
        check(((MergedFirmware)progressField("selected")).sha256.equals(image.sha256),"import uses immutable bytes");
        pickFirmware(uri,"4 MiB 完整合并固件","确定");
        check(progressField("selected")==null&&!panel.imported(),"truncated replacement cannot fall back");
        ui(()->{
            long stale=panel.beginImport();
            panel.invalidateBuild();
            check(!panel.selectImport(stale,"stale.bin",image),"stale preview rejected");
            check(panel.selectImport(panel.beginImport(),"import.bin",image),"new preview accepted");
            editor(activity.getWindow().getDecorView()).setText(source+"\n// edit\n");
            check(!panel.imported()&&panel.exportImage()==null,"editing clears imported image");
            editor(activity.getWindow().getDecorView()).setText(source);
        });
        toolbarBuild();
        check(!panel.imported()&&progressField("projectReader")!=null,"project build restores source validation");
    }
    private void zip(File target,String... entries)throws Exception{
        try(java.util.zip.ZipOutputStream out=new java.util.zip.ZipOutputStream(new FileOutputStream(target))){
            for(int i=0;i<entries.length;i+=2){
                out.putNextEntry(new java.util.zip.ZipEntry(entries[i]));
                out.write(entries[i+1].getBytes(StandardCharsets.UTF_8));out.closeEntry();
            }
        }
    }
    @android.annotation.TargetApi(29)
    private void selectZip(File file,boolean library,String button)throws Exception{
        selectZip(file,library,button,false);
    }
    private void selectZip(File file,boolean library,String button,boolean example)throws Exception{
        ContentResolver resolver=getTargetContext().getContentResolver();
        ContentValues values=new ContentValues();
        values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,"pocket-test-"+System.nanoTime()+".zip");
        values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE,"application/zip");
        android.net.Uri uri=resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
        check(uri!=null,"temporary picker ZIP created");
        try{
            try(OutputStream out=resolver.openOutputStream(uri,"wt")){out.write(java.nio.file.Files.readAllBytes(file.toPath()));}
            IntentFilter filter=new IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
            filter.addCategory(Intent.CATEGORY_OPENABLE);filter.addDataType("*/*");
            ActivityMonitor monitor=addMonitor(filter,new ActivityResult(Activity.RESULT_OK,new Intent().setData(uri)),true);
            try{
                ui(()->find("文件 ▾").performClick());settle();
                if(library){clickPopup("工程库");clickPopup("从 ZIP 导入 C/C++ 库");}
                else clickPopup(example?"从库 ZIP 打开示例":"导入工程 ZIP");
                // A popup's click may be delivered after its dismissal animation.
                // Keep the monitor installed until OPEN_DOCUMENT has actually run.
                long deadline=SystemClock.uptimeMillis()+4000;
                while(monitor.getHits()==0 && SystemClock.uptimeMillis()<deadline)SystemClock.sleep(50);
                check(monitor.getHits()==1,"system file request intercepted");
                clickPopup(button);
                if(button.equals("安装到当前工程"))clickPopup("确定");
            }finally{removeMonitor(monitor);}
        }finally{resolver.delete(uri,null,null);}
    }
    private void libraryMenu(String label)throws Exception{
        ui(()->find("文件 ▾").performClick());settle();
        clickPopup("工程库");clickPopup(label);
    }
    private void duplicateAndMove()throws Exception{
        Context ctx=getTargetContext();
        String id="Copy"+System.nanoTime();
        for(ArduinoProjects.Template template:new ArduinoProjects.Template[]{ArduinoProjects.Template.REPORT,ArduinoProjects.Template.COUNTER,
                ArduinoProjects.Template.BUTTON,ArduinoProjects.Template.ADC,ArduinoProjects.Template.TASK}){
            WorkspaceFiles sample=ArduinoProjects.create(ctx,id+template.name(),template);
            check(ArduinoProjects.archive(sample).project().files.get("main.cpp").contains("void loop()"),"new template "+template);
            WorkspaceFiles.removeMirror(new File(sample.treeUri().getPath()));
        }
        WorkspaceFiles mixed=ArduinoProjects.create(ctx,id+"C",ArduinoProjects.Template.MIXED);
        check(ArduinoProjects.archive(mixed).project().usesC(),"mixed template has C unit");
        File mixedZip=File.createTempFile("c17-",".zip",ctx.getCacheDir());
        java.nio.file.Files.write(mixedZip.toPath(),ArduinoProjects.archive(mixed).encode());
        check(ArduinoZip.read(mixedZip,false).project().files.containsKey("src/waves.c"),"C source survives export and import");
        java.nio.file.Files.delete(mixedZip.toPath());
        File unit=new File(mixed.treeUri().getPath(),"src/waves.c");
        String cSource=new String(java.nio.file.Files.readAllBytes(unit.toPath()),StandardCharsets.UTF_8);
        java.nio.file.Files.write(unit.toPath(),"#include \"waves.h\"\nM3_TEST_ERROR\n".getBytes(StandardCharsets.UTF_8));
        ui(()->activity.openCopy(mixed,"main.cpp"));settle();toolbarBuild();
        check(progressField("selected")==null&&activity.currentFilename().equals("src/waves.c"),"automatic jump to C file");
        ui(()->editor(activity.getWindow().getDecorView()).setText(cSource));toolbarBuild();
        check(progressField("selected")!=null&&activity.currentFilename().equals("src/waves.c"),"compile mixed project from C tab");
        WorkspaceFiles original=ArduinoProjects.create(ctx,id,ArduinoProjects.Template.INO);
        File file=File.createTempFile("copy-test-",".zip",ctx.getCacheDir());
        zip(file,"BackupLib/src/Backup.h","#pragma once\n","BackupLib/library.properties","name=BackupLib\n");
        ArduinoProjects.install(original,ArduinoZip.read(file,true));
        ArduinoProjects.toggle(original,"BackupLib",false);
        java.nio.file.Files.delete(file.toPath());
        String main=id+".ino";
        ui(()->activity.openCopy(original,main));settle();
        ui(()->{
            editor(activity.getWindow().getDecorView()).append("\n// copy test\n");
            find("文件 ▾").performClick();
        });settle();
        clickPopup("管理工程");clickPopup("工程另存为");clickPopup("保存副本");
        WorkspaceFiles copy=createdProject(original);
        check(copy.name().equals(id+"_副本")&&activity.currentFilename().equals(copy.name()+".ino"),"primary tab renamed");
        check(activity.currentSource().contains("// copy test")&&original.find(main)!=null,"last edits copied and original retained");
        check(Boolean.FALSE.equals(ArduinoProjects.libraries(copy).get("BackupLib")),"includes disabled libraries");
        ArduinoProjects.toggle(copy,"BackupLib",true);
        check(!ArduinoProjects.libraries(original).get("BackupLib"),"copy library state independent");
        fails(()->ArduinoProjectFiles.duplicate(ctx,original,copy.name(),main),"duplicate collision");
        fails(()->ArduinoProjectFiles.duplicate(ctx,original,"../escape",main),"invalid project name");
        fails(()->ArduinoProjectFiles.move(copy,"Effects.ino","../Effects.ino"),"reject parent traversal");
        fails(()->ArduinoProjectFiles.move(copy,copy.name()+".ino","New.ino"),"protect primary");
        fails(()->ArduinoProjectFiles.move(copy,"Effects.ino",copy.name()+".ino"),"protect existing tab");
        fails(()->ArduinoProjectFiles.move(copy,"Effects.ino","src/Effects.ino"),"require root sketch");
        WorkspaceFiles rgb=ArduinoProjects.create(ctx,"RGB"+id,ArduinoProjects.Template.RGB);
        ui(()->activity.openCopy(rgb,"src/lights.cpp"));settle();
        String source=activity.currentSource();
        ui(()->find("文件 ▾").performClick());settle();
        clickPopup("管理工程");clickPopup("移动或重命名");
        android.view.accessibility.AccessibilityNodeInfo active=getUiAutomation().getRootInActiveWindow();
        Bundle text=new Bundle();
        text.putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"src/new/led.cpp");
        boolean filled=false;
        for(android.view.accessibility.AccessibilityNodeInfo node:active.findAccessibilityNodeInfosByText("src/lights.cpp")){
            if(node.isEditable())filled=node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT,text);
        }
        check(filled,"editable target path");clickPopup("确认移动");
        long deadline=SystemClock.uptimeMillis()+4000;
        while(!activity.currentFilename().equals("src/new/led.cpp")&&SystemClock.uptimeMillis()<deadline)SystemClock.sleep(100);
        settle();
        check(activity.currentFilename().equals("src/new/led.cpp")&&activity.currentSource().equals(source),"move preserves contents");
        check(rgb.find("src/lights.cpp")==null&&rgb.find("src/new/led.cpp")!=null,"path changed on disk");
        fails(()->ArduinoProjectFiles.move(rgb,"src/new/led.cpp","main.cpp"),"reject overwrite");
        fails(()->ArduinoProjectFiles.move(rgb,"src/new/led.cpp","libraries/New/src/Z.cpp"),"block library injection");
        fails(()->ArduinoProjectFiles.move(rgb,"src/new/led.cpp","Z.h"),"block extension change");
        check(ArduinoProjects.archive(rgb).project().units.contains("src/new/led.cpp"),"archive includes moved source");
        toolbarBuild();
        check(progressField("selected")!=null,"can build after moving source");
        MergedFirmware selected=(MergedFirmware)progressField("selected");
        String rows=ArduinoProjectActions.partitionRows(selected);
        check(rows.contains("0x010000")&&rows.contains("1280 KiB")&&rows.contains("app1")&&rows.contains("1408 KiB"),"default partition detail");
        byte[] bytes=selected.copyBytes();
        for(S3Partition p:S3Partition.values()){
            byte[] table=p.table();System.arraycopy(table,0,bytes,0x8000,table.length);
            String textRows=ArduinoProjectActions.partitionRows(new MergedFirmware(bytes));
            check(textRows.contains("app1")==p.dual&&textRows.contains(p.fsSize/1024+" KiB"),"partition detail "+p.key);
        }
        ui(()->find("文件 ▾").performClick());settle();clickPopup("编译与固件");clickPopup("固件详情");
        getUiAutomation().waitForIdle(180,4000);
        android.view.accessibility.AccessibilityNodeInfo detail=getUiAutomation().getRootInActiveWindow();
        check(!detail.findAccessibilityNodeInfosByText("应用分区剩余").isEmpty(),"firmware capacity visible");
        clickPopup("关闭");check(progressField("selected")==selected&&!panel().active(),"view details without changing firmware or opening USB");
        archiveFlow(selected);
    }
    private void openSnapshots()throws Exception{
        ui(()->find("文件 ▾").performClick());settle();clickPopup("编译与固件");clickPopup("本机固件存档");
    }
    private void archiveFlow(MergedFirmware selected)throws Exception{
        FirmwareArchive store=new FirmwareArchive(getTargetContext().getNoBackupFilesDir());
        String source=activity.currentSource();
        check(store.entries().isEmpty(),"dedicated emulator has no prior snapshots");
        openSnapshots();clickPopup("保存当前固件");clickPopup("保存");
        clickPopup("关闭");
        check(store.entries().size()==1,"saved to no-backup directory");
        FirmwareArchive.Entry entry=store.entries().get(0);
        check(store.load(entry).sha256.equals(selected.sha256),"archive matches selected image");
        openSnapshots();clickPopup(entry.name);clickPopup("与当前固件比对");clickPopup("关闭");
        check(progressField("selected")==selected,"local compare keeps selection");
        openSnapshots();clickPopup(entry.name);clickPopup("查看并选择固件");clickPopup("取消");
        check(progressField("selected")==selected,"cancel preview keeps previous image");
        openSnapshots();clickPopup(entry.name);clickPopup("查看并选择固件");clickPopup("选择此固件");
        check(panel().imported()&&panel().firmwareOrigin().contains(entry.name)&&!panel().active(),"select from archive never starts USB");
        check(activity.currentSource().equals(source),"archive load leaves project unchanged");
        openSnapshots();clickPopup(entry.name);clickPopup("删除存档");clickPopup("取消");
        check(store.entries().size()==1,"cancel preserves archive");
        openSnapshots();clickPopup(entry.name);clickPopup("删除存档");clickPopup("确认删除");clickPopup("关闭");
        check(store.entries().isEmpty()&&panel().imported(),"delete only affects saved copy");
    }
    private void insertSuggestion(String input,String expected)throws Exception{
        java.lang.reflect.Field field=WorkbenchActivity.class.getDeclaredField("completions");field.setAccessible(true);
        EditorCompletionPopup popup=(EditorCompletionPopup)field.get(activity);
        ui(()->{
            EditText code=editor(activity.getWindow().getDecorView());
            code.requestFocus();code.setText(input.replace("|",""));code.setSelection(input.indexOf('|'));
        });
        AtomicBoolean inserted=new AtomicBoolean();
        long deadline=SystemClock.uptimeMillis()+3500;
        while(!inserted.get()&&SystemClock.uptimeMillis()<deadline){
            SystemClock.sleep(75);
            ui(()->inserted.set(popup.onKey(KeyEvent.KEYCODE_ENTER,new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_ENTER))));
        }
        ui(()->{
            check(inserted.get(),"completion popup visible "+input);
            check(activity.currentSource().equals(expected.replace("|","")),"completion text "+activity.currentSource());
            check(activity.currentCursor()==expected.indexOf('|'),"caret placed correctly");
        });
    }
    private void symbols()throws Exception{
        WorkspaceFiles tree=ArduinoProjects.create(getTargetContext(),"Hints"+System.nanoTime(),ArduinoProjects.Template.RGB);
        ui(()->activity.openCopy(tree,"main.cpp"));settle();
        String original=activity.currentSource();
        insertSuggestion("Serial.printl|","Serial.println(|)");
        insertSuggestion("digitalWri|","digitalWrite(|)");
        insertSuggestion("ESP.getChipM|","ESP.getChipModel(|)");
        insertSuggestion("#include <lig|>","#include <lights.h|>");
        insertSuggestion("showCo|","showColor(|)");
        insertSuggestion("kLedP|","kLedPin|");
        ui(()->{
            EditText code=editor(activity.getWindow().getDecorView());
            code.setText(original);code.setSelection(original.indexOf("showColor")+2);
            find("文件 ▾").performClick();
        });settle();
        clickPopup("查找符号");clickPopup("跳到定义");clickPopup("src/lights.cpp · 4 行\n(unsigned step)");settle();
        check(activity.currentFilename().equals("src/lights.cpp"),"definition opens original file");
        check(activity.currentSource().substring(activity.currentCursor()).startsWith("void showColor"),"definition line");
        ui(()->{
            EditText code=editor(activity.getWindow().getDecorView());
            code.setSelection(activity.currentSource().indexOf("showColor")+1);
            find("文件 ▾").performClick();
        });settle();
        clickPopup("查找符号");clickPopup("查找引用");clickPopup("main.cpp · 10 行\nshowColor(step);");settle();
        check(activity.currentFilename().equals("main.cpp")&&activity.currentSource().equals(original),"reference preserves source");
    }
    private void tinyIndex()throws Exception{
        ArduinoCatalog catalog=new ArduinoCatalog(new File(getTargetContext().getCacheDir(),"tiny-index-test.db"));
        org.json.JSONArray libraries=new org.json.JSONArray();
        byte[] bytes={5,6,7};
        String hash=MergedFirmware.hex(MergedFirmware.digest("SHA-256",bytes));
        for(String version:new String[]{"1.10.0","1.9.0","2.0.0","3.0.0"}){
            libraries.put(new JSONObject().put("name","Demo").put("version",version)
                    .put("url",version.startsWith("3")?"https://invalid.example/demo.zip":"https://downloads.arduino.cc/libraries/demo.zip")
                    .put("architectures",new JSONArray().put(version.startsWith("2")?"avr":"esp32"))
                    .put("size",3).put("checksum","SHA-256:"+hash));
        }
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(java.util.zip.GZIPOutputStream gzip=new java.util.zip.GZIPOutputStream(out)){
            gzip.write(new JSONObject().put("libraries",libraries).toString().getBytes(StandardCharsets.UTF_8));
        }
        check(catalog.build(out.toByteArray())==2,"filter URL and architecture");
        check(catalog.build(out.toByteArray())==2,"atomic replacement");
        fails(()->catalog.build(new byte[]{1}),"failed update");
        check(catalog.search("demo").get(0).equals("Demo"),"old index available");
        ArduinoCatalog.Release latest=catalog.versions("demo").get(0);
        check(latest.version.equals("1.10.0"),"numeric ordering");
        ArduinoDependencies.Need dependency=new ArduinoDependencies.Need("demo",null);
        dependency.requirements.add(">=1.8 && <1.10");
        check(catalog.compatible(dependency).size()==1&&catalog.compatible(dependency).get(0).version.equals("1.9.0"),"compatible older release");
        dependency.requirements.add("!=1.9");
        check(catalog.compatible(dependency).isEmpty(),"conflicting rules never suggest an incompatible version");
        latest.verify(bytes);
        fails(()->latest.verify(new byte[]{5,6,8}),"mismatched hash");
        fails(()->latest.verify(new byte[0]),"mismatched length");
    }
    private void catalogFiles()throws Exception{
        Context ctx=getTargetContext();
        File dir=new File(ctx.getFilesDir(),"m9-fixtures");
        ArduinoCatalog index=new ArduinoCatalog(ctx);
        byte[] gzip=java.nio.file.Files.readAllBytes(new File(dir,"library_index.json.gz").toPath());
        int count=index.build(gzip);
        check(count>1000,"loaded official catalog");
        fails(()->index.build(new byte[]{1,2}),"corrupt refresh refused");
        check(index.search("bounce2").get(0).equals("Bounce2"),"search after failed refresh");
        check(!ArduinoCatalog.allowed("https://downloads.arduino.cc.evil.example/libraries/x.zip")
                &&!ArduinoCatalog.allowed("http://downloads.arduino.cc/libraries/x.zip"),"reject untrusted sources");
        WorkspaceFiles project=ArduinoProjects.create(ctx,"Catalog"+System.nanoTime(),ArduinoProjects.Template.SERIAL);
        StringBuilder summary=new StringBuilder("Catalog releases "+count+"\n");
        for(String lib:new String[]{"Bounce2","SimpleTimer","AceButton","ArduinoJson"}){
            ArduinoCatalog.Release release=index.versions(lib).stream()
                    .filter(r->new File(dir,lib+"-"+r.version+".zip").isFile()).findFirst().get();
            File file=new File(dir,lib+"-"+release.version+".zip");
            byte[] data=java.nio.file.Files.readAllBytes(file.toPath());
            ArduinoZip zip=ArduinoProjectActions.onlineArchive(ctx.getCacheDir(),release,data);
            check(zip.library&&zip.files.containsKey("library.properties"),"parse "+lib);
            data[5]^=1;
            fails(()->release.verify(data),"reject tampered "+lib);
            ArduinoProjects.install(project,zip);
            summary.append(lib+" "+release.version+" files "+zip.files.size()+" examples "+zip.exampleRoots.size()+"\n");
        }
        SketchProject snapshot=ArduinoProjects.archive(project).project();
        check(snapshot.files.size()>128&&snapshot.libraryRoots.size()==4,"all four libraries in large project");
        check(SketchProject.read(new ByteArrayInputStream(snapshot.encode())).sha256.equals(snapshot.sha256),"large project wire round trip");
        ui(()->activity.openCopy(project,"main.cpp"));settle();
        libraryMenu("Arduino 在线库");clickPopup("搜索");clickPopup("重新搜索");clickPopup("关闭");
        java.nio.file.Files.write(new File(dir,"installed.zip").toPath(),ArduinoProjects.archive(project).encode());
        java.nio.file.Files.write(new File(dir,"summary.txt").toPath(),summary.toString().getBytes(StandardCharsets.UTF_8));
    }
    private void boardLibraries(PackRegistry.Descriptor pack)throws Exception{
        Context ctx=getTargetContext();
        String id="M18"+System.nanoTime();
        WorkspaceFiles project=ArduinoProjects.create(ctx,id,ArduinoProjects.Template.SERIAL);
        File dir=new File(project.treeUri().getPath());
        java.nio.file.Files.write(new File(dir,"main.cpp").toPath(),
                "#include <SD.h>\n#include <Wire.h>\nvoid setup(){}\nvoid loop(){}\n".getBytes(StandardCharsets.UTF_8));
        ui(()->activity.openCopy(project,"main.cpp"));settle();
        BoardLibraries catalog=new BoardLibraries(ctx,pack);
        boolean[] hints=catalog.suggestions(project);
        check(hints[BoardLibraries.NAMES.indexOf("Wire")]&&hints[BoardLibraries.NAMES.indexOf("SD")]
                &&!hints[BoardLibraries.NAMES.indexOf("SPI")],"source hints only");
        java.util.Set<String> selected=new java.util.LinkedHashSet<>(java.util.Arrays.asList("SD","Wire"));
        BoardLibraries.Plan initial=catalog.plan(project,selected);
        check(initial.additions.size()==4&&initial.description().contains("SPI")&&initial.description().contains("FS"),"SD dependency closure");
        libraryMenu("开发板内置库");clickPopup("核对安装");clickPopup("取消");
        check(ArduinoProjects.libraries(project).isEmpty(),"cancel multi-install");
        libraryMenu("检查工程依赖");clickPopup("内置库");clickPopup("核对安装");clickPopup("确认安装");clickPopup("确定");
        check(ArduinoProjects.libraries(project).size()==4,"install dependencies after approval");
        String codeBefore=activity.currentSource();
        libraryMenu("插入头文件");clickPopup("取消");
        check(codeBefore.equals(activity.currentSource()),"cancel inserting header");
        libraryMenu("插入头文件");clickPopup("FS.h · FS");
        check(("#include <FS.h>\n"+codeBefore).equals(activity.currentSource()),"insert library header into active editor");
        check(project.find("libraries/SD/src/sd_diskio_crc.c")!=null,"real C17 unit from Arduino SD");
        check(project.find("libraries/Wire/LICENSE.txt")!=null&&project.find("libraries/Wire/NOTICE.txt")!=null,"retain notices");
        fails(()->catalog.install(project,initial),"stale plan refuses reuse");
        check(catalog.plan(project,selected).additions.isEmpty(),"reuse installed versions");
        toolbarBuild();check(progressField("selected")!=null,"fixture accepts SD and Wire project");
        ArduinoProjects.toggle(project,"SPI",false);
        fails(()->catalog.plan(project,selected),"do not silently enable disabled dependency");
        ArduinoProjects.toggle(project,"SPI",true);
        java.util.Set<String> all=new java.util.LinkedHashSet<>(BoardLibraries.NAMES);
        File conflict=new File(dir,"Preferences.h");
        java.nio.file.Files.write(conflict.toPath(),new byte[0]);
        fails(()->catalog.plan(project,all),"detect public header conflict");
        java.nio.file.Files.delete(conflict.toPath());
        BoardLibraries.Plan rest=catalog.plan(project,all);
        check(rest.additions.size()==10&&rest.existing.size()==4,"install only missing libraries");
        catalog.install(project,rest);
        ArduinoZip snapshot=ArduinoProjects.archive(project);
        check(snapshot.project().libraryRoots.size()==14,"all built-ins are project-local");
        File backup=File.createTempFile("board-snapshot-",".zip",ctx.getCacheDir());
        java.nio.file.Files.write(backup.toPath(),snapshot.encode());
        ArduinoZip imported=ArduinoZip.read(backup,false);
        check(imported.project().sha256.equals(snapshot.project().sha256),"round trip 14 libraries");
        check(imported.files.containsKey("libraries/HTTPClient/LICENSE.txt"),"zip keeps license");
        java.nio.file.Files.delete(backup.toPath());
        ui(()->activity.openCopy(project,"main.cpp"));settle();
        String sourceCode=activity.currentSource();
        insertSuggestion("Wire.beginT|","Wire.beginTransmission(|)");
        insertSuggestion("SD.cardS|","SD.cardSize(|)");
        insertSuggestion("WiFi.scanNetw|","WiFi.scanNetworks(|)");
        insertSuggestion("Preferences cfg;\ncfg.putUIn|","Preferences cfg;\ncfg.putUInt(|)");
        ui(()->editor(activity.getWindow().getDecorView()).setText(sourceCode));
        fails(()->ArduinoProjects.create(ctx,id+"Legacy",ArduinoProjects.Template.I2C),"reject unsupported pack");
        check(!new File(WorkspaceFiles.copies(ctx),id+"Legacy").exists(),"no partial project");
        int templates=0;
        for(ArduinoProjects.Template t:ArduinoProjects.Template.values()){
            if(t.boardLibrary()==null)continue;
            WorkspaceFiles example=ArduinoProjects.create(ctx,id+t.folder,t,pack);
            int expected=t==ArduinoProjects.Template.SD_INFO?3:t==ArduinoProjects.Template.RADIO?2:1;
            check(ArduinoProjects.archive(example).project().libraryRoots.size()==expected,"bundled dependencies "+t.folder);
            check(example.find("libraries/"+t.boardLibrary()+"/LICENSE.txt")!=null,"license "+t.folder);
            check(java.util.Arrays.equals(catalog.suggestions(example),new boolean[BoardLibraries.NAMES.size()]),"no missing headers "+t.folder);
            templates++;
        }
        check(templates==5,"all hardware examples");
        offlineLibraries(ctx,catalog,id);
    }
    private void offlineLibraries(Context ctx,BoardLibraries board,String id)throws Exception{
        LibraryShelf shelf=new LibraryShelf(ctx);
        WorkspaceFiles source=ArduinoProjects.create(ctx,"Base"+id,ArduinoProjects.Template.SERIAL);
        WorkspaceFiles target=ArduinoProjects.create(ctx,"Target"+id,ArduinoProjects.Template.SERIAL);
        File file=File.createTempFile("batch-",".zip",ctx.getCacheDir());
        zip(file,"LocalBridge/src/Bridge.h","#include <SD.h>\n","LocalBridge/library.properties",
                "name=Bridge"+id+"\nversion=1.1.0\narchitectures=esp32\ndepends=SD (>=3)\n");
        ArduinoProjects.install(source,ArduinoZip.read(file,true));
        shelf.save(source,LibraryShelf.installed(source).get(0));
        LibraryShelf.Saved saved=shelf.list().stream().filter(s->s.info.name.equals("Bridge"+id)).findFirst().get();
        try{
            zip(file,"Entry/src/Entry.h","#include <Bridge.h>\n","Entry/library.properties",
                    "name=Entry\nversion=1.0.0\ndepends=Bridge"+id+" (>=1)\n");
            ArduinoProjects.install(target,ArduinoZip.read(file,true));
            OfflineLibraries preview=new OfflineLibraries(target,shelf,board);
            check(preview.additions.size()==4&&preview.description().contains("内置 · SPI")
                    &&preview.description().contains("本机 · Bridge"+id),"local to SD to SPI/FS");
            File header=new File(saved.dir,"src/Bridge.h");
            java.nio.file.Files.write(header.toPath(),"// edited\n#include <SD.h>\n".getBytes(StandardCharsets.UTF_8));
            fails(()->preview.install(target,shelf,board),"revalidate saved source, not just its version");
            check(ArduinoProjects.libraries(target).size()==1,"no partial copies");
            ui(()->activity.openCopy(target,"main.cpp"));settle();
            libraryMenu("离线补齐依赖");clickPopup("取消");
            check(ArduinoProjects.libraries(target).size()==1,"cancel offline preview");
            libraryMenu("离线补齐依赖");clickPopup("确认补齐");clickPopup("确定");
            check(ArduinoProjects.libraries(target).size()==5,"approve offline preview");
            check(new OfflineLibraries(target,shelf,board).additions.isEmpty(),"nested dependencies resolved");
            ArduinoProjects.toggle(target,"FS",false);
            fails(()->new OfflineLibraries(target,shelf,board),"do not reactivate a disabled transitive dependency");
        }finally{
            shelf.delete(saved);
            java.nio.file.Files.deleteIfExists(file.toPath());
        }
    }
    private void libraryVersions()throws Exception{
        Context ctx=getTargetContext();
        String id="L"+System.nanoTime();
        WorkspaceFiles project=ArduinoProjects.create(ctx,"M9"+id,ArduinoProjects.Template.SERIAL);
        ui(()->activity.openCopy(project,"main.cpp"));settle();
        File file=File.createTempFile("m9-", ".zip",ctx.getCacheDir());
        LibraryShelf shelf=new LibraryShelf(ctx);
        String props="name="+id+"\nversion=1.0.0\narchitectures=esp32\ndepends=Other Lib (>=1.1.0)\n";
        zip(file,"Demo/src/Demo.h","#pragma once\n","Demo/library.properties",props,"Demo/LICENSE","keep");
        selectZip(file,true,"确定");
        ArduinoLibrary old=LibraryShelf.installed(project).get(0);
        check(old.title().equals(id+" · 1.0.0")&&old.headers.contains("Demo.h"),"manifest metadata");
        ArduinoZip original=LibraryShelf.snapshot(project,old);
        String report=ArduinoLibrary.report(java.util.Collections.singleton(old),ArduinoProjects.archive(project).files);
        check(report.contains("Other Lib")&&report.contains("工程中未找到"),"missing declared dependency");
        check(ArduinoLibrary.requirement(">=1.9","1.10.0").isEmpty()&&!ArduinoLibrary.requirement(">=2","1.10.0").isEmpty(),"numeric version comparison");
        check(ArduinoLibrary.requirement(">1 && <3","2.0.0").isEmpty(),"compound constraints");
        check(ArduinoLibrary.requirement("^2","2.0.0").equals("需核对版本"),"unknown constraint is not silently accepted");
        libraryMenu("检查工程依赖");clickPopup("关闭");
        zip(file,"Demo-2/src/Arduino.h","#pragma once\n","Demo-2/library.properties",props);
        fails(()->shelf.change(project,old,original,ArduinoZip.read(file,true)),"reject conflicting update");
        check(LibraryShelf.same(original,LibraryShelf.snapshot(project,old)),"conflict leaves original untouched");
        File header=new File(project.treeUri().getPath(),"libraries/Demo/src/Demo.h");
        java.nio.file.Files.write(header.toPath(),"// local edit\n".getBytes(StandardCharsets.UTF_8));
        fails(()->shelf.change(project,old,original,null),"changed files invalidate uninstall");
        ArduinoZip before=LibraryShelf.snapshot(project,old);
        zip(file,"Demo-2/src/Demo.h","// v2\n","Demo-2/library.properties",props.replace("1.0.0","2.0.0"));
        selectZip(file,true,"取消");
        check(LibraryShelf.same(before,LibraryShelf.snapshot(project,old)),"cancel update");
        selectZip(file,true,"确认替换");clickPopup("确定");
        ArduinoLibrary updated=LibraryShelf.installed(project).get(0);
        check(updated.version.equals("2.0.0")&&updated.folder.equals("Demo"),"versioned ZIP replaces in original folder");
        LibraryShelf.Saved saved=shelf.list().stream().filter(s->s.info.name.equals(id)).findFirst().get();
        check(LibraryShelf.same(before,shelf.load(saved)),"replacement preserves edited files and license");
        libraryMenu("已启用 · "+updated.title());clickPopup("停用");clickPopup("确定");
        java.util.Map<String,byte[]> files=new java.util.HashMap<>();
        files.put("main.cpp","#include <Demo.h>\n".getBytes(StandardCharsets.UTF_8));
        check(ArduinoLibrary.report(LibraryShelf.installed(project),files).contains("已停用"),"detect disabled header");
        libraryMenu("已停用 · "+updated.title());clickPopup("卸载");clickPopup("确认卸载");clickPopup("确定");
        check(ArduinoProjects.libraries(project).isEmpty(),"disabled library removed");
        libraryMenu("本机库");clickPopup(saved.title());clickPopup("安装到工程");clickPopup("确定");
        check(LibraryShelf.same(before,LibraryShelf.snapshot(project,old)),"restore exact contents");
        libraryMenu("已启用 · "+old.title());clickPopup("保存到本机库");
        check(shelf.save(project,old)==LibraryShelf.SaveResult.IDENTICAL,"repeat of automatic backup skipped");
        check(shelf.list().stream().filter(s->s.info.name.equals(id)).count()==2,"two distinct versions");
        WorkspaceFiles second=ArduinoProjects.create(ctx,"Another"+id,ArduinoProjects.Template.SERIAL);
        ArduinoProjects.install(second,shelf.load(saved));
        java.nio.file.Files.write(header.toPath(),"// isolated\n".getBytes(StandardCharsets.UTF_8));
        check(LibraryShelf.same(before,LibraryShelf.snapshot(second,old)),"independent project copies");
        check(shelf.save(project,old)==LibraryShelf.SaveResult.VARIANT,"same version with local edits retained");
        check(shelf.save(project,old)==LibraryShelf.SaveResult.IDENTICAL,"second save of edits skipped");
        check(shelf.list().stream().filter(s->s.info.name.equals(id)).count()==3,"no extra copies");
        check(LibraryShelf.same(before,shelf.load(saved)),"earlier archive untouched");
        for(LibraryShelf.Saved entry:shelf.list())if(entry.info.name.equals(id))shelf.delete(entry);
        check(LibraryShelf.same(before,LibraryShelf.snapshot(second,old)),"shelf deletion leaves installed copies");
        zip(file,"Helper/src/Other.h","#pragma once\n","Helper/library.properties","name=Other Lib\nversion=1.1.0\narchitectures=*\n");
        ArduinoProjects.install(second,ArduinoZip.read(file,true));
        ArduinoLibrary helper=LibraryShelf.installed(second).stream().filter(s->s.name.equals("Other Lib")).findFirst().get();
        shelf.save(second,helper);
        check(shelf.save(second,helper)==LibraryShelf.SaveResult.IDENTICAL,"repeat manual save skipped");
        LibraryShelf.Saved cached=shelf.list().stream().filter(s->s.info.name.equals("Other Lib")).findFirst().get();
        long count=shelf.list().size();
        shelf.change(second,helper,LibraryShelf.snapshot(second,helper),null);
        check(shelf.list().size()==count&&shelf.load(cached).files.containsKey("src/Other.h"),"uninstall reuses exact backup");
        libraryMenu("检查工程依赖");
        check(!getUiAutomation().getRootInActiveWindow().findAccessibilityNodeInfosByText("Other Lib · 本机可安装 1.1.0").isEmpty(),
                "dependency report shows matching saved version before opening details");
        clickPopup("处理依赖");clickPopup("Other Lib · 工程中未找到");
        clickPopup("本机 · "+cached.title());clickPopup("取消");
        check(ArduinoProjects.libraries(project).size()==1,"dependency preview does not install");
        libraryMenu("检查工程依赖");clickPopup("处理依赖");clickPopup("Other Lib · 工程中未找到");
        clickPopup("本机 · "+cached.title());clickPopup("安装到当前工程");clickPopup("检查依赖");clickPopup("关闭");
        check(ArduinoDependencies.unresolved(LibraryShelf.installed(project)).isEmpty(),"explicit local dependency install");
        libraryMenu("已启用 · "+helper.title());clickPopup("停用");clickPopup("检查依赖");clickPopup("处理依赖");
        clickPopup("Other Lib · 已停用");clickPopup("查看已停用的库");clickPopup("启用");clickPopup("确定");
        check(ArduinoDependencies.unresolved(LibraryShelf.installed(project)).isEmpty(),"re-enable matching dependency");
        WorkspaceFiles headers=ArduinoProjects.create(ctx,"Header"+id,ArduinoProjects.Template.BLANK);
        java.nio.file.Files.write(new File(headers.treeUri().getPath(),"main.cpp").toPath(),
                "#include <Other.h>\nvoid setup(){}\nvoid loop(){}\n".getBytes(StandardCharsets.UTF_8));
        ui(()->activity.openCopy(headers,"main.cpp"));settle();
        libraryMenu("检查工程依赖");clickPopup("处理依赖");clickPopup("Other.h → Other Lib");
        clickPopup("本机 · "+cached.title());clickPopup("安装到当前工程");clickPopup("确定");
        check(ArduinoProjects.libraries(headers).containsKey("Helper"),"find local provider from header alone");
        ui(()->activity.openCopy(project,"main.cpp"));settle();
        shelf.delete(cached);
        zip(file,"Flat/library.properties","name=Flat\nversion=1.2.3\n","Flat/Flat.h","#pragma once\n",
                "Flat/Flat.cpp","#include \"Flat.h\"\n","Flat/utility/Internal.h","// helper\n",
                "Flat/examples/Group/Hello/Hello.ino","#include <Flat.h>\nvoid setup(){}\nvoid loop(){}\n",
                "Flat/examples/Group/Hello/Second.ino","void test(){}\n",
                "Flat/examples/Group/Hello/src/test.cpp","// example\n",
                "Flat/examples/Bad/Bad.ino","#error wrong example\n","Flat/examples/Bad/Bad.S","unsupported\n");
        ArduinoZip flat=ArduinoZip.read(file,false);
        check(flat.library&&flat.files.containsKey("src/Flat.cpp")&&flat.files.containsKey("src/utility/Internal.h"),"flat source layout");
        check(flat.exampleRoots.size()==2&&flat.files.size()==4,"example tabs not compiled as library");
        fails(()->flat.example(file,"Bad"),"unsupported assembly source in selected example");
        selectZip(file,false,"Group/Hello",true);
        WorkspaceFiles example=createdProject(project);
        SketchProject snapshot=ArduinoProjects.archive(example).project();
        check(activity.currentFilename().equals("Hello.ino")&&snapshot.inoTabs.size()==2,"open example in own workspace");
        check(snapshot.files.containsKey("libraries/Flat/src/Flat.h")&&snapshot.files.containsKey("src/test.cpp")
                &&snapshot.files.size()==6,"include selected example and library only");
        check(ArduinoProjects.libraries(project).containsKey("Demo"),"original workspace untouched");
        WorkspaceFiles.removeMirror(new File(second.treeUri().getPath()));
        java.nio.file.Files.delete(file.toPath());
    }
    @android.annotation.TargetApi(29)
    private void projectArchives(WorkspaceFiles copy,ReadOnlyProject provider)throws Exception{
        File file=File.createTempFile("project-test-",".zip",getTargetContext().getCacheDir());
        provider.archive=file;
        ContentResolver resolver=ContentResolver.wrap(provider);
        android.net.Uri uri=android.net.Uri.parse("content://test.readonly/archive");
        zip(file,"Lib/src/../file.h","","Lib/src/Color.h","");
        fails(()->ArduinoZip.read(file,true),"reject parent directory");
        zip(file,"Lib/src/Color.h","","Lib/src/Color.c","");
        check(ArduinoZip.read(file,true).files.containsKey("src/Color.c"),"C library accepted");
        zip(file,"Lib/src/Color.h","","Lib/src/Color.C","");
        fails(()->ArduinoZip.read(file,true),"unsupported units rejected");
        zip(file,"Lib/src/Color.h","","Lib/src/color.h","");
        fails(()->ArduinoZip.read(file,true),"case collision");
        zip(file,"Lib/src/Color.h","x".repeat(131073));
        fails(()->ArduinoZip.read(file,true),"oversize ZIP entry");
        zip(file,"Lib/src/lights.h","");
        fails(()->ArduinoProjects.install(copy,ArduinoZip.read(file,true)),"ambiguous public header");
        zip(file,"Lib/src/Color.h","#pragma once\nM3_TEST_ERROR\n","Lib/src/sub/Color.cpp","#include <Color.h>\n",
            "Lib/library.properties","name=Lib\n","Lib/LICENSE","license\n","Lib/examples/test.cpp","skip");
        ArduinoZip library=ArduinoProjectActions.read(resolver,uri,file.getParentFile(),true);
        ArduinoZip detected=ArduinoZip.read(file,false);
        check(detected.library,"root library manifest detected on project import");
        fails(()->ArduinoProjects.restore(getTargetContext(),detected),"standalone library cannot replace main workspace");
        selectZip(file,false,"取消");
        check(activity.currentFolderTree()==copy&&ArduinoProjects.libraries(copy).isEmpty(),"cancel preserves project");
        selectZip(file,true,"确定");
        fails(()->ArduinoProjects.install(copy,library),"no library overwrite");
        check(ArduinoProjects.libraries(copy).get("Lib"),"installed library listed");
        check(activity.currentFolderTree()==copy&&activity.currentFilename().equals("main.cpp"),"library picker retains program");
        check(progressField("selected")==null,"library invalidates selected firmware");
        ui(()->find("烧录").performLongClick());
        waitForBuild();
        check(progressField("selected")==null&&!panel().active(),"multi-file failure blocks combined upload");
        ui(()->{
            check(activity.currentFilename().equals("libraries/Lib/src/Color.h"),"automatic library navigation");
            View jump=find("跳到编译错误 · libraries/Lib/src/Color.h · 第 2 行");
            check(jump!=null,"library diagnostic available");jump.performClick();
        });settle();
        ui(()->{
            check(activity.currentFilename().equals("libraries/Lib/src/Color.h"),"opens library header");
            editor(activity.getWindow().getDecorView()).setText("#pragma once\n");
        });
        ui(()->find("烧录").performLongClick());
        waitForBuild();
        check(progressField("selected")!=null&&progressField("projectReader")!=null,"combined build after header fix");
        ui(()->check(tagged("embedded.serial.sender").isShown(),"multi-file success returns to device tab"));
        ArduinoZip archive=ArduinoProjects.archive(copy);
        check(archive.files.size()==7&&archive.files.containsKey("libraries/Lib/LICENSE"),"export preserves notices and omits examples");
        fails(()->ArduinoProjectActions.export(resolver,uri,archive),"do not overwrite existing archive");
        java.nio.file.Files.write(file.toPath(),new byte[0]);
        ArduinoProjectActions.export(resolver,uri,archive);
        ArduinoZip imported=ArduinoProjectActions.read(resolver,uri,file.getParentFile(),false);
        WorkspaceFiles other=ArduinoProjects.restore(getTargetContext(),imported);
        check(!copy.treeUri().equals(other.treeUri()),"restore independent project");
        check(new ArduinoWorkspace(other,null).call().sha256.equals(archive.project().sha256),"ZIP roundtrip preserves project hash");
        ui(()->find("文件 ▾").performClick());settle();
        clickPopup("工程库");clickPopup("已启用 · Lib");clickPopup("停用");clickPopup("确定");
        check(!ArduinoProjects.libraries(copy).get("Lib")&&ArduinoProjects.archive(copy).files.size()==3,"disabled library excluded");
        check(progressField("selected")==null,"disable invalidates firmware");
        ui(()->find("文件 ▾").performClick());settle();
        clickPopup("工程库");clickPopup("已停用 · Lib");clickPopup("启用");clickPopup("确定");
        check(ArduinoProjects.archive(copy).project().sha256.equals(imported.project().sha256),"reenable retains library edits");
        zip(file,"PocketColors/src/PocketColors.h","#pragma once\n","PocketColors/src/PocketColors.cpp","#include \"PocketColors.h\"\n",
                "PocketColors/library.properties","name=PocketColors\n");
        selectZip(file,false,"安装到当前工程");
        SketchProject after=new ArduinoWorkspace(copy,null).call();
        check(activity.currentFolderTree()==copy&&after.units.contains("main.cpp")
                &&after.units.contains("libraries/PocketColors/src/PocketColors.cpp"),"project picker recovers library without replacing main");
        String missing="undefined reference to `setup()'\nundefined reference to `loop()'";
        String explained=EmbeddedPanel.explainLinkFailure(after,missing);
        check(explained.contains("找不到 setup() 和 loop()")&&explained.contains("main.cpp")&&explained.endsWith(missing),"entry diagnostic names sources and retains raw log");
        String err="project/main.cpp:2:10: fatal error: PocketColors.h: No such file or directory";
        String headerHelp=EmbeddedPanel.explainLinkFailure(after,err);
        check(headerHelp.contains("检查工程依赖")&&headerHelp.endsWith(err),"keep raw include error");
        String unrelated="undefined reference to `other()'";
        check(EmbeddedPanel.explainLinkFailure(after,unrelated).equals(unrelated),"unrelated linker message unchanged");
        WorkspaceFiles.removeMirror(new File(other.treeUri().getPath()));
        java.nio.file.Files.delete(file.toPath());
    }
    private void capture(String name)throws Exception{
        android.graphics.Bitmap bitmap=getUiAutomation().takeScreenshot();
        try(OutputStream out=new FileOutputStream(new File(getTargetContext().getFilesDir(),name))){
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);
        }finally{bitmap.recycle();}
    }
    private void workspaceLayout()throws Exception{
        WorkspaceFiles copy=ArduinoProjects.create(getTargetContext(),"RgbDemo_"+Long.toString(System.nanoTime(),36),ArduinoProjects.Template.RGB);
        ui(()->{
            if(find("关闭")!=null)find("关闭").performClick();
            activity.openCopy(copy,"main.cpp");
        });settle();
        ui(()->{
            TextView path=(TextView)tagged("workbench.path");
            check(path.isShown()&&path.getText().toString().contains("IDE 副本")&&path.getText().toString().contains(copy.name()),"local project identity");
            check(tagged("workbench.usb").isShown()&&tagged("workbench.usb").isClickable(),"USB status and device shortcut");
            check((find("工程")!=null)==!activity.compactLayout(),"tablet project action");
            EditText field=editor(activity.getWindow().getDecorView());
            int end=field.length();
            field.append("// M25\n");
            check(find("●  main.cpp")!=null,"edited tab marked");
            field.getText().delete(end,field.length());
            check(find("●  main.cpp")==null,"undo to disk clears mark");
            field.append("// M25\n");
            field.setSelection(0);
        });settle();
        // Keep Android's transient workspace toast out of layout evidence.
        SystemClock.sleep(2200);
        capture("m25-workspace.png");
        ui(()->{
            if(find("工程")!=null)find("工程").performClick();
            else tagged("workbench.path").performClick();
        });settle();
        clickPopup("保存文件");settle();
        check(new String(copy.read(copy.find("main.cpp"),65536),java.nio.charset.StandardCharsets.UTF_8).endsWith("// M25\n"),"project sheet saves to copy");
        ui(()->{
            check(find("●  main.cpp")==null,"saved tab mark cleared");
            find("设置").performClick();
        });settle();
        check(!getUiAutomation().getRootInActiveWindow().findAccessibilityNodeInfosByText("串口设置").isEmpty(),"device settings group");
        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);settle();
        ui(()->tagged("workbench.usb").performClick());settle();
        check(!getUiAutomation().getRootInActiveWindow().findAccessibilityNodeInfosByText("串口监视").isEmpty(),"USB status opens the device actions");
        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);settle();
        ui(()->find("关闭").performClick());settle();
        ui(()->find("烧录").performClick());settle();
        check(!getUiAutomation().getRootInActiveWindow().findAccessibilityNodeInfosByText("ESP32-S3 固件").isEmpty(),"no image prompts for firmware");
        SystemClock.sleep(2100);
        capture("m25-firmware.png");
        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);settle();
        EmbeddedPanel board=panel();
        ui(()->{
            check(!board.active(),"opening firmware chooser never flashes");
            activity.showDevicePanel();
        });settle();
        ui(()->{
            boolean shortWindow=activity.getResources().getConfiguration().screenHeightDp<460;
            check(tagged("workbench.path").isShown()!=shortWindow,"device uses short display");
            TextView selected=(TextView)tagged("workbench.device.tab");
            android.graphics.Rect rect=new android.graphics.Rect();
            check(selected.getGlobalVisibleRect(rect)&&rect.width()==selected.getWidth(),"device tab always visible");
            for(String title:new String[]{"清空","关闭"}){
                View button=find(title);
                android.graphics.Rect visible=new android.graphics.Rect();
                check(button.getGlobalVisibleRect(visible)&&visible.width()==button.getWidth(),"pinned "+title);
            }
            find("关闭").performClick();
        });settle();
        ui(()->check(tagged("workbench.path").isShown()&&activity.currentSource().endsWith("// M25\n"),"closing device restores editor"));
    }
    private void settle(){
        CountDownLatch done=new CountDownLatch(1);ui(()->activity.getWindow().getDecorView().postOnAnimation(()->activity.getWindow().getDecorView().postOnAnimation(done::countDown)));
        try{check(done.await(3,TimeUnit.SECONDS),"UI frames complete");}catch(InterruptedException e){throw new AssertionError(e);}waitForIdleSync();
    }
    private boolean recoveryTest,compatTest,reinstallTest;

    private void serviceLoss(PackRegistry.Descriptor target,String source)throws Exception{
        check("org.pocketide.embeddedfixture".equals(target.packId()),"fixture only");
        CountDownLatch started=new CountDownLatch(1);
        AtomicReference<Exception> failure=new AtomicReference<>();
        Thread worker=new Thread(()->{
            try{
                EmbeddedPackClient.build(getTargetContext(),target,source+"// LOOP_FOREVER\n",()->false,
                        s->{if(s.contains("WAITING FOR CANCEL"))started.countDown();});
            }catch(Exception e){failure.set(e);}
        });
        worker.start();
        try{
            check(started.await(15,TimeUnit.SECONDS),"test service is compiling");
            try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(
                    getUiAutomation().executeShellCommand("am force-stop org.pocketide.embeddedfixture"))){
                while(in.read()!=-1){ /* wait for the test package to stop */ }
            }
            worker.join(8000);
            check(!worker.isAlive()&&failure.get()!=null&&failure.get().toString().contains("PACK_CRASH"),
                    "lost service fails promptly: "+failure.get());
        }finally{worker.interrupt();worker.join(3000);}
        check(EmbeddedPackClient.build(getTargetContext(),target,source,()->false,m->{}).length()
                ==EmbeddedContract.FIRMWARE_BYTES,"valid firmware after service restart");
        firmwareTransfer();
    }

    private void workspaceZip(Context context)throws Exception{
        File dir=java.nio.file.Files.createTempDirectory(context.getCacheDir().toPath(),"m26-zip-").toFile();
        File zip=File.createTempFile("m26-", ".zip",context.getCacheDir());
        File file=new File(dir,"main.cpp");
        try{
            for(File empty:new File[]{null,dir}){
                PackClient.zipWorkspace(zip,empty);
                try(java.util.zip.ZipInputStream in=new java.util.zip.ZipInputStream(new FileInputStream(zip))){
                    check(zip.length()==22&&in.getNextEntry()==null,"empty workspace has no phantom file");
                }
            }
            java.nio.file.Files.write(file.toPath(),new byte[]{65});
            PackClient.zipWorkspace(zip,dir);
            try(java.util.zip.ZipInputStream in=new java.util.zip.ZipInputStream(new FileInputStream(zip))){
                check("main.cpp".equals(in.getNextEntry().getName())&&in.read()==65&&in.getNextEntry()==null,"nonempty workspace ZIP");
            }
        }finally{file.delete();dir.delete();zip.delete();}
    }
    private String compatibility(PackRegistry registry)throws Exception{
        Context context=getTargetContext();
        workspaceZip(context);
        PackRegistry.Descriptor fixture=null,echo=null;
        for(PackRegistry.Descriptor item:registry.discover()){
            if(item.packId().equals("org.pocketide.embeddedfixture"))fixture=item;
            if(item.packId().equals("org.pocketide.sample.echo"))echo=item;
        }
        check(fixture!=null&&echo!=null,"both packs visible");
        final PackRegistry.Descriptor target=fixture;
        PackValidator.Report report=PackValidator.validate(context,target);
        check(report.initialized&&report.capabilities.contains("|embeddedBuild|"),"pack self-test: "+report.text);
        check(registry.enable(target,report.capabilities),"verified fixture enabled");
        PackRegistry.Descriptor stale=new PackRegistry.Descriptor(target.component,target.manifest,target.certificate,
                target.apkSha256,target.permissions,target.firstInstallTime,target.lastUpdateTime-1);
        check(!registry.enable(stale,report.capabilities),"old approval rejected after update");
        PackRegistry.Descriptor wrongCert=new PackRegistry.Descriptor(target.component,target.manifest,"different",
                target.apkSha256,target.permissions,target.firstInstallTime,target.lastUpdateTime);
        check(!registry.enable(wrongCert,report.capabilities),"mismatched signer rejected");
        ui(this::refresh);settle();
        String source="void setup(){}\nvoid loop(){}\n";
        serviceLoss(target,source);
        usbConfirmation();
        if(Build.VERSION.SDK_INT>=29){
            ReadOnlyProject provider=new ReadOnlyProject(context.getCacheDir());
            WorkspaceFiles folder=provider.folder(context);
            WorkspaceFiles.Entry header=folder.find("include/lights.h");
            byte[] prior=folder.read(header,65536);
            fails(()->folder.write(header,new byte[]{0}),"read-only provider rejects write");
            check(java.util.Arrays.equals(prior,folder.read(header,65536)),"read-only document unchanged");
        }
        String id=Long.toString(System.nanoTime(),36);
        WorkspaceFiles first=ArduinoProjects.create(context,"M26A"+id,ArduinoProjects.Template.RGB);
        WorkspaceFiles second=ArduinoProjects.create(context,"M26B"+id,ArduinoProjects.Template.SERIAL);
        String[] contents={new String(first.read(first.find("main.cpp"),65536),StandardCharsets.UTF_8),
                new String(second.read(second.find("main.cpp"),65536),StandardCharsets.UTF_8)};
        check(!contents[0].equals(contents[1]),"distinct projects");
        ui(()->activity.openCopy(first,"main.cpp"));settle();
        toolbarBuild();
        check(panel().hasFirmware(),"fixture project builds");
        check(java.nio.file.Files.isDirectory(WorkspaceFiles.copies(context).toPath()),"local project storage");
        int threadsBefore=Thread.getAllStackTraces().size();
        long before=Debug.getNativeHeapAllocatedSize();
        for(int n=1;n<=50;n++){
            int index=n%2;
            WorkspaceFiles next=index==0?first:second;
            ui(()->{
                check(activity.saveBeforeSwitch(),"save before switch");
                activity.openCopy(next,"main.cpp");
                check(activity.currentFolderTree()==next&&activity.currentSource().equals(contents[index]),"project isolation");
            });
            check(!panel().hasFirmware(),"switch revokes old firmware");
            if(n%10==0){
                settle();
                ui(()->activity.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL));
                recreateEditor();
                ui(()->check(activity.currentSource().equals(contents[index])&&activity.embeddedWorkspace(),"recreated project"));
            }
        }
        ui(()->{
            String info=activity.environmentSummary();
            check(info.contains("内存页")&&info.contains("API "+Build.VERSION.SDK_INT)&&!info.contains(id),"environment summary omits project");
            check(find("固件")!=null&&find("编译")!=null,"embedded actions restored");
            activity.showDevicePanel();
        });settle();
        PendingIntent callback=panel().permissionCallback("m26-permission");
        check(callback.getCreatorPackage().equals(context.getPackageName()),"permission callback belongs to host");
        callback.cancel();
        check(PackClient.invoke(context,echo,"initialize",null,null,10).optBoolean("ok"),"software pack handshake");
        check(registry.enable(echo,"|initialize||run||cancel|"),"switch to software mode");
        ui(this::refresh);settle();
        ui(()->check(find("运行")!=null&&find("烧录")==null,"software mode"));
        check(registry.enable(target,report.capabilities),"restore board pack");
        ui(this::refresh);settle();
        ui(()->check(find("烧录")!=null&&find("运行")==null,"embedded mode"));
        toolbarBuild();
        check(panel().hasFirmware(),"rebuild after switches");
        check(!readerRunning(),"no firmware reader left running");
        File[] files=context.getCacheDir().listFiles((d,name)->name.startsWith("embedded-source-"));
        check(files!=null&&files.length==0,"all source scratch files removed");
        return "API="+Build.VERSION.SDK_INT+" page="+android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)
                +" switches=50 recreations=5 nativeHeapBytes="+before+"->"+Debug.getNativeHeapAllocatedSize()
                +" javaThreads="+threadsBefore+"->"+Thread.getAllStackTraces().size();
    }
    private String migration,rc1Test;
    private void rc1(String mode)throws Exception{
        Context host=getTargetContext();
        PackRegistry registry=new PackRegistry(host);
        java.util.Map<String,PackRegistry.Descriptor> found=new java.util.HashMap<>();
        for(PackRegistry.Descriptor p:registry.discover())found.put(p.packId(),p);
        PackRegistry.Descriptor python=found.get("com.example.pocketpythonstd");
        check(python!=null,"Python not discovered: "+found.keySet());
        if("foreign".equals(mode)){
            check(!PackRegistry.sameSigner(host,python),"foreign certificate required");
            check(PackRegistry.signatureBlock(host,python)!=null,"explain signature mismatch");
            PackValidator.Report result=PackValidator.validate(host,python);
            check(!result.initialized&&result.text.contains("签名"),"foreign pack rejected before validation");
            check(!registry.enable(python,"|initialize||run|"),"cannot save incompatible approval");
            try{PackValidator.testWriteback(host,python);throw new AssertionError("foreign writeback");}
            catch(IOException e){check(e.getMessage().contains("PACK_OUTPUT_UNTRUSTED"),"rejected before bind: "+e);}
            return;
        }
        for(String id:new String[]{"com.example.pocketpythonstd","org.idecpp","org.pocketide.arduinoesp32"}){
            PackRegistry.Descriptor p=found.get(id);
            check(p!=null,"missing pack "+id);
            check(PackRegistry.sameSigner(host,p)&&PackRegistry.signatureBlock(host,p)==null,"signer "+id);
            check(p.version().equals(host.getPackageManager().getPackageInfo(id,0).versionName),"metadata "+id);
            check(registry.stillInstalled(p),"identity "+id);
        }
        if("python".equals(mode)){
            PackValidator.testWriteback(host,python);
            check(true,"create and modify through Binder");
        }else if("validate".equals(mode)){
            PackValidator.Report result=PackValidator.validate(host,python);
            check(result.initialized&&result.capabilities.contains("|run|")&&result.text.contains("文件写回: 通过"),result.text);
            check(result.capabilities.contains("|debug|"),result.text);
        }else check("catalog".equals(mode),"invalid test");
    }
    @Override public void onCreate(Bundle args){
        super.onCreate(args);
        migration=args==null?null:args.getString("migration");
        rc1Test=args==null?null:args.getString("rc1Test");
        recoveryTest=args!=null&&Boolean.parseBoolean(args.getString("recoveryTest","false"));
        compatTest=args!=null&&Boolean.parseBoolean(args.getString("compatTest","false"));
        reinstallTest=args!=null&&Boolean.parseBoolean(args.getString("reinstallTest","false"));
        plotTest=args!=null&&Boolean.parseBoolean(args.getString("plotTest","false"));
        libraryTest=args!=null&&Boolean.parseBoolean(args.getString("libraryTest","false"));
        catalogTest=args!=null&&Boolean.parseBoolean(args.getString("catalogTest","false"));
        symbolTest=args!=null&&Boolean.parseBoolean(args.getString("symbolTest","false"));
        copyTest=args!=null&&Boolean.parseBoolean(args.getString("copyTest","false"));
        indexUnit=args!=null&&Boolean.parseBoolean(args.getString("indexUnit","false"));
        serialTest=args!=null&&Boolean.parseBoolean(args.getString("serialTest","false"));
        boardTest=args!=null&&Boolean.parseBoolean(args.getString("boardTest","false"));
        layoutOnly=recoveryTest||boardTest||serialTest||copyTest||symbolTest||catalogTest||libraryTest||plotTest||args!=null&&Boolean.parseBoolean(args.getString("layoutOnly","false"));
        theme=args==null?"dark":args.getString("theme","dark");start();
    }
    @Override public void onStart(){Bundle result=new Bundle();
        try{
            if(rc1Test!=null){
                rc1(rc1Test);
                result.putString("stream","RC1 "+rc1Test+": "+checks+" checks passed\n");
                finish(Activity.RESULT_OK,result);return;
            }
            if(migration!=null){
                int count=new MigrationSmoke(this).run(migration);
                result.putString("stream","M27 "+migration+": "+count+" checks passed\n");
                finish(Activity.RESULT_OK,result);return;
            }
            if(indexUnit){
                tinyIndex();
                result.putString("stream","M9 mini index: "+checks+" checks passed\n");finish(Activity.RESULT_OK,result);return;
            }
            PackRegistry registry=new PackRegistry(getTargetContext());
            if(reinstallTest){
                check("org.pocketide.embeddedfixture".equals(getTargetContext().getSharedPreferences("language_packs",0)
                        .getString("packId","")),"prior approval present before recheck");
                check(registry.enabled()==null&&!registry.verified("embeddedBuild"),"reinstall invalidates approval");
                result.putString("stream","M26 reinstall: "+checks+" checks passed\n");finish(Activity.RESULT_OK,result);return;
            }
            registry.disable();
            activity=(IdeActivity)startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName(getTargetContext(),"com.example.pocketpythonide.IdeActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));settle();
            if(compatTest){
                String details=compatibility(registry);
                result.putString("stream","M26 compatibility: "+checks+" checks passed "+details+"\n");
                finish(Activity.RESULT_OK,result);return;
            }
            if(layoutOnly){
                ui(()->{activity.getPreferences(0).edit().putString("ide_theme",theme).commit();activity.finish();});waitForIdleSync();
                activity=(IdeActivity)startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName(getTargetContext(),"com.example.pocketpythonide.IdeActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));settle();
                PackRegistry.Descriptor target=null;for(PackRegistry.Descriptor item:registry.discover())if(item.packId().equals("org.pocketide.embeddedfixture"))target=item;
                check(target!=null,"layout fixture installed");registry.enable(target,"|initialize||cancel||embeddedBuild|");ui(this::refresh);settle();
                if(recoveryTest){
                    editorRecovery();
                    firmwareTransfer();
                    recoveryLifecycle();
                    result.putString("stream","M24 recovery: "+checks+" checks passed\n");finish(Activity.RESULT_OK,result);return;
                }
                if(boardTest){
                    boardLibraries(target);
                    result.putString("stream","M18 board libraries: "+checks+" checks passed\n");finish(Activity.RESULT_OK,result);return;
                }
                if(serialTest){
                    ui(()->activity.showDevicePanel());settle();serialPreferences();serialTools();
                    result.putString("stream","M16 serial tools: "+checks+" checks passed\n");finish(Activity.RESULT_OK,result);return;
                }
                if(copyTest){
                    duplicateAndMove();
                    result.putString("stream","M12 projects: "+checks+" checks passed\n");finish(Activity.RESULT_OK,result);return;
                }
                if(symbolTest){
                    symbols();
                    result.putString("stream","M11 symbols: "+checks+" checks passed\n");finish(Activity.RESULT_OK,result);return;
                }
                if(catalogTest){
                    catalogFiles();
                    result.putString("stream","M9 catalog: "+checks+" checks passed\n");finish(Activity.RESULT_OK,result);return;
                }
                if(libraryTest){
                    libraryVersions();
                    result.putString("stream","M9 libraries: "+checks+" checks passed\n");finish(Activity.RESULT_OK,result);return;
                }
                workspaceLayout();
                ui(()->{
                    for(String label:new String[]{"文件 ▾","编译","固件","烧录","设备","设置"}){
                        View item=find(label);check(item!=null,"embedded action exists: "+label);android.graphics.Rect visible=new android.graphics.Rect();
                        check(item.getGlobalVisibleRect(visible)&&visible.width()>=item.getWidth(),"action fully visible: "+label);
                        TextView action=(TextView)item;
                        check(action.getLayout()!=null&&action.getLayout().getLineEnd(0)==label.length()
                                &&action.getLayout().getLineWidth(0)<=action.getWidth()+1,"action fits: "+label);
                    }
                    activity.showDevicePanel();
                });settle();
                serialPane();
                plotPresentation();
                progressPresentation();
                android.graphics.Bitmap image=getUiAutomation().takeScreenshot();
                try(OutputStream output=new FileOutputStream(new File(getTargetContext().getFilesDir(),"m2-smoke.png"))){image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output);}image.recycle();
                result.putString("stream","M2 layout: "+checks+" checks passed; fixture only\n");finish(Activity.RESULT_OK,result);return;
            }
            ui(()->{check(find("运行")!=null,"normal run action remains");check(find("调试")!=null,"normal debug action remains");check(find("烧录")==null,"embedded upload hidden initially");});
            PackRegistry.Descriptor fixture=null,echo=null;
            for(PackRegistry.Descriptor item:registry.discover()){if(item.packId().equals("org.pocketide.embeddedfixture"))fixture=item;if(item.packId().equals("org.pocketide.sample.echo"))echo=item;}
            check(fixture!=null,"embedded fixture discovered");check(echo!=null,"old v1 sample discovered");
            final PackRegistry.Descriptor target=fixture;
            check(EmbeddedProfile.declared(target),"strict profile accepted");
            check(FileImportNames.alternative("sketch.cpp",2).equals("sketch_imported_2.cpp"),"C++ import collision preserves extension");
            check(FileImportNames.alternative("main.py",1).equals("main_imported_1.py"),"Python import collision unchanged");
            JSONObject invalid=new JSONObject(target.manifest.toString());invalid.getJSONObject("embeddedWorkspace").put("protocolVersion",2);
            check(!EmbeddedProfile.valid(invalid,target.component.getClassName()),"unknown extension protocol rejected");
            invalid=new JSONObject(target.manifest.toString());invalid.getJSONObject("embeddedWorkspace").put("service","other.Service");
            check(!EmbeddedProfile.valid(invalid,target.component.getClassName()),"foreign service rejected");
            PackValidator.Report report=PackValidator.validate(getTargetContext(),target);
            check(report.initialized&&report.capabilities.contains("|embeddedBuild|")&&report.capabilities.contains("|cancel|"),"initialize, cancellation and binary build verified: "+report.text);
            String source="#include <Arduino.h>\nvoid setup() {}\nvoid loop() {}\n\n\n";
            MergedFirmware built=EmbeddedPackClient.build(getTargetContext(),target,source,()->false,message->{});
            check(built.length()==EmbeddedContract.FIRMWARE_BYTES,"bounded binary firmware transferred");
            coldBinding(target,source);
            fails(()->EmbeddedPackClient.build(getTargetContext(),target,"x".repeat(128*1024+1),()->false,message->{}),"source size limit enforced before IPC");
            fails(()->EmbeddedPackClient.build(getTargetContext(),target,source+"// fixture-bad-image\n",()->false,message->{}),"invalid image rejected by host");
            try{EmbeddedPackClient.build(getTargetContext(),target,source+"definitely_not_defined();",()->false,message->{});throw new AssertionError("source error missing");}
            catch(EmbeddedPackClient.BuildFailure error){check(error.line==6&&error.column==3,"diagnostic coordinates cross Binder");}
            CountDownLatch started=new CountDownLatch(1);AtomicReference<Throwable> cancelled=new AtomicReference<>();
            Thread task=new Thread(()->{try{EmbeddedPackClient.build(getTargetContext(),target,source+"// LOOP_FOREVER\n",()->false,message->started.countDown());}catch(Throwable error){cancelled.set(error);}});
            task.start();check(started.await(5,TimeUnit.SECONDS),"long task started");task.interrupt();task.join(4000);
            check(!task.isAlive()&&cancelled.get() instanceof InterruptedException,"client cancellation returns promptly");
            check(EmbeddedPackClient.build(getTargetContext(),target,source,()->false,message->{}).length()==EmbeddedContract.FIRMWARE_BYTES,"build recovers after cancellation");
            registry.enable(target,report.capabilities);ui(this::refresh);settle();
            ui(()->{check(find("运行")==null,"software run hidden for embedded mode");check(find("调试")==null,"software debugger hidden for embedded mode");check(find("编译")!=null&&find("烧录")!=null&&find("设备")!=null,"embedded actions visible");});
            File file=new File(getTargetContext().getFilesDir(),"scripts/m2-fixture.cpp");file.getParentFile().mkdirs();java.nio.file.Files.write(file.toPath(),source.getBytes(StandardCharsets.UTF_8));
            java.lang.reflect.Method load=WorkbenchActivity.class.getDeclaredMethod("loadScript",String.class);load.setAccessible(true);
            java.lang.reflect.Method close=WorkbenchActivity.class.getDeclaredMethod("closeFolder");close.setAccessible(true);
            ui(()->{try{
                close.invoke(activity);
                activity.getPreferences(0).edit().remove("arduino_project:"+activity.currentWorkspaceKey()).apply();
                load.invoke(activity,"m2-fixture.cpp");
            }catch(Exception e){throw new AssertionError(e);}});settle();
            Callable<String> stale=draftBuild(file,source);
            EmbeddedPanel activePanel=panel();
            ui(()->activePanel.document(activity.currentWorkspaceKey()+"/other.cpp",source));
            fails(()->stale.call(),"same contents in a different document cannot select firmware");
            check(progressField("selected")==null&&!activePanel.active(),"rejected build releases task and selects nothing");
            ui(()->activePanel.document(activity.currentWorkspaceKey()+"/"+file.getName(),source));
            JSONObject compiled=new JSONObject(draftBuild(file,source).call());
            check(compiled.optBoolean("ok")&&compiled.optString("stdout").contains("新固件已选中"),"host selects current source firmware");settle();
            combinedBuild(source,source+"definitely_not_defined();\n");
            ui(()->{EditText input=editor(activity.getWindow().getDecorView());check(input!=null,"existing IDE editor reused");input.append("// edited\n");activity.showDevicePanel();});settle();
            ui(()->check(find("未选择固件，请编译或导入 BIN")!=null,"editing invalidates firmware in host UI"));
            String faulty=source+"definitely_not_defined();\n";ui(()->editor(activity.getWindow().getDecorView()).setText(faulty));
            JSONObject failed=new JSONObject(draftBuild(file,faulty).call());
            check(!failed.optBoolean("ok")&&failed.optInt("line")==6,"host build returns source diagnostic");settle();
            ui(()->{
                activity.showDevicePanel();View action=find("跳到编译错误");check(action!=null,"error navigation available");action.performClick();
                check(editor(activity.getWindow().getDecorView()).getSelectionStart()==faulty.indexOf("definitely_not_defined"),"error action moves to original source line");
                check(find("未选择固件，请编译或导入 BIN")!=null,"failed compilation cannot retain prior firmware");
            });
            File single=new File(file.getParentFile(),"m4-single.ino");
            java.nio.file.Files.write(single.toPath(),"void setup(){ helper(); }\nvoid loop(){}\nvoid helper(){}\n".getBytes(StandardCharsets.UTF_8));
            ui(()->{try{load.invoke(activity,single.getName());}catch(Exception e){throw new AssertionError(e);}});settle();
            toolbarBuild();
            check(!activity.projectMode()&&progressField("selected")!=null&&progressField("projectReader")!=null,
                    "single .ino uses project transport without other local scripts");
            ui(()->{try{load.invoke(activity,file.getName());}catch(Exception e){throw new AssertionError(e);}});settle();
            java.nio.file.Files.delete(single.toPath());
            projectFiles(file,source,load);
            readOnlyFolder(file,load);
            serialPane();
            serialPreferences();
            serialTools();
            plotPresentation();
            usbConfirmation();
            monitorHandoff();
            progressPresentation();
            ui(()->{editor(activity.getWindow().getDecorView()).setText(source+"// LOOP_FOREVER\n");find("烧录").performLongClick();});
            final boolean[] waiting={false};long waitUntil=SystemClock.uptimeMillis()+5000;
            do{ui(()->waiting[0]=contains(activity.getWindow().getDecorView(),"FIXTURE WAITING FOR CANCEL"));if(!waiting[0])SystemClock.sleep(100);}while(!waiting[0]&&SystemClock.uptimeMillis()<waitUntil);
            check(waiting[0],"real toolbar build reaches remote worker");
            ui(()->{try{
                AlertDialog dialog=(AlertDialog)progressField("progressDialog");
                check(dialog!=null&&dialog.isShowing(),"real compilation opens progress dialog");
                check(((ProgressBar)progressField("taskProgress")).isIndeterminate(),"compiler does not invent percentage");
                check(((TextView)progressField("progressTime")).getText().toString().contains("秒"),"compiler shows elapsed time");
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
            }catch(Exception e){throw new AssertionError(e);}});
            waitUntil=SystemClock.uptimeMillis()+5000;
            while(panel().active()&&SystemClock.uptimeMillis()<waitUntil)SystemClock.sleep(100);
            settle();check(!panel().active()&&progressField("progressDialog")==null,"dialog stop cancels compilation and closes progress");
            check(progressField("selected")==null&&progressField("flashDialog")==null,"cancelled combined action cannot upload");
            ui(()->{check(editor(activity.getWindow().getDecorView()).isEnabled(),"editor restored after progress cancellation");find("编译").performClick();});
            waitUntil=SystemClock.uptimeMillis()+5000;
            while(!panel().active()&&SystemClock.uptimeMillis()<waitUntil)SystemClock.sleep(100);
            check(panel().active(),"compile can restart after progress cancellation");
            ui(()->activity.finish());waitForIdleSync();
            activity=(IdeActivity)startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName(getTargetContext(),"com.example.pocketpythonide.IdeActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));settle();
            ui(()->check(find("编译")!=null&&editor(activity.getWindow().getDecorView()).isEnabled(),"closing build cancels safely and editor can reopen"));
            JSONObject init=PackClient.invoke(getTargetContext(),echo,"initialize",null,null,10);
            check(init.optBoolean("ok"),"legacy v1 handshake unchanged");
            registry.enable(echo,"|initialize||run||cancel|");ui(this::refresh);settle();
            ui(()->{check(find("运行")!=null&&find("调试")!=null,"switching back restores software UI");check(find("烧录")==null,"upload hidden after switching back");});
            registry.enable(target,report.capabilities);ui(this::refresh);ui(()->activity.showDevicePanel());settle();
            android.graphics.Bitmap image=getUiAutomation().takeScreenshot();
            try(OutputStream output=new FileOutputStream(new File(getTargetContext().getFilesDir(),"m2-smoke.png"))){image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output);}image.recycle();
            result.putString("stream","M8 embedded IPC/UI: "+checks+" checks passed; fixture only, no real compilation or USB\n");finish(Activity.RESULT_OK,result);
        }catch(Throwable failure){result.putString("stream","M8 embedded smoke failed after "+checks+" checks: "+android.util.Log.getStackTraceString(failure)+"\n");finish(Activity.RESULT_CANCELED,result);}
    }
}
