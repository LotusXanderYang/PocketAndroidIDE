package com.example.pocketpythonide;

import android.content.Context;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.pocketide.esp32.SketchProject;
import org.pocketide.esp32.SketchSource;
import org.pocketide.esp32.ProjectOptions;
import java.nio.charset.StandardCharsets;

/** Local operations never write into the external project used to seed a copy. */
final class ArduinoProjects {
    static final String ACTIVE="libraries", DISABLED=".disabled-libraries";

    enum Template {
        BLANK("空白程序","blank","main.cpp"),
        SERIAL("串口计数","serial","main.cpp"),
        BENCH("S3 自检 · C17、定时器与彩灯","bench","main.cpp","include/waves.h","src/waves.c"),
        RGB("板载彩灯 · GPIO 48","rgb","main.cpp","include/lights.h","src/lights.cpp"),
        INO("多标签彩灯 · .ino","ino","main.ino","Effects.ino"),
        ECHO("串口原样回显","echo","main.cpp"),
        PLOT("串口绘图 · RGB 波形","plot","main.cpp"),
        REPORT("板卡与分区报告","report","main.cpp"),
        COUNTER("NVS · 断电保存启动次数","counter","main.cpp"),
        MIXED("混合编译 · C17 波形与 C++","mixed","main.cpp","include/waves.h","src/waves.c"),
        BUTTON("GPIO · BOOT 按键","button","main.cpp"),
        ADC("ADC · GPIO 1 采样","adc","main.cpp"),
        TASK("FreeRTOS · 队列与波形","tasks","main.cpp"),
        MEMORY_RGB("Preferences · 串口调色与保存","memoryrgb","main.cpp"),
        I2C("Wire · I²C 地址扫描","i2c","main.cpp"),
        SD_INFO("SD · SPI 卡容量查询","sdinfo","main.cpp"),
        RADIO("WiFi · 信号强度测量","radio","main.cpp");
        final String label,folder;
        final String[] paths;
        Template(String label,String folder,String... paths){this.label=label;this.folder=folder;this.paths=paths;}
        String boardLibrary(){
            switch(this){
                case MEMORY_RGB:return "Preferences";
                case I2C:return "Wire";
                case SD_INFO:return "SD";
                case RADIO:return "WiFi";
                case BENCH:return "Ticker";
                default:return null;
            }
        }
        @Override public String toString(){return label;}
    }

    static boolean validName(String name){return name.matches("[\\p{L}\\p{N}_-]{1,40}");}
    static WorkspaceFiles create(Context context,String name,Template template)throws IOException{
        return create(context,name,template,null);
    }
    static WorkspaceFiles create(Context context,String name,Template template,PackRegistry.Descriptor pack)throws IOException{
        if(!validName(name))throw new IOException("工程名限 1 至 40 个字母、汉字、数字、下划线或短横线");
        File home=WorkspaceFiles.copies(context);
        File dest=new File(home,name);
        if(dest.exists())throw new IOException("已有同名工程，未覆盖 "+name);
        ArduinoZip archive=new ArduinoZip(name);
        for(String path:template.paths){
            String folder=template==Template.BENCH&&!path.equals("main.cpp")?Template.MIXED.folder:template.folder;
            try(InputStream input=context.getAssets().open("arduino/"+folder+"/"+path)){
                String target=path.equals("main.ino")?name+".ino":path;
                if(path.equals("Effects.ino")&&name.equalsIgnoreCase("Effects"))target="Colors.ino";
                archive.add(target,ArduinoZip.bytes(input,SketchSource.MAX_BYTES));
            }
        }
        if(template.boardLibrary()!=null)new BoardLibraries(context,pack).appendTo(archive,template.boardLibrary());
        archive.add(ProjectOptions.FILE,ProjectOptions.DEFAULT.encode().getBytes(StandardCharsets.UTF_8));
        archive.project();
        publish(archive,home,dest);
        return new WorkspaceFiles(context,dest);
    }

    static String entry(WorkspaceFiles tree)throws IOException{
        List<String> files=new ArrayList<>();
        for(WorkspaceFiles.Entry item:tree.listTree())
            if(!item.directory&&!item.path.startsWith("."))files.add(item.path);
        List<String> tabs=SketchProject.orderedTabs(files,tree.name());
        if(!tabs.isEmpty())return tabs.get(0);
        return files.contains("main.cpp")?"main.cpp":files.contains("src/main.cpp")?"src/main.cpp":"";
    }

