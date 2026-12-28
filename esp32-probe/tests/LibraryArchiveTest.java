package com.example.pocketpythonide;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.pocketide.esp32.SketchProject;

/** Exercise the same ZIP normalization and project wire format as the IDE, without Android. */
public final class LibraryArchiveTest {
    public static void main(String[] files)throws Exception{
        if(files.length==0)throw new IllegalArgumentException("Pass library ZIP files");
        ArduinoZip all=new ArduinoZip("TestLibraries");
        all.add("main.cpp","#include <Arduino.h>\nvoid setup(){}\nvoid loop(){}\n".getBytes(StandardCharsets.UTF_8));
        List<ArduinoLibrary> libs=new ArrayList<>();
        for(String filename:files){
            File file=new File(filename);
            ArduinoZip zip=ArduinoZip.read(file,true);
            ArduinoLibrary lib=new ArduinoLibrary(zip);
            if(lib.headers.isEmpty()||lib.version.equals("未标注"))throw new AssertionError(filename);
            libs.add(lib);
            for(Map.Entry<String,byte[]> item:zip.files.entrySet())
                all.add("libraries/"+zip.name+"/"+item.getKey(),item.getValue());
            if(zip.exampleRoots.containsKey("DoubleBlue")){
                SketchProject example=zip.example(file,"DoubleBlue").project();
                if(!example.inoTabs.equals(Collections.singletonList("DoubleBlue.ino"))||example.units.size()!=2)
                    throw new AssertionError("example");
            }
            System.out.println(lib.title()+" | files "+zip.files.size()+" | examples "+zip.exampleRoots.size());
        }
        SketchProject project=all.project();
        SketchProject decoded=SketchProject.read(new ByteArrayInputStream(project.encode()));
        if(!project.sha256.equals(decoded.sha256)||decoded.libraryRoots.size()!=files.length)
            throw new AssertionError("archive round trip");
        if(!ArduinoLibrary.requirement("=2.71.0","2.71").isEmpty())throw new AssertionError("version normalization");
        System.out.println("Round trip OK: "+decoded.files.size()+" compiler inputs, "+decoded.units.size()+" units");
    }
}
