package com.example.pocketpythonide;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import org.json.JSONObject;
import static java.nio.charset.StandardCharsets.UTF_8;

/** A single operation owns its private staging directory, including the validated import preview. */
final class IdeBackup implements AutoCloseable {
    static final int MB=1024*1024, MAX_ZIP=272*MB;
    private static final int MAX_DATA=256*MB, MAX_FILES=8192;
    private static final String INDEX="PocketIDE-v1.sha256", SETTINGS="settings.json";
    private static final String DRAFT="scripts", PROJECT="arduino-projects",
            LIBRARY="arduino-library-versions", FIRMWARE="s3-firmware-v1";
    private static final List<String> ROOTS=Arrays.asList(DRAFT,PROJECT,LIBRARY,FIRMWARE);
    private static final Set<String> EXCLUDED=new HashSet<>(Arrays.asList(
            ".git",".gradle",".venv","venv","node_modules","__pycache__","build"));
    private final Context app;
    private final BackupSettings prefs;
    private final File temp,stage;
    final File archive;
    private final Map<File,File> additions=new LinkedHashMap<>();
    private final Map<String,String> conflicts=new LinkedHashMap<>();
    private final Map<String,String> preserved=new LinkedHashMap<>();
    Map<String,String> draftConflicts(){return new LinkedHashMap<>(conflicts);}
    String preservedDrafts(){return summary(new ArrayList<>(preserved.values()));}
    private JSONObject settings;
    private String report;
    private boolean ready;

    IdeBackup(Context context,SharedPreferences editor)throws IOException{
        app=context;
        prefs=new BackupSettings(app,editor);
        // Do not stage project trees in evictable cache. BackupActions serializes operations,
        // so directories left by a killed process are safe to reclaim on the next attempt.
        File work=new File(app.getNoBackupFilesDir(),"migration-staging");
        Files.createDirectories(work.toPath());
        for(File stale:children(work))if(stale.getName().startsWith("ide-migration-"))
            WorkspaceFiles.removeMirror(stale);
        temp=Files.createTempDirectory(work.toPath(),"ide-migration-").toFile();
        stage=new File(temp,"verified");
        archive=new File(temp,"backup.zip");
    }
    @Override public void close()throws IOException{
        ready=false;
        WorkspaceFiles.removeMirror(temp);
    }
    private File root(String name){
        return new File(name.equals(FIRMWARE)?app.getNoBackupFilesDir():app.getFilesDir(),name);
    }
    private static void require(boolean ok,String message)throws IOException{
        if(!ok)throw new IOException(message);
    }
    private static File[] children(File dir)throws IOException{
        require(!Files.isSymbolicLink(dir.toPath()),"目录包含链接");
        if(!dir.exists())return new File[0];
        File[] files=dir.listFiles();
        require(files!=null,"无法读取 "+dir.getName());
        Arrays.sort(files);
        return files;
    }
    private static boolean excluded(String name){
        return EXCLUDED.contains(name)||name.startsWith(".")&&!name.equals(ArduinoProjects.DISABLED)
                ||name.endsWith(".tmp")||name.endsWith(".pyc");
    }
    private static void path(String name)throws IOException{
        boolean folder=name.endsWith("/");
        String[] parts=(folder?name.substring(0,name.length()-1):name).split("/",-1);
        require(parts.length>=2&&parts.length<=32&&name.length()<=512&&ROOTS.contains(parts[0]),
                "备份文件路径不受支持");
        for(String part:parts){
            require(!part.isEmpty()&&!excluded(part)&&part.getBytes(UTF_8).length<=255
                    &&part.indexOf('\\')<0&&part.indexOf(':')<0
                    &&part.chars().noneMatch(Character::isISOControl),"备份含不安全的路径");
        }
        require(!parts[1].startsWith("."),"无效的条目名称");
        switch(parts[0]){
            case FIRMWARE: require(!folder&&parts.length==2,"非法单文件条目");break;
            case PROJECT: require(folder||parts.length>=3,"非法工程条目");break;
            case LIBRARY: require(!folder&&parts.length>=4&&parts[1].startsWith("v-"),"非法本机库条目");break;
        }
    }

