package org.pocketide.esp32;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Replay S3Bench through the packaged toolchain. Each build gets a new working directory, as on Android. */
public final class IncrementalBuildTest {
    private final Path root, profile, nativeDir;
    private final List<String> compile, link;
    private final ObjectCache cache;
    private final SketchProject project;
    private Path waveCache;

    private IncrementalBuildTest(Path root) throws IOException {
        this.root=root;
        nativeDir=root.resolve("native");
        profile=root.resolve("profile");
        compile=Files.readAllLines(root.resolve("compile.args"));
        link=Files.readAllLines(root.resolve("link.args"));
        cache=new ObjectCache(root.toFile(),Files.readString(root.resolve("compiler.hash")));
        Path source=root.resolve("S3Bench");
        SketchProject.Builder builder=new SketchProject.Builder();
        try(var paths=Files.walk(source)){
            for(Path file:paths.filter(Files::isRegularFile).toList()){
                String name=source.relativize(file).toString();
                if(SketchProject.accepts(name))builder.add(name,Files.readString(file));
            }
        }
        builder.add(ProjectOptions.FILE,ProjectOptions.DEFAULT.encode());
        project=builder.build();
        if(project.units.size()!=3)throw new AssertionError(project.units);
    }

    private void run(Path task,String phase,boolean c,List<String> args)throws Exception{
        String dispatch=nativeDir+"/libesp_dispatch.so";
        List<String> cmd=new ArrayList<>(List.of("qemu-aarch64",dispatch,"--driver",nativeDir.toString(),
                task.resolve(phase+".pid").toString(), c?"libesp_gcc.so":"libesp_gpp.so",
                "-B"+nativeDir+"/","-wrapper","/usr/bin/qemu-aarch64,"+dispatch+","+nativeDir,
                "-fdiagnostics-color=never","-fmessage-length=0"));
        if(phase.equals("link")){
            Path specs=task.resolve("direct-ld.specs");
            Files.writeString(specs,"*linker:\n"+nativeDir+"/libesp_ld.so\n");
            cmd.add("-specs="+specs);
        }
        for(String arg:args)cmd.add(arg.replace("$"+"{PROFILE}",profile.toString()).replace("$"+"{TASK}",task.toString()));
        File log=task.resolve(phase+".log").toFile();
        ProcessBuilder pb=new ProcessBuilder(cmd).directory(task.toFile()).redirectErrorStream(true).redirectOutput(log);
        pb.environment().put("GCC_EXEC_PREFIX",nativeDir+"/");
        pb.environment().put("TMPDIR",task.toString());
        pb.environment().put("POCKET_ESP_EMULATOR","/usr/bin/qemu-aarch64");
        Process process=pb.start();
        if(!process.waitFor(180,TimeUnit.SECONDS)){
            process.destroyForcibly();
            throw new IOException("Timeout "+phase);
        }
        if(process.exitValue()!=0||log.length()!=0)throw new IOException(phase+": "+Files.readString(log.toPath()));
    }

    private void build(String id,boolean editHeader,Set<String> expected)throws Exception{
        long start=System.nanoTime();
        Path task=Files.createTempDirectory(root,"esp32-build-");
        ProjectRecipe plan=new ProjectRecipe(project,id);
        plan.writeSources(task.toFile());
        if(editHeader)Files.writeString(task.resolve("project/include/waves.h"),
                "\ntypedef unsigned int ChangedType;\n",StandardOpenOption.APPEND);
        Set<String> hits=new LinkedHashSet<>();
        System.out.println("build "+id+" "+task.getFileName());
        for(int i=0;i<project.units.size();i++){
            String unit=project.units.get(i);
            run(task,"expand-"+i,plan.isC(i),plan.preprocess(compile,i));
            File expanded=task.resolve(plan.expanded(i)).toFile(), object=task.resolve(plan.object(i)).toFile();
            List<String> flags=plan.compileExpanded(compile,i);
            String key=cache.key(expanded,flags);
            if(unit.equals("src/waves.c")) waveCache=root.resolve("esp32-objects-v1").resolve(key+".obj");
            boolean hit=cache.restore(key,object);
            System.out.println((hit?"HIT  ":"MISS ")+unit+" "+key.substring(0,16));
            try(BufferedReader input=Files.newBufferedReader(expanded.toPath())){
                for(int n=0;n<4;n++){
                    String line=input.readLine();
                    if(line!=null&&line.contains(task.getFileName().toString()))System.out.println(line);
                }
            }
            if(hit)hits.add(unit);
            else{
                run(task,"compile-"+i,plan.isC(i),flags);
                if(!cache.store(key,object))throw new AssertionError("Cache store failed: "+unit);
            }
        }
        run(task,"link",false,plan.link(link));
        byte[] image=Esp32S3Image.merged(Files.readAllBytes(task.resolve("sketch.elf")),profile,project.options.partition);
        MergedFirmware result=MergedFirmware.readPocketS3(new ByteArrayInputStream(image));
        if(!new String(image,java.nio.charset.StandardCharsets.ISO_8859_1).contains(id))
            throw new AssertionError("Missing build ID in firmware "+id);
        System.out.printf("reuse=%d rebuilt=%d elapsed=%.2fs %s%n",hits.size(),project.units.size()-hits.size(),
                (System.nanoTime()-start)/1e9,result.usage());
        if(!hits.equals(expected))throw new AssertionError("expected "+expected+", got "+hits);
        try(var files=Files.walk(task)){
            for(Path file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
        }
    }

    public static void main(String[] args)throws Exception{
        IncrementalBuildTest t=new IncrementalBuildTest(Path.of(args[0]));
        String ticker="libraries/Ticker/src/Ticker.cpp";
        if(args.length==2 && args[1].equals("--stress")){
            for(int n=1;n<=30;n++){
                if(n==16){
                    byte[] corrupt=Files.readAllBytes(t.waveCache);
                    corrupt[corrupt.length-1]^=1;
                    Files.write(t.waveCache,corrupt);
                    System.out.println("Injected a one-byte change into the test waves.c cache entry");
                }
                Set<String> hits=n==1?Set.of():n==16?Set.of(ticker):Set.of(ticker,"src/waves.c");
                t.build(Long.toString(1800000000000L+n),false,hits);
                long size=t.cache.sizeBytes();
                if(size>64L*1024*1024)throw new AssertionError("cache exceeds budget");
                System.out.println("iteration="+n+" cacheBytes="+size);
            }
            System.out.println("M26: 30 builds, cache recovery and merged image checks passed");
            return;
        }
        t.build("1700000000001",false,Set.of());
        t.build("1700000000002",false,Set.of(ticker,"src/waves.c"));
        // Holding the ID fixed isolates header changes from the dynamic macro.
        t.build("1700000000002",true,Set.of(ticker));
        t.build("1700000000002",true,Set.copyOf(t.project.units));
    }
}
