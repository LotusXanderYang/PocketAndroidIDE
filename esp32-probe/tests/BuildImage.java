package org.pocketide.esp32;
import java.nio.file.Files;
import java.nio.file.Path;

public final class BuildImage {
    public static void main(String[] args) throws Exception {
        byte[] elf = Files.readAllBytes(Path.of(args[0]));
        Path profile = Path.of(args[1]), out = Path.of(args[2]);
        Files.createDirectories(out);
        byte[] application = Esp32S3Image.application(elf, Files.readAllBytes(profile.resolve("image-header.bin")));
        Files.write(out.resolve("sketch.bin"), application);
        byte[] merged = Esp32S3Image.merged(elf, profile);
        Files.write(out.resolve("sketch.merged.bin"), merged);
        System.out.println("Java image builder: " + application.length + " app bytes; merged SHA-256 "
                + MergedFirmware.hex(MergedFirmware.digest("SHA-256", merged)));
    }
}
