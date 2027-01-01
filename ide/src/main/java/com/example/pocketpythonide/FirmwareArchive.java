package com.example.pocketpythonide;

import org.pocketide.esp32.MergedFirmware;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** Explicit snapshots only. A single private file holds a complete, validated image.
 * The label and expected digest are part of its name, so no sidecar can get out of sync. */
final class FirmwareArchive {
    static final int LIMIT = 12;
    private static final Pattern LABEL = Pattern.compile("[\\p{L}\\p{N}_. ()（）-]{1,40}");
    private final Path root;
    FirmwareArchive(File privateDir) {
        root = privateDir.toPath().resolve("s3-firmware-v1");
    }

    static final class Entry {
        final String sha, name;
        final long saved;
        private Entry(String sha, String name, long saved) {
            this.sha=sha; this.name=name; this.saved=saved;
        }
        String id() { return sha.substring(0,12); }
        String filename() { return sha+"_"+name+".bin"; }
    }

    private Path existing(Entry entry) throws IOException {
        Path file=root.resolve(entry.filename());
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ||
                Files.getLastModifiedTime(file).toMillis()!=entry.saved)
            throw new IOException("存档已变化，请重新打开存档列表");
        return file;
    }

    List<Entry> entries() throws IOException {
        List<Entry> found=new ArrayList<>();
        if (Files.notExists(root)) return found;
        try (DirectoryStream<Path> files=Files.newDirectoryStream(root,"*.bin")) {
            for (Path file:files) {
                String key=file.getFileName().toString();
                if (key.length()<70 || key.charAt(64)!='_' || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
                String name=key.substring(65,key.length()-4), sha=key.substring(0,64);
                if (!sha.matches("[0-9a-f]{64}") || !LABEL.matcher(name).matches()) continue;
                found.add(new Entry(sha,name,Files.getLastModifiedTime(file).toMillis()));
            }
        }
        found.sort(Comparator.comparingLong((Entry e)->e.saved).reversed().thenComparing(e->e.name));
        return found;
    }

    private String unique(String raw, Entry current, List<Entry> entries) throws IOException {
        String name=raw.trim();
        if(!LABEL.matcher(name).matches() || ".".equals(name) || "..".equals(name))
            throw new IOException("名称限 1 到 40 个字，可用汉字、字母、数字、空格、点、括号、下划线及短横线");
        for(Entry entry:entries)
            if ((current==null || !current.sha.equals(entry.sha)) && entry.name.equalsIgnoreCase(name))
                throw new IOException("已有同名存档，请换个名称");
        return name;
    }

    private MergedFirmware checked(Path path, String sha) throws IOException {
        try (InputStream input=Files.newInputStream(path)) {
            MergedFirmware image=MergedFirmware.readPocketS3(input);
            if (!image.sha256.equals(sha)) throw new IOException("存档的 SHA-256 不一致，已停止加载");
            return image;
        }
    }
    MergedFirmware load(Entry entry) throws IOException { return checked(existing(entry), entry.sha); }

    // Serialize mutations across activity recreation, including publication of the temporary file.
    Entry save(String raw,MergedFirmware image) throws IOException {
        synchronized(FirmwareArchive.class) {
            Files.createDirectories(root);
            try (DirectoryStream<Path> partials=Files.newDirectoryStream(root,"writing-*.tmp")) {
                for(Path partial:partials) if(Files.isRegularFile(partial,LinkOption.NOFOLLOW_LINKS)) Files.delete(partial);
            }
            List<Entry> found=entries();
            for(Entry entry:found) if(entry.sha.equals(image.sha256)) {
                load(entry);
                throw new IOException("相同固件已保存为「"+entry.name+"」，未重复占用空间");
            }
            if(found.size()>=LIMIT) throw new IOException("已达 "+LIMIT+" 份存档上限，请先导出并删除不需要的存档");
            String name=unique(raw,null,found);
            PrivateFile.checkSpace(PrivateFile.usable(root.toFile()),image.length());
            Path temp=Files.createTempFile(root,"writing-",".tmp");
            try {
                try(FileOutputStream out=new FileOutputStream(temp.toFile())) {
                    out.write(image.copyBytes());
                    out.getFD().sync();
                }
                checked(temp,image.sha256);
                Entry entry=new Entry(image.sha256,name,Files.getLastModifiedTime(temp).toMillis());
                Files.move(temp,root.resolve(entry.filename()),StandardCopyOption.ATOMIC_MOVE);
                return entry;
            } finally { Files.deleteIfExists(temp); }
        }
    }
    Entry rename(Entry current,String raw) throws IOException {
        synchronized(FirmwareArchive.class) {
            Path file=existing(current);
            String name=unique(raw,current,entries());
            if(current.name.equals(name)) return current;
            Entry next=new Entry(current.sha,name,current.saved);
            Files.move(file,root.resolve(next.filename()));
            return next;
        }
    }
    void remove(Entry entry) throws IOException {
        synchronized(FirmwareArchive.class) { Files.delete(existing(entry)); }
    }

    static String difference(MergedFirmware saved, MergedFirmware current) {
        if(saved.sha256.equals(current.sha256))return "完整固件一致";
        byte[] a=saved.copyBytes(),b=current.copyBytes();
        boolean same=saved.appBytes()==current.appBytes();
        for(int i=0x10000;same&&i<0x10000+saved.appBytes();i++) same=a[i]==b[i];
        int delta=current.appBytes()-saved.appBytes();
        return "完整固件不同\n分区方案"+(saved.partition==current.partition?"一致":"不同")+
                " · 应用镜像"+(same?"一致":"不同")+"\n"+
                (delta==0?"两个应用大小相同":"当前应用比存档"+(delta>0?"大 ":"小 ")+Math.abs(delta)+" 字节");
    }
}
