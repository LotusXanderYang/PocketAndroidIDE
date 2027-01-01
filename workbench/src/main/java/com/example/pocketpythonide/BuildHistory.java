package com.example.pocketpythonide;

import java.util.ArrayDeque;

/** UI-thread history. Keep whole recent reports and both ends of a single long diagnostic. */
final class BuildHistory {
    private static final int MAX_RECORDS = 100, MAX_CHARS = 65536;
    private static final String GAP = "\n… 中间内容已省略 …\n";
    private final ArrayDeque<String> records = new ArrayDeque<>();
    private int chars;

    void add(String message) {
        if (message.length() > MAX_CHARS) {
            int head = MAX_CHARS / 2;
            int tail = message.length() - (MAX_CHARS - head - GAP.length());
            if (Character.isLowSurrogate(message.charAt(head))) head--;
            if (Character.isLowSurrogate(message.charAt(tail))) tail++;
            message = message.substring(0, head) + GAP + message.substring(tail);
        }
        records.addLast(message);
        chars += message.length();
        while (size() > MAX_RECORDS || chars + 2 * (size() - 1) > MAX_CHARS)
            chars -= records.removeFirst().length();
    }

    void remove(String message) {
        if (records.removeLastOccurrence(message)) chars -= message.length();
    }
    int size() { return records.size(); }
    boolean isEmpty() { return records.isEmpty(); }
    String text() { return String.join("\n\n", records); }
    void clear() { records.clear(); chars = 0; }
}
