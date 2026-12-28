package com.example.pocketpythonide;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.util.JsonReader;
import android.util.JsonToken;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;
import javax.net.ssl.HttpsURLConnection;

/** A manually refreshed, searchable local cache. No sketch contents or search terms leave the phone. */
final class ArduinoCatalog {
    static final String INDEX="https://downloads.arduino.cc/libraries/library_index.json.gz";
    private static final int MAX_INDEX=24*1024*1024;
    private final File db;
    ArduinoCatalog(Context context){this(new File(context.getCacheDir(),"arduino-index-v1.db"));}
    ArduinoCatalog(File db){this.db=db;}
    long updated(){return db.lastModified();}

    static final class Release {
        final String name,version,summary,url,hash;
        final int size;
        Release(Cursor c){
            name=c.getString(0);version=c.getString(1);summary=c.getString(2);
            url=c.getString(3);hash=c.getString(4);size=c.getInt(5);
        }
        void verify(byte[] data)throws IOException{
            if(data.length!=size)throw new IOException("库文件长度与索引不一致");
            byte[] digest;
            try{digest=MessageDigest.getInstance("SHA-256").digest(data);}
            catch(java.security.NoSuchAlgorithmException e){throw new IOException(e);}
            StringBuilder text=new StringBuilder();
            for(byte b:digest)text.append(Integer.toHexString(256+(b&255)).substring(1));
            if(!hash.equalsIgnoreCase(text.toString()))throw new IOException("库文件 SHA-256 与索引不一致");
        }
    }
    static boolean allowed(String url){
        return url.matches("https://downloads\\.arduino\\.cc/libraries/[a-zA-Z0-9._~+%/-]+\\.zip")
                &&!url.contains("..")&&!url.contains("%");
    }
    static void running()throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("已取消");
    }
    private static byte[] fetch(String url,int limit)throws IOException{
        if(!INDEX.equals(url)&&!allowed(url))throw new IOException("只允许访问 Arduino 官方库地址");
        HttpsURLConnection connection=(HttpsURLConnection)new URL(url).openConnection();
        connection.setConnectTimeout(12000);connection.setReadTimeout(20000);connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept-Encoding","identity");
        try{
            int status=connection.getResponseCode();
            if(status!=200)throw new IOException("Arduino 下载失败 · HTTP "+status);
            if(connection.getContentLengthLong()>limit)throw new IOException("文件超出大小限制");
            try(InputStream in=connection.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buffer=new byte[32768];
                for(int n;(n=in.read(buffer))!=-1;){
                    running();
                    if(out.size()+n>limit)throw new IOException("文件超出大小限制");
                    out.write(buffer,0,n);
                }
                return out.toByteArray();
            }
        }finally{connection.disconnect();}
    }
    byte[] download(Release release)throws IOException{
        byte[] data=fetch(release.url,Math.min(release.size,ArduinoZip.MAX_ZIP));
        release.verify(data);return data;
    }
    int refresh()throws IOException{return build(fetch(INDEX,MAX_INDEX));}

    private static class Bounded extends FilterInputStream {
        private long remaining=160L*1024*1024;
        Bounded(InputStream in){super(in);}
        @Override public int read(byte[] data,int start,int size)throws IOException{
            running();
            int n=super.read(data,start,size);
            if(n>0&&(remaining-=n)<0)throw new IOException("解压后库索引过大");
            return n;
        }
        @Override public int read()throws IOException{
            int b=super.read();
            if(b>=0&&--remaining<0)throw new IOException("解压后库索引过大");
            return b;
        }
    }
    // Parse into a separate database, leaving the previous cache usable on cancellation and errors.
    int build(byte[] data)throws IOException{
        if(data.length>MAX_INDEX)throw new IOException("压缩索引过大");
        File tmp=File.createTempFile("catalog-",".db",db.getParentFile());
        try{
            int total=0,accepted=0;
            try(InputStream in=new Bounded(new GZIPInputStream(new ByteArrayInputStream(data),32768));
                JsonReader r=new JsonReader(new InputStreamReader(in,StandardCharsets.UTF_8));
                SQLiteDatabase sql=SQLiteDatabase.openOrCreateDatabase(tmp,null)){
                sql.execSQL("CREATE TABLE releases(name TEXT COLLATE NOCASE,version TEXT,summary TEXT,url TEXT,hash TEXT,size INTEGER)");
                sql.beginTransaction();
                try(SQLiteStatement insert=sql.compileStatement("INSERT INTO releases VALUES(?,?,?,?,?,?)")){
                    r.beginObject();
                    while(r.hasNext()){
                        if(!r.nextName().equals("libraries")){r.skipValue();continue;}
                        r.beginArray();
                        while(r.hasNext()){
                            if(++total>180000)throw new IOException("索引条目过多");
                            if(parseRelease(r,insert))accepted++;
                        }
                        r.endArray();
                    }
                    r.endObject();
                    if(r.peek()!=JsonToken.END_DOCUMENT||accepted==0)throw new IOException("索引中没有有效的 ESP32 库");
                    sql.execSQL("CREATE INDEX by_name ON releases(name)");
                    sql.setTransactionSuccessful();
                }finally{sql.endTransaction();}
            }
            running();
            Files.move(tmp.toPath(),db.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return accepted;
        }finally{SQLiteDatabase.deleteDatabase(tmp);}
    }
    private static boolean parseRelease(JsonReader r,SQLiteStatement insert)throws IOException{
        String name="",version="",url="",hash="",summary="";
        long size=0;
        boolean supported=false;
        r.beginObject();
        while(r.hasNext()){
            String field=r.nextName();
            if(r.peek()==JsonToken.NULL){r.skipValue();continue;}
            switch(field){
                case "name":name=r.nextString();break;
                case "version":version=r.nextString();break;
                case "sentence":summary=r.nextString();break;
                case "url":url=r.nextString();break;
                case "size":size=r.nextLong();break;
                case "checksum":hash=r.nextString();break;
                case "architectures":
                    r.beginArray();
                    while(r.hasNext()){
                        String arch=r.nextString();
                        if("*".equals(arch)||"esp32".equalsIgnoreCase(arch))supported=true;
                    }
                    r.endArray();break;
                default:r.skipValue();
            }
        }
        r.endObject();
        if(!supported||name.trim().isEmpty()||name.length()>150||version.isEmpty()||version.length()>80
                ||url.length()>600||size<=0||size>ArduinoZip.MAX_ZIP||!allowed(url)
                ||!hash.matches("SHA-256:[a-fA-F0-9]{64}"))return false;
        insert.bindString(1,name);insert.bindString(2,version);
        insert.bindString(3,summary.substring(0,Math.min(summary.length(),400)));
        insert.bindString(4,url);insert.bindString(5,hash.substring(8));insert.bindLong(6,size);
        insert.executeInsert();
        return true;
    }
    private SQLiteDatabase open()throws IOException{
        if(!db.isFile())throw new IOException("请先刷新 Arduino 库索引");
        return SQLiteDatabase.openDatabase(db.getPath(),null,SQLiteDatabase.OPEN_READONLY);
    }
    List<String> search(String query)throws IOException{
        List<String> rows=new ArrayList<>();
        try(SQLiteDatabase sql=open();Cursor c=sql.rawQuery(
                "SELECT DISTINCT name FROM releases WHERE instr(lower(name),lower(?))>0 "+
                "ORDER BY (name=?) DESC, length(name),name LIMIT 80",new String[]{query,query})){
            while(c.moveToNext())rows.add(c.getString(0));
        }
        return rows;
    }
    List<Release> versions(String name)throws IOException{
        List<Release> rows=new ArrayList<>();
        try(SQLiteDatabase sql=open();Cursor c=sql.rawQuery("SELECT * FROM releases WHERE name=? ORDER BY rowid DESC",new String[]{name})){
            while(c.moveToNext())rows.add(new Release(c));
        }
        rows.sort((a,b)->compareVersions(b.version,a.version));
        return rows;
    }
    List<Release> compatible(ArduinoDependencies.Need need)throws IOException{
        List<Release> matching=versions(need.name);
        matching.removeIf(release->!need.accepts(release.version));
        return matching;
    }
    private static int compareVersions(String a,String b){
        String[] x=a.split("[-+]",2)[0].split("\\."),y=b.split("[-+]",2)[0].split("\\.");
        for(int i=0;i<Math.max(x.length,y.length);i++){
            String p=i<x.length?x[i]:"0",q=i<y.length?y[i]:"0";
            int d=p.length()==q.length()?p.compareTo(q):Integer.compare(p.length(),q.length());
            if(d!=0)return d;
        }
        if(a.contains("-")!=b.contains("-"))return a.contains("-")?-1:1;
        return a.compareTo(b);
    }
}
