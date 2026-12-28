package com.example.pocketpythonide;

import android.content.Context;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.pocketide.esp32.SketchProject;
import org.pocketide.esp32.SketchSource;

/** Private version snapshots are outside all projects. Builds only see the installed copy. */
final class LibraryShelf {
    private final Context context;
    LibraryShelf(Context context){this.context=context;}
    private File home(){return new File(context.getFilesDir(),"arduino-library-versions");}

    static final class Saved {
        final File dir;
        final ArduinoLibrary info;
        Saved(File dir,ArduinoLibrary info){this.dir=dir;this.info=info;}
        String title(){
            return info.title()+"\n"+new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.ROOT)
                    .format(new Date(dir.getParentFile().lastModified()));
        }
    }
    static List<ArduinoLibrary> installed(WorkspaceFiles tree)throws IOException{
        List<ArduinoLibrary> result=new ArrayList<>();
        for(Map.Entry<String,Boolean> entry:ArduinoProjects.libraries(tree).entrySet()){
            File dir=new File(ArduinoProjects.directory(tree,entry.getValue()),entry.getKey());
            result.add(describe(dir,entry.getValue()));
        }
        return result;
    }
    private static ArduinoLibrary describe(File dir,boolean enabled)throws IOException{
        File props=new File(dir,"library.properties"),src=new File(dir,"src");
        if(Files.isSymbolicLink(src.toPath())||Files.isSymbolicLink(props.toPath()))throw new IOException("库中包含链接");
        List<String> headers=new ArrayList<>();
        File[] children=src.listFiles();
        if(children==null)throw new IOException("无法读取库 "+dir.getName());
        for(File item:children)if(item.isFile())headers.add("src/"+item.getName());
        byte[] metadata=null;
        if(props.isFile())try(InputStream input=new FileInputStream(props)){
            metadata=ArduinoZip.bytes(input,SketchSource.MAX_BYTES);
        }
        return new ArduinoLibrary(dir.getName(),enabled,metadata,headers);
    }
    List<Saved> list()throws IOException{
        File home=home();
        List<Saved> result=new ArrayList<>();
        if(!home.exists())return result;
        File[] versions=home.listFiles();
        if(versions==null)throw new IOException("无法读取本机库");
        for(File version:versions){
            if(!version.getName().startsWith("v-")||Files.isSymbolicLink(version.toPath()))continue;
            File[] children=version.listFiles();
            if(children==null)throw new IOException("无法读取本机库版本");
            for(File dir:children)if(!dir.getName().startsWith(".")&&dir.isDirectory()&&!Files.isSymbolicLink(dir.toPath()))
                result.add(new Saved(dir,describe(dir,true)));
        }
        result.sort((a,b)->Long.compare(b.dir.getParentFile().lastModified(),a.dir.getParentFile().lastModified()));
        return result;
    }
    static ArduinoLibrary match(List<ArduinoLibrary> installed,ArduinoLibrary request)throws IOException{
        ArduinoLibrary found=null;
        for(ArduinoLibrary existing:installed){
            if(!existing.name.equalsIgnoreCase(request.name)&&!existing.folder.equalsIgnoreCase(request.folder))continue;
            if(found!=null||!existing.name.equalsIgnoreCase(request.name))
                throw new IOException("库名或目录冲突，请先核对 "+existing.folder);
            found=existing;
        }
        return found;
    }
    private static File location(WorkspaceFiles tree,ArduinoLibrary info)throws IOException{
        SketchProject.validate("libraries/"+info.folder+"/src/header.h");
        if(info.folder.contains("/")||!Boolean.valueOf(info.enabled).equals(ArduinoProjects.libraries(tree).get(info.folder)))
            throw new IOException("库状态已变化，请重新打开");
        File dir=new File(ArduinoProjects.directory(tree,info.enabled),info.folder);
        if(!dir.isDirectory()||Files.isSymbolicLink(dir.toPath()))throw new IOException("库目录已变化");
        return dir;
    }
    private static void collect(ArduinoZip zip,File dir,String prefix,int depth)throws IOException{
        if(depth>24)throw new IOException("库目录过深");
        File[] children=dir.listFiles();
        if(children==null)throw new IOException("无法读取库目录");
        for(File child:children){
            String path=prefix+child.getName();
            if(Files.isSymbolicLink(child.toPath()))throw new IOException("库中包含链接");
            if(child.isDirectory())collect(zip,child,path+"/",depth+1);
            else{
                if(!((path.startsWith("src/")&&SketchProject.accepts(path))||(!path.contains("/")&&ArduinoZip.metadata(path))))
                    throw new IOException("库中有额外文件，请先备份并移出 "+path);
                try(InputStream input=new FileInputStream(child)){zip.add(path,ArduinoZip.bytes(input,SketchSource.MAX_BYTES));}
            }
        }
    }
    private static ArduinoZip read(File dir)throws IOException{
        ArduinoZip zip=new ArduinoZip(dir.getName(),true);
        collect(zip,dir,"",0);
        if(new ArduinoLibrary(zip).headers.isEmpty())throw new IOException("缺少公开头文件");
        return zip;
    }
    static ArduinoZip snapshot(WorkspaceFiles tree,ArduinoLibrary info)throws IOException{
        return read(location(tree,info));
    }
    static boolean same(ArduinoZip a,ArduinoZip b){
        if(!a.files.keySet().equals(b.files.keySet()))return false;
        for(String path:a.files.keySet())if(!Arrays.equals(a.files.get(path),b.files.get(path)))return false;
        return true;
    }
    private File slot(String name)throws IOException{
        File home=home();
        Files.createDirectories(home.toPath());
        return new File(Files.createTempDirectory(home.toPath(),"v-").toFile(),name);
    }
    enum SaveResult { SAVED, IDENTICAL, VARIANT }

    private SaveResult compareSaved(ArduinoZip zip,File exclude)throws IOException{
        ArduinoLibrary actual=new ArduinoLibrary(zip);
        SaveResult result=SaveResult.SAVED;
        for(Saved saved:list()){
            if(saved.dir.equals(exclude)||!actual.name.equalsIgnoreCase(saved.info.name)
                    ||!ArduinoDependencies.sameVersion(actual.version,saved.info.version))continue;
            if(same(zip,load(saved)))return SaveResult.IDENTICAL;
            result=SaveResult.VARIANT;
        }
        return result;
    }
    synchronized SaveResult save(WorkspaceFiles tree,ArduinoLibrary info)throws IOException{
        ArduinoZip zip=snapshot(tree,info);
        SaveResult result=compareSaved(zip,null);
        if(result==SaveResult.IDENTICAL)return result;
        File target=slot(info.folder);
        ArduinoProjects.publish(zip,target.getParentFile(),target);
        return result;
    }
    private File checked(Saved entry)throws IOException{
        File home=home();
        File dir=entry.dir;
        if(!home.equals(dir.getParentFile().getParentFile())||!home.getCanonicalFile().equals(dir.getCanonicalFile().getParentFile().getParentFile())
                ||Files.isSymbolicLink(dir.toPath())||Files.isSymbolicLink(dir.getParentFile().toPath())||!dir.isDirectory())
            throw new IOException("本机库已变化，请重新打开");
        return dir;
    }
    ArduinoZip load(Saved entry)throws IOException{return read(checked(entry));}
    synchronized void delete(Saved entry)throws IOException{
        File dir=checked(entry);
        WorkspaceFiles.removeMirror(dir);
        Files.delete(dir.getParentFile().toPath());
    }

    // Prepare and verify the new tree first. Move the original intact so even interrupted
    // replacements retain the user's edits in the shelf, outside the compiler's search path.
    synchronized void change(WorkspaceFiles tree,ArduinoLibrary info,ArduinoZip before,ArduinoZip replacement)throws IOException{
        File dir=location(tree,info);
        if(!same(before,read(dir)))throw new IOException("库文件已变化，请重新确认");
        if(replacement!=null){
            if(!replacement.library||!info.name.equalsIgnoreCase(new ArduinoLibrary(replacement).name))
                throw new IOException("替换库名称不一致");
            if(info.enabled)ArduinoProjects.validateAddition(tree,info.folder,replacement,true);
        }
        File backup=slot(info.folder);
        if(replacement==null){
            Files.move(dir.toPath(),backup.toPath());
            keepUniqueBackup(backup);
            return;
        }
        File staging=Files.createTempDirectory(home().toPath(),".update-").toFile();
        File next=new File(staging,info.folder);
        try{
            ArduinoProjects.publish(replacement,staging,next);
            Files.move(dir.toPath(),backup.toPath());
            try{Files.move(next.toPath(),dir.toPath());}
            catch(IOException failure){
                try{Files.move(backup.toPath(),dir.toPath());}
                catch(IOException restore){throw new IOException("更新未完成，原版本已保存在本机库",restore);}
                throw failure;
            }
        }finally{WorkspaceFiles.removeMirror(staging);}
        keepUniqueBackup(backup);
    }

    // Rollback is complete. Only the newly created backup can be redundant.
    private void keepUniqueBackup(File backup){
        try{
            ArduinoZip moved=read(backup);
            if(compareSaved(moved,backup)==SaveResult.IDENTICAL)delete(new Saved(backup,new ArduinoLibrary(moved)));
        }catch(IOException ignored){
            // A failed comparison must leave the recovery copy available.
        }
    }
}
