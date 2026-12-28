package com.example.pocketpythonide;

import org.pocketide.esp32.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Validate the actual nested delivery files with the same readers used by the IDE. */
public final class PreviewBundleTest {
    private static void check(boolean ok,String label){
        if(!ok)throw new AssertionError(label);
    }
    private static ArduinoZip sample(ZipFile bundle,String name,boolean library)throws IOException{
        ZipEntry item=bundle.getEntry("samples/"+name+".zip");
        Path file=Files.createTempFile(Path.of(".toolchain/esp32-m0-tests"),"sample-",".zip");
        try(InputStream stream=bundle.getInputStream(item)){
            Files.write(file,ArduinoZip.bytes(stream,2*1024*1024));
            ArduinoZip zip=ArduinoZip.read(file.toFile(),library);
            check(zip.library==library,"classification "+name);
            if(library&&name.equals("PocketColors-2.0.0"))
                check(zip.example(file.toFile(),"DoubleBlue").project().units.size()==2,"DoubleBlue");
            if(!library){
                SketchProject project=zip.project();
                SketchProject copy=SketchProject.read(new ByteArrayInputStream(project.encode()));
                check(copy.sha256.equals(project.sha256),"project transport "+name);
            }
            return zip;
        }finally{Files.deleteIfExists(file);}
    }
    private static MergedFirmware firmware(ZipFile bundle,String name)throws IOException{
        try(InputStream in=bundle.getInputStream(bundle.getEntry("firmware/"+name+".bin"))){
            return MergedFirmware.readPocketS3(in);
        }
    }
    public static void main(String[] args)throws Exception{
        try(ZipFile bundle=new ZipFile(args[0])){
            ArduinoZip project=sample(bundle,"DependencyRgb",false);
            ArduinoZip old=sample(bundle,"PocketColors",true),update=sample(bundle,"PocketColors-2.0.0",true);
            ArduinoLibrary one=new ArduinoLibrary(old),two=new ArduinoLibrary(update);
            ArduinoLibrary parent=new ArduinoLibrary("PocketSignal",true,
                    project.files.get("libraries/PocketSignal/library.properties"),List.of("src/PocketSignal.h"));
            List<ArduinoDependencies.Need> issues=ArduinoDependencies.unresolved(List.of(parent));
            check(issues.size()==1&&!issues.get(0).accepts(one)&&issues.get(0).accepts(two),"only v2 is compatible");
            check(ArduinoDependencies.unresolved(List.of(parent,two)).isEmpty(),"resolved transitive dependency");
            for(Map.Entry<String,byte[]> file:update.files.entrySet())
                project.add("libraries/"+update.name+"/"+file.getKey(),file.getValue());
            check(project.project().units.size()==3,"three C++ translation units");
            ArduinoZip legacy=sample(bundle,"LibraryRgb",false);
            Set<String> headers=new LinkedHashSet<>();
            ArduinoLibrary.report(List.of(),legacy.files,headers);
            List<ArduinoDependencies.Need> hints=new ArrayList<>();
            ArduinoDependencies.addHeaderHints(hints,List.of(),List.of(one,two),headers);
            check(hints.size()==1&&hints.get(0).accepts(one)&&hints.get(0).accepts(two),"local header provider");
            sample(bundle,"BoardReport",false);sample(bundle,"LibraryCheck",false);
            String code=sample(bundle,"BootCounter",false).project().files.get("main.cpp");
            String next=sample(bundle,"BootCounterB",false).project().files.get("main.cpp");
            check(code.contains("version = \"A\"")&&code.replace("version = \"A\"","version = \"B\"").equals(next),"A/B sources");
            MergedFirmware a=firmware(bundle,"BootCounter-A"),b=firmware(bundle,"BootCounter-B");
            MergedFirmware huge=firmware(bundle,"BoardReport-huge_app");
            check(a.partition==S3Partition.DEFAULT&&b.partition==a.partition&&huge.partition==S3Partition.HUGE_APP,"presets");
            check(FirmwareArchive.difference(a,b).contains("应用镜像不同"),"compare archived builds");
            ProtocolTest.upgradePair(a,b);
            ProtocolTest.rejectLayout(b,huge);
            if(bundle.getEntry("samples/S3Bench.zip")==null){
                System.out.println("M15 bundle: 8 ZIP imports, 3 BIN imports, library resolution and update checks passed");
                return;
            }
            check(sample(bundle,"MixedWave",false).project().units.contains("src/waves.c"),"mixed C translation unit");
            ArduinoZip ino=sample(bundle,"InoWave",false),wave=sample(bundle,"PocketWave",true);
            for(Map.Entry<String,byte[]> file:wave.files.entrySet())
                ino.add("libraries/"+wave.name+"/"+file.getKey(),file.getValue());
            check(ino.project().units.size()==2&&!ino.project().inoTabs.isEmpty(),"ino with C library");
            ArduinoZip offline=sample(bundle,"OfflineWave",false);
            ArduinoLibrary bridge=new ArduinoLibrary("SignalBridge",true,
                    offline.files.get("libraries/SignalBridge/library.properties"),List.of("src/SignalBridge.h"));
            List<ArduinoDependencies.Need> pending=ArduinoDependencies.unresolved(List.of(bridge,new ArduinoLibrary(wave)));
            check(pending.size()==1&&pending.get(0).name.equals("SD"),"only SD missing after PocketWave");
            check(sample(bundle,"StandardCheck",false).project().libraryRoots.isEmpty(),"raw all-library test");
            for(String name:List.of("MemoryRgb","BusCheck","CardInfo","SignalMeter","S3Bench")){
                ArduinoZip input=sample(bundle,name,false);
                SketchProject sketch=input.project();
                int expected=name.equals("CardInfo")?3:name.equals("SignalMeter")?2:1;
                check(sketch.libraryRoots.size()==expected,"self-contained "+name);
                for(String root:sketch.libraryRoots){
                    String lib=root.substring(0,root.lastIndexOf('/'));
                    check(input.files.containsKey(lib+"/LICENSE.txt")&&input.files.containsKey(lib+"/NOTICE.txt"),"attribution "+lib);
                }
                if(name.equals("S3Bench"))check(sketch.units.contains("src/waves.c")&&sketch.units.size()==3,"self test");
            }
            for(String name:List.of("S3Bench","MemoryRgb","MixedWave")){
                MergedFirmware image=firmware(bundle,name);
                check(image.partition==S3Partition.DEFAULT,"default layout "+name);
                ProtocolTest.upgradePair(a,image);
            }
            System.out.println("M23 bundle: 18 ZIP imports, 6 BIN imports, dependency checks and simulated updates passed");
        }
    }
}
