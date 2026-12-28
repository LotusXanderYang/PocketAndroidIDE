package org.pocketide.esp32;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/** Canonical, bounded project snapshot shared by the IDE and the compiler APK. */
public final class SketchProject {
    public static final int MAX_FILES = 256, MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAGIC = 0x50414a31; // PAJ1
    private static final Pattern ERROR = Pattern.compile(
            "(?m)^([^\\r\\n:]+):(\\d+):(\\d+):\\s*(?:fatal )?error:\\s*([^\\r\\n]+)");
    public final SortedMap<String, String> files;
    public final List<String> units;
    public final List<String> inoTabs;
    public final List<String> libraryRoots;
    public final ProjectOptions options;
    public final String sha256;

    public static boolean isIno(String path) {
        return path.toLowerCase(Locale.ROOT).endsWith(".ino");
    }

    public static List<String> orderedTabs(Collection<String> paths, String folder) {
        List<String> tabs = new ArrayList<>();
        for (String path : paths) if (isIno(path) && !path.contains("/")) tabs.add(path);
        Collections.sort(tabs);
        String base = folder.replaceFirst("-副本-[0-9]+$", "");
        for (String candidate : Arrays.asList(folder, base, "main", "sketch")) {
            for (int i = 0; i < tabs.size(); i++) {
                String name = tabs.get(i);
                if (name.substring(0, name.length()-4).equals(candidate)) {
                    tabs.add(0, tabs.remove(i));
                    return tabs;
                }
            }
        }
        return tabs;
    }

