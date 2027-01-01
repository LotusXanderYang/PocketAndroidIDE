package com.example.pocketpythonide;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.net.Uri;
import android.widget.Toast;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** SAF only. No persisted permissions, automatic imports, pack activation or execution. */
final class BackupActions {
    private static final int EXPORT=681, IMPORT=682;
    private static final AtomicBoolean BUSY=new AtomicBoolean();
    private final IdeActivity host;
    private AlertDialog dialog;

    BackupActions(IdeActivity host){this.host=host;}
    void show(){
        WorkbenchSheet sheet=host.sheet("备份与迁移");
        sheet.note("包含本机草稿、IDE 工程副本、本机库、固件存档、编辑与串口设置和常用命令。请先保存修改。外部目录、字体与背景文件、临时输出、缓存、授权和语言包需单独处理。");
        sheet.action("导出备份 ZIP","明文文件可能含 Wi-Fi 密码或命令，请保存到安全位置",true,()->pick(EXPORT));
        sheet.action("校验或恢复备份","先校验并预览，再决定是否恢复。仅使用本人可信的备份",true,()->pick(IMPORT));
        sheet.show();
    }
    private boolean idle(){
        if(host.migrationIdle()&&!BUSY.get())return true;
        Toast.makeText(host,"请先结束当前任务",Toast.LENGTH_LONG).show();
        return false;
    }
    private void pick(int request){
        if(!idle()||!host.saveBeforeSwitch())return;
        Intent intent=new Intent(request==EXPORT?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(request==EXPORT?"application/zip":"*/*");
        if(request==EXPORT)intent.putExtra(Intent.EXTRA_TITLE,"PocketIDE-"+System.currentTimeMillis()+".zip");
        try{host.startActivityForResult(intent,request);}
        catch(ActivityNotFoundException failure){message("无法选择文件","请启用系统文件选择器");}
    }
    boolean result(int request,int result,Intent data){
        if(request!=EXPORT&&request!=IMPORT)return false;
        if(result==Activity.RESULT_OK&&data!=null&&data.getData()!=null&&idle()){
            Uri uri=data.getData();
            if(!"content".equals(uri.getScheme()))message("无法使用此文件","请通过系统文件选择器选择文档");
            else run(uri,request==EXPORT,null,false,Collections.emptyMap());
        }
        return true;
    }
    void close(){if(dialog!=null)dialog.dismiss();}
    private void message(String title,String text){
        dialog=new AlertDialog.Builder(host).setTitle(title).setMessage(text).setPositiveButton("知道了",null).show();
    }
    private void run(Uri uri,boolean export,String approved,boolean includeSettings,Map<String,String> selected){
        if(!idle()||!BUSY.compareAndSet(false,true))return;
        dialog=new AlertDialog.Builder(host).setTitle(export?"正在导出并回读校验":approved==null?"正在校验备份":"正在恢复数据")
                .setMessage("请保持应用在前台").setCancelable(false).show();
        new Thread(()->{
            Runnable done;
            try(IdeBackup backup=new IdeBackup(host.getApplicationContext(),host.getPreferences(0))){
                ContentResolver resolver=host.getContentResolver();
                if(export)backup.create();
                else try(InputStream in=resolver.openInputStream(uri);OutputStream out=new FileOutputStream(backup.archive)){
                    IdeBackup.transfer(in,out,IdeBackup.MAX_ZIP);
                }
                String summary=backup.preview(),sha=IdeBackup.hash(backup.archive);
                if(export){
                    try(InputStream old=resolver.openInputStream(uri)){
                        if(old==null||old.read()!=-1)throw new IOException("请新建空白文件，不能覆盖已有备份");
                    }
                    try(OutputStream out=resolver.openOutputStream(uri,"wt");InputStream in=new FileInputStream(backup.archive)){
                        if(out==null)throw new IOException("无法写入所选位置");
                        IdeBackup.transfer(in,out,IdeBackup.MAX_ZIP);
                    }
                    try(InputStream verify=resolver.openInputStream(uri)){
                        if(!sha.equals(IdeBackup.transfer(verify,null,IdeBackup.MAX_ZIP)))throw new IOException("回读不一致，请换位置重新导出");
                    }
                    done=()->message("备份已导出并校验",summary.split("\n\n")[0]+"\n\nSHA-256\n"+sha+"\n\n换签前请另存一份并重新校验。");
                }else if(approved==null){
                    Map<String,String> conflicts=backup.draftConflicts();
                    done=()->confirm(uri,sha,summary,conflicts);
                }else{
                    if(!approved.equals(sha+"\n"+summary))throw new IOException("文件或本机数据已变化，请重新预览");
                    int count=backup.restore(includeSettings,selected);
                    String old=backup.preservedDrafts();
                    done=()->{
                        host.reloadRestoredDraft(selected.keySet());
                        dialog=new AlertDialog.Builder(host).setTitle("恢复完成")
                            .setMessage("新增 "+count+" 项，替换草稿 "+selected.size()+" 份。"
                                    +(old.isEmpty()?"":"\n已保留原稿"+old+"\n")
                                    +(includeSettings?"已应用备份中的设置和命令。":"保留本机设置和命令。")
                                    +"\n如已换签，请重新验证语言包并打开工程副本。")
                            .setCancelable(false).setPositiveButton("刷新工作区",(d,w)->host.recreate()).show();
                    };
                }
            }catch(Exception failure){
                done=()->message(export?"导出未完成，请勿使用该文件":"迁移未完成",
                        failure.getMessage()==null?"请检查备份格式、存储空间和文档权限":failure.getMessage());
            }
            Runnable action=done;
            host.runOnUiThread(()->{
                BUSY.set(false);
                if(host.isFinishing()||host.isDestroyed())return;
                close();
                action.run();
            });
        },"ide-backup").start();
    }
    private void confirm(Uri uri,String sha,String summary,Map<String,String> conflicts){
        String approved=sha+"\n"+summary;
        dialog=new AlertDialog.Builder(host).setTitle("备份校验通过 · 尚未写入")
                .setMessage(summary+"\n\nSHA-256\n"+sha+"\n\n同名工程跳过。「全部恢复」会替换备份中包含的设置和常用命令。"
                        +(conflicts.isEmpty()?"":"\n两种方式均可在下一步选择要替换的草稿。"))
                .setPositiveButton("全部恢复",(d,w)->chooseDrafts(uri,approved,true,conflicts))
                .setNeutralButton("仅恢复文件",(d,w)->chooseDrafts(uri,approved,false,conflicts))
                .setNegativeButton("取消",null).show();
    }
    private void chooseDrafts(Uri uri,String approved,boolean settings,Map<String,String> conflicts){
        if(conflicts.isEmpty()){run(uri,false,approved,settings,Collections.emptyMap());return;}
        String[] names=conflicts.keySet().toArray(new String[0]);
        Map<String,String> selected=new LinkedHashMap<>();
        dialog=new AlertDialog.Builder(host).setTitle("勾选用备份替换的草稿")
                .setMultiChoiceItems(names,new boolean[names.length],(d,i,on)->{
                    if(on)selected.put(names[i],conflicts.get(names[i]));
                    else selected.remove(names[i]);
                })
                .setPositiveButton("确认恢复",(d,w)->run(uri,false,approved,settings,selected))
                .setNegativeButton("取消",null)
                .setNeutralButton("替换说明",null).show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->
                new AlertDialog.Builder(host).setMessage("勾选后备份内容使用原名，旧稿另存为 _before_ 副本。"
                        +"未勾选则保留本机内容，备份另存为 _restored_ 副本。")
                        .setPositiveButton("知道了",null).show());
    }
}
