package org.pocketide.pack.embedded.engine;

import android.app.Service;
import android.content.Intent;
import android.os.*;
import org.pocketide.pack.v1.*;
import org.pocketide.pack.embedded.v1.*;
import org.pocketide.esp32.SketchSource;
import org.pocketide.esp32.SketchProject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.*;

/** Bounded compiler-only IPC. USB permissions and device actions belong to the host. */
public abstract class CompilerPackService extends Service {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile BuildTask active;
    private volatile WaitTask waiting;

    protected abstract byte[] compileSource(String source, BooleanSupplier cancelled, Consumer<String> log) throws Exception;
    protected abstract byte[] compileProject(SketchProject project, BooleanSupplier cancelled, Consumer<String> log) throws Exception;

    private void caller() {
        int uid = Binder.getCallingUid();
        if (uid == android.os.Process.myUid()) return;
        String[] names = getPackageManager().getPackagesForUid(uid);
        if (names != null) for (String name : names)
            if ("com.example.pocketandroidide".equals(name)) return;
        throw new SecurityException("Only the IDE may call this service");
    }
    private static boolean id(String value) { return value != null && value.matches("[0-9a-f-]{36}"); }
    private static void close(Closeable item) { if (item != null) try { item.close(); } catch (IOException ignored) { } }
    private Bundle result(String id, String status, String code, String message) {
        Bundle value = new Bundle();
        value.putString(PackContract.TASK_ID, id); value.putInt(PackContract.VERSION, 1);
        value.putString(PackContract.STATUS, status); value.putString(PackContract.ERROR_CODE, code);
        value.putString(PackContract.MESSAGE, message.length() > 4096 ? message.substring(0, 4096) : message);
        value.putString("packId", getPackageName());
        value.putString(EmbeddedContract.PROFILE_ID, EmbeddedContract.PROFILE);
        value.putString(EmbeddedContract.FORMAT_ID, EmbeddedContract.FORMAT);
        SketchSource.Diagnostic error = SketchSource.firstError(message);
        if (error != null) { value.putInt(PackContract.LINE, error.line); value.putInt(PackContract.COLUMN, error.column); }
        return value;
    }
    private final ILanguagePack.Stub language = new ILanguagePack.Stub() {
        @Override public int getProtocolVersion() { caller(); return 1; }
        @Override public void submit(Bundle request, ParcelFileDescriptor input, ParcelFileDescriptor output, ITaskCallback callback) {
            caller();
            if (request == null || input == null || output == null || callback == null) {
                close(input); close(output); throw new IllegalArgumentException("Missing fields");
            }
            String taskId = request.getString(PackContract.TASK_ID, "");
            if (!id(taskId) || request.getInt(PackContract.VERSION) != 1) {
                close(input); close(output); throw new IllegalArgumentException("Invalid request");
            }
            String operation = request.getString(PackContract.OPERATION, "");
            if (EmbeddedContract.CACHE_INFO.equals(operation) || EmbeddedContract.CACHE_CLEAR.equals(operation)) {
                try (OutputStream stream = new ParcelFileDescriptor.AutoCloseOutputStream(output)) {
                    long bytes;
                    synchronized (CompilerPackService.this) {
                        if (active!=null || waiting!=null) throw new IOException("语言包正忙，请稍后重试");
                        org.pocketide.esp32.ObjectCache cache=new org.pocketide.esp32.ObjectCache(getCacheDir(),"");
                        if (EmbeddedContract.CACHE_CLEAR.equals(operation)) cache.clear();
                        bytes=cache.sizeBytes();
                    }
                    stream.write(Long.toString(bytes).getBytes(StandardCharsets.UTF_8));
                    stream.flush();
                    callback.finished(result(taskId,PackContract.OK,"",""));
                } catch(IOException error) {
                    try { callback.finished(result(taskId,PackContract.ERROR,"CACHE_IO",String.valueOf(error.getMessage()))); }
                    catch(RemoteException ignored) { }
                } catch(RemoteException ignored) { }
                finally {close(input); close(output);}
                return;
            }
            if ("testWait".equals(operation)) {
                synchronized (CompilerPackService.this) {
                    if (waiting != null || active != null) { close(input); close(output); throw new IllegalStateException("Busy"); }
                    WaitTask task = new WaitTask(taskId, Binder.getCallingUid(), input, output, callback);
                    waiting = task; worker.execute(task);
                }
                return;
            }
            try (OutputStream stream = new ParcelFileDescriptor.AutoCloseOutputStream(output)) {
                boolean ok = "initialize".equals(operation);
                if (ok) stream.write("Arduino ESP32-S3 compiler ready".getBytes(StandardCharsets.UTF_8));
                callback.finished(result(taskId, ok ? PackContract.OK : PackContract.UNSUPPORTED,
                        ok ? "" : "UNSUPPORTED", ok ? "Compiler extension available" : "Use embedded-build-v1"));
            } catch (IOException | RemoteException ignored) { } finally { close(input); close(output); }
        }
        @Override public void cancel(String taskId) {
            caller(); WaitTask task = waiting;
            if (task != null && task.id.equals(taskId) && task.owner == Binder.getCallingUid()) task.cancel();
        }
    };
    private final IEmbeddedBuild.Stub embedded = new IEmbeddedBuild.Stub() {
        @Override public int getProtocolVersion() { caller(); return EmbeddedContract.PROTOCOL_VERSION; }
        @Override public void build(Bundle request, ParcelFileDescriptor source, ParcelFileDescriptor firmware, IEmbeddedCallback callback) {
            caller();
            if (request == null || source == null || firmware == null || callback == null) {
                close(source); close(firmware); throw new IllegalArgumentException("Missing fields");
            }
            String taskId = request.getString(PackContract.TASK_ID, "");
            String sourceSha = request.getString(EmbeddedContract.SOURCE_SHA256, "");
            String format = request.getString(EmbeddedContract.SOURCE_FORMAT, "");
            if (!id(taskId) || request.getInt(PackContract.VERSION) != 1 || !sourceSha.matches("[0-9a-f]{64}")
                    || (!format.isEmpty() && !EmbeddedContract.PROJECT_FORMAT.equals(format))
                    || !EmbeddedContract.PROFILE.equals(request.getString(EmbeddedContract.PROFILE_ID))) {
                close(source); close(firmware); throw new IllegalArgumentException("Invalid embedded request");
            }
            synchronized (CompilerPackService.this) {
                if (active != null || waiting != null) { close(source); close(firmware); throw new IllegalStateException("Busy"); }
                BuildTask task = new BuildTask(taskId, Binder.getCallingUid(), sourceSha, source, firmware, callback);
                task.multi = !format.isEmpty();
                active = task;
                try { callback.asBinder().linkToDeath(task.death, 0); }
                catch (RemoteException died) { active = null; task.cancel(); return; }
                worker.execute(task);
            }
        }
        @Override public void cancel(String taskId) {
            caller(); BuildTask task = active;
            if (task != null && task.id.equals(taskId) && task.owner == Binder.getCallingUid()) task.cancel();
        }
    };

