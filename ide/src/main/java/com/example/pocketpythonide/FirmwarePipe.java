package com.example.pocketpythonide;

import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import org.pocketide.pack.embedded.v1.EmbeddedContract;
import java.io.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** One submission owns the pipe, bounded reader and temporary read-only source descriptor. */
final class FirmwarePipe implements AutoCloseable {
    private final ParcelFileDescriptor[] pipe;
    private final FutureTask<byte[]> result;
    private final File source;
    private volatile boolean closing;

    FirmwarePipe(File cache) throws IOException {
        pipe = ParcelFileDescriptor.createPipe();
        try {
            source = File.createTempFile("embedded-source-", ".cpp", cache);
        } catch (IOException | RuntimeException failure) {
            closePipe();
            throw failure;
        }
        result = new FutureTask<>(this::receive);
    }

    ParcelFileDescriptor start(byte[] data) throws IOException {
        PrivateFile.checkSpace(PrivateFile.usable(source.getParentFile()),data.length);
        java.nio.file.Files.write(source.toPath(), data);
        new Thread(result, "arduino-firmware-reader").start();
        return ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    ParcelFileDescriptor writer() { return pipe[1]; }

    // On Android 8 a blocking pipe read can survive both interrupt and close while
    // the remote writer is still held. Only this thread consumes data from the pipe.
    private void readable(StructPollfd[] fds) throws IOException {
        while (!closing && !Thread.currentThread().isInterrupted()) {
            try {
                if (Os.poll(fds, 100)>0 && !closing) return; // includes HUP: read the tail or EOF
            } catch (ErrnoException error) {
                if (error.errno!=OsConstants.EINTR) throw new IOException("固件管道等待失败",error);
            }
        }
        throw new InterruptedIOException("固件接收已取消");
    }

    private byte[] receive() throws IOException {
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pipe[0])) {
            StructPollfd read = new StructPollfd();
            read.fd = pipe[0].getFileDescriptor();
            read.events = (short)OsConstants.POLLIN;
            StructPollfd[] fds = {read};
            // Avoid allocating a second 4 MiB image when collecting the result.
            readable(fds);
            int first = in.read();
            if (first < 0) return new byte[0]; // Compilation errors have no binary payload.
            byte[] bytes = new byte[EmbeddedContract.FIRMWARE_BYTES];
            bytes[0] = (byte) first;
            int pos = 1;
            while (pos < bytes.length) {
                readable(fds);
                int n = in.read(bytes, pos, Math.min(65536, bytes.length - pos));
                if (n < 0) throw new IOException("固件传输提前结束，请重新编译 (FIRMWARE_SIZE_MISMATCH)");
                pos += n;
            }
            readable(fds);
            if (in.read() != -1) throw new IOException("固件超出预期大小，请重新验证语言包 (FIRMWARE_LIMIT)");
            return bytes;
        }
    }

    byte[] await(long deadline, BooleanSupplier cancelled) throws IOException, InterruptedException {
        while (!cancelled.getAsBoolean() && !Thread.currentThread().isInterrupted()) {
            if (System.nanoTime() >= deadline)
                throw new IOException("接收固件超时，请重新编译 (FIRMWARE_PIPE_TIMEOUT)");
            try {
                byte[] image = result.get(100, TimeUnit.MILLISECONDS);
                if (image.length == 0) throw new IOException("未收到固件，请重新编译 (FIRMWARE_SIZE_MISMATCH)");
                return image;
            } catch (TimeoutException waiting) {
                // Check cancellation and the original build deadline between polls.
            } catch (ExecutionException error) {
                Throwable cause = error.getCause();
                if (cause instanceof IOException) throw (IOException) cause;
                throw new IOException("接收固件失败，请重新编译", cause);
            }
        }
        throw new InterruptedException("编译已取消");
    }

    private void closePipe() {
        for (ParcelFileDescriptor fd : pipe) try { fd.close(); } catch (IOException ignored) {}
    }

    @Override public void close() throws IOException {
        closing = true;
        result.cancel(true);
        closePipe();
        java.nio.file.Files.deleteIfExists(source.toPath());
    }
}
