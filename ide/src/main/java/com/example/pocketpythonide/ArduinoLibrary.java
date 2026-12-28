package com.example.pocketpythonide;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/** Informational metadata. Manifest fields never determine paths or compiler arguments. */
final class ArduinoLibrary {
    final String folder,name,version,author,summary,architectures,depends;
    final boolean enabled,incomplete;
    final List<String> headers=new ArrayList<>();

    ArduinoLibrary(String folder,boolean enabled,byte[] manifest,Collection<String> paths){
        this.folder=folder;this.enabled=enabled;
        Map<String,String> info=new HashMap<>();
        boolean truncated=false;
        if(manifest!=null){
            String text=new String(manifest,StandardCharsets.UTF_8).replace("\ufeff","");
            for(String line:text.split("\n")){
                int eq=line.indexOf('=');
                if(eq<=0)continue;
                String key=line.substring(0,eq).trim();
                String value=line.substring(eq+1).trim().replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]"," ");
                if(key.equals("depends")&&value.length()>1024){
                    info.put("depends","");truncated=true;
                }else if(!value.isEmpty())info.put(key,key.equals("depends")?value:value.substring(0,Math.min(value.length(),240)));
            }
        }
        name=info.getOrDefault("name",folder);
        version=info.getOrDefault("version","未标注");
        author=info.getOrDefault("author","");
        summary=info.getOrDefault("sentence","");
        architectures=info.getOrDefault("architectures","");
        depends=info.getOrDefault("depends","");
        incomplete=truncated;
        for(String path:paths)if(path.matches("(?i)src/[^/]+\\.h(pp)?"))headers.add(path.substring(4));
        Collections.sort(headers);
    }
    ArduinoLibrary(ArduinoZip zip){
        this(zip.name,true,zip.files.get("library.properties"),zip.files.keySet());
    }
    String title(){return name+(version.equals("未标注")?"":" · "+version);}
    String details(){
        StringBuilder s=new StringBuilder("版本  ").append(version).append("\n目录  ").append(folder);
        if(!author.isEmpty())s.append("\n作者  ").append(author);
        if(!architectures.isEmpty())s.append("\n架构  ").append(architectures);
        if(!depends.isEmpty())s.append("\n依赖  ").append(depends);
        if(!summary.isEmpty())s.append("\n\n").append(summary);
        for(String header:headers)s.append("\n#include <").append(header).append(">");
        return s.toString();
    }
    boolean supportsEsp(){
        for(String arch:architectures.split(","))if(arch.trim().equals("*")||arch.trim().equalsIgnoreCase("esp32"))return true;
        return architectures.isEmpty();
    }
    static String requirement(String rule,String version){
        return ArduinoDependencies.requirement(rule,version);
    }

    private static final Pattern INCLUDE=Pattern.compile("(?m)^[ \\t]*#[ \\t]*include[ \\t]*[<\"]([^>\"\\r\\n]+)[>\"]");
    static String report(Collection<ArduinoLibrary> all,Map<String,byte[]> files){
        return report(all,files,new LinkedHashSet<>());
    }
    static String report(Collection<ArduinoLibrary> all,Map<String,byte[]> files,Set<String> external){
        Map<String,String> inactiveHeaders=new HashMap<>(),providers=new HashMap<>();
        Set<String> notes=new LinkedHashSet<>();
        for(ArduinoLibrary lib:all){
            if(lib.enabled&&lib.incomplete)notes.add(lib.name+" 的依赖声明超过 1024 个字符，请手动核对版本");
            if(!lib.enabled)for(String h:lib.headers)inactiveHeaders.put(h,lib.name);
            else if(!lib.supportsEsp())notes.add(lib.name+" 未声明支持 esp32（"+lib.architectures+"）");
        }
        for(ArduinoDependencies.Need need:ArduinoDependencies.unresolved(all))notes.add(need.report());
        for(String path:files.keySet())if(path.matches("(?i)(?:(?:include|src|libraries/[^/]+/src)/)?[^/]+\\.h(pp)?")){
            String header=path.substring(path.lastIndexOf('/')+1);
            String old=providers.put(header,path);
            if(old!=null)notes.add("头文件冲突  "+old+" / "+path);
        }
        Set<String> unresolved=new LinkedHashSet<>();
        for(Map.Entry<String,byte[]> file:files.entrySet()){
            String path=file.getKey();
            if(!path.matches("(?i).*\\.(ino|cpp|c|h|hpp)"))continue;
            String dir=path.substring(0,path.lastIndexOf('/')+1);
            String source=new String(file.getValue(),StandardCharsets.UTF_8);
            String code=ArduinoSymbols.mask(source);
            Matcher m=INCLUDE.matcher(source);
            while(m.find()&&unresolved.size()<60&&notes.size()<80){
                if(code.charAt(source.indexOf('#',m.start()))!='#')continue;
                String h=m.group(1);
                if(h.equals("Arduino.h")||providers.containsKey(h)||files.containsKey(dir+h)
                        ||files.containsKey(h)||files.containsKey("include/"+h)||files.containsKey("src/"+h))continue;
                if(h.endsWith(".h")||h.endsWith(".hpp"))external.add(h);
                if(inactiveHeaders.containsKey(h))notes.add(path+" → "+h+" · "+inactiveHeaders.get(h)+" 已停用");
                else if(h.endsWith(".h")||h.endsWith(".hpp"))unresolved.add(h);
            }
        }
        String text=notes.isEmpty()?"未发现已知冲突或缺失的声明依赖。":String.join("\n",notes);
        if(!unresolved.isEmpty())text+="\n\n工程外或待确认的头文件\n"+String.join("、",unresolved);
        return text+"\n\n按工程文件和库声明检查。系统头文件、条件编译和非数字版本请结合编译结果判断。";
    }
}