    private static String hex(byte[] bytes){
        StringBuilder result=new StringBuilder();
        for(byte b:bytes)result.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
        return result.toString();
    }
    static String transfer(InputStream in,OutputStream out,long max)throws Exception{
        require(in!=null,"无法读取文档");
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        byte[] buffer=new byte[32768];
        for(int count;(count=in.read(buffer))!=-1;){
            max-=count;
            require(max>=0,"文件超出备份大小限制");
            digest.update(buffer,0,count);
            if(out!=null)out.write(buffer,0,count);
        }
        return hex(digest.digest());
    }
    static String hash(File file)throws Exception{
        try(InputStream in=new FileInputStream(file)){return transfer(in,null,MAX_ZIP);}
    }

    private static final class Inventory {
        final StringBuilder rows=new StringBuilder("Pocket Android IDE backup v1\n");
        final Set<String> names=new HashSet<>();
        long total;
        void check(String key,long size)throws IOException{
            if(!SETTINGS.equals(key))path(key);
            require(names.size()<MAX_FILES&&names.add(key),"文件过多或路径重复");
            require(size>=0&&size<=(SETTINGS.equals(key)?2:16)*MB&&(total+=size)<=MAX_DATA,
                    "备份上限为单文件 16 MiB、合计 256 MiB");
        }
        void record(String key,long size,String digest){
            rows.append(digest).append(' ').append(size).append(' ').append(key).append('\n');
        }
        void put(ZipOutputStream zip,String key,long size,InputStream in)throws Exception{
            check(key,size);
            zip.putNextEntry(new ZipEntry(key));
            record(key,size,transfer(in,zip,size));
            zip.closeEntry();
        }
        void visit(ZipOutputStream zip,File dir,String prefix,int depth)throws Exception{
            require(depth<32,"目录过深");
            File[] contents=children(dir);
            if(depth>0&&contents.length==0&&(prefix.startsWith(PROJECT+"/")||prefix.startsWith(DRAFT+"/")))
                put(zip,prefix,0,new ByteArrayInputStream(new byte[0]));
            for(File file:contents){
                String name=file.getName();
                if(excluded(name)||depth==0&&prefix.equals(LIBRARY+"/")&&!name.startsWith("v-"))continue;
                require(!Files.isSymbolicLink(file.toPath()),"不能备份符号链接");
                if(file.isDirectory()){
                    visit(zip,file,prefix+name+"/",depth+1);
                }else try(InputStream in=new FileInputStream(file)){
                    put(zip,prefix+name,file.length(),in);
                }
            }
        }
    }

