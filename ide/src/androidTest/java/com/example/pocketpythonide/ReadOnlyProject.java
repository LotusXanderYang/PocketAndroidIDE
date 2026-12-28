package com.example.pocketpythonide;

import android.content.*;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/** Test-only SAF tree with a nested header and a provider that refuses writes. */
final class ReadOnlyProject extends ContentProvider {
    final Map<String,String> tree = new LinkedHashMap<>();
    int attempts;
    File archive;
    private final File dir;

    ReadOnlyProject(File dir){
        this.dir=dir;
        tree.put("root",null);
        tree.put("root/main.cpp","#include \"lights.h\"\nvoid setup() {}\nvoid loop() {}\n");
        tree.put("root/include",null);
        tree.put("root/include/lights.h","#pragma once\nvoid light();\n");
        tree.put("root/src",null);
        tree.put("root/src/lights.cpp","#include \"lights.h\"\nvoid light(){}\n");
        tree.put("root/ignored.txt","ignored");
    }

    @android.annotation.TargetApi(29)
    WorkspaceFiles folder(Context context)throws Exception{
        ContentResolver resolver=ContentResolver.wrap(this);
        return new WorkspaceFiles(new ContextWrapper(context){
            @Override public ContentResolver getContentResolver(){return resolver;}
        }, DocumentsContract.buildTreeDocumentUri("test.readonly","root"));
    }
    @Override public boolean onCreate(){return true;}
    @Override public MatrixCursor query(Uri uri,String[] columns,String filter,String[] args,String order){
        String path=DocumentsContract.getDocumentId(uri);
        MatrixCursor rows=new MatrixCursor(columns);
        if(columns.length==1){rows.addRow(new Object[]{"MultiRgb"});return rows;}
        for(Map.Entry<String,String> entry:tree.entrySet()){
            String key=entry.getKey(), value=entry.getValue();
            int slash=key.lastIndexOf('/');
            if(slash<0 || !key.substring(0,slash).equals(path))continue;
            rows.addRow(new Object[]{key,key.substring(slash+1),value==null
                ? DocumentsContract.Document.MIME_TYPE_DIR : "text/plain",value==null?0:value.length()});
        }
        return rows;
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        if(archive!=null&&"/archive".equals(uri.getPath()))
            return ParcelFileDescriptor.open(archive,ParcelFileDescriptor.parseMode(mode));
        if(!mode.equals("r")){
            attempts++;
            throw new FileNotFoundException("Failed to open for writing: open failed: EPERM (Operation not permitted)");
        }
        String text=tree.get(DocumentsContract.getDocumentId(uri));
        if(text==null)throw new FileNotFoundException();
        try{
            File file=File.createTempFile("fixture-",".tmp",dir);
            try {
                Files.write(file.toPath(),text.getBytes(StandardCharsets.UTF_8));
                return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);
            } finally { Files.delete(file.toPath()); }
        }catch(IOException ex){throw new FileNotFoundException(ex.toString());}
    }
    @Override public String getType(Uri uri){return "text/plain";}
    @Override public Uri insert(Uri uri,ContentValues v){throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues v,String s,String[] args){throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String s,String[] args){throw new UnsupportedOperationException();}
}
