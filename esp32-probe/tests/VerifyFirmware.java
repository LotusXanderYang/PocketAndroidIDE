package org.pocketide.esp32;

import java.nio.file.Files;
import java.nio.file.Path;

/** Checks a real build with the same validation used by the Android import screen. */
public final class VerifyFirmware {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Usage: VerifyFirmware <merged.bin>");
        MergedFirmware firmware = new MergedFirmware(Files.readAllBytes(Path.of(args[0])));
        System.out.println("ESP32-S3 merged firmware accepted by Android importer");
        System.out.println("Bytes: " + firmware.length());
        System.out.println("Declared Flash: " + firmware.flashSize);
        System.out.println("SHA-256: " + firmware.sha256);
    }
}