    void create()throws Exception{
        Inventory index=new Inventory();
        try(ZipOutputStream zip=new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(archive)))){
            byte[] config=prefs.export().toString().getBytes(UTF_8);
            index.put(zip,SETTINGS,config.length,new ByteArrayInputStream(config));
            for(String name:ROOTS)index.visit(zip,root(name),name+"/",0);
            zip.putNextEntry(new ZipEntry(INDEX));
            zip.write(index.rows.toString().getBytes(UTF_8));
            zip.closeEntry();
        }
    }

    // Read the central directory first, enforce the same limits again while streaming,
    // and compare the complete ordered inventory, including preference bytes.
    String preview()throws Exception{
        require(archive.length()<=MAX_ZIP&&stage.mkdir(),"无法创建校验目录或压缩包过大");
        Inventory index=new Inventory();
        try(ZipFile zip=new ZipFile(archive)){
            require(zip.size()<=MAX_FILES+1,"备份文件过多");
            Enumeration<? extends ZipEntry> all=zip.entries();
            boolean verified=false;
            while(all.hasMoreElements()){
                ZipEntry entry=all.nextElement();
                String key=entry.getName();
                long size=entry.getSize();
                File target=new File(stage,key);
                byte[] expected=null;
                if(INDEX.equals(key)){
                    expected=index.rows.toString().getBytes(UTF_8);
                    require(!all.hasMoreElements()&&size==expected.length,"备份清单不完整");
                }else index.check(key,size);
                if(entry.isDirectory()){
                    require(size==0&&entry.getCrc()==0&&target.mkdirs(),"空文件夹无效");
                    try(InputStream in=zip.getInputStream(entry)){
                        index.record(key,0,transfer(in,null,0));
                    }
                    continue;
                }
                PrivateFile.checkSpace(PrivateFile.usable(stage),size);
                Files.createDirectories(target.getParentFile().toPath());
                CRC32 crc=new CRC32();
                try(InputStream in=new CheckedInputStream(zip.getInputStream(entry),crc);
                    OutputStream out=Files.newOutputStream(target.toPath(),StandardOpenOption.CREATE_NEW)){
                    index.record(key,size,transfer(in,out,size));
                }
                require(target.length()==size&&crc.getValue()==entry.getCrc(),"备份文件损坏");
                if(expected!=null)verified=Arrays.equals(expected,Files.readAllBytes(target.toPath()));
            }
            require(verified&&index.names.contains(SETTINGS),"备份类型或版本不支持，或 SHA-256 校验失败");
        }
        settings=new JSONObject(new String(Files.readAllBytes(new File(stage,SETTINGS).toPath()),UTF_8));
        prefs.validate(settings);
        plan();
        ready=true;
        return report;
    }

    private void plan()throws Exception{
        List<String> skipped=new ArrayList<>();
        List<String> renamed=new ArrayList<>();
        int[] counts=new int[ROOTS.size()];
        Set<String> firmwareNames=new HashSet<>(),digests=new HashSet<>();
        FirmwareArchive existing=new FirmwareArchive(app.getNoBackupFilesDir());
        for(FirmwareArchive.Entry entry:existing.entries()){
            firmwareNames.add(entry.name.toLowerCase(Locale.ROOT));
            digests.add(entry.sha);
        }
        FirmwareArchive incoming=new FirmwareArchive(stage);
        List<FirmwareArchive.Entry> images=incoming.entries();
        require(images.size()==children(new File(stage,FIRMWARE)).length&&images.size()<=FirmwareArchive.LIMIT,
                "固件名称或数量不正确");
        for(FirmwareArchive.Entry image:images){
            incoming.load(image);
            if(digests.contains(image.sha)||firmwareNames.contains(image.name.toLowerCase(Locale.ROOT))){
                skipped.add("固件 "+image.name);
                continue;
            }
            require(digests.size()<FirmwareArchive.LIMIT,"恢复后固件将超过 12 份，请先整理本机存档");
            digests.add(image.sha);
            firmwareNames.add(image.name.toLowerCase(Locale.ROOT));
            additions.put(new File(new File(stage,FIRMWARE),image.filename()),new File(root(FIRMWARE),image.filename()));
        }
        for(String name:ROOTS){
            File home=root(name);
            require(!Files.isSymbolicLink(home.toPath()),"本机目录异常");
            File[] files=children(new File(stage,name));
            counts[ROOTS.indexOf(name)]=files.length;
            if(FIRMWARE.equals(name))continue;
            for(File source:files){
                File destination=new File(home,source.getName());
                if(LIBRARY.equals(name)){
                    File[] libraries=children(source);
                    require(libraries.length==1,"本机库版本目录无效");
                    LibraryShelf.read(libraries[0]);
                }
                if(DRAFT.equals(name)&&source.isFile()&&Files.isRegularFile(destination.toPath(),LinkOption.NOFOLLOW_LINKS)){
                    String prior=hash(destination),incomingHash=hash(source);
                    if(!prior.equals(incomingHash)){
                    String filename=source.getName();
                    conflicts.put(filename,prior);
                    int dot=filename.lastIndexOf('.');
                    if(dot<0)dot=filename.length();
                    String next=filename.substring(0,Math.min(dot,54))+"_restored_"+incomingHash.substring(0,10)
                            +filename.substring(dot);
                    destination=new File(home,next);
                    if(!destination.exists())renamed.add(next);
                    }
                }
                if(Files.exists(destination.toPath(),LinkOption.NOFOLLOW_LINKS)||additions.containsValue(destination)){
                    skipped.add(source.getName());
                    continue;
                }
                additions.put(source,destination);
            }
        }
        report="草稿 "+counts[0]+" 份 · 工程 "+counts[1]+" 个\n本机库 "+counts[2]+" 份 · 固件 "+counts[3]+" 份"
                +"\n设置 "+settings.length()+" 项 · 常用命令 "+SerialCommands.decode(settings.optString("commands","[]")).size()+" 条"
                +"\n\n可新增 "+additions.size()+" 项，重名或重复跳过 "+skipped.size()+" 项"
                +summary(skipped)+(renamed.isEmpty()?"":"\n默认另存同名草稿"+summary(renamed))
                +(conflicts.isEmpty()?"":"\n内容不同的同名草稿 "+conflicts.size()+" 份，可选择替换");
    }
    private static String summary(List<String> names){
        return names.isEmpty()?"":"\n"+String.join("、",names.subList(0,Math.min(names.size(),6)))+(names.size()>6?"…":"");
    }

    // Each project/library is published as one directory. Never merge into an existing tree.
    int restore(boolean includeSettings)throws Exception{
        return restore(includeSettings,Collections.emptyMap());
    }

    int restore(boolean includeSettings,Map<String,String> selected)throws Exception{
        require(ready,"请先校验备份");
        ready=false;
        require(conflicts.entrySet().containsAll(selected.entrySet()),"所选草稿已变化，请重新预览");
        File drafts=root(DRAFT),incoming=new File(stage,DRAFT);
        JSONObject before=prefs.snapshot();
        List<Map.Entry<File,File>> moved=new ArrayList<>();
        boolean editing=false;
        try{
            for(Map.Entry<File,File> change:additions.entrySet()){
                File source=change.getKey();
                if(source.getParentFile().equals(incoming)&&selected.containsKey(source.getName()))continue;
                File target=change.getValue();
                Files.createDirectories(target.getParentFile().toPath());
                require(!Files.isSymbolicLink(target.getParentFile().toPath()),"本机目录已变化");
                Files.move(change.getKey().toPath(),target.toPath());
                moved.add(change);
            }
            for(Map.Entry<String,String> selection:selected.entrySet()){
                String name=selection.getKey();
                File target=new File(drafts,name);
                require(!Files.isSymbolicLink(drafts.toPath())&&Files.isRegularFile(target.toPath(),LinkOption.NOFOLLOW_LINKS)
                        &&hash(target).equals(selection.getValue()),"本机草稿已变化，请重新预览");
                int dot=name.lastIndexOf('.');
                if(dot<0)dot=name.length();
                String saved=name.substring(0,Math.min(dot,48))+"_before_"+UUID.randomUUID().toString().substring(0,10)
                        +name.substring(dot);
                File original=new File(drafts,saved);
                Files.copy(target.toPath(),original.toPath());
                require(hash(original).equals(selection.getValue()),"原稿副本校验失败");
                Files.move(new File(incoming,name).toPath(),target.toPath(),
                        StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                preserved.put(name,saved);
            }
            if(includeSettings){
                editing=true;
                prefs.write(settings,settings);
            }
            return moved.size();
        }catch(Exception failure){
            if(editing)try{prefs.write(settings,before);}catch(Exception undo){failure.addSuppressed(undo);}
            for(Map.Entry<String,String> saved:preserved.entrySet())try{
                Files.move(new File(drafts,saved.getValue()).toPath(),new File(drafts,saved.getKey()).toPath(),
                        StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }catch(Exception undo){failure.addSuppressed(undo);}
            Collections.reverse(moved);
            for(Map.Entry<File,File> change:moved)try{
                Files.move(change.getValue().toPath(),change.getKey().toPath());
            }catch(Exception undo){failure.addSuppressed(undo);}
            if(failure.getSuppressed().length>0)throw new IOException("部分新增内容未能回滚，请核对本机数据",failure);
            throw failure;
        }
    }
}
