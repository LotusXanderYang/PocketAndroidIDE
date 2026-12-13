package org.pocketide.esp32;

import java.io.Closeable;
import java.io.IOException;

/** A session has exactly one reader and one writer, both on the task thread. */
public interface SerialTransport extends Closeable {
    int read(byte[] bytes, int timeoutMillis) throws IOException;
    void write(byte[] bytes, int timeoutMillis) throws IOException;
}
