package org.pocketide.embeddedfixture;

import org.pocketide.pack.embedded.engine.CompilerPackService;
import java.io.*;
import java.util.function.*;

/** Emulator IPC fixture only: returns a prebuilt image and never claims compilation. */
public final class FixtureService extends CompilerPackService {
    @Override protected byte[] compileSource(String source, BooleanSupplier cancelled, Consumer<String> log) throws Exception {
        log.accept("IPC TEST FIXTURE: no compiler or USB operation");
        if(source.contains("LOOP_FOREVER")) {
            log.accept("FIXTURE WAITING FOR CANCEL");
            while(!cancelled.getAsBoolean())Thread.sleep(100);
            throw new InterruptedException("Fixture cancelled");
        }
        if(source.contains("definitely_not_defined"))throw new IOException("sketch.cpp:6:3: error: definitely_not_defined was not declared");
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(InputStream input=getAssets().open("reference.bin")){byte[] block=new byte[65536];int n;while((n=input.read(block))!=-1)bytes.write(block,0,n);}
        byte[] image=bytes.toByteArray();
        if(source.contains("fixture-bad-image"))image[0]=0;
        return image;
    }
}
