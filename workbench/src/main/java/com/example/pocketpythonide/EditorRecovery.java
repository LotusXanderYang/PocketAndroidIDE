package com.example.pocketpythonide;

import android.os.Bundle;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Keep large editor text out of saved-state IPC. Never write it back to a workspace here. */
final class EditorRecovery {
    private static final int INLINE = 32768, PREVIEW = 24000, TAB_BUDGET = 16384;
    private static final String FILE = "recovery.file", DIGEST = "recovery.sha256";
    private File snapshot;

    static ArrayList<String> tabs(List<String> open) {
        int start = open.size(), left = TAB_BUDGET;
        while (start > 0 && (left -= open.get(start - 1).length() + 4) >= 0) start--;
        return new ArrayList<>(open.subList(start, open.size()));
    }

    static String preview(CharSequence text) {
        if (text.length() <= PREVIEW) return text.toString();
        int at = text.length() - PREVIEW;
        if (Character.isLowSurrogate(text.charAt(at))) at++;
        return "… 仅恢复末尾输出 …\n" + text.subSequence(at, text.length()).toString();
    }

    private static byte[] digest(byte[] bytes) {
        try { return MessageDigest.getInstance("SHA-256").digest(bytes); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    void save(Bundle out, File root, String source, boolean pending) throws IOException {
        if (source.length() <= INLINE) {
            out.putString(pending ? "pendingRecoverySource" : "source", source);
            discard();
            return;
        }
        byte[] bytes = source.getBytes(StandardCharsets.UTF_8);
        byte[] hash = digest(bytes);
        byte[] loaded = out.getByteArray("loadedHash");
        if (!pending && loaded != null && MessageDigest.isEqual(hash, loaded)) {
            // The original file is the recovery source. Avoid copying unedited large files.
            out.putBoolean("recovery.unchanged", true);
            discard();
            return;
        }
        File dir = new File(root, "editor-recovery");
        Files.createDirectories(dir.toPath());
        File next = new File(dir, UUID.randomUUID() + ".draft");
        PrivateFile.replace(next.toPath(), bytes);
        out.putString(FILE, next.getName());
        out.putByteArray(DIGEST, hash);
        out.putBoolean("recovery.pending", pending);
        discard();
        snapshot = next;
    }

    static boolean pending(Bundle state) {
        return state.getBoolean("recovery.pending") || state.getString("pendingRecoverySource") != null;
    }

    String read(Bundle state, File root) throws IOException {
        String name = state.getString(FILE);
        if (name == null) return state.getString(pending(state) ? "pendingRecoverySource" : "source");
        if (!name.matches("[0-9a-f-]{36}[.]draft")) throw new IOException("草稿标识无效");
        File file = new File(new File(root, "editor-recovery"), name);
        byte[] data = Files.readAllBytes(file.toPath());
        byte[] expected = state.getByteArray(DIGEST);
        if (expected == null || !MessageDigest.isEqual(digest(data), expected))
            throw new IOException("草稿校验失败，已保留原文件");
        snapshot = file;
        return new String(data, StandardCharsets.UTF_8);
    }

    void discard() {
        if (snapshot != null) {
            if (!snapshot.delete() && snapshot.exists())
                android.util.Log.w("EditorRecovery", "未能清理上次页面快照");
            snapshot = null;
        }
    }
}
