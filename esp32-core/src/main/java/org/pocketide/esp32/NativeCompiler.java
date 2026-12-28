package org.pocketide.esp32;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Compile a sketch or a set of independent C++ units against the cached Core/SDK. */
public final class NativeCompiler {
    private final Context context;
    private final BooleanSupplier cancelled;
    private final Consumer<String> log;
    private volatile boolean aborted;
    private volatile File cancelFile;
    private String compilerHash;
    public NativeCompiler(Context context, BooleanSupplier cancelled, Consumer<String> log) {
        this.context = context; this.cancelled = cancelled; this.log = log;
    }
    public void cancel() {
        aborted = true;
        File marker = cancelFile;
        if (marker != null) try { Files.write(marker.toPath(), new byte[]{1}); } catch (IOException ignored) { }
    }
    private void check() {
        if (aborted || cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())
            throw new CancellationException("本机编译已取消");
    }
    private String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
    private File prepare() throws Exception {
        JSONObject manifest;
        try (InputStream in = context.getAssets().open("compiler-manifest.json")) {
            ByteArrayOutputStream data = new ByteArrayOutputStream(); byte[] b = new byte[4096]; int n;
            while ((n = in.read(b)) != -1) {
                if (data.size() + n > 65536) throw new IOException("编译组件清单超限");
                data.write(b, 0, n);
            }
            manifest = new JSONObject(data.toString("UTF-8"));
            compilerHash = MergedFirmware.hex(MergedFirmware.digest("SHA-256",data.toByteArray()));
        }
        String sha = manifest.getString("sha256");
        if (!sha.matches("[0-9a-f]{64}")) throw new IOException("编译组件摘要格式无效");
        File root = new File(context.getFilesDir(), "esp32-compiler/" + sha);
        File ready = new File(root, ".ready");
        if (ready.isFile() && sha.equals(read(ready)) && new File(root, "profile.json").isFile()) return root;
        log.accept("校验本机编译组件……");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] bytes = new byte[65536]; int n;
        try (InputStream in = context.getAssets().open("esp32-compiler.zip")) {
            while ((n = in.read(bytes)) != -1) { check(); digest.update(bytes, 0, n); }
        }
        if (!sha.equals(MergedFirmware.hex(digest.digest()))) throw new IOException("编译组件摘要不一致");
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("无法创建编译组件目录");
        log.accept("首次解压编译组件，保持应用在前台……");
        long total = 0; int files = 0;
        String boundary = root.getCanonicalPath() + File.separator;
        try (ZipInputStream zip = new ZipInputStream(context.getAssets().open("esp32-compiler.zip"))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                check();
                String name = entry.getName();
                File dest = new File(root, name);
                if (name.contains("\\") || name.contains(":") || name.startsWith("/")
                        || !dest.getCanonicalPath().startsWith(boundary) || ++files > 20000)
                    throw new IOException("编译组件路径无效或文件数超限");
                if (entry.isDirectory()) {
                    if (!dest.isDirectory() && !dest.mkdirs()) throw new IOException("无法创建组件子目录");
                    continue;
                }
                File parent = dest.getParentFile();
                if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("无法创建组件子目录");
                long size = 0;
                try (OutputStream out = new FileOutputStream(dest)) {
                    while ((n = zip.read(bytes)) != -1) {
                        check(); total += n; size += n;
                        if (total > 256L * 1024 * 1024 || size > 64L * 1024 * 1024)
                            throw new IOException("编译组件解压大小超限");
                        out.write(bytes, 0, n);
                    }
                }
            }
        }
        if (total != manifest.getLong("uncompressedBytes")) throw new IOException("编译组件大小不一致");
        Files.write(ready.toPath(), sha.getBytes(StandardCharsets.UTF_8));
        return root;
    }
    public MergedFirmware compile(String source) throws Exception {
        source = SketchSource.normalize(source);
        if (source.trim().isEmpty()) throw new IOException("请先编写草稿");
        return compile(source, null);
    }
    public MergedFirmware compileProject(SketchProject project) throws Exception {
        return compile(null, project);
    }
    private static List<String> args(JSONArray array) throws Exception {
        List<String> result = new ArrayList<>();
        for (int i=0; i<array.length(); i++) result.add(array.getString(i));
        return result;
    }
    private MergedFirmware compile(String source, SketchProject project) throws Exception {
        String sourceSha = project == null ? SketchSource.sha256(source) : project.sha256;
        check();
        String nativeDir = context.getApplicationInfo().nativeLibraryDir;
        for (String name : new String[]{"dispatch", "gpp", "cc1plus", "gcc", "cc1", "as", "ld"}) {
            if (!new File(nativeDir, "libesp_" + name + ".so").canExecute())
                throw new IOException("此构建缺少可用的 ARM64 本机编译组件");
        }
        File profile = prepare(); check();
        File task = new File(context.getCacheDir(), "esp32-build-" + UUID.randomUUID());
        if (!task.mkdirs()) throw new IOException("无法创建编译任务目录");
        try {
            return build(source, project, sourceSha, nativeDir, profile, task);
        } finally {
            cancelFile = null;
            discardTask(task);
        }
    }
    // Only remove this invocation's private scratch tree, never follow symbolic links.
    private static void discardTask(File file) {
        if (!Files.isSymbolicLink(file.toPath()) && file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) discardTask(child);
        }
        if (!file.delete() && file.exists()) android.util.Log.w("NativeCompiler","未能清理临时编译文件");
    }
    private MergedFirmware build(String source, SketchProject project, String sourceSha,
            String nativeDir, File profile, File task) throws Exception {
        cancelFile = new File(task, "cancelled");
        String id = Long.toString(System.currentTimeMillis());
        JSONObject recipe = new JSONObject(read(new File(profile, "profile.json")));
        log.accept("Android 本机编译 ID：" + id);
        log.accept((project == null ? "草稿" : "工程") + " SHA-256 " + sourceSha);
        List<String> compileArgs = args(recipe.getJSONArray("compileArgs"));
        List<String> linkArgs = args(recipe.getJSONArray("linkArgs"));
        if (project == null) {
            Files.write(new File(task, "sketch.cpp").toPath(), source.getBytes(StandardCharsets.UTF_8));
            Files.write(new File(task, "sketch.generated.cpp").toPath(), SketchSource.translationUnit(source, id).getBytes(StandardCharsets.UTF_8));
            log.accept("编译 Arduino 草稿……");
            run("compile", compileArgs, profile, task, nativeDir, null);
            verifyElf(new File(task, "sketch.o"), 1);
        } else {
            ProjectRecipe plan = new ProjectRecipe(project, id);
            log.accept("工程编译选项 · " + project.options.summary());
            plan.writeSources(task);
            ObjectCache cache = new ObjectCache(context.getCacheDir(), compilerHash);
            int hits = 0;
            for (int i = 0; i < project.units.size(); i++) {
                check();
                String label = " " + (i+1) + "/" + project.units.size() + " · " + project.units.get(i);
                File expanded = new File(task, plan.expanded(i)), object = new File(task, plan.object(i));
                log.accept("检查依赖" + label);
                run("expand-" + i, plan.preprocess(compileArgs,i), profile, task, nativeDir, null, plan.isC(i));
                List<String> flags = plan.compileExpanded(compileArgs,i);
                String key = cache.key(expanded,flags);
                check();
                if (cache.restore(key,object)) {
                    verifyElf(object,1);
                    hits++;
                    log.accept("复用目标文件" + label);
                } else {
                    log.accept("编译 Arduino 工程" + label);
                    run("compile-" + i, flags, profile, task, nativeDir, null, plan.isC(i));
                    verifyElf(object,1);
                    check();
                    // Don't hide compiler warnings on the next build.
                    if (new File(task,"compile-" + i + ".log").length()==0 && !cache.store(key,object))
                        log.accept("目标文件未缓存 · " + project.units.get(i));
                }
                Files.deleteIfExists(expanded.toPath());
            }
            log.accept("增量编译 · 复用 " + hits + " · 重新编译 " + (project.units.size()-hits));
            linkArgs = plan.link(linkArgs);
        }
        File specs = new File(task, "direct-ld.specs");
        Files.write(specs.toPath(), ("*linker:\n" + nativeDir + "/libesp_ld.so\n").getBytes(StandardCharsets.UTF_8));
        log.accept(project == null ? "链接 Arduino 草稿……" : "链接 Arduino 工程……");
        run("link", linkArgs, profile, task, nativeDir, "-specs=" + specs.getAbsolutePath());
        File elf = new File(task, "sketch.elf"); verifyElf(elf, 2); check();
        log.accept("生成 ESP32-S3 固件镜像……");
        byte[] merged = Esp32S3Image.merged(Files.readAllBytes(elf.toPath()), profile.toPath(),
                project==null?S3Partition.DEFAULT:project.options.partition);
        check();
        MergedFirmware result = new MergedFirmware(merged);
        log.accept("本机编译完成，编译 ID " + id + "\n固件 SHA-256 " + result.sha256);
        return result;
    }
    private void verifyElf(File file, int type) throws IOException {
        if (!file.isFile() || file.length() < 52 || file.length() > 64L * 1024 * 1024)
            throw new IOException("编译产物缺失或大小无效");
        byte[] header = new byte[52];
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) { in.readFully(header); }
        if (header[0] != 127 || header[1] != 'E' || header[2] != 'L' || header[3] != 'F'
                || header[4] != 1 || header[5] != 1 || MergedFirmware.u16(header, 18) != 94
                || MergedFirmware.u16(header, 16) != type)
            throw new IOException("编译产物不是预期的 Xtensa ELF32 小端文件");
    }
    private void run(String phase, List<String> arguments, File profile, File task,
            String nativeDir, String extra) throws Exception {
        run(phase,arguments,profile,task,nativeDir,extra,false);
    }
    private void run(String phase, List<String> arguments, File profile, File task,
            String nativeDir, String extra, boolean c) throws Exception {
        check();
        File pid = new File(task, phase + ".pid"), output = new File(task, phase + ".log");
        String dispatch = nativeDir + "/libesp_dispatch.so";
        List<String> command = new ArrayList<>(Arrays.asList(dispatch, "--driver", nativeDir,
                pid.getAbsolutePath(), c?"libesp_gcc.so":"libesp_gpp.so", "-B" + nativeDir + "/", "-wrapper", dispatch + "," + nativeDir));
        if (extra != null) command.add(extra);
        command.add("-fdiagnostics-color=never"); command.add("-fmessage-length=0");
        for (String argument : arguments) {
            if (argument.startsWith("project/") || argument.startsWith("-Iproject/")) { command.add(argument); continue; }
            if (phase.equals("compile") && argument.equals("${TASK}/sketch.cpp")) argument = "${TASK}/sketch.generated.cpp";
            command.add(argument.replace("${PROFILE}", profile.getAbsolutePath()).replace("${TASK}", task.getAbsolutePath()));
        }
        ProcessBuilder builder = new ProcessBuilder(command).directory(task).redirectErrorStream(true).redirectOutput(output);
        builder.environment().put("POCKET_ESP_CANCEL_FILE", cancelFile.getAbsolutePath());
        builder.environment().put("TMPDIR", task.getAbsolutePath());
        builder.environment().put("GCC_EXEC_PREFIX", nativeDir + "/");
        Process process = builder.start();
        boolean finished = false;
        try {
            File expanded = phase.startsWith("expand-") ? new File(task,"unit-"+phase.substring(7)+".ii") : null;
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(10);
            while (!(finished = process.waitFor(200, TimeUnit.MILLISECONDS))) {
                check();
                if (expanded!=null && expanded.length()>64L*1024*1024) throw new IOException("预处理结果超过 64 MiB");
                if (System.nanoTime() > deadline || output.length() > 4L * 1024 * 1024)
                    throw new IOException("编译阶段超时或日志超限：" + phase);
            }
            check();
            if (expanded!=null && expanded.length()>64L*1024*1024) throw new IOException("预处理结果超过 64 MiB");
            if (process.exitValue() != 0) throw new IOException(phase + " 失败（" + process.exitValue() + "）\n" + readLog(output));
            if (output.length() > 0) log.accept(readLog(output));
        } finally {
            if (!finished) {
                boolean interrupted = Thread.interrupted(); // Cleanup must run even after Activity destruction interrupted the worker.
                try {
                    try { Files.write(cancelFile.toPath(), new byte[]{1}); } catch (IOException ignored) { }
                    if (pid.isFile()) {
                        String number = read(pid).trim();
                        if (number.matches("[0-9]{1,10}")) {
                            Process killer = new ProcessBuilder(dispatch, "--kill", number).start();
                            try {
                                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                                while (killer.isAlive() && System.nanoTime() < until) {
                                    try { killer.waitFor(100, TimeUnit.MILLISECONDS); }
                                    catch (InterruptedException ignored) { interrupted = true; }
                                }
                            } finally { if (killer.isAlive()) killer.destroyForcibly(); }
                        }
                    }
                } finally { process.destroyForcibly(); if (interrupted) Thread.currentThread().interrupt(); }
            }
        }
    }
    private String readLog(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream data = new ByteArrayOutputStream(); byte[] b = new byte[4096]; int n;
            while (data.size() < 24000 && (n = in.read(b, 0, Math.min(b.length, 24000 - data.size()))) != -1) data.write(b, 0, n);
            return data.toString("UTF-8");
        }
    }
}
