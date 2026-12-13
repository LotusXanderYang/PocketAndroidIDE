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
    private boolean layoutOnly;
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
        java.lang.reflect.Method begin=EmbeddedPanel.class.getDeclaredMethod("beginProgress",String.class);begin.setAccessible(true);
        java.lang.reflect.Method flash=EmbeddedPanel.class.getDeclaredMethod("flashProgress",long.class,String.class,int.class,int.class);flash.setAccessible(true);
        java.lang.reflect.Method end=EmbeddedPanel.class.getDeclaredMethod("endProgress");end.setAccessible(true);
        long token=(long)begin.invoke(panel,"烧录");settle();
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
        for(String label:new String[]{"串口监视","刷新设备","识别芯片","停止任务","选择 USB 设备"})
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
    private void settle(){
        CountDownLatch done=new CountDownLatch(1);ui(()->activity.getWindow().getDecorView().postOnAnimation(()->activity.getWindow().getDecorView().postOnAnimation(done::countDown)));
        try{check(done.await(3,TimeUnit.SECONDS),"UI frames complete");}catch(InterruptedException e){throw new AssertionError(e);}waitForIdleSync();
    }
    @Override public void onCreate(Bundle args){super.onCreate(args);layoutOnly=args!=null&&Boolean.parseBoolean(args.getString("layoutOnly","false"));theme=args==null?"dark":args.getString("theme","dark");start();}
    @Override public void onStart(){Bundle result=new Bundle();
        try{
            PackRegistry registry=new PackRegistry(getTargetContext());registry.disable();
            activity=(IdeActivity)startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName(getTargetContext(),"com.example.pocketpythonide.IdeActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));settle();
            if(layoutOnly){
                ui(()->{activity.getPreferences(0).edit().putString("ide_theme",theme).commit();activity.finish();});waitForIdleSync();
                activity=(IdeActivity)startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName(getTargetContext(),"com.example.pocketpythonide.IdeActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));settle();
                PackRegistry.Descriptor target=null;for(PackRegistry.Descriptor item:registry.discover())if(item.packId().equals("org.pocketide.embeddedfixture"))target=item;
                check(target!=null,"layout fixture installed");registry.enable(target,"|initialize||cancel||embeddedBuild|");ui(this::refresh);settle();
                ui(()->{
                    for(String label:new String[]{"编译","烧录","设备"}){
                        View item=find(label);check(item!=null,"embedded action exists: "+label);android.graphics.Rect visible=new android.graphics.Rect();
                        check(item.getGlobalVisibleRect(visible)&&visible.width()>=item.getWidth(),"action fully visible: "+label);
                    }
                    activity.showDevicePanel();
                });settle();
                serialPane();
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
            ui(()->{try{load.invoke(activity,"m2-fixture.cpp");}catch(Exception e){throw new AssertionError(e);}});
            JSONObject compiled=new JSONObject(activity.buildBackend(source,file.getAbsolutePath(),file.getParent()));
            check(compiled.optBoolean("ok")&&compiled.optString("stdout").contains("新固件已选中"),"host selects current source firmware");settle();
            ui(()->{EditText input=editor(activity.getWindow().getDecorView());check(input!=null,"existing IDE editor reused");input.append("// edited\n");activity.showDevicePanel();});settle();
            ui(()->check(find("未选择固件，请编译当前草稿")!=null,"editing invalidates firmware in host UI"));
            String faulty=source+"definitely_not_defined();\n";ui(()->editor(activity.getWindow().getDecorView()).setText(faulty));
            JSONObject failed=new JSONObject(activity.buildBackend(faulty,file.getAbsolutePath(),file.getParent()));
            check(!failed.optBoolean("ok")&&failed.optInt("line")==6,"host build returns source diagnostic");settle();
            ui(()->{
                activity.showDevicePanel();View action=find("跳到编译错误");check(action!=null,"error navigation available");action.performClick();
                check(editor(activity.getWindow().getDecorView()).getSelectionStart()==faulty.indexOf("definitely_not_defined"),"error action moves to original source line");
                check(find("未选择固件，请编译当前草稿")!=null,"failed compilation cannot retain prior firmware");
            });
            serialPane();
            progressPresentation();
            ui(()->{editor(activity.getWindow().getDecorView()).setText(source+"// LOOP_FOREVER\n");find("编译").performClick();});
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
            result.putString("stream","M2 embedded IPC/UI: "+checks+" checks passed; fixture only, no real compilation or USB\n");finish(Activity.RESULT_OK,result);
        }catch(Throwable failure){result.putString("stream","M2 embedded smoke failed after "+checks+" checks: "+failure+"\n");finish(Activity.RESULT_CANCELED,result);}
    }
}