    static byte[] readOptions(WorkspaceFiles tree)throws IOException{
        root(tree);
        WorkspaceFiles.Entry file=tree.find(ProjectOptions.FILE);
        return file==null?null:tree.read(file,SketchSource.MAX_BYTES);
    }
    static ProjectOptions options(byte[] data)throws IOException{
        return data==null?ProjectOptions.DEFAULT:ProjectOptions.parse(SketchSource.read(new ByteArrayInputStream(data)));
    }
    static void saveOptions(WorkspaceFiles tree,byte[] original,ProjectOptions options)throws IOException{
        if(!Arrays.equals(original,readOptions(tree)))throw new IOException("工程设置已被修改，请重新打开");
        byte[] data=options.encode().getBytes(StandardCharsets.UTF_8);
        ArduinoZip files=archive(tree);
        SketchProject.Builder check=new SketchProject.Builder();
        for(Map.Entry<String,byte[]> item:files.files.entrySet()){
            if(SketchProject.accepts(item.getKey()))
                check.add(item.getKey(),SketchSource.read(new ByteArrayInputStream(item.getValue())));
        }
        check.add(ProjectOptions.FILE,options.encode());
        check.build();
        if(original!=null){
            tree.write(tree.find(ProjectOptions.FILE),data);
        }else{
            Path folder=root(tree).toPath();
            Path temp=Files.createTempFile(folder,".options-",".tmp");
            try{
                Files.write(temp,data);
                Files.move(temp,folder.resolve(ProjectOptions.FILE));
            }finally{Files.deleteIfExists(temp);}
        }
    }

    static ArduinoZip archive(WorkspaceFiles tree)throws IOException{
        ArduinoZip archive=new ArduinoZip(tree.name());
        for(WorkspaceFiles.Entry entry:tree.listTree()){
            String path=entry.path;
            if(entry.directory || path.startsWith(".") || path.contains("/."))continue;
            if(SketchProject.input(path)||ArduinoZip.metadata(path))
                archive.add(path,tree.read(entry,SketchSource.MAX_BYTES));
        }
        return archive;
    }

    static WorkspaceFiles restore(Context context,ArduinoZip archive)throws IOException{
        SketchProject snapshot=archive.project();
        String title=archive.name.replaceAll("[^\\p{L}\\p{N}_-]","_");
        if(title.length()>40)title=title.substring(0,40);
        if(!snapshot.inoTabs.isEmpty()){
            title=snapshot.inoTabs.get(0).replaceFirst("(?i)[.]ino$","");
            if(title.getBytes(StandardCharsets.UTF_8).length>220)throw new IOException("主标签名过长，请缩短后导入");
        }
        File home=WorkspaceFiles.copies(context);
        File dest=new File(home,title+"-副本-"+System.currentTimeMillis());
        publish(archive,home,dest);
        return new WorkspaceFiles(context,dest);
    }

    static void publish(ArduinoZip archive,File home,File dest)throws IOException{
        Files.createDirectories(home.toPath());
        long bytes=0;
        for(byte[] data:archive.files.values())bytes+=data.length;
        PrivateFile.checkSpace(PrivateFile.usable(home),bytes);
        File staging=Files.createTempDirectory(home.toPath(),".copy-").toFile();
        try{
            for(Map.Entry<String,byte[]> entry:archive.files.entrySet()){
                Path target=staging.toPath().resolve(entry.getKey()).normalize();
                if(!target.startsWith(staging.toPath()))throw new IOException("工程路径无效");
                Files.createDirectories(target.getParent());
                Files.write(target,entry.getValue(),StandardOpenOption.CREATE_NEW);
                if(!Arrays.equals(entry.getValue(),Files.readAllBytes(target)))
                    throw new IOException("副本校验失败 "+entry.getKey());
            }
            Files.move(staging.toPath(),dest.toPath());
        }finally{
            if(staging.isDirectory())WorkspaceFiles.removeMirror(staging);
        }
    }

