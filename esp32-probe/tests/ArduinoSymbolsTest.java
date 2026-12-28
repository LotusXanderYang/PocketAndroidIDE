package com.example.pocketpythonide;

import java.util.*;

public final class ArduinoSymbolsTest {
    static int checks;
    static final ArduinoSymbols index=new ArduinoSymbols();
    static void check(boolean value,String label){
        if(!value)throw new AssertionError(label);
        checks++;
    }
    static PythonCompletions.Result suggest(String text){
        int cursor=text.indexOf('|');
        String code=text.replace("|","");
        index.put("main.ino",code);
        return index.suggest(code,"main.ino",cursor);
    }
    static void expect(String text,String name,String insert){
        PythonCompletions.Result result=suggest(text);
        PythonCompletions.Item item=result.items.stream().filter(i->i.label.equals(name)).findFirst()
                .orElseThrow(()->new AssertionError("missing "+name+" in "+text));
        check(item.insert.equals(insert),text+" insert");
        check(result.end==text.indexOf('|')&&result.start<=result.end,text+" offset");
    }
    public static void main(String[] args)throws Exception{
        index.put("include/light.h","#pragma once\nvoid setColor(int value);\n#define PIN_RGB 48\n");
        index.put("src/light.cpp","#include \"light.h\"\n// setColor(1);\nvoid setColor(int value) { digitalWrite(PIN_RGB,value); }\n");
        index.put("libraries/PocketColors/src/PocketColors.h","namespace PocketColors {\n void show(unsigned pin, unsigned step);\n}");
        index.put(".disabled-libraries/Old/src/Old.h","void oldFunc();");
        expect("digita|","digitalWrite","digitalWrite()");
        expect("pinMo|","pinMode","pinMode()");
        expect("Serial.pr|","println","println()");
        expect("Serial.|","read","read()");
        expect("Serial1.av|","available","available()");
        expect("ESP.getChipM|","getChipModel","getChipModel()");
        expect("setCo|","setColor","setColor()");
        expect("PocketColors::sh|","show","show()");
        expect("PIN_R|","PIN_RGB","PIN_RGB");
        expect("#include <Ard|","Arduino.h","Arduino.h>");
        expect("#include <Pock|>","PocketColors.h","PocketColors.h");
        expect("# include \"li|\"","light.h","light.h");
        expect("int counterA = 1;\ncoun|","counterA","counterA");
        expect("void glow(){}\nvoid loop(){ glo| }","glow","glow()");
        for(String s:List.of("foo // Serial.pr|","/* pinMo|","\"digitalWri|","int fo|o;","123|","#include <Old|","/*\n#include <Ar|","/* Serial.|"))
            check(suggest(s).items.isEmpty(),"suppress "+s);
        index.put("main.ino","void loop(){ setColor(12); }\n// setColor\nconst char* str=\"setColor\";\n");
        List<ArduinoSymbols.Hit> hits=index.find("setColor",false);
        check(hits.size()==2&&hits.get(0).path.equals("src/light.cpp")&&hits.get(0).line==3,"first definition");
        check(index.find("setColor",true).size()==3,"usage excludes comments and strings");
        check(ArduinoSymbols.identifier("setColor(2)",3).equals("setColor"),"cursor");
        check(index.find("oldFunc",false).isEmpty(),"disabled excluded");
        index.put("include/device.h","class Base { public:\n void beep();\n protected:\n void bad();\n};\n"+
                "struct Channel { int level; };\nclass Device : public Base, public Channel { \n"+
                " void secret();\n public:\n bool start(int pin) override final;\n void test(){ int inside; }\n};\nextern io::Device unit;");
        expect("unit.st|","start","start()");
        expect("Device *p;\np->be|","beep","beep()");
        expect("unit.lev|","level","level");
        for(String hidden:List.of("bad","secr","insid","setCo","pinMo"))
            check(suggest("unit."+hidden+"|").items.isEmpty(),"exclude "+hidden);
        index.put("include/loop.h","struct A: public B { int a; };\nstruct B: public A { int b; };\nextern A loopUnit;");
        expect("loopUnit.|","b","b");
        java.io.File[] archives=new java.io.File(args.length>0?args[0]:"packaging/esp32-android/standard-assets/esp32-libraries")
                .listFiles((dir,name)->name.endsWith(".zip"));
        check(archives!=null&&archives.length==14,"board library fixtures");
        for(java.io.File library:archives)try(java.util.zip.ZipFile z=new java.util.zip.ZipFile(library)){
            for(java.util.zip.ZipEntry entry:Collections.list(z.entries())){
                if(!entry.getName().endsWith(".h"))continue;
                try(java.io.InputStream input=z.getInputStream(entry)){
                    index.put("libraries/"+entry.getName(),new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
                }
            }
        }
        expect("Wire.beginT|","beginTransmission","beginTransmission()");
        expect("Wire.endT|","endTransmission","endTransmission()");
        expect("Preferences saved;\nsaved.putUI|","putUInt","putUInt()");
        expect("SD.cardS|","cardSize","cardSize()");
        expect("SD.exi|","exists","exists()");
        expect("WiFi.scanN|","scanNetworks","scanNetworks()");
        expect("WiFi.RSS|","RSSI","RSSI()");
        expect("SPI.beginT|","beginTransaction","beginTransaction()");
        check(suggest("Wire.cardS|").items.isEmpty(),"reject members of unrelated libraries");
        check(suggest("SD.beginTrans|").items.isEmpty(),"SD owner");
        check(suggest("WiFi.putUI|").items.isEmpty(),"WiFi owner");
        String code="// copyright\r\n/*\r\n#include <Wire.h>\r\n*/\r\n#include \"X.h\"\r\n";
        List<String> headers=List.of("include/X.h","src/A.hpp","libraries/Wire/src/Wire.h","libraries/Lib/src/sub/B.h",
                ".disabled/Old/src/Old.h","main.cpp","include/Clash.h","src/Clash.h","src/Bad>.h","private/Y.h");
        ArduinoIncludes picker=new ArduinoIncludes(code,headers);
        check(picker.offset==code.indexOf("#include \"X"),"keep leading comments");
        check(picker.choices.keySet().equals(Set.of("A.hpp","Wire.h")),"only unambiguous available headers");
        check(picker.directive("A.hpp").equals("#include \"A.hpp\"\r\n"),"project header");
        check(picker.directive("Wire.h").equals("#include <Wire.h>\r\n"),"library header");
        check(new ArduinoIncludes("#include <Wire.h>\n",headers).choices.get("Wire.h")==null,"no duplicate");
        check(new ArduinoIncludes("/*\n */ void setup(){}",headers).offset==0,"avoid splitting a comment");
        Set<String> missing=new LinkedHashSet<>();
        ArduinoLibrary.report(List.of(),Map.of("main.cpp",code.getBytes(java.nio.charset.StandardCharsets.UTF_8)),missing);
        check(missing.equals(Set.of("X.h")),"ignore disabled include comments");
        System.out.println("Arduino symbols: "+checks+" checks passed");
    }
}
