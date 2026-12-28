package com.example.pocketpythonide;

import org.pocketide.esp32.SketchProject;
import org.pocketide.esp32.SketchSource;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** Source-only ZIP interchange. Never unpack unvalidated archive paths. */
final class ArduinoZip {
    static final int MAX_ZIP = 8 * 1024 * 1024;
    final SortedMap<String,byte[]> files = new TreeMap<>();
    final String name;
    final boolean library;
    final SortedMap<String,String> exampleRoots=new TreeMap<>();
    private int total;

    ArduinoZip(String name) { this(name,false); }
    ArduinoZip(String name,boolean library) { this.name=name;this.library=library; }

    static boolean metadata(String path) {
        return !SketchProject.accepts(path) && path.matches("(?i)(?:libraries/[^/]+/)?(?:library\\.properties|(?:licen[cs]e|notice|copying)(?:[._-][a-z0-9._-]+)?)");
    }

    static byte[] bytes(InputStream input,int limit) throws IOException {
        if (input==null) throw new IOException("无法读取文件");
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        byte[] buffer=new byte[16384];
        for(int n;(n=input.read(buffer))!=-1;){
            if(data.size()+n>limit)throw new IOException("文件超出大小限制");
            data.write(buffer,0,n);
        }
        return data.toByteArray();
    }

    private static void pathCheck(String path) throws IOException {
        if(path.getBytes(StandardCharsets.UTF_8).length>620 || path.startsWith("/") || path.contains("\\")
                || path.contains(":") || path.contains("\"") || path.split("/",-1).length>24)
            throw new IOException("不支持的 ZIP 路径 "+path);
        for(String part:path.split("/",-1))
            if(part.isEmpty()||part.equals(".")||part.equals("..")||part.length()>100
                    ||part.chars().anyMatch(Character::isISOControl))throw new IOException("无效 ZIP 路径 "+path);
    }

    void add(String path,byte[] data)throws IOException{
        pathCheck(path);
        if(!metadata(path)) {
            SketchProject.validate(path);
            SketchSource.read(new ByteArrayInputStream(data));
        }
        if(data.length>SketchSource.MAX_BYTES || (total+=data.length)>SketchProject.MAX_BYTES+512*1024
                || files.size()>=SketchProject.MAX_FILES+64)throw new IOException("工程源码或附带声明超过限制");
        for(String old:files.keySet())
            if(old.equalsIgnoreCase(path)||old.startsWith(path+"/")||path.startsWith(old+"/"))
                throw new IOException("ZIP 内文件名冲突 "+path);
        files.put(path,data);
    }

    SketchProject project()throws IOException{
        if(library)throw new IOException("这是 Arduino 库。请先打开含 setup() 和 loop() 的工程，再从“文件 → 工程库”安装。");
        SketchProject.Builder builder=new SketchProject.Builder().sketchName(name);
        for(Map.Entry<String,byte[]> entry:files.entrySet())
            if(!metadata(entry.getKey()))builder.add(entry.getKey(),SketchSource.read(new ByteArrayInputStream(entry.getValue())));
        return builder.build();
    }

