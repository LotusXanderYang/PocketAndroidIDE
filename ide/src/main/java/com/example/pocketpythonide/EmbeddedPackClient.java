package com.example.pocketpythonide;

import android.content.*;
import android.content.pm.PackageInfo;
import android.os.*;
import org.pocketide.esp32.*;
import org.pocketide.pack.embedded.v1.*;
import org.pocketide.pack.v1.PackContract;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

/** Read-only source FD + bounded firmware pipe, separate from API v1 text output. */
final class EmbeddedPackClient {
    static final class BuildFailure extends IOException {
        final int line, column;
        final String path;
        BuildFailure(String message, String path, int line, int column) {
            super(message); this.path=path; this.line=line; this.column=column;
        }
    }
    private static void installed(Context context, PackRegistry.Descriptor pack) throws Exception {
        PackageInfo info = context.getPackageManager().getPackageInfo(pack.packId(), 0);
        if(info.firstInstallTime!=pack.firstInstallTime || info.lastUpdateTime!=pack.lastUpdateTime)
            throw new IOException("PACK_CHANGED: 请重新验证语言包");
    }
    static long cache(Context context, PackRegistry.Descriptor pack,boolean clear)throws Exception{
        if(!EmbeddedProfile.projects(pack)||!EmbeddedContract.OBJECTS_V1.equals(
                pack.manifest.optJSONObject("embeddedWorkspace").optString(EmbeddedContract.CACHE_CONTROL)))
            throw new IOException("请更新并重新验证 Arduino 语言包");
        installed(context,pack);
        File empty=Files.createTempDirectory(context.getCacheDir().toPath(),"cache-control-").toFile();
        try{
            org.json.JSONObject reply=PackClient.invoke(context,pack,clear?EmbeddedContract.CACHE_CLEAR:EmbeddedContract.CACHE_INFO,empty,null,15);
            if(!reply.optBoolean("ok"))throw new IOException(reply.optString("error"));
            String count=reply.optString("stdout");
            if(!count.matches("[0-9]{1,18}"))throw new IOException("无效的缓存大小");
            return Long.parseLong(count);
        }finally{Files.deleteIfExists(empty.toPath());}
    }
    private static void check(BooleanSupplier cancelled) throws InterruptedException {
        if(cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())throw new InterruptedException("编译已取消");
    }
    // Every attempt owns its callbacks. Late notifications from a timed-out bind must not
    // release the latch for a newer attempt or report a crash in a running compilation.
    private static final class Binding implements ServiceConnection, AutoCloseable {
        final Context context;
        final CountDownLatch connected=new CountDownLatch(1), finished=new CountDownLatch(1);
        volatile IEmbeddedBuild remote;
        volatile String failure;
        Binding(Context context){this.context=context;}
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            remote=IEmbeddedBuild.Stub.asInterface(binder);
            connected.countDown();
        }
        private void disconnected(ComponentName name,String reason){
            failure=reason+" · "+name.flattenToShortString();
            connected.countDown();
            finished.countDown();
        }
        @Override public void onServiceDisconnected(ComponentName name){disconnected(name,"服务已断开");}
        @Override public void onNullBinding(ComponentName name){disconnected(name,"服务未提供编译接口");}
        @Override public void onBindingDied(ComponentName name){disconnected(name,"服务绑定已失效");}
        @Override public void close(){
            try{context.unbindService(this);}
            catch(IllegalArgumentException ignored){ /* Some systems do not register a rejected bind. */ }
        }
    }
    private static Binding connect(Context context,PackRegistry.Descriptor pack,
            BooleanSupplier cancelled,Consumer<String> log)throws Exception{
        Intent intent=new Intent(EmbeddedContract.ACTION).setComponent(pack.component);
        String warmup=pack.manifest.optString("warmupActivity");
        String reason="";
        for(int attempt=0;attempt<3;attempt++){
            check(cancelled);
            if(attempt>0){
                log.accept("重新连接 Arduino 编译服务（"+(attempt+1)+"/3）……");
                int delayMs=attempt==1?500:2500;
                for(int elapsed=0;elapsed<delayMs;elapsed+=100){Thread.sleep(100);check(cancelled);}
            }
            installed(context,pack);
            Binding link=new Binding(context);
            boolean ready=false;
            try{
                if(!context.bindService(intent,link,Context.BIND_AUTO_CREATE)){
                    reason="系统未接受绑定请求";
                }else{
                    long limit=SystemClock.elapsedRealtime()+10_000;
                    while(!link.connected.await(100,TimeUnit.MILLISECONDS)){
                        check(cancelled);
                        if(SystemClock.elapsedRealtime()>=limit)break;
                    }
                    check(cancelled);
                    if(link.failure!=null)reason=link.failure;
                    else if(link.remote==null)reason="等待服务连接超时";
                    else if(!link.remote.asBinder().isBinderAlive())reason="编译服务已退出";
                    else{
                        installed(context,pack);
                        ready=true;
                        return link;
                    }
                }
            }catch(SecurityException blocked){
                throw new IOException("PACK_BIND_FAILED: "+pack.packId()+" · 系统拒绝访问编译服务，请检查应用权限并重新验证语言包。",blocked);
            }finally{
                if(!ready)link.close();
            }
            check(cancelled);
            log.accept("Arduino 编译服务连接失败 · "+reason);
            if(attempt==0&&!warmup.isEmpty()){
                check(cancelled);
                installed(context,pack);
                log.accept("正在唤醒 Arduino 语言包……");
                check(cancelled);
                try{
                    context.startActivity(new Intent().setComponent(new ComponentName(pack.packId(),warmup))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_NO_ANIMATION));
                }catch(ActivityNotFoundException|SecurityException unavailable){
                    log.accept("语言包唤醒入口不可用，将直接重试连接。");
                }
            }
        }
        throw new IOException("PACK_BIND_FAILED: "+pack.packId()+" · "+reason+
                "（已尝试 3 次）。请先打开“Arduino ESP32-S3 语言包”应用，再返回 IDE 重试。仍失败时请在“语言包”中重新验证并启用。");
    }
    static MergedFirmware build(Context context, PackRegistry.Descriptor pack, String source,
            BooleanSupplier cancelled, Consumer<String> log) throws Exception {
        return build(context,pack,source,null,cancelled,log);
    }
    static MergedFirmware build(Context context, PackRegistry.Descriptor pack, String source,
            SketchProject project, BooleanSupplier cancelled, Consumer<String> log) throws Exception {
        if(Looper.myLooper()==Looper.getMainLooper())throw new IllegalStateException("Compiler IPC must not block UI");
        if(!EmbeddedProfile.declared(pack))throw new IOException("不支持的嵌入式语言包配置");
        if(project == null){
            source=SketchSource.normalize(source);
            if(source.trim().isEmpty())throw new IOException("请先编写草稿");
        } else if (!EmbeddedProfile.projects(pack)) throw new IOException("请更新 Arduino 语言包以编译多文件工程");
        S3Partition expected=project==null?S3Partition.DEFAULT:project.options.partition;
        if(project!=null&&project.usesC()&&!EmbeddedProfile.cSources(pack))
            throw new IOException("工程含 .c 源文件，请安装并重新验证支持 C17 的 Arduino 语言包（0.8.0-m17 或更新版）。");
        if(project!=null&&!EmbeddedProfile.supports(pack,expected))
            throw new IOException("当前语言包不支持 "+expected.key+" 分区，请更新至 0.7.0-m10 或更新版并重新验证");
        if(project!=null&&project.files.size()>128&&project.files.size()>
                pack.manifest.optJSONObject("embeddedWorkspace").optInt("maxProjectFiles",128))
            throw new IOException("当前工程有 "+project.files.size()+" 个编译文件，请更新 Arduino 语言包至 0.6.0-m9 或更新版并重新验证。");
        if (project!=null && !project.inoTabs.isEmpty() && !EmbeddedProfile.ino(pack))
            throw new IOException("请更新并重新验证 Arduino 语言包以编译 .ino 草图");
        if (project!=null && !project.libraryRoots.isEmpty() && !EmbeddedProfile.libraries(pack))
            throw new IOException("工程使用本地库，请更新并重新验证 Arduino 语言包");
        if(project!=null && project.files.containsKey(org.pocketide.esp32.ProjectOptions.FILE) && !EmbeddedProfile.options(pack))
            throw new IOException("当前语言包不支持工程设置，请更新并重新验证 Arduino 语言包");
        check(cancelled);installed(context,pack);
        Context bindingContext=context.getApplicationContext();
        String sha=project==null ? SketchSource.sha256(source) : project.sha256, id=UUID.randomUUID().toString();
        File input=File.createTempFile("embedded-source-", ".cpp", context.getCacheDir());
        ParcelFileDescriptor[] channel=ParcelFileDescriptor.createPipe();
        ExecutorService reader=Executors.newSingleThreadExecutor();
        AtomicReference<Bundle> response=new AtomicReference<>();
        AtomicInteger logSize=new AtomicInteger();
        Binding connection=null;
        IEmbeddedBuild remote=null;
        boolean submitted=false, completed=false;
        try{
            connection=connect(bindingContext,pack,cancelled,log);
            CountDownLatch finished=connection.finished;
            remote=connection.remote;
            IEmbeddedCallback callback=new IEmbeddedCallback.Stub(){
                @Override public void progress(String taskId,String message){
                    if(!id.equals(taskId)||message==null||message.length()>8192)return;
                    if(logSize.addAndGet(message.length())<=65536)try{log.accept(message);}catch(RuntimeException ignored){}
                }
                @Override public void finished(Bundle value){response.compareAndSet(null,value);finished.countDown();}
            };
            check(cancelled);
            if(remote.getProtocolVersion()!=EmbeddedContract.PROTOCOL_VERSION)throw new IOException("PROTOCOL_MISMATCH");
            Files.write(input.toPath(),project==null ? source.getBytes(StandardCharsets.UTF_8) : project.encode());
            Future<byte[]> bytes=reader.submit(()->{
                try(InputStream stream=new ParcelFileDescriptor.AutoCloseInputStream(channel[0])){
                    ByteArrayOutputStream output=new ByteArrayOutputStream();byte[] block=new byte[65536];int n;
                    while((n=stream.read(block))!=-1){
                        if(output.size()+n>EmbeddedContract.FIRMWARE_BYTES)throw new IOException("FIRMWARE_LIMIT");
                        output.write(block,0,n);
                    }
                    return output.toByteArray();
                }
            });
            Bundle request=new Bundle();request.putString(PackContract.TASK_ID,id);request.putInt(PackContract.VERSION,1);
            if(project!=null)request.putString(EmbeddedContract.SOURCE_FORMAT,EmbeddedContract.PROJECT_FORMAT);
            request.putString(EmbeddedContract.PROFILE_ID,EmbeddedContract.PROFILE);request.putString(EmbeddedContract.SOURCE_SHA256,sha);
            try(ParcelFileDescriptor sourceFd=ParcelFileDescriptor.open(input,ParcelFileDescriptor.MODE_READ_ONLY)){
                log.accept(project==null?"编译 Arduino 草稿，等待语言包……":"编译 Arduino 工程，等待语言包……");
                check(cancelled);
                submitted=true;
                remote.build(request,sourceFd,channel[1],callback);
            }finally{channel[1].close();}
            long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(10);
            while(!finished.await(100,TimeUnit.MILLISECONDS)){
                check(cancelled);if(System.nanoTime()>deadline)throw new IOException("PACK_TIMEOUT");
            }
            check(cancelled);
            if(connection.failure!=null)throw new IOException("PACK_CRASH: "+connection.failure);
            Bundle value=response.get();
            if(value==null||!id.equals(value.getString(PackContract.TASK_ID))||value.getInt(PackContract.VERSION)!=1
                    ||!EmbeddedContract.PROFILE.equals(value.getString(EmbeddedContract.PROFILE_ID))
                    ||!EmbeddedContract.FORMAT.equals(value.getString(EmbeddedContract.FORMAT_ID)))throw new IOException("PACK_BAD_RESULT");
            String status=value.getString(PackContract.STATUS,PackContract.ERROR);
            if(!PackContract.OK.equals(status)){
                completed=true;
                if(PackContract.CANCELLED.equals(status))throw new InterruptedException("编译已取消");
                String path = project==null ? "" : value.getString(EmbeddedContract.ERROR_PATH,"");
                int line = value.getInt(PackContract.LINE), column = value.getInt(PackContract.COLUMN);
                if (project!=null) {
                    String text = project.files.get(path);
                    if (text==null || line<1 || line>1+text.length()-text.replace("\n","").length()) {
                        path=""; line=0; column=0;
                    }
                }
                throw new BuildFailure(value.getString(PackContract.MESSAGE,"编译失败"),path,line,column);
            }
            if(!sha.equals(value.getString(EmbeddedContract.SOURCE_SHA256)))throw new IOException("SOURCE_HASH_MISMATCH");
            log.accept("接收并校验固件……");
            byte[] image;
            for(;;){
                check(cancelled);
                if(System.nanoTime()>deadline)throw new IOException("FIRMWARE_PIPE_TIMEOUT");
                try{image=bytes.get(100,TimeUnit.MILLISECONDS);break;}catch(TimeoutException waiting){}
            }
            installed(context,pack);
            if(image.length!=EmbeddedContract.FIRMWARE_BYTES)throw new IOException("FIRMWARE_SIZE_MISMATCH");
            MergedFirmware firmware=new MergedFirmware(image);
            if(firmware.partition!=expected)throw new IOException("返回的固件分区与所选方案不符，已阻止烧录");
            if(!firmware.sha256.equals(value.getString(EmbeddedContract.FIRMWARE_SHA256)))throw new IOException("FIRMWARE_HASH_MISMATCH");
            completed=true;return firmware;
        }finally{
            if(submitted&&!completed){
                boolean interrupted=Thread.interrupted();
                try{remote.cancel(id);try{connection.finished.await(2,TimeUnit.SECONDS);}catch(InterruptedException ignored){interrupted=true;}}
                catch(RemoteException ignored){}
                finally{if(interrupted)Thread.currentThread().interrupt();}
            }
            for(ParcelFileDescriptor fd:channel)try{fd.close();}catch(IOException ignored){}
            reader.shutdownNow();
            if(connection!=null)connection.close();
            Files.deleteIfExists(input.toPath());
        }
    }
}
