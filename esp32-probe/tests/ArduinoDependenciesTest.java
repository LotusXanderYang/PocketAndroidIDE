package com.example.pocketpythonide;

import java.nio.charset.StandardCharsets;
import java.util.*;

public final class ArduinoDependenciesTest {
    private static int checks;
    private static void check(boolean ok) {
        if(!ok) throw new AssertionError("dependency check "+checks);
        checks++;
    }
    private static ArduinoLibrary lib(String name,String version,String rule,boolean on,String arch){
        String meta="name="+name+"\nversion="+version+"\ndepends="+rule+"\narchitectures="+arch+"\n";
        return new ArduinoLibrary(name,on,meta.getBytes(StandardCharsets.UTF_8),List.of("src/Lib.h"));
    }
    public static void main(String[] args){
        for(String r:List.of("","=1.10","1.10.0",">=1.9 && <2","<=1.10 || >3","<1 || (>1.9 && <2)",
                "!(=2)","!1.9","!=1.9","! ( <1.1 || >=2 )","=1.10 || =9 && <0"))
            check(ArduinoDependencies.requirement(r,"1.10.0").isEmpty());
        for(String r:List.of("=2","<1.10","!=1.10",">2 || =1.9","!(>=1.9 && <2)",">=2 && <3"))
            check(ArduinoDependencies.requirement(r,"1.10.0").equals("版本不符"));
        for(String r:List.of("1.x"," ^1","1.10 || test","<1 && bad","!","(=1.10","()","<3)","=1.10tail",
                "1.10.0.1",">1, <2","1.10||",">999999999999","!".repeat(64)+"1","1".repeat(1025)))
            check(ArduinoDependencies.requirement(r,"1.10.0").equals("需核对版本"));
        check(ArduinoDependencies.requirement(">=1","2.0.0-beta").equals("需核对版本"));
        check(ArduinoDependencies.sameVersion("1.10","1.10.0"));
        check(!ArduinoDependencies.sameVersion("1 || =2","2"));
        ArduinoLibrary first=lib("one","1.0","Other Lib (>=1.1 && <2)",true,"*");
        ArduinoLibrary second=lib("two","1.0","other lib (!=1.7)",true,"esp32");
        ArduinoLibrary disabled=lib("Other Lib","1.5","Ghost",false,"esp32");
        List<ArduinoDependencies.Need> needs=ArduinoDependencies.unresolved(List.of(first,second,disabled));
        check(needs.size()==1);
        ArduinoDependencies.Need need=needs.get(0);
        check(need.issue().equals("已停用")&&need.accepts(disabled));
        check(!need.accepts("1.7")&&!need.accepts("2.0")&&need.accepts("1.6"));
        check(!need.accepts(lib("Other Lib","1.5","",true,"avr")));
        check(!need.accepts(lib("unrelated","1.5","",true,"esp32")));
        check(need.report().contains("one")&&need.report().contains("two"));
        ArduinoLibrary signal=lib("PocketSignal","1","PocketColors (>=2.0.0 && <3.0.0)",true,"esp32");
        ArduinoLibrary v1=lib("PocketColors","1.0.0","",true,"esp32"),v2=lib("PocketColors","2.0.0","",true,"esp32");
        ArduinoDependencies.Need color=ArduinoDependencies.unresolved(List.of(signal)).get(0);
        check(color.localSummary(List.of(v1,v2,v2)).equals("PocketColors · 本机可安装 2.0.0"));
        check(color.localSummary(List.of(v1)).contains("无匹配版本"));
        check(color.localSummary(List.of(lib("PocketColors","2.0.0","",true,"avr"))).contains("无匹配版本"));
        check(ArduinoDependencies.unresolved(List.of(signal,v2)).isEmpty());
        check(ArduinoDependencies.unresolved(List.of(first,second,lib("Other Lib","1.5","",true,"*"))).isEmpty());
        check(ArduinoDependencies.unresolved(List.of(first,second,lib("Other Lib","1.7","",true,"*"))).get(0).issue().equals("版本不符"));
        check(!ArduinoDependencies.unresolved(List.of(lib("one","1","Lib (>=1",true,"*"))).get(0).accepts("2"));
        check(ArduinoDependencies.unresolved(List.of(lib("one","1","two",true,"*"),lib("two","1","one",true,"*"))).isEmpty());
        Set<String> headers=new LinkedHashSet<>();
        ArduinoLibrary.report(List.of(),Map.of("main.cpp","#include <Arduino.h>\n#include <Lib.h>\n#include \"Mine.h\"".getBytes(StandardCharsets.UTF_8),
                "include/Mine.h",new byte[0]),headers);
        check(headers.equals(Set.of("Lib.h")));
        List<ArduinoDependencies.Need> hints=new ArrayList<>();
        ArduinoDependencies.addHeaderHints(hints,List.of(disabled),List.of(disabled,first,second,lib("avr","1","",true,"avr")),headers);
        check(hints.size()==3&&hints.get(0).installed==disabled);
        check(hints.get(0).accepts(disabled)&&hints.get(0).title().equals("Lib.h → Other Lib"));
        check(!hints.get(0).accepts(new ArduinoLibrary("Other Lib",true,null,List.of("src/Wrong.h"))));
        ArduinoDependencies.addHeaderHints(needs,List.of(first,second),List.of(disabled),headers);
        check(needs.size()==1&&!needs.get(0).accepts("2"));
        check(lib("tooLong","1","x".repeat(1025),true,"*").incomplete);
        ArduinoLibrary app=lib("app","1","A, B",true,"esp32");
        ArduinoLibrary a1=lib("A","1","D",true,"esp32"),a2=lib("A","2","D",true,"esp32");
        ArduinoLibrary b=lib("B","1","a (>=2), D",true,"esp32");
        ArduinoLibrary d=lib("D","1","B",true,"esp32");
        List<ArduinoLibrary> versions=List.of(a1,a2,b,d);
        ArduinoDependencies.Search plan=new ArduinoDependencies.Search(versions,Map.of());
        check(plan.resolve(List.of(app))&&plan.additions.equals(List.of(a2,b,d))&&plan.problem.isEmpty());
        plan=new ArduinoDependencies.Search(versions,Map.of());
        check(!plan.resolve(List.of(app,a1))&&plan.additions.isEmpty()&&plan.problem.contains(">=2"));
        plan=new ArduinoDependencies.Search(versions,Map.of());
        check(!plan.resolve(List.of(app,lib("A","2","",false,"esp32")))&&plan.problem.contains("已停用"));
        plan=new ArduinoDependencies.Search(versions,Map.of(d,"X (>=1.1)"));
        check(!plan.resolve(List.of(app))&&plan.additions.isEmpty());
        plan=new ArduinoDependencies.Search(versions,Map.of(app,"D"));
        check(plan.resolve(List.of(app,b,a2))&&plan.additions.equals(List.of(d)));
        plan=new ArduinoDependencies.Search(List.of(b,a2,lib("D","1","",true,"avr")),Map.of());
        check(!plan.resolve(List.of(app))&&plan.problem.contains("D"));
        plan=new ArduinoDependencies.Search(Collections.nCopies(280,a2),Map.of());
        check(!plan.resolve(List.of(app))&&plan.problem.contains("过多")&&plan.additions.isEmpty());
        plan=new ArduinoDependencies.Search(versions,Map.of());
        check(!plan.resolve(List.of(lib("bad","1","x".repeat(1025),true,"*"))));
        System.out.println("Arduino library dependencies: "+checks+" checks passed");
    }
}
