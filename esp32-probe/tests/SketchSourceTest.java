package org.pocketide.esp32;

import java.io.*;
import java.nio.charset.StandardCharsets;

public final class SketchSourceTest {
    private static int checks;
    private static void check(boolean value, String message) {
        checks++; if (!value) throw new AssertionError(message);
    }
    private interface Operation { void run() throws Exception; }
    private static void rejects(Operation action, String message) throws Exception {
        try { action.run(); throw new AssertionError(message); }
        catch (IOException expected) { checks++; }
    }
    public static void main(String[] arguments) throws Exception {
        check(SketchSource.normalize("\ufeffa\r\nb\rc").equals("a\nb\nc"), "BOM and newline normalization");
        String unicode = "// 中文与 😀\nvoid setup() {}\nvoid loop() {}\n";
        check(SketchSource.read(new ByteArrayInputStream(unicode.getBytes(StandardCharsets.UTF_8))).equals(unicode), "UTF-8 import round trip");
        rejects(() -> SketchSource.read(new ByteArrayInputStream(new byte[]{(byte)0xc3, 0x28})), "invalid UTF-8 rejected");
        rejects(() -> SketchSource.normalize("void\0setup"), "binary rejected");
        rejects(() -> SketchSource.normalize("\ud800"), "unpaired surrogate rejected");
        check(SketchSource.normalize("a".repeat(SketchSource.MAX_BYTES)).length() == SketchSource.MAX_BYTES, "limit accepted");
        rejects(() -> SketchSource.normalize("a".repeat(SketchSource.MAX_BYTES + 1)), "text size bounded");
        rejects(() -> SketchSource.read(new ByteArrayInputStream(new byte[SketchSource.MAX_BYTES + 1])), "stream size bounded");
        rejects(() -> SketchSource.normalize("中".repeat(SketchSource.MAX_BYTES / 3 + 1)), "UTF-8 byte count bounded");
        rejects(() -> SketchSource.translationUnit(" \n", "123"), "empty compilation rejected");
        rejects(() -> SketchSource.translationUnit(unicode, "1\n#error bad"), "build identifier injection rejected");
        check(SketchSource.sha256("x\r\n").equals(SketchSource.sha256("x\n")), "normalized source hash");
        check(!SketchSource.sha256("x").equals(SketchSource.sha256("y")), "source edits change hash");
        String unit = SketchSource.translationUnit(unicode, "1796462145285");
        check(unit.contains("#define POCKET_BUILD_ID \"1796462145285\"\n"), "build ID macro");
        check(unit.endsWith("#line 1 \"sketch.cpp\"\n" + unicode), "line mapping preserves original source");
        SketchSource.Diagnostic error = SketchSource.firstError("sketch.cpp:7:12: error: missing token\n");
        check(error != null && error.line == 7 && error.column == 12, "first source error mapped");
        check(error.message.equals("missing token"), "error description retained");
        check(SketchSource.firstError("/data/user/0/app/cache/sketch.cpp:2:1: fatal error: Missing.h: No such file\n") != null, "absolute path and fatal error");
        check(SketchSource.firstError("C:\\work\\sketch.cpp:3:4: error: bad\n") != null, "Windows diagnostic path");
        check(SketchSource.firstError("sketch.cpp:2:3: warning: hi\nld: undefined reference to loop\n") == null, "warnings and linker errors are not false source locations");
        check(SketchSource.firstError("other.cpp:2:3: error: hi\n") == null, "library errors not mapped into draft");
        check(SketchSource.firstError("sketch.cpp:99999999999:1: error: invalid\nsketch.cpp:2:1: error: next\n").line == 2, "invalid locations ignored");
        check(new SketchSource.Diagnostic(2, 90, "x").lineOffset("a\n中文\nc") == 2, "jump line not display column");
        check(new SketchSource.Diagnostic(1000, 1, "x").lineOffset("abc") == 3, "jump bounded by editor length");
        System.out.println("Editable sketch source: " + checks + " checks passed");
    }
}