    static ArduinoZip read(File file,boolean library)throws IOException{
        if(file.length()>MAX_ZIP)throw new IOException("ZIP 最大 8 MiB");
        try(ZipFile zip=new ZipFile(file)){
            if(zip.size()>1024)throw new IOException("ZIP 内条目超过 1024 个");
            List<ZipEntry> entries=new ArrayList<>();
            Set<String> parents=new HashSet<>();
            for(Enumeration<? extends ZipEntry> it=zip.entries();it.hasMoreElements();){
                ZipEntry item=it.nextElement();
                String path=item.getName();
                if(item.isDirectory())path=path.substring(0,path.length()-1);
                pathCheck(path);
                if(item.isDirectory()||path.startsWith(".")||path.contains("/.")||path.startsWith("__MACOSX/"))continue;
                int slash=path.indexOf('/');
                parents.add(slash<0?"":path.substring(0,slash));
                entries.add(item);
            }
            String top=parents.size()==1?parents.iterator().next():"";
            if((top.equals("src")||top.equals("include")||top.equals("libraries"))
                    && zip.getEntry(top+"/"+top+".ino")==null)top="";
            // Check only the package root. Project backups may contain many nested library.properties.
            String prefix=top.isEmpty()?"":top+"/";
            boolean manifest=false,publicHeader=false,flatHeader=false,entry=false;
            for(ZipEntry item:entries){
                String relative=item.getName().substring(prefix.length());
                if(relative.equals("library.properties"))manifest=true;
                if(relative.matches("(?i)src/[^/]+\\.h(pp)?"))publicHeader=true;
                if(relative.matches("(?i)[^/]+\\.h(pp)?"))flatHeader=true;
                if((SketchProject.isIno(relative) && !relative.contains("/")) || relative.matches("(?i)(?:src/)?(?:main|sketch)\\.cpp"))entry=true;
            }
            if(!library && manifest && (publicHeader||flatHeader) && !entry)library=true;
            if(library && entry)
                throw new IOException("这个 ZIP 包含主程序，请使用“文件 → 导入工程 ZIP”。");
            boolean flat=library&&!publicHeader&&flatHeader&&manifest;
            String name=top.isEmpty()?"Project":top;
            if(library && top.isEmpty()){
                name=null;
                for(ZipEntry item:entries){
                    String path=item.getName();
                    if(path.matches(flat?"(?i)[^/]+\\.h(pp)?":"(?i)src/[^/]+\\.h(pp)?")){
                        String stem=path.substring(flat?0:4,path.lastIndexOf('.'));
                        if(name==null || stem.compareTo(name)<0)name=stem;
                    }
                }
                if(name==null)throw new IOException("请选择带 src/ 目录及公开头文件的 C/C++ 库 ZIP");
            }
            ArduinoZip result=new ArduinoZip(name,library);
            boolean header=false;
            for(ZipEntry item:entries){
                String path=item.getName().substring(top.isEmpty()?0:top.length()+1);
                if(library&&path.startsWith("examples/")&&SketchProject.isIno(path)){
                    int slash=path.lastIndexOf('/');
                    if(slash>"examples/".length()){
                        String folder=path.substring("examples/".length(),slash);
                        result.exampleRoots.put(folder,prefix+"examples/"+folder+"/");
                    }
                }
                if(flat&&(!path.contains("/")||path.startsWith("utility/"))&&!metadata(path))
                    path="src/"+path;
                if(library && !path.startsWith("src/") && !(metadata(path)&&!path.contains("/")))continue;
                if(path.endsWith(".C")||path.matches("(?i).*\\.(s|cc|cxx|a|so|o|hh|tpp|ipp|inc)$"))
                    throw new IOException("不支持此文件类型，无法导入 "+path);
                if(!SketchProject.input(path)&&!metadata(path))continue;
                if(path.matches("(?i)src/[^/]+\\.h(pp)?"))header=true;
                result.add(path,checked(zip,item));
            }
            if(library && !header)throw new IOException("库必须含有 src/ 下的公开 .h 或 .hpp 文件");
            if(!library)result.project();
            return result;
        }catch(IllegalArgumentException invalid){throw new IOException("无效的 ZIP 文件",invalid);}
    }

    private static byte[] checked(ZipFile zip,ZipEntry item)throws IOException{
        if(item.getSize()>SketchSource.MAX_BYTES)throw new IOException(item.getName()+" 超过 128 KiB");
        try(InputStream in=zip.getInputStream(item)){
            byte[] data=bytes(in,SketchSource.MAX_BYTES);
            CRC32 crc=new CRC32();crc.update(data);
            if(item.getSize()!=data.length||item.getCrc()!=crc.getValue())throw new IOException("ZIP 校验失败 "+item.getName());
            return data;
        }
    }

    // Only materialise the selected example. A large examples/ directory never enters the build.
    ArduinoZip example(File file,String folder)throws IOException{
        String prefix=exampleRoots.get(folder);
        if(!library||prefix==null)throw new IOException("没有选中的库示例");
        ArduinoZip out=new ArduinoZip(folder.substring(folder.lastIndexOf('/')+1));
        try(ZipFile zip=new ZipFile(file)){
            for(Enumeration<? extends ZipEntry> it=zip.entries();it.hasMoreElements();){
                ZipEntry item=it.nextElement();
                if(item.isDirectory()||!item.getName().startsWith(prefix))continue;
                String path=item.getName().substring(prefix.length());
                pathCheck(path);
                if(path.startsWith(".")||path.contains("/."))continue;
                if(path.contains("/")&&!path.startsWith("src/")&&!path.startsWith("include/"))continue;
                if(path.endsWith(".C")||path.matches("(?i).*\\.(s|cc|cxx|a|so|o|hh|tpp|ipp|inc)$"))
                    throw new IOException("示例含不支持的文件 "+path);
                if(SketchProject.accepts(path)||metadata(path))out.add(path,checked(zip,item));
            }
        }
        for(Map.Entry<String,byte[]> e:files.entrySet())out.add("libraries/"+name+"/"+e.getKey(),e.getValue());
        if(out.project().inoTabs.isEmpty())throw new IOException("示例中没有 .ino 主程序");
        return out;
    }

    byte[] encode()throws IOException{
        SketchProject snapshot=project();
        String top=snapshot.inoTabs.isEmpty()?"Project":snapshot.inoTabs.get(0).replaceFirst("(?i)[.]ino$","");
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(ZipOutputStream zip=new ZipOutputStream(out)){
            for(Map.Entry<String,byte[]> entry:files.entrySet()){
                zip.putNextEntry(new ZipEntry(top+"/"+entry.getKey()));
                zip.write(entry.getValue());zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
