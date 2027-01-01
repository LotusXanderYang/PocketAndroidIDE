package com.example.pocketpythonide;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Only for local app-owned files. A failed write must not truncate the previous version. */
final class PrivateFile {
    private PrivateFile() {}

    interface Writer { void write(OutputStream out) throws IOException; }

    // Report currently free space only. Do not evict caches or request storage allocation.
    @SuppressWarnings("UsableSpace")
    static long usable(java.io.File folder) { return folder.getUsableSpace(); }

    static void checkSpace(long available,long required) throws IOException {
        // getUsableSpace() can also return zero when the provider cannot report capacity.
        if (available > 0 && required > available)
            throw new IOException("存储空间不足，请释放空间后重试。本次至少需要 " +
                    ((required+1023)/1024) + " KiB，当前可用 " + (available/1024) + " KiB");
    }

    static IOException explain(IOException e) {
        String message = e.getMessage();
        if (message != null && (message.contains("ENOSPC") || message.contains("No space left on device")))
            return new IOException("存储空间不足，请释放空间后重试",e);
        return e;
    }

    static void replace(Path target, byte[] bytes) throws IOException {
        checkSpace(usable(target.getParent().toFile()),bytes.length);
        replace(target, out -> out.write(bytes));
    }

    static void replace(Path target, Writer writer) throws IOException {
        Path temp;
        try { temp = Files.createTempFile(target.getParent(), ".save-", ".tmp"); }
        catch (IOException error) { throw explain(error); }
        try {
            try (OutputStream out = Files.newOutputStream(temp)) {
                writer.write(out);
            }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException failure) {
            try { Files.deleteIfExists(temp); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            if (failure instanceof IOException) throw explain((IOException)failure);
            throw failure;
        }
    }
}
