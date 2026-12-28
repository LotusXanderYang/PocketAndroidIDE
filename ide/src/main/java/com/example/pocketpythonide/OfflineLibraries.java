package com.example.pocketpythonide;

import java.io.IOException;
import java.util.*;

/** A preview is never an instruction to replace a project file. Rebuild the plan on approval. */
final class OfflineLibraries {
    final List<ArduinoZip> additions=new ArrayList<>();
    private final List<String> labels=new ArrayList<>();
    private final List<String> locations=new ArrayList<>();
    private final String projectHash;

    OfflineLibraries(WorkspaceFiles tree,LibraryShelf shelf,BoardLibraries board)throws IOException{
        List<ArduinoLibrary> installed=LibraryShelf.installed(tree);
        List<ArduinoLibrary> available=new ArrayList<>();
        Map<ArduinoLibrary,LibraryShelf.Saved> local=new IdentityHashMap<>();
        Map<ArduinoLibrary,String> implicit=new IdentityHashMap<>();
        if(board!=null)available.addAll(board.entries());
        for(LibraryShelf.Saved item:shelf.list()){
            available.add(item.info);
            local.put(item.info,item);
        }
        if(board!=null){
            List<ArduinoLibrary> all=new ArrayList<>(available);
            all.addAll(installed);
            for(ArduinoLibrary lib:all){
                String rule=board.implicit(lib);
                if(!rule.isEmpty())implicit.put(lib,rule);
            }
        }
        ArduinoDependencies.Search search=new ArduinoDependencies.Search(available,implicit);
        if(!search.resolve(installed))throw new IOException("无法一次补齐依赖\n"+search.problem+
                "\n\n工程未改动。可在“检查工程依赖”中逐项核对，或先手动安装所需版本。");
        ArduinoZip combined=ArduinoProjects.archive(tree);
        projectHash=combined.project().sha256;
        for(ArduinoLibrary candidate:search.additions){
            if(LibraryShelf.match(installed,candidate)!=null)throw new IOException("库已存在 "+candidate.name);
            LibraryShelf.Saved saved=local.get(candidate);
            ArduinoZip zip=saved!=null?shelf.load(saved):board.source(candidate);
            if(zip==null)throw new IOException("无法读取库 "+candidate.name);
            ArduinoLibrary actual=new ArduinoLibrary(zip);
            if(!actual.name.equals(candidate.name)||!actual.version.equals(candidate.version)
                    ||!actual.depends.equals(candidate.depends)||!actual.architectures.equals(candidate.architectures)
                    ||actual.incomplete)throw new IOException("库信息已变化，请重新检查");
            ArduinoProjects.appendLibrary(combined,zip.name,zip);
            installed.add(actual);
            additions.add(zip);
            locations.add(saved==null?"board":saved.dir.getAbsolutePath());
            String depends=candidate.depends;
            if(implicit.containsKey(candidate))depends+=(depends.isEmpty()?"":", ")+implicit.get(candidate);
            labels.add((saved==null?"内置 · "+actual.title():"本机 · "+saved.title())
                    +(depends.isEmpty()?"":"\n需要 "+depends));
        }
        combined.project();
    }
    String description(){
        return String.join("\n\n",labels)+"\n\n仅补齐声明依赖和已知内置库依赖。优先使用兼容的内置版本，其次按本机存档时间从新到旧尝试。不会下载、替换或启用已停用的库。";
    }
    void install(WorkspaceFiles tree,LibraryShelf shelf,BoardLibraries board)throws IOException{
        OfflineLibraries latest=new OfflineLibraries(tree,shelf,board);
        boolean match=!additions.isEmpty()&&projectHash.equals(latest.projectHash)&&locations.equals(latest.locations);
        for(int i=0;match&&i<additions.size();i++)match=LibraryShelf.same(additions.get(i),latest.additions.get(i));
        if(!match)throw new IOException("工程或离线库已变化，请重新检查");
        BoardLibraries.publishBatch(tree,latest.additions);
    }
}
