package com.example.pocketpythonide;

import android.content.Context;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import org.pocketide.esp32.SketchProject;

/** Local project copies only. Never modify a project ZIP, SAF provider or the shared library shelf. */
final class ArduinoProjectFiles {
    static final class Copy {
        final WorkspaceFiles tree;
        final String entry;
        Copy(WorkspaceFiles tree,String entry){this.tree=tree;this.entry=entry;}
    }
    private static Path root(WorkspaceFiles tree)throws IOException{
        if(tree==null||!tree.isLocal())throw new IOException("请先创建本地 IDE 工程副本");
        return new File(tree.treeUri().getPath()).toPath();
    }
    private static byte[] hash(Path path)throws IOException{
        MessageDigest digest;
        try{digest=MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException e){throw new IOException(e);}
        try(InputStream in=Files.newInputStream(path)){
            byte[] data=new byte[32768];
            for(int n;(n=in.read(data))!=-1;)digest.update(data,0,n);
        }
        return digest.digest();
    }
    private static void available(Path parent,String name)throws IOException{
        File[] files=parent.toFile().listFiles();
        if(files==null)throw new IOException("无法读取目录");
        for(File file:files)if(file.getName().equalsIgnoreCase(name))
            throw new IOException("已有同名文件或工程，未覆盖 "+name);
    }
    static Copy duplicate(Context context,WorkspaceFiles source,String name,String current)throws IOException{
        Path original=root(source);
        if(!ArduinoProjects.validName(name))throw new IOException("工程名限 1 至 40 个字母、汉字、数字、下划线或短横线");
        Path home=WorkspaceFiles.copies(context).toPath();
        available(home,name);
        String main=ArduinoProjects.entry(source);
        boolean sketch=SketchProject.isIno(main);
        String renamed=sketch?name+".ino":main;
        if(sketch&&!main.equalsIgnoreCase(renamed))available(original,renamed);
        Path stage=Files.createTempDirectory(home,".duplicate-");
        try{
            Files.walkFileTree(original,new SimpleFileVisitor<Path>(){
                int entries=0;
                long bytes=0;
                private Path destination(Path child)throws IOException{
                    if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("已取消复制");
                    if(++entries>2000)throw new IOException("工程内容超过 2000 项");
                    Path path=original.relativize(child);
                    if(path.getNameCount()>25)throw new IOException("工程目录过深");
                    return sketch&&path.toString().equals(main)?stage.resolve(renamed):stage.resolve(path);
                }
                @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes attr)throws IOException{
                    if(!dir.equals(original))Files.createDirectory(destination(dir));
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path file,BasicFileAttributes attr)throws IOException{
                    if(!attr.isRegularFile()||attr.isSymbolicLink())throw new IOException("不能复制链接或特殊文件");
                    if((bytes+=attr.size())>512L*1024*1024)throw new IOException("副本超过 512 MiB");
                    Path copy=destination(file);
                    Files.copy(file,copy);
                    if(!Arrays.equals(hash(file),hash(copy)))throw new IOException("副本校验失败 "+file.getFileName());
                    return FileVisitResult.CONTINUE;
                }
            });
            Path dest=home.resolve(name);
            Files.move(stage,dest);
            String open=current.equals(main)||current.isEmpty()?renamed:current;
            return new Copy(new WorkspaceFiles(context,dest.toFile()),open);
        }finally{if(Files.exists(stage))WorkspaceFiles.removeMirror(stage.toFile());}
    }
    static boolean editable(String path){
        return SketchProject.accepts(path)&&!path.startsWith(".")&&!path.contains("/.")
                &&!path.toLowerCase(Locale.ROOT).startsWith("libraries/");
    }
    private static void validate(String path)throws IOException{
        SketchProject.validate(path);
        if(!editable(path)||path.split("/").length>24)throw new IOException("只能移动工程源码，请勿使用库或隐藏目录");
        for(String part:path.split("/")){
            if(!part.equals(part.trim())||Arrays.asList("build","venv","node_modules","__pycache__").contains(part))
                throw new IOException("请避开构建目录和首尾空格");
        }
    }
    static void move(WorkspaceFiles tree,String from,String to)throws IOException{
        Path dir=root(tree);
        validate(from);validate(to);
        if(!from.substring(from.lastIndexOf('.')).equalsIgnoreCase(to.substring(to.lastIndexOf('.'))))
            throw new IOException("请保留原文件扩展名");
        if(from.equals(to))throw new IOException("目标路径未变化");
        Path source=dir.resolve(from);
        if(!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS)||!source.equals(source.toRealPath()))
            throw new IOException("源文件不存在或为链接");
        if(SketchProject.isIno(from)){
            String entry=ArduinoProjects.entry(tree);
            List<String> paths=new ArrayList<>();
            for(WorkspaceFiles.Entry item:tree.listTree())if(!item.directory)
                paths.add(item.path.equals(from)?to:item.path);
            if(!SketchProject.orderedTabs(paths,tree.name()).get(0).equals(entry))
                throw new IOException("此操作会改变主标签，请使用工程另存为");
        }
        String[] names=to.split("/");
        Path parent=dir;
        List<Path> created=new ArrayList<>();
        try{
            for(int i=0;i<names.length-1;i++){
                Path next=parent.resolve(names[i]);
                if(!Files.exists(next,LinkOption.NOFOLLOW_LINKS)){
                    available(parent,names[i]);
                    Files.createDirectory(next);created.add(next);
                }
                if(!Files.isDirectory(next,LinkOption.NOFOLLOW_LINKS))throw new IOException("目标目录无效");
                parent=next;
            }
            available(parent,names[names.length-1]);
            Files.move(source,dir.resolve(to));
        }catch(IOException error){
            Collections.reverse(created);
            for(Path folder:created)try{Files.delete(folder);}catch(IOException cleanup){error.addSuppressed(cleanup);}
            throw error;
        }
    }
}