    private static File root(WorkspaceFiles tree)throws IOException{
        if(tree==null||!tree.isLocal())throw new IOException("请先保存为 IDE 工程副本");
        return new File(tree.treeUri().getPath());
    }
    static File directory(WorkspaceFiles tree,boolean enabled)throws IOException{
        File dir=new File(root(tree),enabled?ACTIVE:DISABLED);
        if(Files.isSymbolicLink(dir.toPath()))throw new IOException("不支持链接目录");
        return dir;
    }
    static SortedMap<String,Boolean> libraries(WorkspaceFiles tree)throws IOException{
        SortedMap<String,Boolean> result=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for(boolean enabled:new boolean[]{true,false}){
            File dir=directory(tree,enabled);
            if(!dir.exists())continue;
            File[] children=dir.listFiles();
            if(children==null)throw new IOException("无法读取 "+dir.getName());
            for(File f:children){
                if(f.getName().startsWith(".")||Files.isSymbolicLink(f.toPath())||!new File(f,"src").isDirectory())continue;
                if(result.put(f.getName(),enabled)!=null)throw new IOException("存在同名库 "+f.getName());
            }
        }
        return result;
    }

    static void validateAddition(WorkspaceFiles tree,String name,ArduinoZip addition,boolean replacing)throws IOException{
        SketchProject.validate("libraries/"+name+"/src/header.h");
        if(name.contains("/"))throw new IOException("无效库名");
        ArduinoZip combined=new ArduinoZip(tree.name());
        for(Map.Entry<String,byte[]> e:archive(tree).files.entrySet()){
            if(replacing&&e.getKey().startsWith(ACTIVE+"/"+name+"/"))continue;
            combined.add(e.getKey(),e.getValue());
        }
        appendLibrary(combined,name,addition);
        combined.project();
    }
    static void appendLibrary(ArduinoZip combined,String name,ArduinoZip addition)throws IOException{
        Set<String> headers=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        headers.add("Arduino.h");
        for(String path:combined.files.keySet()){
            if(path.matches("(?i)(?:(?:include|src|libraries/[^/]+/src)/)?[^/]+\\.h(pp)?"))
                headers.add(path.substring(path.lastIndexOf('/')+1));
        }
        for(Map.Entry<String,byte[]> file:addition.files.entrySet()){
            String path=file.getKey();
            if(path.matches("(?i)src/[^/]+\\.h(pp)?")&&!headers.add(path.substring(4)))
                throw new IOException("公开头文件重名 "+path.substring(4));
            combined.add("libraries/"+name+"/"+path,file.getValue());
        }
    }

    static void install(WorkspaceFiles tree,ArduinoZip library)throws IOException{
        if(!library.library)throw new IOException("请选择 C/C++ 库 ZIP");
        if(tree.find("library.properties")!=null && entry(tree).isEmpty()
                && tree.find("sketch.cpp")==null && tree.find("src/sketch.cpp")==null)
            throw new IOException("当前副本看起来是独立的库。请先从“文件 → 打开 IDE 工程副本”打开主程序工程。");
        if(libraries(tree).containsKey(library.name))throw new IOException("同名库已存在，未覆盖 "+library.name);
        validateAddition(tree,library.name,library,false);
        File dir=directory(tree,true);
        publish(library,dir,new File(dir,library.name));
    }

    static void toggle(WorkspaceFiles tree,String name,boolean enable)throws IOException{
        if(!Boolean.valueOf(!enable).equals(libraries(tree).get(name)) || name.contains("/") || name.startsWith("."))
            throw new IOException("工程库已变化，请重新打开");
        File src=new File(directory(tree,!enable),name);
        File dir=directory(tree,enable);
        if(enable){
            ArduinoZip addition=new ArduinoZip(name);
            for(WorkspaceFiles.Entry entry:tree.listTree()){
                String prefix=DISABLED+"/"+name+"/";
                if(entry.directory||!entry.path.startsWith(prefix))continue;
                String path=entry.path.substring(prefix.length());
                if(SketchProject.accepts(path)||ArduinoZip.metadata(path))
                    addition.add(path,tree.read(entry,SketchSource.MAX_BYTES));
            }
            validateAddition(tree,name,addition,false);
        }
        Files.createDirectories(dir.toPath());
        Files.move(src.toPath(),new File(dir,name).toPath());
    }
}
