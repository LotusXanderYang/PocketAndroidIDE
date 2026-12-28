package com.example.pocketpythonide;

import org.pocketide.esp32.SketchProject;
import org.pocketide.esp32.SketchSource;
import java.io.*;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Callable;

/** Captures the selected workspace, never giving its URI or unrelated files to the compiler. */
final class ArduinoWorkspace implements Callable<SketchProject> {
    private final WorkspaceFiles folder;
    private final File internal;

    ArduinoWorkspace(WorkspaceFiles folder, File internal) {
        this.folder = folder;
        this.internal = internal;
    }

    private static boolean included(String path) throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("读取工程已取消");
        return !path.startsWith(".") && !path.contains("/.") && SketchProject.input(path);
    }

    @Override public SketchProject call() throws IOException {
        return snapshot(null,null);
    }

    private SketchProject snapshot(String edited, String source) throws IOException {
        SketchProject.Builder builder = new SketchProject.Builder();
        if (folder != null) {
            builder.sketchName(folder.name());
            for (WorkspaceFiles.Entry entry : folder.listTree()) {
                if (entry.directory || !included(entry.path)) continue;
                if (entry.path.equals(edited)) {
                    builder.add(edited,source);
                    continue;
                }
                if (entry.size > SketchSource.MAX_BYTES) throw new IOException(entry.path + " 超过 128 KiB");
                try {
                    byte[] bytes = folder.read(entry, SketchSource.MAX_BYTES);
                    builder.add(entry.path, SketchSource.read(new ByteArrayInputStream(bytes)));
                } catch (IOException error) { throw new IOException(entry.path + " · " + error.getMessage(), error); }
            }
        } else {
            File[] files = internal.listFiles();
            if (files == null) throw new IOException("无法读取内部工作区");
            for (File file : files) {
                String name = file.getName();
                if (!file.isFile() || Files.isSymbolicLink(file.toPath()) || !included(name)) continue;
                try (InputStream in = new FileInputStream(file)) {
                    builder.add(name, SketchSource.read(in));
                } catch (IOException error) { throw new IOException(name + " · " + error.getMessage(), error); }
            }
        }
        return builder.build();
    }

    /** Publish a new independent copy only after every file has been written and checked. */
    WorkspaceFiles copy(android.content.Context context, String edited, String source) throws IOException {
        SketchProject project = snapshot(edited,source);
        if (edited != null && !project.files.containsKey(edited))
            throw new IOException("当前文件不在工程内，编辑内容仍保留在原窗口");
        ArduinoZip archive=new ArduinoZip(folder.name());
        for (java.util.Map.Entry<String,String> entry : project.files.entrySet()) {
            String text = entry.getKey().equals(edited) ? source : entry.getValue();
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > SketchSource.MAX_BYTES) bytes = entry.getValue().getBytes(StandardCharsets.UTF_8);
            archive.add(entry.getKey(),bytes);
        }
        for(WorkspaceFiles.Entry entry:folder.listTree())
            if(!entry.directory && ArduinoZip.metadata(entry.path))
                archive.add(entry.path,folder.read(entry,SketchSource.MAX_BYTES));
        return ArduinoProjects.restore(context,archive);
    }
}
