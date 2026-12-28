package org.pocketide.esp32;

import java.io.IOException;
import java.util.*;

/** Fixed choices only. Project text is never interpreted as compiler arguments. */
public final class ProjectOptions {
    public static final String FILE = "pocket-arduino.properties";
    public static final List<String> OPTIMIZATIONS =
            Collections.unmodifiableList(Arrays.asList("Os","O2","Og"));
    public static final List<String> WARNINGS =
            Collections.unmodifiableList(Arrays.asList("off","all","extra"));
    public static final ProjectOptions DEFAULT = new ProjectOptions(0,0,0);

    public final int optimization, warnings, logLevel;
    public final S3Partition partition;

    public ProjectOptions(int optimization,int warnings,int logLevel) {
        this(optimization,warnings,logLevel,S3Partition.DEFAULT);
    }
    public ProjectOptions(int optimization,int warnings,int logLevel,S3Partition partition) {
        this.partition=Objects.requireNonNull(partition);
        if(optimization<0 || optimization>=OPTIMIZATIONS.size() || warnings<0
                || warnings>=WARNINGS.size() || logLevel<0 || logLevel>5)
            throw new IllegalArgumentException("工程设置超出范围");
        this.optimization=optimization;
        this.warnings=warnings;
        this.logLevel=logLevel;
    }

    public String encode() {
        return "optimization="+OPTIMIZATIONS.get(optimization)+"\nwarnings="+WARNINGS.get(warnings)
                +"\nlogLevel="+logLevel+"\n"+(partition==S3Partition.DEFAULT?"":"partition="+partition.key+"\n");
    }

    public static ProjectOptions parse(String text)throws IOException {
        if(text==null)return DEFAULT;
        if(text.length()>1024)throw new IOException(FILE+" 超过 1024 个字符");
        int opt=0,warn=0,level=0,line=0;
        S3Partition partition=S3Partition.DEFAULT;
        Set<String> seen=new HashSet<>();
        for(String raw:text.split("\n")){
            line++;
            String s=raw.trim();
            if(s.isEmpty() || s.startsWith("#"))continue;
            String[] pair=s.split("=",2);
            IOException invalid=new IOException(FILE+" 第 "+line+" 行设置无效或重复，请检查工程设置");
            if(pair.length!=2 || !seen.add(pair[0]))throw invalid;
            switch(pair[0]){
                case "partition":partition=S3Partition.parse(pair[1]);break;
                case "optimization": opt=OPTIMIZATIONS.indexOf(pair[1]);if(opt<0)throw invalid;break;
                case "warnings": warn=WARNINGS.indexOf(pair[1]);if(warn<0)throw invalid;break;
                case "logLevel":
                    if(!pair[1].matches("[0-5]"))throw invalid;
                    level=Integer.parseInt(pair[1]);break;
                default: throw invalid;
            }
        }
        return new ProjectOptions(opt,warn,level,partition);
    }

    void apply(List<String> args)throws IOException {
        int opt=args.indexOf("-Os"),level=args.indexOf("-DCORE_DEBUG_LEVEL=0"),warn=args.indexOf("-w");
        if(opt<0||level<0||warn<0)throw new IOException("语言包编译参数与工程设置不兼容");
        args.set(opt,"-"+OPTIMIZATIONS.get(optimization));
        args.set(level,"-DCORE_DEBUG_LEVEL="+logLevel);
        if(warnings!=0)args.set(warn,"-Wall");
        if(warnings==2)args.add(warn+1,"-Wextra");
        if(partition!=S3Partition.DEFAULT){
            int macro=args.indexOf("-DARDUINO_PARTITION_default");
            if(macro<0)throw new IOException("语言包不支持切换分区");
            args.set(macro,"-DARDUINO_PARTITION_"+partition.key);
            for(int i=0;i<args.size();i++)if(args.get(i).startsWith("-DARDUINO_FQBN="))
                args.set(i,args.get(i).replace("PartitionScheme=default","PartitionScheme="+partition.key));
        }
    }
    public String summary(){
        return "-"+OPTIMIZATIONS.get(optimization)+" · "+(warnings==0?"-w":warnings==1?"-Wall":"-Wall -Wextra")
                +" · CORE_DEBUG_LEVEL="+logLevel+" · "+partition.key;
    }
}
