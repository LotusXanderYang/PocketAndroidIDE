package com.example.pocketpythonide;

import android.app.Instrumentation;
import android.content.*;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;
import org.pocketide.esp32.MergedFirmware;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Only run on disposable AVDs. The ZIP crosses installations via a shell-owned test file. */
final class MigrationSmoke {
    private final Instrumentation runner;
    private final Context app;
    private SharedPreferences editor;
    private int checks;
    private static final String PROJECT="M27Rainbow";
    private static final String COMMANDS="[{\"name\":\"probe\",\"body\":\"hello27\",\"hex\":false,\"ending\":\"LF\"}]";

    MigrationSmoke(Instrumentation runner){
        this.runner=runner;
        app=runner.getTargetContext();
    }
    private void check(boolean ok,String name){
        if(!ok)throw new AssertionError(name);
        checks++;
    }
    private InputStream shellFile(String basename){
        return new ParcelFileDescriptor.AutoCloseInputStream(runner.getUiAutomation()
                .executeShellCommand("cat /data/local/tmp/"+basename));
    }
    private static void write(File file,String data)throws Exception{
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(),data.getBytes(UTF_8));
    }
    private static String read(File file)throws Exception{return new String(Files.readAllBytes(file.toPath()),UTF_8);}
    private void seed()throws Exception{
        File scripts=new File(app.getFilesDir(),"scripts");
        check(read(new File(scripts,"M26probe.cpp")).trim().equals("M26-Ultraviolet"),"M26 upgrade");
        write(new File(scripts,".save-xyz.tmp"),"TEMP");
        write(new File(scripts,"__pycache__/cache"),"CACHE");
        write(new File(scripts,"main.py"),"print('migrated')\n");
        write(new File(scripts,"data/result.csv"),"time,voltage\n");
        if(!new File(WorkspaceFiles.copies(app),PROJECT).exists()){
            WorkspaceFiles tree=ArduinoProjects.create(app,PROJECT,ArduinoProjects.Template.INO);
            ArduinoZip lib=new ArduinoZip("M27Colors",true);
            lib.add("src/M27Colors.h","#pragma once\n".getBytes(UTF_8));
            lib.add("library.properties","name=M27Colors\nversion=2.0.0\n".getBytes(UTF_8));
            ArduinoProjects.install(tree,lib);
            new LibraryShelf(app).save(tree,LibraryShelf.installed(tree).get(0));
            ArduinoProjects.toggle(tree,lib.name,false);
        }
        Files.createDirectories(new File(WorkspaceFiles.copies(app),PROJECT+"/include/empty").toPath());
        FirmwareArchive archive=new FirmwareArchive(app.getNoBackupFilesDir());
        try(InputStream in=shellFile("m27-reference.bin")){
            MergedFirmware image=MergedFirmware.readPocketS3(in);
            if(archive.entries().stream().noneMatch(e->e.sha.equals(image.sha256)))archive.save("M27",image);
        }
        editor.edit().putString("ide_theme","light").putInt("editor_font_size_sp",19)
                .putString("ide_wallpaper_uri","content://test/should-not-transfer").commit();
        app.getSharedPreferences("arduino_serial",0).edit().putBoolean("timestamp",true).putInt("baud",230400).commit();
        app.getSharedPreferences("arduino_commands",0).edit().putString("commands",COMMANDS).commit();
        try(IdeBackup backup=new IdeBackup(app,editor)){
            backup.create();
            try(ZipFile zip=new ZipFile(backup.archive)){
                check(zip.getEntry("scripts/.save-xyz.tmp")==null&&zip.getEntry("scripts/__pycache__/cache")==null,"no temporary files");
                try(InputStream in=zip.getInputStream(zip.getEntry("settings.json"))){
                    ByteArrayOutputStream out=new ByteArrayOutputStream();
                    IdeBackup.transfer(in,out,2*IdeBackup.MB);
                    String json=out.toString("UTF-8");
                    check(!json.contains("content://")&&!json.contains("packId")&&!json.contains("workspace"),"no trust or URIs");
                }
            }
            String report=backup.preview();
            check(report.contains("可新增 0 项"),"same-install preview "+report);
            Files.copy(backup.archive.toPath(),new File(app.getCacheDir(),"migration.zip").toPath(),StandardCopyOption.REPLACE_EXISTING);
        }
    }
    private void verify()throws Exception{
        File scripts=new File(app.getFilesDir(),"scripts");
        check(read(new File(scripts,"M26probe.cpp")).trim().equals("M26-Ultraviolet"),"M26 draft");
        check(read(new File(scripts,"main.py")).contains("Pocket Android IDE"),"existing sample untouched");
        File[] renamed=scripts.listFiles((d,n)->n.startsWith("main_restored_"));
        check(renamed!=null&&renamed.length==1&&read(renamed[0]).contains("migrated"),"conflicting draft");
        check(read(new File(scripts,"data/result.csv")).startsWith("time,"),"script data");
        WorkspaceFiles tree=new WorkspaceFiles(app,new File(WorkspaceFiles.copies(app),PROJECT));
        check((PROJECT+".ino").equals(ArduinoProjects.entry(tree))&&tree.find("Effects.ino")!=null,"multi-tab project");
        check(ArduinoProjects.readOptions(tree)!=null,"build options");
        check(new File(WorkspaceFiles.copies(app),PROJECT+"/include/empty").isDirectory(),"empty project folder");
        check(Boolean.FALSE.equals(ArduinoProjects.libraries(tree).get("M27Colors")),"disabled library");
        LibraryShelf shelf=new LibraryShelf(app);
        boolean found=false;
        for(LibraryShelf.Saved saved:shelf.list())if(saved.info.name.equals("M27Colors")){
            found=shelf.load(saved).files.containsKey("src/M27Colors.h")&&saved.info.version.equals("2.0.0");
        }
        check(found,"local library snapshot");
        FirmwareArchive archive=new FirmwareArchive(app.getNoBackupFilesDir());
        check(!archive.entries().isEmpty(),"firmware");
        for(FirmwareArchive.Entry entry:archive.entries())check(archive.load(entry).sha256.equals(entry.sha),"firmware checksum");
        check(editor.getInt("editor_font_size_sp",0)==19&&"light".equals(editor.getString("ide_theme","")),"editor");
        check(new SerialSettings(app).read().baud==230400&&new SerialSettings(app).read().timestamp,"monitor");
        check(COMMANDS.equals(app.getSharedPreferences("arduino_commands",0).getString("commands","")),"commands");
        check(!editor.contains("ide_wallpaper_uri")&&!app.getSharedPreferences("language_packs",0).contains("packId"),"no permissions");
    }
    private void restore()throws Exception{
        File project=new File(WorkspaceFiles.copies(app),PROJECT);
        for(int i=0;i<2;i++)try(IdeBackup backup=new IdeBackup(app,editor)){
            try(InputStream in=shellFile("m27-migration.zip")){Files.copy(in,backup.archive.toPath());}
            String report=backup.preview();
            if(i==0){
                check(!project.exists()&&report.contains("另存同名草稿"),"preview has no side effects");
                check(backup.restore(true)>0,"restore files");
            }else check(backup.restore(false)==0,"idempotent reimport");
        }
        verify();
    }
    private void reject(String key,String value)throws Exception{
        try(IdeBackup backup=new IdeBackup(app,editor)){
            try(ZipOutputStream zip=new ZipOutputStream(new FileOutputStream(backup.archive))){
                zip.putNextEntry(new ZipEntry(key));zip.write(value.getBytes(UTF_8));zip.closeEntry();
                zip.putNextEntry(new ZipEntry("PocketIDE-v1.sha256"));zip.write(new byte[80]);zip.closeEntry();
            }
            try{backup.preview();throw new AssertionError("accepted bad archive "+key);}
            catch(IOException expected){checks++;}
            try{backup.restore(true);throw new AssertionError("restored without validation");}
            catch(IOException expected){checks++;}
        }
    }
    private void negative()throws Exception{
        reject("scripts/../../escape.py","bad");
        reject("scripts/..\\escape.py","bad");
        reject("/absolute","bad");
        reject("language_packs/trust","bad");
        reject("settings.json","{}");
        for(String invalid:new String[]{"{\"workspace\":\"file://\"}","{\"baud\":12}","{\"commands\":\"[{}]\"}","{\"editor_font_size_sp\":100000}"}){
            try{new BackupSettings(app,editor).validate(new JSONObject(invalid));throw new AssertionError("accepted "+invalid);}
            catch(Exception expected){checks++;}
        }
        try{IdeBackup.transfer(new ByteArrayInputStream(new byte[1000]),null,999);throw new AssertionError("limit");}
        catch(IOException expected){checks++;}
        File sandbox=Files.createTempDirectory(app.getCacheDir().toPath(),"rollback-test").toFile();
        Context isolated=new ContextWrapper(app){
            @Override public File getFilesDir(){return sandbox;}
            @Override public File getNoBackupFilesDir(){return sandbox;}
        };
        try(IdeBackup backup=new IdeBackup(isolated,editor)){
            File one=new File(sandbox,"scripts/first.cpp"),two=new File(sandbox,"scripts/second.cpp");
            write(one,"first");write(two,"second");
            backup.create();
            Files.delete(one.toPath());Files.delete(two.toPath());
            backup.preview();
            write(two,"newer");
            try{backup.restore(true);throw new AssertionError("expected target conflict");}
            catch(IOException expected){check(!one.exists()&&read(two).equals("newer"),"rollback after move");}
        }
        try(IdeBackup backup=new IdeBackup(isolated,editor)){
            File two=new File(sandbox,"scripts/second.cpp");
            SharedPreferences local=app.getSharedPreferences("migration-scratch",0);
            local.edit().putInt("editor_font_size_sp",13).commit();
            try(IdeBackup source=new IdeBackup(app,local)){
                source.create();
                Files.copy(source.archive.toPath(),backup.archive.toPath());
            }
            backup.preview();
            check(backup.restore(false)>0&&editor.getInt("editor_font_size_sp",0)==19,"file-only import");
            check(read(two).equals("newer"),"file-only keeps existing files");
            local.edit().clear().commit();
        }finally{WorkspaceFiles.removeMirror(sandbox);}
    }
    private void drafts(IdeActivity activity)throws Exception{
        File dir=new File(app.getFilesDir(),"scripts");
        File main=new File(dir,"main.py"),other=new File(dir,"main.cpp");
        String original=read(main);
        check("main.py".equals(activity.currentFilename()),"active draft");
        File archive=new File(app.getCacheDir(),"draft-check.zip");
        try(IdeBackup b=new IdeBackup(app,editor)){
            write(main,"print('from backup')");
            write(other,"// from backup");
            b.create();
            Files.copy(b.archive.toPath(),archive.toPath(),StandardCopyOption.REPLACE_EXISTING);
            write(main,original);write(other,"// local");
        }
        for(int step=0;step<4;step++)try(IdeBackup b=new IdeBackup(app,editor)){
            Files.copy(archive.toPath(),b.archive.toPath());
            b.preview();
            java.util.Map<String,String> selected=b.draftConflicts();
            if(step==0){
                check(selected.size()==2,"both conflicts detected");
                check(b.restore(false)==2&&read(main).equals(original),"default keeps originals");
            }else if(step==1){
                write(main,"newer edit");
                try{b.restore(false,selected);throw new AssertionError("changed after preview");}
                catch(IOException expected){check(read(other).equals("// local")&&read(main).equals("newer edit"),"undo prior replacement");}
                write(main,original);
            }else if(step==2){
                check(selected.size()==2,"conflicts remain after alternate copy exists");
                selected.remove("main.cpp");
                b.restore(false,selected);
                runner.runOnMainSync(()->{
                    activity.reloadRestoredDraft(selected.keySet());
                    check(activity.currentSource().equals("print('from backup')"),"editor reloaded");
                    check(activity.saveBeforeSwitch(),"save after reload");
                });
                check(read(main).equals("print('from backup')")&&read(other).equals("// local"),"selective replacement persisted");
                File[] copies=dir.listFiles((d,n)->n.startsWith("main_before_")&&n.endsWith(".py"));
                check(copies.length==1&&read(copies[0]).equals(original),"original recoverable");
            }else{
                check(selected.size()==1&&selected.containsKey("main.cpp"),"identical no longer offered");
                b.restore(true,selected);
                check(read(other).equals("// from backup"),"settings mode replaces cpp");
            }
        }
    }
    int run(String mode)throws Exception{
        IdeActivity activity=(IdeActivity)runner.startActivitySync(new Intent(Intent.ACTION_MAIN)
                .setClassName(app,"com.example.pocketpythonide.IdeActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        runner.waitForIdleSync();
        editor=activity.getPreferences(0);
        try{
            switch(mode){
                case "drafts": drafts(activity);break;
                case "seed": seed();negative();break;
                case "restore": restore();break;
                case "verify": verify();break;
                default: throw new IllegalArgumentException(mode);
            }
        }finally{runner.runOnMainSync(activity::finish);}
        return checks;
    }
}
