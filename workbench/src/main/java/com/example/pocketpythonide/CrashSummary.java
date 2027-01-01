package com.example.pocketpythonide;

import java.util.IdentityHashMap;

/** Keep exception types and code locations only. Messages and file names can contain user data. */
final class CrashSummary {
    static final int LIMIT = 8192;
    private CrashSummary() {}

    static String describe(Throwable error) {
        StringBuilder out = new StringBuilder();
        IdentityHashMap<Throwable,Boolean> seen = new IdentityHashMap<>();
        for (int n=0; error!=null && n<5 && seen.put(error,true)==null; n++,error=error.getCause()) {
            if (n>0) out.append("Caused by ");
            out.append(error.getClass().getName()).append('\n');
            StackTraceElement[] frames = error.getStackTrace();
            for (int i=0; i<Math.min(20,frames.length); i++) {
                StackTraceElement f=frames[i];
                out.append("  ").append(f.getClassName()).append('.').append(f.getMethodName())
                        .append(':').append(f.getLineNumber()).append('\n');
                if(out.length()>=LIMIT)return out.substring(0,LIMIT);
            }
        }
        return out.toString();
    }
}
