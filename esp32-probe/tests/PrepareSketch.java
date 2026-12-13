package org.pocketide.esp32;

import java.nio.file.*;

/** Feed the exact Android source preparation code into the host-side compiler replay. */
public final class PrepareSketch {
    public static void main(String[] args) throws Exception {
        String source;
        try (java.io.InputStream in = Files.newInputStream(Path.of(args[0]))) { source = SketchSource.read(in); }
        Files.writeString(Path.of(args[1]), SketchSource.translationUnit(source, args[2]));
        System.out.println("Prepared editor source SHA-256 " + SketchSource.sha256(source));
    }
}