    private final class BuildTask implements Runnable {
        final String id, sha;
        final int owner;
        final ParcelFileDescriptor source, sink;
        final IEmbeddedCallback callback;
        final AtomicBoolean cancelled = new AtomicBoolean(), replied = new AtomicBoolean();
        final IBinder.DeathRecipient death = this::cancel;
        volatile Thread thread;
        int logBytes;
        boolean multi;
        BuildTask(String id, int owner, String sha, ParcelFileDescriptor source, ParcelFileDescriptor sink, IEmbeddedCallback callback) {
            this.id=id; this.owner=owner; this.sha=sha; this.source=source; this.sink=sink; this.callback=callback;
        }
        void cancel() { cancelled.set(true); close(source); close(sink); Thread current=thread; if(current!=null)current.interrupt(); }
        void check() { if(cancelled.get() || Thread.currentThread().isInterrupted())throw new CancellationException("Build cancelled"); }
        void log(String message) {
            if (message == null || logBytes >= 128 * 1024) return;
            for(int at=0;at<message.length() && logBytes<128*1024;at+=4096) {
                String part=message.substring(at,Math.min(at+4096,message.length())); logBytes+=part.length()*2;
                try { callback.progress(id,part); } catch(RemoteException died) { cancel(); return; }
            }
        }
        void finish(Bundle value) {
            synchronized(CompilerPackService.this){if(active==this)active=null;}
            if(replied.compareAndSet(false,true))try{callback.finished(value);}catch(RemoteException ignored){}
        }
        @Override public void run() {
            thread=Thread.currentThread();
            SketchProject project = null;
            try {
                check(); String text = null;
                try(InputStream input=new ParcelFileDescriptor.AutoCloseInputStream(source)){
                    if (multi) project = SketchProject.read(input);
                    else text=SketchSource.read(input);
                }
                if(!sha.equals(multi ? project.sha256 : SketchSource.sha256(text)))throw new IOException("SOURCE_HASH_MISMATCH");
                check();
                byte[] image = multi ? compileProject(project,cancelled::get,this::log)
                        : compileSource(text,cancelled::get,this::log);
                check();
                if(image.length!=EmbeddedContract.FIRMWARE_BYTES)throw new IOException("Unexpected firmware size");
                try(OutputStream output=new ParcelFileDescriptor.AutoCloseOutputStream(sink)) {
                    for(int at=0;at<image.length;at+=65536){check();output.write(image,at,Math.min(65536,image.length-at));}
                }
                check(); Bundle value=result(id,PackContract.OK,"","Firmware built");
                value.putString(EmbeddedContract.SOURCE_SHA256,sha);
                value.putString(EmbeddedContract.FIRMWARE_SHA256,hex(java.security.MessageDigest.getInstance("SHA-256").digest(image)));
                finish(value);
            } catch(Exception failure) {
                boolean stop=cancelled.get() || failure instanceof InterruptedException || failure instanceof CancellationException;
                String message=String.valueOf(failure.getMessage()); if(!stop)log(message);
                Bundle failureResult = result(id,stop?PackContract.CANCELLED:PackContract.ERROR,stop?"CANCELLED":"BUILD_FAILED",message);
                if (multi) {
                    failureResult.remove(PackContract.LINE);
                    failureResult.remove(PackContract.COLUMN);
                    SketchProject.Diagnostic error = project == null ? null : project.firstError(message);
                    if (error != null) {
                        failureResult.putString(EmbeddedContract.ERROR_PATH,error.path);
                        failureResult.putInt(PackContract.LINE,error.line);
                        failureResult.putInt(PackContract.COLUMN,error.column);
                    }
                }
                finish(failureResult);
            } finally {
                close(source);close(sink);callback.asBinder().unlinkToDeath(death,0);
                synchronized(CompilerPackService.this){if(active==this)active=null;}
            }
        }
    }
    private final class WaitTask implements Runnable {
        final String id; final int owner; final ParcelFileDescriptor source,sink; final ITaskCallback callback;
        volatile boolean cancelled; volatile Thread thread;
        WaitTask(String id,int owner,ParcelFileDescriptor source,ParcelFileDescriptor sink,ITaskCallback callback){this.id=id;this.owner=owner;this.source=source;this.sink=sink;this.callback=callback;}
        void cancel(){cancelled=true;close(source);close(sink);if(thread!=null)thread.interrupt();}
        @Override public void run(){
            thread=Thread.currentThread();
            try{long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);while(!cancelled&&System.nanoTime()<until)Thread.sleep(100);}
            catch(InterruptedException ignored){cancelled=true;}
            finally{close(source);close(sink);try{callback.finished(result(id,cancelled?PackContract.CANCELLED:PackContract.ERROR,cancelled?"CANCELLED":"TIMEOUT","Self-test wait finished"));}catch(RemoteException ignored){}
                synchronized(CompilerPackService.this){if(waiting==this)waiting=null;}}
        }
    }
    private static String hex(byte[] bytes){StringBuilder out=new StringBuilder();for(byte b:bytes)out.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return out.toString();}
    @Override public IBinder onBind(Intent intent){return intent!=null&&EmbeddedContract.ACTION.equals(intent.getAction())?embedded:language;}
    @Override public boolean onUnbind(Intent intent){
        if(intent!=null&&EmbeddedContract.ACTION.equals(intent.getAction())){BuildTask build=active;if(build!=null)build.cancel();}
        else{WaitTask wait=waiting;if(wait!=null)wait.cancel();}
        return false;
    }
    @Override public void onDestroy(){BuildTask build=active;if(build!=null)build.cancel();WaitTask wait=waiting;if(wait!=null)wait.cancel();worker.shutdownNow();super.onDestroy();}
}
