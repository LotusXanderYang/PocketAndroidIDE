package com.example.pocketpythonide;

import android.os.SystemClock;
import java.io.*;
import org.pocketide.esp32.SketchSource;
import org.pocketide.esp32.SketchProject;

/** Cached only on the single completion worker. Manual navigation always loads a fresh index. */
final class ArduinoEditorIndex {
    private WorkspaceFiles previous;
    private ArduinoSymbols index;
    private String lastPath;
    private long indexedAt;
    private volatile long revision;
    private long indexedRevision;

    void invalidate(){revision++;}
    static ArduinoSymbols load(WorkspaceFiles folder,String path)throws IOException{
        ArduinoSymbols loaded=new ArduinoSymbols();
        if(folder==null)return loaded;
        int total=0,count=0;
        for(WorkspaceFiles.Entry file:folder.listTree()){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("已取消索引");
            if(file.directory||file.path.startsWith(".")||file.path.contains("/.")||file.path.equals(path)
                    ||!SketchProject.accepts(file.path)||file.size>SketchSource.MAX_BYTES)continue;
            if(++count>SketchProject.MAX_FILES)break;
            byte[] data=folder.read(file,SketchSource.MAX_BYTES);
            if((total+=data.length)>SketchProject.MAX_BYTES)break;
            loaded.put(file.path,SketchSource.read(new ByteArrayInputStream(data)));
        }
        return loaded;
    }
    PythonCompletions.Result suggest(WorkspaceFiles folder,String path,String source,int cursor)throws IOException{
        long now=SystemClock.elapsedRealtime(),token=revision;
        if(index==null||folder!=previous||!path.equals(lastPath)||token!=indexedRevision||now-indexedAt>30000){
            try{index=load(folder,path);}
            catch(InterruptedIOException stop){throw stop;}
            catch(IOException inaccessible){index=new ArduinoSymbols();}
            indexedRevision=token;indexedAt=now;lastPath=path;previous=folder;
        }
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
        index.put(path,source);
        return index.suggest(source,path,cursor);
    }
}
