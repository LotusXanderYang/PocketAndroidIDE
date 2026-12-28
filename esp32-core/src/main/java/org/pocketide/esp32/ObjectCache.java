package org.pocketide.esp32;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Disposable, bounded object files in the compiler APK's private cache. */
public final class ObjectCache {
    private static final int MAX_OBJECT = 8 * 1024 * 1024;
    private static final long MAX_TOTAL = 64L * 1024 * 1024;
    private final File root;
    private final String toolchain;

    public ObjectCache(File cacheDir, String toolchain) {
        root = new File(cacheDir, "esp32-objects-v1");
        this.toolchain = toolchain;
    }

    private static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    String key(File expanded, List<String> flags) throws IOException {
        MessageDigest hash = sha();
        hash.update(toolchain.getBytes(StandardCharsets.UTF_8));
        for (String arg : flags) {
            hash.update((byte)0);
            hash.update(arg.getBytes(StandardCharsets.UTF_8));
        }
        hash.update((byte)0);
        try (InputStream in = new FileInputStream(expanded)) {
            byte[] buf = new byte[65536];
            for (int n; (n=in.read(buf))!=-1;) hash.update(buf,0,n);
        }
        return MergedFirmware.hex(hash.digest());
    }

    private File entry(String key) {
        if (!key.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid object key");
        return new File(root,key+".obj");
    }

    private static byte[] checksum(String key, byte[] object) {
        MessageDigest hash = sha();
        hash.update(key.getBytes(StandardCharsets.UTF_8));
        return hash.digest(object);
    }

    boolean restore(String key, File object) {
        File file = entry(key);
        try {
            if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) return false;
            long length = file.length()-32;
            if (length<52 || length>MAX_OBJECT) return false;
            byte[] digest = new byte[32], data = new byte[(int)length];
            try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
                in.readFully(digest);
                in.readFully(data);
                if (in.read()!=-1 || !MessageDigest.isEqual(digest,checksum(key,data))) return false;
            }
            Files.write(object.toPath(),data);
            file.setLastModified(System.currentTimeMillis());
            return true;
        } catch (IOException unavailable) { return false; }
    }

    boolean store(String key, File object) {
        if (object.length()<52 || object.length()>MAX_OBJECT) return false;
        try {
            Files.createDirectories(root.toPath());
            byte[] data = Files.readAllBytes(object.toPath());
            Path temp = Files.createTempFile(root.toPath(), "item-", ".tmp");
            try {
                try (OutputStream out = new FileOutputStream(temp.toFile())) {
                    out.write(checksum(key,data));
                    out.write(data);
                }
                Files.move(temp,entry(key).toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(temp); }
            trim(MAX_TOTAL);
            return true;
        } catch (IOException unavailable) { return false; }
    }

    // Only manage files produced here. Never traverse directories or follow links.
    private File[] entries() throws IOException {
        if (!root.exists()) return new File[0];
        File[] files = root.listFiles(file -> file.getName().matches("[a-f0-9]{64}[.]obj|item-[0-9]+[.]tmp")
                && Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS));
        if (files == null) throw new IOException("无法读取编译缓存");
        return files;
    }

    public long sizeBytes() throws IOException {
        long size=0;
        for(File f:entries())size+=f.length();
        return size;
    }

    void trim(long budget) throws IOException {
        File[] files=entries();
        Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed());
        int kept = 0;
        for (File file : files) {
            long size = file.length();
            if (budget==0 || file.getName().endsWith(".tmp") || size>budget || kept>=256)
                Files.deleteIfExists(file.toPath());
            else { kept++; budget-=size; }
        }
    }

    public void clear() throws IOException { trim(0); }
}
