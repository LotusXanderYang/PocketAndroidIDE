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
        BuildFailure(String message, int line, int column) { super(message); this.line=line; this.column=column; }
    }
    private static void installed(Context context, PackRegistry.Descriptor pack) throws Exception {
        PackageInfo info = context.getPackageManager().getPackageInfo(pack.packId(), 0);
        if(info.firstInstallTime!=pack.firstInstallTime || info.lastUpdateTime!=pack.lastUpdateTime)
            throw new IOException("PACK_CHANGED: 请重新验证语言包");
    }
    private static void check(BooleanSupplier cancelled) throws InterruptedException {
        if(cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())throw new InterruptedException("编译已取消");
    }
    static MergedFirmware build(Context context, PackRegistry.Descriptor pack, String source,
            BooleanSupplier cancelled, Consumer<String> log) throws Exception {
        if(Looper.myLooper()==Looper.getMainLooper())throw new IllegalStateException("Compiler IPC must not block UI");
        if(!EmbeddedProfile.declared(pack))throw new IOException("不支持的嵌入式语言包配置");
        source=SketchSource.normalize(source);
        if(source.trim().isEmpty())throw new IOException("请先编写草稿");
        check(cancelled);installed(context,pack);
        Context bindingContext=context.getApplicationContext();
        String sha=SketchSource.sha256(source), id=UUID.randomUUID().toString();
        File input=File.createTempFile("embedded-source-", ".cpp", context.getCacheDir());
        ParcelFileDescriptor[] channel=ParcelFileDescriptor.createPipe();
        ExecutorService reader=Executors.newSingleThreadExecutor();
        CountDownLatch connected=new CountDownLatch(1), finished=new CountDownLatch(1);
        AtomicReference<IEmbeddedBuild> remote=new AtomicReference<>();
        AtomicReference<Bundle> response=new AtomicReference<>();
        AtomicReference<String> disconnected=new AtomicReference<>();
        AtomicInteger logSize=new AtomicInteger();
        ServiceConnection connection=new ServiceConnection(){
            @Override public void onServiceConnected(ComponentName name,IBinder binder){remote.set(IEmbeddedBuild.Stub.asInterface(binder));connected.countDown();}
            @Override public void onServiceDisconnected(ComponentName name){disconnected.set("PACK_CRASH: "+name.flattenToShortString());connected.countDown();finished.countDown();}
            @Override public void onNullBinding(ComponentName name){onServiceDisconnected(name);}
            @Override public void onBindingDied(ComponentName name){onServiceDisconnected(name);}
        };
        IEmbeddedCallback callback=new IEmbeddedCallback.Stub(){
            @Override public void progress(String taskId,String message){
                if(!id.equals(taskId)||message==null||message.length()>8192)return;
                if(logSize.addAndGet(message.length())<=65536)try{log.accept(message);}catch(RuntimeException ignored){}
            }
            @Override public void finished(Bundle value){response.compareAndSet(null,value);finished.countDown();}
        };
        boolean bound=false, completed=false;
        try{
            Files.write(input.toPath(),source.getBytes(StandardCharsets.UTF_8));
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
            bound=bindingContext.bindService(new Intent(EmbeddedContract.ACTION).setComponent(pack.component),connection,Context.BIND_AUTO_CREATE);
            if(!bound||!connected.await(10,TimeUnit.SECONDS)||remote.get()==null)throw new IOException("PACK_BIND_FAILED: "+pack.packId());
            check(cancelled);
            if(remote.get().getProtocolVersion()!=EmbeddedContract.PROTOCOL_VERSION)throw new IOException("PROTOCOL_MISMATCH");
            Bundle request=new Bundle();request.putString(PackContract.TASK_ID,id);request.putInt(PackContract.VERSION,1);
            request.putString(EmbeddedContract.PROFILE_ID,EmbeddedContract.PROFILE);request.putString(EmbeddedContract.SOURCE_SHA256,sha);
            try(ParcelFileDescriptor sourceFd=ParcelFileDescriptor.open(input,ParcelFileDescriptor.MODE_READ_ONLY)){
                log.accept("编译 Arduino 草稿，等待语言包……");
                remote.get().build(request,sourceFd,channel[1],callback);
            }finally{channel[1].close();}
            long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(10);
            while(!finished.await(100,TimeUnit.MILLISECONDS)){
                check(cancelled);if(System.nanoTime()>deadline)throw new IOException("PACK_TIMEOUT");
            }
            check(cancelled);
            if(disconnected.get()!=null)throw new IOException(disconnected.get());
            Bundle value=response.get();
            if(value==null||!id.equals(value.getString(PackContract.TASK_ID))||value.getInt(PackContract.VERSION)!=1
                    ||!EmbeddedContract.PROFILE.equals(value.getString(EmbeddedContract.PROFILE_ID))
                    ||!EmbeddedContract.FORMAT.equals(value.getString(EmbeddedContract.FORMAT_ID)))throw new IOException("PACK_BAD_RESULT");
            String status=value.getString(PackContract.STATUS,PackContract.ERROR);
            if(!PackContract.OK.equals(status)){
                completed=true;
                if(PackContract.CANCELLED.equals(status))throw new InterruptedException("编译已取消");
                throw new BuildFailure(value.getString(PackContract.MESSAGE,"编译失败"),value.getInt(PackContract.LINE),value.getInt(PackContract.COLUMN));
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
            if(!firmware.sha256.equals(value.getString(EmbeddedContract.FIRMWARE_SHA256)))throw new IOException("FIRMWARE_HASH_MISMATCH");
            completed=true;return firmware;
        }finally{
            if(!completed&&remote.get()!=null){
                boolean interrupted=Thread.interrupted();
                try{remote.get().cancel(id);try{finished.await(2,TimeUnit.SECONDS);}catch(InterruptedException ignored){interrupted=true;}}
                catch(RemoteException ignored){}
                finally{if(interrupted)Thread.currentThread().interrupt();}
            }
            for(ParcelFileDescriptor fd:channel)try{fd.close();}catch(IOException ignored){}
            reader.shutdownNow();
            if(bound)bindingContext.unbindService(connection);
            Files.deleteIfExists(input.toPath());
        }
    }
}
