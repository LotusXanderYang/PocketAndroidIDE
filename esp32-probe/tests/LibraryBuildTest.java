package com.example.pocketpythonide;

import org.pocketide.esp32.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Run the production source, option, dependency and image paths with a local Xtensa compiler. */
public final class LibraryBuildTest {
    private static void run(Path work,String compiler,Path profile,List<String> args)throws Exception{
        List<String> cmd=new ArrayList<>();
        cmd.add(compiler);
        for(String arg:args){
            // Windows can strip the literal quotes in -DPOCKET_BUILD_ID="...".
            // Let GCC parse this argument itself so printf("%s", ...) gets a string.
            if(File.separatorChar=='\\' && arg.startsWith("-DPOCKET_BUILD_ID=")){
                Files.writeString(work.resolve("build-id.rsp"),arg.replace("\"","\\\"")+"\n");
                cmd.add("@build-id.rsp");
            }else cmd.add(arg.replace("$"+"{TASK}",work.toString().replace('\\','/'))
                    .replace("$"+"{PROFILE}",profile.toString().replace('\\','/')));
        }
        Process p=new ProcessBuilder(cmd).directory(work.toFile()).inheritIO().start();
        if(p.waitFor()!=0)throw new IOException("compiler failed");
    }
    public static void main(String[] args)throws Exception{
        Path root=Path.of(args[0]).toAbsolutePath(),profile=Path.of(args[1]).toAbsolutePath();
        Path work=Files.createTempDirectory(root,"xtensa-");
        S3Partition scheme=S3Partition.parse(args[3]);
        ArduinoZip project=ArduinoZip.read(new File(args[4]),false);
        for(int i=5;i<args.length;i++){
            ArduinoZip zip=ArduinoZip.read(new File(args[i]),true);
            for(Map.Entry<String,byte[]> entry:zip.files.entrySet())
                project.add("libraries/"+zip.name+"/"+entry.getKey(),entry.getValue());
        }
        project.add(ProjectOptions.FILE,new ProjectOptions(0,0,0,scheme).encode().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        SketchProject sketch=project.project();
        ProjectRecipe recipe=new ProjectRecipe(sketch,"1020304050");
        recipe.writeSources(work.toFile());
        List<String> compile=Files.readAllLines(root.resolve("compile.args"));
        for(int i=0;i<sketch.units.size();i++){
            System.out.println("Preprocess and compile "+sketch.units.get(i));
            String driver=recipe.isC(i)?args[2].replace("g++.exe","gcc.exe"):args[2];
            if(recipe.isC(i)&&driver.equals(args[2]))throw new IOException("Expected a Windows Xtensa g++.exe path");
            run(work,driver,profile,recipe.preprocess(compile,i));
            run(work,driver,profile,recipe.compileExpanded(compile,i));
        }
        run(work,args[2],profile,recipe.link(Files.readAllLines(root.resolve("link.args"))));
        byte[] image=Esp32S3Image.merged(Files.readAllBytes(work.resolve("sketch.elf")),profile,scheme);
        MergedFirmware result=MergedFirmware.readPocketS3(new ByteArrayInputStream(image));
        if(scheme!=result.partition)throw new AssertionError("layout");
        Files.write(work.resolve("sketch.merged.bin"),image);
        System.out.println(sketch.files.size()+" inputs: "+result.usage()+" "+result.sha256+" "+work);
    }
}
