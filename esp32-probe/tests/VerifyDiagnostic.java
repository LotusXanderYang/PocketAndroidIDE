package org.pocketide.esp32;
import java.nio.file.*;
public final class VerifyDiagnostic {
    public static void main(String[] args) throws Exception {
        SketchSource.Diagnostic error = SketchSource.firstError(Files.readString(Path.of(args[0])));
        if (error == null || error.line != Integer.parseInt(args[1]) || error.column <= 0)
            throw new AssertionError("Wrong editor diagnostic location");
        System.out.println("Actual GCC diagnostic mapped to editor line " + error.line + ", column " + error.column);
    }
}
