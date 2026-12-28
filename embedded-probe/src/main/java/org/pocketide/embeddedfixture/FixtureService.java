package org.pocketide.embeddedfixture;

import org.pocketide.pack.embedded.engine.CompilerPackService;
import java.io.*;
import java.util.function.*;

/** Emulator IPC fixture only: returns a prebuilt image and never claims compilation. */
public final class FixtureService extends CompilerPackService {
    @Override protected byte[] compileProject(org.pocketide.esp32.SketchProject project,
            BooleanSupplier cancelled, Consumer<String> log) throws Exception {
        for (String path : project.files.keySet()) {
            String[] lines = project.files.get(path).split("\n");
            for(int i=0;i<lines.length;i++) if(lines[i].contains("M3_TEST_ERROR"))
                throw new IOException("project/"+path+":"+(i+1)+":3: error: M3_TEST_ERROR");
        }
        File dir=new File(getCacheDir(),"esp32-objects-v1");
        java.nio.file.Files.createDirectories(dir.toPath());
        java.nio.file.Files.write(new File(dir,"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"+".obj").toPath(),new byte[345]);
        log.accept("FIXTURE PROJECT " + project.files.size());
        byte[] bytes=compileSource(String.join("\n",project.files.values()),cancelled,log);
        byte[] table=project.options.partition.table();
        System.arraycopy(table,0,bytes,0x8000,table.length);
        return bytes;
    }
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
