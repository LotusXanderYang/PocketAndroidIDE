package org.pocketide.esp32;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.regex.*;

/** Single C++ translation unit; deliberately does not guess Arduino function prototypes. */
public final class SketchSource {
    public static final int MAX_BYTES = 128 * 1024;
    private static final Pattern ERROR = Pattern.compile(
            "(?m)^(?:[^\\r\\n]*[/\\\\])?sketch\\.cpp:(\\d+):(\\d+):\\s*(?:fatal )?error:\\s*([^\\r\\n]+)");

    public static String read(InputStream input) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096]; int count;
        while ((count = input.read(buffer)) != -1) {
            if (data.size() + count > MAX_BYTES) throw new IOException("草稿超过 128 KiB");
            data.write(buffer, 0, count);
        }
        try {
            String text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data.toByteArray())).toString();
            return normalize(text);
        } catch (CharacterCodingException e) { throw new IOException("请选择 UTF-8 编码的 C++ 草稿", e); }
    }

    public static String normalize(String text) throws IOException {
        if (text.startsWith("\ufeff")) text = text.substring(1);
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        if (text.indexOf('\0') >= 0) throw new IOException("草稿包含无效的空字符");
        try {
            if (StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                    .encode(java.nio.CharBuffer.wrap(text)).remaining() > MAX_BYTES)
                throw new IOException("草稿超过 128 KiB（UTF-8）");
        } catch (CharacterCodingException e) { throw new IOException("草稿包含不完整的 Unicode 字符", e); }
        return text;
    }

    public static String translationUnit(String source, String buildId) throws IOException {
        if (!buildId.matches("[0-9]{1,20}")) throw new IOException("编译 ID 无效");
        source = normalize(source);
        if (source.trim().isEmpty()) throw new IOException("请先编写草稿");
        // #line keeps GCC locations in editor coordinates despite the generated preamble.
        return "#define POCKET_BUILD_ID \"" + buildId + "\"\n#include <Arduino.h>\n#line 1 \"sketch.cpp\"\n" + source;
    }

    public static String sha256(String source) throws IOException {
        return MergedFirmware.hex(MergedFirmware.digest("SHA-256", normalize(source).getBytes(StandardCharsets.UTF_8)));
    }

    public static Diagnostic firstError(String output) {
        Matcher match = ERROR.matcher(output);
        while (match.find()) {
            try {
                int line = Integer.parseInt(match.group(1)), column = Integer.parseInt(match.group(2));
                if (line > 0 && column > 0) return new Diagnostic(line, column, match.group(3));
            } catch (NumberFormatException ignored) { }
        }
        return null;
    }

    public static final class Diagnostic {
        public final int line, column;
        public final String message;
        Diagnostic(int line, int column, String message) {
            this.line = line; this.column = column; this.message = message;
        }
        public int lineOffset(String source) {
            int at = 0;
            for (int current = 1; current < line; current++) {
                int next = source.indexOf('\n', at);
                if (next < 0) return source.length();
                at = next + 1;
            }
            return at; // GCC display columns differ from UTF-16 for tabs/Unicode. Jump to line start.
        }
    }
}
