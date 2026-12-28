package org.pocketide.esp32;

import java.util.*;
import java.util.regex.*;

/** Conservative Arduino preprocessing. Leave complex C++ declarations to the author. */
final class InoSketch {
    static final String FILE = "pocket-ino.cpp";
    private static final Pattern FUNCTION = Pattern.compile(
            "(?:(?:static|inline|constexpr|const|volatile)\\s+)*"
            + "(?:(?:signed|unsigned)(?:\\s+(?:char|short|int|long))?|long long|[A-Za-z_]\\w*)"
            + "(?:\\s*[*&]\\s*|\\s+)([A-Za-z_]\\w*)\\s*\\(([^(){};]*)\\)\\s*(?:noexcept)?");
    private static final Pattern CONDITIONAL = Pattern.compile("#\\s*(if|ifdef|ifndef|endif)\\b");
    private final StringBuilder declarations = new StringBuilder();
    private final Set<String> declared = new HashSet<>();
    private int insertion = -1, depth, conditional;
    private String restore;

    static String generate(SketchProject project) {
        InoSketch sketch = new InoSketch();
        StringBuilder output = new StringBuilder();
        for (String path : project.inoTabs) {
            String source = project.files.get(path);
            output.append(marker(path, 1));
            sketch.scan(path, source, output.length());
            output.append(source).append('\n');
        }
        if (sketch.declarations.length() > 0)
            output.insert(sketch.insertion, "\n" + sketch.declarations.append(sketch.restore));
        return output.toString();
    }

    private static String marker(String path, int line) {
        return "#line " + line + " \"project/" + path + "\"\n";
    }

    // Find top-level definitions only. Preserve newlines and offsets while hiding
    // tokens that may contain braces, semicolons or function-shaped text.
    private void scan(String path, String source, int offset) {
        char[] code = source.toCharArray();
        int start = -1, line = 1, startLine = 1;
        for (int i = 0; i < code.length; i++) {
            char c = code[i];
            if (c == '\n') line++;
            if (Character.isWhitespace(c)) continue;
            int end = skip(source, i);
            if (end > i) {
                if (c == '#') {
                    Matcher directive = CONDITIONAL.matcher(source).region(i, end);
                    if (directive.lookingAt())
                        conditional = Math.max(0, conditional + ("endif".equals(directive.group(1)) ? -1 : 1));
                    if (depth == 0) start = -1;
                }
                for (; i < end; i++) {
                    if (code[i] == '\n') line++;
                    code[i] = ' ';
                }
                i--;
                continue;
            }
            if (c == '}') { depth = Math.max(0, depth-1); start = -1; continue; }
            if (depth == 0) {
                if (c == '{' || c == ';') {
                    if (conditional == 0 && start >= 0 && i-start <= 1024)
                        consider(new String(code, start, i-start).trim(), c == '{', path, startLine, offset+start);
                    start = -1;
                } else if (start < 0) {
                    start = i;
                    startLine = line;
                }
            }
            if (c == '{') depth++;
        }
    }

    private void consider(String signature, boolean definition, String path, int line, int offset) {
        Matcher match = FUNCTION.matcher(signature);
        if (!match.matches()) return;
        if (definition && insertion < 0) {
            insertion = offset;
            restore = marker(path, line);
        }
        String name = match.group(1);
        if (!definition) { declared.add(name); return; }
        if (name.equals("setup") || name.equals("loop") || declared.contains(name)
                || !match.group(2).matches("[\\w\\s,*&\\[\\]:]*")
                || signature.startsWith("auto ")) return;
        declarations.append(marker(path, line)).append(signature).append(";\n");
    }

    private static int skip(String s, int at) {
        char c = s.charAt(at);
        if (c == '#' || s.startsWith("//",at)) {
            int end = at;
            do {
                end = s.indexOf('\n',end+1);
                if (end < 0) return s.length();
            } while (s.charAt(end-1) == '\\');
            return end;
        }
        if (s.startsWith("/*",at)) {
            int end = s.indexOf("*/",at+2);
            return end < 0 ? s.length() : end+2;
        }
        if (s.startsWith("R\"",at)) {
            int open = at+2;
            while (open < s.length() && open-at <= 18 && s.charAt(open) != '(') open++;
            if (open < s.length() && s.charAt(open) == '(') {
                String close = ")" + s.substring(at+2,open) + "\"";
                int end = s.indexOf(close,open+1);
                return end < 0 ? s.length() : end+close.length();
            }
        }
        if (c == '\'' && at > 0 && at+1 < s.length()
                && Character.isDigit(s.charAt(at-1)) && Character.isDigit(s.charAt(at+1))) return at;
        if (c == '"' || c == '\'') {
            for (int i = at+1; i < s.length(); i++) {
                if (s.charAt(i) == '\\') i++;
                else if (s.charAt(i) == c || s.charAt(i) == '\n') return i+1;
            }
            return s.length();
        }
        return at;
    }
}
