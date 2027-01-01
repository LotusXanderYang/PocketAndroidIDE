package com.example.pocketpythonide;

/** A slow UI may have one posted drain and at most a screen buffer of pending text. */
final class SerialDisplayQueue {
    static final int LIMIT = 24000;
    private final StringBuilder pending = new StringBuilder();
    private boolean posted;
    private long generation;

    synchronized boolean offer(long epoch, String text) {
        if (epoch != generation) return false;
        if (text.length() >= LIMIT) pending.setLength(0);
        pending.append(text, Math.max(0, text.length() - LIMIT), text.length());
        if (pending.length() > LIMIT) pending.delete(0, pending.length() - LIMIT);
        if (posted) return false;
        posted = true;
        return true;
    }

    synchronized String take(boolean fromPostedDrain) {
        if (fromPostedDrain) posted = false;
        String text = pending.toString();
        pending.setLength(0);
        return text;
    }

    synchronized void reset(long epoch) {
        generation = epoch;
        pending.setLength(0);
        // An already posted callback can still drain the new generation.
    }

    static String append(String previous, String text) {
        String value = previous + text;
        int start = Math.max(0, value.length() - LIMIT);
        if (start < value.length() && Character.isLowSurrogate(value.charAt(start))) start++;
        return value.substring(start);
    }
}