    public static boolean isSketch(String name) {
        return isIno(name) || name.toLowerCase(Locale.ROOT).endsWith(".cpp");
    }
    public static boolean isC(String name) { return name.endsWith(".c"); }
    public static boolean isUnit(String name) { return isSketch(name) || isC(name); }
    public boolean usesC() { return units.stream().anyMatch(SketchProject::isC); }
    public static boolean accepts(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return isUnit(name) || lower.endsWith(".h") || lower.endsWith(".hpp");
    }
    public static boolean input(String path) {
        return accepts(path) || ProjectOptions.FILE.equals(path);
    }
    private static final Pattern INVALID_PATH_CHAR = Pattern.compile("[\\p{Cntrl}\\\\:\"]");
    public static void validate(String path) throws IOException {
        if (isIno(path) && path.contains("/"))
            throw new IOException("请打开 .ino 所在的工程根目录，子目录不支持草图标签 " + path);
        if (!input(path) || path.getBytes(StandardCharsets.UTF_8).length > 512
                || !StandardCharsets.UTF_8.newEncoder().canEncode(path))
            throw new IOException("无效的工程文件名 " + path);
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.startsWith(".") || part.length() > 100
                    || INVALID_PATH_CHAR.matcher(part).find())
                throw new IOException("无效的工程路径 " + path);
        }
    }
    public static final class Builder {
        private final TreeMap<String,String> entries = new TreeMap<>();
        private int bytes;
        private String folder = "";
        public Builder sketchName(String name) { folder = name; return this; }

        public void add(String path, String text) throws IOException {
            validate(path);
            if (entries.size() >= MAX_FILES || entries.containsKey(path))
                throw new IOException("文件重复或超过 "+MAX_FILES+" 个 " + path);
            String source = SketchSource.normalize(text);
            bytes += source.getBytes(StandardCharsets.UTF_8).length;
            if (bytes > MAX_BYTES) throw new IOException("工程源码总量超过 2 MiB");
            // Reject file/directory collisions before creating any files.
            for (String other : entries.keySet())
                if (other.startsWith(path + "/") || path.startsWith(other + "/"))
                    throw new IOException("工程路径冲突 " + path);
            entries.put(path, source);
        }
        public SketchProject build() throws IOException { return new SketchProject(entries,folder); }
    }
    private SketchProject(SortedMap<String,String> entries, String folder) throws IOException {
        files = Collections.unmodifiableSortedMap(new TreeMap<>(entries));
        options = ProjectOptions.parse(files.get(ProjectOptions.FILE));
        List<String> sources = new ArrayList<>();
        inoTabs = Collections.unmodifiableList(orderedTabs(files.keySet(), folder));
        if (!inoTabs.isEmpty()) sources.add(inoTabs.get(0));
        for (String name : files.keySet()) if (isUnit(name) && !isIno(name)) sources.add(name);
        if (sources.stream().noneMatch(SketchProject::isSketch))
            throw new IOException("工程至少需要一个 .cpp 或根目录 .ino 文件来定义 setup() 和 loop()");
        units = Collections.unmodifiableList(sources);
        SortedSet<String> roots = new TreeSet<>();
        for (String path : files.keySet()) {
            String[] parts = path.split("/",4);
            if (parts.length == 4 && parts[0].equals("libraries") && parts[2].equals("src"))
                roots.add("libraries/" + parts[1] + "/src");
        }
        libraryRoots = Collections.unmodifiableList(new ArrayList<>(roots));
        sha256 = MergedFirmware.hex(MergedFirmware.digest("SHA-256", encode()));
    }

    public byte[] encode() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(MAGIC);
        out.writeInt(files.size());
        // PAJ1 keeps C++ snapshots byte-identical. For sketches the first record
        // identifies the primary tab, including it in the firmware input digest.
        List<String> paths = new ArrayList<>(files.keySet());
        if (!inoTabs.isEmpty()) {
            paths.remove(inoTabs.get(0));
            paths.add(0, inoTabs.get(0));
        }
        for (String path : paths) {
            byte[] name = path.getBytes(StandardCharsets.UTF_8);
            byte[] source = files.get(path).getBytes(StandardCharsets.UTF_8);
            out.writeInt(name.length); out.write(name);
            out.writeInt(source.length); out.write(source);
        }
        return bytes.toByteArray();
    }

    private static byte[] field(DataInputStream in, int max) throws IOException {
        int size = in.readInt();
        if (size < 0 || size > max) throw new IOException("工程字段长度无效");
        byte[] data = new byte[size];
        in.readFully(data);
        return data;
    }
    public static SketchProject read(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(stream);
        if (in.readInt() != MAGIC) throw new IOException("工程格式不匹配");
        int count = in.readInt();
        if (count < 1 || count > MAX_FILES) throw new IOException("工程文件数量无效");
        Builder builder = new Builder();
        int remaining = MAX_BYTES;
        for (int i = 0; i < count; i++) {
            String name = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(field(in,512))).toString();
            if (i == 0 && isIno(name)) builder.sketchName(name.substring(0, name.length()-4));
            byte[] source = field(in, Math.min(remaining, SketchSource.MAX_BYTES));
            remaining -= source.length;
            builder.add(name, SketchSource.read(new ByteArrayInputStream(source)));
        }
        if (in.read() != -1) throw new IOException("工程结尾有多余数据");
        return builder.build();
    }
    public static final class Diagnostic {
        public final String path;
        public final int line, column;
        Diagnostic(String path, int line, int column) {
            this.path = path; this.line = line; this.column = column;
        }
    }
    public Diagnostic firstError(String output) {
        Matcher match = ERROR.matcher(output);
        while (match.find()) {
            String raw = match.group(1);
            if (raw.startsWith("/")) continue;
            Deque<String> parts = new ArrayDeque<>();
            for (String segment : raw.split("/")) {
                if (segment.isEmpty() || segment.equals(".")) continue;
                if (segment.equals("..")) {
                    if (parts.size() <= 1) { parts.clear(); break; }
                    parts.removeLast();
                } else parts.addLast(segment);
            }
            if (!"project".equals(parts.pollFirst())) continue;
            String path = String.join("/", parts);
            if (!files.containsKey(path)) continue;
            try {
                int line = Integer.parseInt(match.group(2)), column = Integer.parseInt(match.group(3));
                if (line > 0 && column > 0) return new Diagnostic(path,line,column);
            } catch (NumberFormatException ignored) { }
        }
        return null;
    }
}
