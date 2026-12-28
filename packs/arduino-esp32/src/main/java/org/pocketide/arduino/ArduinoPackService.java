package org.pocketide.arduino;

import org.pocketide.pack.embedded.engine.CompilerPackService;
import org.pocketide.esp32.NativeCompiler;
import java.util.function.*;

public final class ArduinoPackService extends CompilerPackService {
    @Override protected byte[] compileProject(org.pocketide.esp32.SketchProject project,
            BooleanSupplier cancelled, Consumer<String> log) throws Exception {
        return new NativeCompiler(this, cancelled, log).compileProject(project).copyBytes();
    }
    @Override protected byte[] compileSource(String source, BooleanSupplier cancelled, Consumer<String> log) throws Exception {
        return new NativeCompiler(this, cancelled, log).compile(source).copyBytes();
    }
}
