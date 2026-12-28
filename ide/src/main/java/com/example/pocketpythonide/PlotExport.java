package com.example.pocketpythonide;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.Toast;
import java.io.*;
import java.util.Arrays;
import java.util.concurrent.Callable;

/** One export at a time. Use a separate writer because the device worker owns the monitor. */
final class PlotExport {
    private static final int CREATE=646;
    private final Activity host;
    private boolean busy;
    private Callable<byte[]> pending;
    PlotExport(Activity host){this.host=host;}

    void save(String extension,Callable<byte[]> data){
        save("PocketPlot",extension,extension.equals("png")?"image/png":"text/csv",data);
    }
    void saveLog(boolean raw,Callable<byte[]> data){
        save("PocketSerial",raw?"bin":"txt",raw?"application/octet-stream":"text/plain",data);
    }
    private void save(String prefix,String extension,String mime,Callable<byte[]> data){
        if(busy){notifyUser("正在导出，请稍候");return;}
        busy=true;
        String name=prefix+"-"+System.currentTimeMillis()+"."+extension;
        if(Build.VERSION.SDK_INT>=29){
            write(()->{
                download(host.getContentResolver(),name,mime,data.call());
                return "已导出至 Download/PocketIDE/"+name;
            });
        }else{
            pending=data;
            Intent create=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(mime).putExtra(Intent.EXTRA_TITLE,name);
            try{host.startActivityForResult(create,CREATE);}
            catch(ActivityNotFoundException|SecurityException e){
                busy=false;pending=null;notifyUser("无法打开保存位置选择器");
            }
        }
    }
    boolean result(int request,int result,Intent intent){
        if(request!=CREATE)return false;
        Callable<byte[]> data=pending;pending=null;
        if(data==null){notifyUser("导出已失效，请重新选择");return true;}
        Uri uri=intent==null?null:intent.getData();
        if(result!=Activity.RESULT_OK||uri==null){busy=false;return true;}
        write(()->{
            if(!"content".equals(uri.getScheme()))throw new IOException("请选择新的文档");
            ArduinoProjectActions.writeVerified(host.getContentResolver(),uri,data.call());
            return "文件已导出";
        });
        return true;
    }
    private void notifyUser(String message){
        Toast.makeText(host.getApplicationContext(),message,Toast.LENGTH_LONG).show();
    }
    private void write(Callable<String> job){
        new Thread(()->{
            String message;
            try{message=job.call();}
            catch(Exception e){message="导出失败 · "+e.getMessage();}
            String result=message;
            host.runOnUiThread(()->{busy=false;notifyUser(result);});
        },"serial-plot-export").start();
    }

    private static void download(ContentResolver resolver,String name,String mime,byte[] data)throws IOException{
        if(Build.VERSION.SDK_INT<29)throw new IOException("请使用系统文件选择器");
        ContentValues values=new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME,name);
        values.put(MediaStore.MediaColumns.MIME_TYPE,mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/PocketIDE");
        values.put(MediaStore.MediaColumns.IS_PENDING,1);
        Uri uri=resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
        if(uri==null)throw new IOException("不能创建下载文件");
        boolean published=false;
        try{
            try(OutputStream out=resolver.openOutputStream(uri,"w")){
                if(out==null)throw new IOException("无法写入下载文件");
                out.write(data);
            }
            try(InputStream in=resolver.openInputStream(uri)){
                if(in==null||!Arrays.equals(data,ArduinoZip.bytes(in,data.length)))throw new IOException("导出校验失败");
            }
            values.clear();values.put(MediaStore.MediaColumns.IS_PENDING,0);
            if(resolver.update(uri,values,null,null)!=1)throw new IOException("无法完成导出");
            published=true;
        }finally{
            if(!published)resolver.delete(uri,null,null);
        }
    }
}
