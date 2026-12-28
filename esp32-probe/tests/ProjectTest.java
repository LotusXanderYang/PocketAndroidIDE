package org.pocketide.esp32;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class ProjectTest {
    private static int checks;
    static void check(boolean condition) {
        if (!condition) throw new AssertionError("Failed project check " + (checks + 1));
        checks++;
    }
    interface Invalid { void run() throws IOException; }
    static void reject(Invalid work) throws IOException {
        try { work.run(); throw new AssertionError("Expected rejection " + (checks + 1)); }
        catch (IOException expected) { checks++; }
    }
    static SketchProject sample(Path folder) throws IOException {
        SketchProject.Builder b = new SketchProject.Builder();
        for (String file : List.of("main.cpp","src/lights.cpp","include/lights.h"))
            b.add(file, Files.readString(folder.resolve(file)));
        return b.build();
    }
    private static void checkCache() throws Exception {
        Path temp=Files.createTempDirectory("pocket-cache-test-");
        File input=temp.resolve("unit.ii").toFile(), object=temp.resolve("unit.o").toFile();
        ObjectCache cache=new ObjectCache(temp.toFile(),"profile-A");
        Path root=temp.resolve("esp32-objects-v1");
        try {
            Files.writeString(input.toPath(),"// expanded file");
            List<String> flags=List.of("-O2","-Wall");
            String key=cache.key(input,flags);
            check(!cache.restore(key,object));
            byte[] bytes=new byte[128]; bytes[42]=69;
            Files.write(object.toPath(),bytes);
            check(cache.store(key,object));
            Files.delete(object.toPath());
            check(cache.restore(key,object)&&Arrays.equals(Files.readAllBytes(object.toPath()),bytes));
            check(!key.equals(cache.key(input,List.of("-Os","-Wall"))));
            check(!key.equals(new ObjectCache(temp.toFile(),"profile-B").key(input,flags)));
            Files.writeString(input.toPath(),"// changed include");
            String changed=cache.key(input,flags);
            check(!cache.restore(changed,object));
            Path item=root.resolve(key+".obj");
            byte[] damaged=Files.readAllBytes(item);damaged[60]^=1;Files.write(item,damaged);
            check(!cache.restore(key,object));
            Files.write(item,new byte[]{1,2});
            check(!cache.restore(key,object));
            check(cache.store(key,object));
            check(cache.store(changed,object));
            Files.setLastModifiedTime(item,java.nio.file.attribute.FileTime.fromMillis(10000));
            cache.trim(160);
            check(!cache.restore(key,object)&&cache.restore(changed,object));
            cache.clear();
            check(!cache.restore(changed,object)&&input.isFile()&&object.isFile());
        } finally {
            cache.clear();
            Files.deleteIfExists(root);
            Files.deleteIfExists(input.toPath());Files.deleteIfExists(object.toPath());
            Files.deleteIfExists(temp);
        }
    }
    public static void main(String[] args) throws Exception {
        SketchProject p = sample(Path.of("examples/esp32s3/MultiRgb"));
        check(p.units.equals(List.of("main.cpp","src/lights.cpp")));
        check(SketchProject.read(new ByteArrayInputStream(p.encode())).files.equals(p.files));
        SketchProject.Builder reverse = new SketchProject.Builder();
        for (String path : new TreeMap<>(p.files).descendingKeySet())
            reverse.add(path,p.files.get(path).replace("\n","\r\n"));
        check(reverse.build().sha256.equals(p.sha256));
        reverse.add("other/lights.cpp","void extra() {}");
        check(!reverse.build().sha256.equals(p.sha256));
        for (String name : List.of("/a.cpp","../b.cpp","a/../b.h","a\\b.h","a/./b.h","a//b.h",
                "a.cpp.exe","a:a.cpp","a\nb.cpp","two\nbreaks\n.cpp",".git/file.cpp","a\u0000b.h","src/lights.cpp"))
            reject(() -> reverse.add(name,""));
        reject(() -> reverse.add("main.cpp/child.h",""));
        reject(() -> new SketchProject.Builder().build());
        reject(() -> reverse.add("huge.h","a".repeat(131073)));
        SketchProject.Builder big = new SketchProject.Builder();
        for(int i=0;i<16;i++) big.add(i+".cpp","a".repeat(131072));
        reject(() -> big.add("extra.h","x"));
        byte[] data=p.encode();
        reject(() -> SketchProject.read(new ByteArrayInputStream(Arrays.copyOf(data,data.length-1))));
        reject(() -> SketchProject.read(new ByteArrayInputStream(Arrays.copyOf(data,data.length+1))));
        data[8]=127;
        reject(() -> SketchProject.read(new ByteArrayInputStream(data)));
        SketchProject.Diagnostic d=p.firstError("/sdk/foo.h:1:1: error: skip\nproject/src/../include/lights.h:5:12: error: broken");
        check(d!=null && d.line==5 && d.column==12 && d.path.equals("include/lights.h"));
        check(p.firstError("project/../../main.cpp:1:1: error: outside")==null);
        check(p.firstError("project/unknown.cpp:1:1: error: missing")==null);
        for(String invalid:List.of("warnings=-X","optimization=O3","logLevel=6","logLevel=1\nlogLevel=2","flags=-Ibad")){
            reject(()->ProjectOptions.parse(invalid));
        }
        check(p.options==ProjectOptions.DEFAULT);
        reject(()->ProjectOptions.parse("partition=custom"));
        reject(()->ProjectOptions.parse("partition=default\npartition=huge_app"));
        for(S3Partition scheme:S3Partition.values()){
            ProjectOptions options=new ProjectOptions(1,1,2,scheme);
            check(ProjectOptions.parse(options.encode()).partition==scheme);
            List<String> argv=new ArrayList<>(List.of("-w","-Os","-DCORE_DEBUG_LEVEL=0","-DARDUINO_PARTITION_default",
                    "-DARDUINO_FQBN=PartitionScheme=default,PSRAM=disabled"));
            options.apply(argv);
            check(argv.contains("-DARDUINO_PARTITION_"+scheme.key));
            check(argv.contains("-DARDUINO_FQBN=PartitionScheme="+scheme.key+",PSRAM=disabled"));
        }
        SketchProject.Builder configured=new SketchProject.Builder();
        configured.add("main.cpp",p.files.get("main.cpp"));
        String previous=configured.build().sha256;
        configured.add(ProjectOptions.FILE,new ProjectOptions(2,2,5).encode());
        check(!configured.build().sha256.equals(previous));
        check(SketchProject.read(new ByteArrayInputStream(configured.build().encode())).options.logLevel==5);
        for(int opt=0;opt<3;opt++)for(int warn=0;warn<3;warn++){
            ProjectOptions options=new ProjectOptions(opt,warn,3);
            check(ProjectOptions.parse(options.encode()).summary().equals(options.summary()));
            List<String> argsList=new ArrayList<>(List.of("-w","-Os","-DCORE_DEBUG_LEVEL=0"));
            options.apply(argsList);
            check(String.join(" ",argsList).equals(List.of("-w","-Wall","-Wall -Wextra").get(warn)
                    +" -"+List.of("Os","O2","Og").get(opt)+" -DCORE_DEBUG_LEVEL=3"));
        }
        SketchProject.Builder tabs=new SketchProject.Builder().sketchName("Zed");
        tabs.add("Zed.ino","// void ghost() {}\n#include <Arduino.h>\nstruct Pixel {void member() {}};\n"
                +"void setup() { blink(42); }\nvoid loop(){}\n");
        tabs.add("A.ino","/* void hidden() {} */\nconst char* text = R\"raw(\"} void fake() {)raw\";\n"
                +"#define FUNC(x) void x() {}\n#if 0\nvoid disabled() {}\n#endif\n"
                +"static void blink(unsigned n) { delay(n); }\nvoid foo(int n=1) {}");
        tabs.add("B.ino","void declared();\nvoid declared() {}\ntemplate<class T> T custom(T t) {return t;}");
        SketchProject sketch=tabs.build();
        String generated=InoSketch.generate(sketch);
        check(sketch.units.equals(List.of("Zed.ino"))&&sketch.inoTabs.equals(List.of("Zed.ino","A.ino","B.ino")));
        check(SketchProject.read(new ByteArrayInputStream(sketch.encode())).sha256.equals(sketch.sha256));
        check(!tabs.sketchName("A").build().sha256.equals(sketch.sha256));
        check(generated.contains("#line 7 \"project/A.ino\"\nstatic void blink(unsigned n);"));
        check(generated.contains("#line 4 \"project/Zed.ino\"\nvoid setup()")&&generated.indexOf("blink")<generated.indexOf("setup"));
        for(String invalid:List.of("ghost();","hidden();","fake();","member();","disabled();","foo(int n=1);","custom(T t);"))
            check(!generated.contains(invalid));
        check(generated.indexOf("declared();")==generated.lastIndexOf("declared();"));
        reject(()->tabs.add("src/nested.ino","void setup() {}"));
        SketchProject.Builder lib=new SketchProject.Builder();
        Path examples=Path.of("examples/esp32s3");
        Path rgb=Path.of("ide/src/main/assets/arduino/rgb");
        lib.add("main.cpp",Files.readString(rgb.resolve("main.cpp")));
        lib.add(ProjectOptions.FILE,new ProjectOptions(1,2,3).encode());
        for(String name:List.of("PocketColors/src/PocketColors.h","PocketColors/src/PocketColors.cpp"))
            lib.add("libraries/"+name,Files.readString(examples.resolve(name)));
        for(String name:List.of("include/lights.h","src/lights.cpp"))
            lib.add(name,Files.readString(rgb.resolve(name)));
        lib.add("other/lights.cpp","#include <PocketColors.h>\n#if CORE_DEBUG_LEVEL != 3 || defined(__OPTIMIZE_SIZE__)\n#error Project settings ignored\n#endif\nvoid extra() {}");
        SketchProject combined=lib.build();
        check(combined.libraryRoots.equals(List.of("libraries/PocketColors/src")));
        check(SketchProject.read(new ByteArrayInputStream(combined.encode())).libraryRoots.equals(combined.libraryRoots));
        check(combined.units.equals(List.of("libraries/PocketColors/src/PocketColors.cpp","main.cpp","other/lights.cpp","src/lights.cpp")));
        Path ino=examples.resolve("CacheRgb");
        SketchProject.Builder mixed=new SketchProject.Builder().sketchName("CacheRgb");
        mixed.add("CacheRgb.ino",Files.readString(ino.resolve("CacheRgb.ino")));
        mixed.add("Effects.ino",Files.readString(ino.resolve("Effects.ino")));
        for(String path:List.of("include/effects.h","include/lights.h","src/lights.cpp"))
            mixed.add(path,Files.readString(ino.resolve(path)));
        for(String path:combined.files.keySet())if(path.startsWith("libraries/")||path.startsWith("other/")||path.equals(ProjectOptions.FILE))
            mixed.add(path,combined.files.get(path));
        combined=SketchProject.read(new ByteArrayInputStream(mixed.build().encode()));
        check(combined.units.equals(List.of("CacheRgb.ino","libraries/PocketColors/src/PocketColors.cpp","other/lights.cpp","src/lights.cpp")));
        checkCache();
        SketchProject.Builder large=new SketchProject.Builder();
        large.add("main.cpp","void setup(){}\nvoid loop(){}\n");
        for(int i=1;i<SketchProject.MAX_FILES;i++)large.add("libraries/Big/src/H"+i+".h","#pragma once\n");
        SketchProject full=large.build();
        check(full.files.size()==256);
        check(SketchProject.read(new ByteArrayInputStream(full.encode())).sha256.equals(full.sha256));
        reject(()->large.add("more.hpp",""));
        SketchProject.Builder cOnly=new SketchProject.Builder();
        cOnly.add("src/driver.c","int step(void){return 1;}");
        reject(cOnly::build);
        cOnly.add("main.ino","void setup(){} void loop(){}\n");
        cOnly.add("libraries/Utils/src/math.c","int foo(void){return 0;}");
        SketchProject mixedC=cOnly.build();
        check(mixedC.usesC()&&mixedC.units.equals(List.of("main.ino","libraries/Utils/src/math.c","src/driver.c")));
        check(SketchProject.read(new ByteArrayInputStream(mixedC.encode())).usesC());
        check(mixedC.firstError("project/src/driver.c:1:3: error: mixed").path.equals("src/driver.c"));
        check(!SketchProject.accepts("src/test.C")&&!SketchProject.isSketch("source.c"));
        ProjectRecipe mix=new ProjectRecipe(mixedC,"1234");
        List<String> base=List.of("-c","-isystem","${PROFILE}/target/include/c++/12.2.0",
                "@${PROFILE}/sdk/flags/cpp_flags","-I${TASK}","${TASK}/sketch.cpp","-o","${TASK}/sketch.o");
        for(int i=0;i<3;i++){
            List<String> pp=mix.preprocess(base,i),cc=mix.compileExpanded(base,i);
            check(mix.isC(i)==(i!=0)&&mix.expanded(i).endsWith(i==0?".ii":".i"));
            check(pp.contains("-include")==!mix.isC(i)&&pp.contains("-isystem")==!mix.isC(i));
            check(pp.contains("@${PROFILE}/sdk/flags/c_flags")==mix.isC(i));
            check(pp.contains("-Iproject/libraries/Utils/src")&&pp.contains(mix.expanded(i)));
            check(pp.contains("-fno-working-directory")&&!pp.contains("-P")&&!cc.contains("-fno-working-directory"));
            check(cc.contains(mix.expanded(i))&&!cc.contains("-include")&&!cc.contains("-DPOCKET_BUILD_ID=\"1234\""));
        }
        reject(()->mix.preprocess(List.of("-c","-I${TASK}","${TASK}/sketch.cpp","-o","${TASK}/sketch.o"),1));
        if(args.length==1) {
            Path output=Path.of(args[0]);
            ProjectRecipe plan=new ProjectRecipe(combined,"123456789");
            plan.writeSources(output.toFile());
            for(int i=0;i<combined.units.size();i++)
            {
                List<String> flags=plan.compile(Files.readAllLines(output.resolve("compile.args")),i);
                check(flags.containsAll(List.of("-Wall","-Wextra","-O2","-DCORE_DEBUG_LEVEL=3"))&&!flags.contains("-w")&&!flags.contains("-Os"));
                List<String> recipe=Files.readAllLines(output.resolve("compile.args"));
                Files.write(output.resolve("expand"+i+".args"),plan.preprocess(recipe,i));
                List<String> expanded=plan.compileExpanded(recipe,i);
                check(!expanded.contains("-include")&&expanded.contains(plan.expanded(i)));
                check(expanded.equals(new ProjectRecipe(combined,"9999").compileExpanded(recipe,i)));
                Files.write(output.resolve("unit"+i+".args"),expanded);
            }
            Files.write(output.resolve("all.args"),plan.link(Files.readAllLines(output.resolve("link.args"))));
        } else if(args.length==2 && args[1].equals("cache")) {
            Path output=Path.of(args[0]);
            ObjectCache cache=new ObjectCache(output.toFile(),"replay");
            try {
                for(int i=0;i<combined.units.size();i++){
                    List<String> flags=Files.readAllLines(output.resolve("unit"+i+".args"));
                    File original=output.resolve("unit-"+i+".o").toFile();
                    File restored=output.resolve("restored-"+i+".o").toFile();
                    String key=cache.key(output.resolve("cold"+i+".ii").toFile(),flags);
                    check(cache.store(key,original));
                    String warm=cache.key(output.resolve("warm"+i+".ii").toFile(),flags);
                    check(cache.restore(warm,restored)==(i!=0));
                    if(i!=0)check(Files.mismatch(original.toPath(),restored.toPath())==-1);
                    String header=cache.key(output.resolve("header"+i+".ii").toFile(),flags);
                    check(cache.restore(header,restored)==(i!=3));
                }
            }finally{cache.clear();}
        } else if(args.length==2) {
            SketchProject.Diagnostic error=combined.firstError(Files.readString(Path.of(args[0])));
            check(error!=null && error.path.equals(args[1]) && error.line==(args[0].endsWith("syntax.log")?4:2));
        }
        System.out.println("Arduino project checks passed: "+checks);
    }
}
