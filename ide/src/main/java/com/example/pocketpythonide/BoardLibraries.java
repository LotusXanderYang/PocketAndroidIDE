package com.example.pocketpythonide;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Source ZIPs shipped by the enabled compiler pack. No code is loaded from the pack process. */
final class BoardLibraries {
    static final List<String> NAMES=Collections.unmodifiableList(Arrays.asList(
            "Wire","SPI","Preferences","Ticker","EEPROM","FS","SD","SPIFFS","LittleFS",
            "Network","WiFi","NetworkClientSecure","HTTPClient","WebServer"));
    private final Map<String,ArduinoZip> contents=new LinkedHashMap<>();
    private final Map<String,ArduinoLibrary> meta=new LinkedHashMap<>();

    BoardLibraries(Context context,PackRegistry.Descriptor pack)throws IOException{
        if(pack==null||!EmbeddedProfile.boardLibraries(pack))throw new IOException("请更新并重新验证 Arduino 语言包");
        AssetManager assets;
        try{
            assets=context.getPackageManager().getResourcesForApplication(pack.component.getPackageName()).getAssets();
        }catch(PackageManager.NameNotFoundException e){throw new IOException("语言包已卸载",e);}
        File temp=File.createTempFile("board-library-",".zip",context.getCacheDir());
        try{
            for(String key:NAMES){
                try(InputStream input=assets.open("esp32-libraries/"+key+".zip")){
                    Files.write(temp.toPath(),ArduinoZip.bytes(input,512*1024));
                }
                ArduinoZip zip=ArduinoZip.read(temp,true);
                ArduinoLibrary info=new ArduinoLibrary(zip);
                String expected=key.equals("Network")?"Networking":key;
                if(!key.equals(zip.name)||!expected.equals(info.name)||!"3.0.7".equals(info.version)
                        ||!info.supportsEsp()||!zip.files.containsKey("LICENSE.txt")||!zip.files.containsKey("NOTICE.txt"))
                    throw new IOException("标准库内容不匹配 "+key);
                contents.put(key,zip);meta.put(key,info);
            }
        }finally{Files.deleteIfExists(temp.toPath());}
    }

    private static void include(String name,Set<String> result)throws IOException{
        if(!NAMES.contains(name))throw new IOException("未知标准库 "+name);
        if(result.contains(name))return;
        switch(name){
            case "SD":include("SPI",result);include("FS",result);break;
            case "LittleFS":case "SPIFFS":include("FS",result);break;
            case "NetworkClientSecure":case "WiFi":include("Network",result);break;
            case "HTTPClient":include("NetworkClientSecure",result);break;
            case "WebServer":include("FS",result);include("Network",result);break;
        }
        result.add(name);
    }

    void appendTo(ArduinoZip archive,String key)throws IOException{
        Set<String> required=new LinkedHashSet<>();
        include(key,required);
        for(String name:required)ArduinoProjects.appendLibrary(archive,name,contents.get(name));
    }

    Collection<ArduinoLibrary> entries(){return Collections.unmodifiableCollection(meta.values());}
    ArduinoZip source(ArduinoLibrary lib){return meta.get(lib.folder)==lib?contents.get(lib.folder):null;}

    // These dependencies are in the board distribution, not in library.properties.
    String implicit(ArduinoLibrary lib)throws IOException{
        ArduinoLibrary bundled=meta.get(lib.folder);
        if(bundled==null||!lib.name.equals(bundled.name)||!lib.version.equals(bundled.version)
                ||!lib.headers.contains(lib.folder+".h"))return "";
        Set<String> keys=new LinkedHashSet<>();
        include(lib.folder,keys);
        keys.remove(lib.folder);
        List<String> names=new ArrayList<>();
        for(String key:keys)names.add(meta.get(key).name+" (=3.0.7)");
        return String.join(",",names);
    }

    boolean[] suggestions(WorkspaceFiles tree)throws IOException{
        Set<String> headers=new LinkedHashSet<>();
        ArduinoLibrary.report(LibraryShelf.installed(tree),ArduinoProjects.archive(tree).files,headers);
        boolean[] suggested=new boolean[NAMES.size()];
        for(int i=0;i<suggested.length;i++)suggested[i]=!Collections.disjoint(headers,meta.get(NAMES.get(i)).headers);
        return suggested;
    }

    static final class Plan {
        final Set<String> requested;
        final List<ArduinoZip> additions=new ArrayList<>();
        final List<String> existing=new ArrayList<>();
        Plan(Set<String> requested){this.requested=new LinkedHashSet<>(requested);}
        String description(){
            List<String> names=new ArrayList<>();
            for(ArduinoZip addition:additions)names.add(addition.name);
            return "将安装 "+String.join("、",names)+(existing.isEmpty()?"":"\n沿用工程中已有的 "+String.join("、",existing)
                    +"。请核对其版本和兼容性。")+
                    "\n\n包含所需的标准库依赖。源码和许可随工程副本保存，之后可在工程库中停用、卸载或备份。";
        }
    }

    Plan plan(WorkspaceFiles tree,Set<String> selected)throws IOException{
        Plan result=new Plan(selected);
        Set<String> required=new LinkedHashSet<>();
        for(String key:selected)include(key,required);
        ArduinoZip combined=ArduinoProjects.archive(tree);
        List<ArduinoLibrary> installed=LibraryShelf.installed(tree);
        for(String key:required){
            ArduinoLibrary old=LibraryShelf.match(installed,meta.get(key));
            if(old!=null){
                if(!old.enabled)throw new IOException(old.title()+" 已停用，请先在工程库中启用");
                if(!old.supportsEsp()||!old.headers.contains(key+".h"))
                    throw new IOException(old.title()+" 缺少 "+key+".h 或架构不匹配，请先核对已有库");
                result.existing.add(old.title());
                continue;
            }
            ArduinoZip zip=contents.get(key);
            ArduinoProjects.appendLibrary(combined,key,zip);
            result.additions.add(zip);
        }
        combined.project();
        return result;
    }

    void install(WorkspaceFiles tree,Plan approved)throws IOException{
        Plan latest=plan(tree,approved.requested);
        if(!latest.additions.equals(approved.additions)||!latest.existing.equals(approved.existing))
            throw new IOException("工程库已变化，请重新选择");
        if(latest.additions.isEmpty())throw new IOException("所选库已安装");
        publishBatch(tree,latest.additions);
    }

    static void publishBatch(WorkspaceFiles tree,List<ArduinoZip> additions)throws IOException{
        Path active=ArduinoProjects.directory(tree,true).toPath();
        Files.createDirectories(active);
        Path staging=Files.createTempDirectory(active,".board-");
        List<Path> added=new ArrayList<>();
        try{
            for(ArduinoZip library:additions){
                Path destination=active.resolve(library.name);
                if(Files.exists(destination,LinkOption.NOFOLLOW_LINKS))throw new IOException("目录已存在，未覆盖 "+library.name);
                ArduinoProjects.publish(library,staging.toFile(),staging.resolve(library.name).toFile());
            }
            for(ArduinoZip library:additions){
                Path destination=active.resolve(library.name);
                Files.move(staging.resolve(library.name),destination);
                added.add(destination);
            }
        }catch(IOException failure){
            for(Path path:added){
                try{Files.move(path,staging.resolve(path.getFileName()));}
                catch(IOException rollback){throw new IOException("安装中断，请检查工程库，未能撤回 "+path.getFileName(),rollback);}
            }
            throw failure;
        }finally{WorkspaceFiles.removeMirror(staging.toFile());}
    }
}
