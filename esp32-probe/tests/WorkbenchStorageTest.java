package com.example.pocketpythonide;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;

public final class WorkbenchStorageTest {
    private static int checks;
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        checks++;
    }
    public static void main(String[] args) throws Exception {
        Throwable nested=new IOException("content://SECRET/firmware.bin");
        nested.setStackTrace(new StackTraceElement[]{new StackTraceElement("Build","submit","SECRET.cpp",32)});
        String crash=CrashSummary.describe(new IllegalArgumentException("SECRET",nested));
        check(!crash.contains("SECRET") && crash.contains("Build.submit:32") && crash.contains("IOException"),"redacted cause and frame");
        check(crash.length()<=CrashSummary.LIMIT,"bounded crash summary");
        PrivateFile.checkSpace(0,8192);
        PrivateFile.checkSpace(8192,8192);
        try{PrivateFile.checkSpace(8191,8192);throw new AssertionError("insufficient space");}
        catch(IOException error){check(error.getMessage().contains("空间不足"),"storage preflight");}
        check(PrivateFile.explain(new IOException("ENOSPC")).getMessage().contains("空间不足"),"storage exhausted during write");
        Path dir = Files.createTempDirectory("workbench-save-");
        Path file = dir.resolve("sketch.cpp");
        try {
            byte[] first = "原始内容\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            PrivateFile.replace(file, first);
            try {
                PrivateFile.replace(file, out -> {
                    out.write(65);
                    throw new IOException("simulated disk full");
                });
                throw new AssertionError("partial write was accepted");
            } catch (IOException expected) {
                check(expected.getMessage().equals("simulated disk full"), "original exception");
            }
            check(Arrays.equals(first, Files.readAllBytes(file)), "write failure preserves original");
            try (java.util.stream.Stream<Path> entries = Files.list(dir)) {
                check(entries.count() == 1, "no scratch files left");
            }
            PrivateFile.replace(file, new byte[0]);
            check(Files.size(file) == 0, "empty document can replace old text");
            PrivateFile.replace(file, first);
            check(Arrays.equals(first, Files.readAllBytes(file)), "successful replacement");
        } finally {
            Files.deleteIfExists(file);
            Files.delete(dir);
        }

        BuildHistory history = new BuildHistory();
        for (int i=0; i<2000; i++) history.add("成功 · " + i);
        check(history.size() == 100 && history.text().startsWith("成功 · 1900"), "count limit");
        history.add("构建中 · main.cpp");
        history.remove("构建中 · main.cpp");
        check(!history.text().contains("构建中"), "pending status removed");
        history.add("错误位置\n" + "🟡".repeat(150000) + "\n最新诊断");
        String report = history.text();
        check(report.length() <= 65536 && report.startsWith("错误位置") && report.endsWith("最新诊断"), "long report");
        check(java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(report), "valid surrogate pairs");
        for (int i=0; i<100; i++) history.add("x".repeat(4096) + i);
        check(history.text().length() <= 65536 && history.text().endsWith("99"), "total budget");
        history.clear();
        check(history.isEmpty() && history.text().isEmpty(), "history clears");
        SerialDisplayQueue queue = new SerialDisplayQueue();
        int posts = 0;
        for (int i=0; i<10000; i++) if (queue.offer(0, "frame=" + i + "\n")) posts++;
        check(posts == 1, "slow UI has just one pending refresh");
        String tail = queue.take(true);
        check(tail.length() <= 24000 && tail.endsWith("frame=9999\n"), "bounded latest output");
        check(queue.offer(0,"old"), "resumes after drain");
        queue.reset(1);
        check(!queue.offer(0,"late") && !queue.offer(1,"new"), "reuse callback after clear");
        check(queue.take(false).equals("new"), "direct append takes only new generation");
        check(!queue.offer(1,"last") && queue.take(true).equals("last"), "pending callback drains subsequent data");
        check(SerialDisplayQueue.append("🟢","x".repeat(23999)).equals("x".repeat(23999)), "no broken surrogate");
        check(CppCompletions.suggest("vec",3,true).items.stream().anyMatch(item -> item.label.equals("vector")), "C++ vector");
        check(CppCompletions.suggest("vec",3,false).items.stream().noneMatch(item -> item.label.equals("vector")), "C excludes C++");
        check(CppCompletions.suggest("pri",3,false).items.stream().anyMatch(item -> item.label.equals("printf")), "C printf");
        check(PythonCompletions.suggest("pri",3).items.stream().anyMatch(item -> item.label.equals("print")), "Python print");
        check(PythonCompletions.suggest("tor",3).items.stream().noneMatch(item -> item.label.equals("torch")), "no Lab symbols");
        System.out.println("M24 storage, history, serial display and editor: " + checks + " checks passed");
    }
}
