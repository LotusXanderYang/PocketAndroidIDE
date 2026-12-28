package com.example.pocketpythonide;

import java.util.*;
import java.util.regex.*;

/** Names are restricted to public paths from ProjectRecipe's include directories. */
final class ArduinoIncludes {
    private static final Pattern DIRECTIVE=Pattern.compile("(?m)^[ \\t]*#[ \\t]*include[ \\t]*[<\"]([^>\"\\r\\n]+)[>\"]");
    private static final Pattern PUBLIC=Pattern.compile("^(?:(?:include|src)/|libraries/([^/]+)/src/)?([^/]+\\.[hH](?:[pP][pP])?)$");
    final int offset;
    final String newline;
    final SortedMap<String,String> choices=new TreeMap<>();
    ArduinoIncludes(String source,Collection<String> paths){
        String code=ArduinoSymbols.mask(source);
        Set<String> existing=new HashSet<>();
        Matcher m=DIRECTIVE.matcher(source);
        while(m.find())if(code.charAt(source.indexOf('#',m.start()))=='#')existing.add(m.group(1));
        Set<String> seen=new HashSet<>(),ambiguous=new HashSet<>();
        for(String path:paths){
            Matcher location=PUBLIC.matcher(path);
            if(!location.matches())continue;
            String name=location.group(2);
            if(name.equals("Arduino.h")||existing.contains(name)||name.matches(".*[<>\"\\\\\\p{Cntrl}].*"))continue;
            if(!seen.add(name)){ambiguous.add(name);continue;}
            choices.put(name,location.group(1)==null?"工程":location.group(1));
        }
        choices.keySet().removeAll(ambiguous);
        newline=source.contains("\r\n")?"\r\n":"\n";
        int first=source.startsWith("\ufeff")?1:0;
        int start=first;
        while(start<code.length()&&Character.isWhitespace(code.charAt(start)))start++;
        int row=Math.max(first,source.lastIndexOf('\n',start-1)+1);
        // A block comment may close on the same line as the first token.
        offset=source.substring(row,start).trim().isEmpty()?row:first;
    }
    String directive(String name){
        String folder=choices.get(name);
        if(folder==null)throw new IllegalArgumentException("无效的头文件");
        return "#include "+(folder.equals("工程")?"\""+name+"\"":"<"+name+">")+newline;
    }
}
