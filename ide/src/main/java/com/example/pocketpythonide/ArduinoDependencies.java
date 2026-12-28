package com.example.pocketpythonide;

import java.util.*;
import java.util.regex.*;

/** Numeric Arduino library constraints. Unknown grammar never yields a proposed version. */
final class ArduinoDependencies {
    private static final Pattern VERSION=Pattern.compile("[0-9]{1,8}(?:\\.[0-9]{1,8}){0,2}");
    private static final Pattern TERM=Pattern.compile("(>=|<=|!=|>|<|=)?\\s*("+VERSION.pattern()+")");

    private static int[] numbers(String text) {
        if(!VERSION.matcher(text).matches())throw new IllegalArgumentException();
        String[] parts=text.split("\\.");
        int[] out=new int[3];
        for(int i=0;i<parts.length;i++)out[i]=Integer.parseInt(parts[i]);
        return out;
    }
    static boolean sameVersion(String a,String b){
        if(a.equals(b))return true;
        try{return Arrays.equals(numbers(a),numbers(b));}
        catch(IllegalArgumentException invalid){return false;}
    }

    private static final class Constraint {
        final String text;
        final int[] version;
        int pos;
        Constraint(String rule,String version){
            if(rule.length()>1024)throw new IllegalArgumentException();
            text=rule;this.version=numbers(version);
        }
        boolean take(String token){
            while(pos<text.length()&&Character.isWhitespace(text.charAt(pos)))pos++;
            if(!text.startsWith(token,pos))return false;
            pos+=token.length();return true;
        }
        boolean expression(int depth){
            boolean ok=and(depth);
            // Always consume both operands, even when the left operand determines the result.
            while(take("||"))ok|=and(depth);
            return ok;
        }
        boolean and(int depth){
            boolean ok=atom(depth);
            while(take("&&"))ok&=atom(depth);
            return ok;
        }
        boolean atom(int depth){
            if(depth>16)throw new IllegalArgumentException();
            if(take("(")){
                boolean ok=expression(depth+1);
                if(!take(")"))throw new IllegalArgumentException();
                return ok;
            }
            if(!text.startsWith("!=",pos)&&take("!"))return !atom(depth+1);
            Matcher term=TERM.matcher(text).region(pos,text.length());
            if(!term.lookingAt())throw new IllegalArgumentException();
            pos=term.end();
            int[] required=numbers(term.group(2));
            int cmp=0;
            for(int i=0;i<3&&cmp==0;i++)cmp=Integer.compare(version[i],required[i]);
            switch(term.group(1)==null?"=":term.group(1)){
                case ">=":return cmp>=0;
                case "<=":return cmp<=0;
                case ">":return cmp>0;
                case "<":return cmp<0;
                case "!=":return cmp!=0;
                default:return cmp==0;
            }
        }
    }
    static String requirement(String rule,String version){
        if(rule.isEmpty())return "";
        try{
            Constraint parser=new Constraint(rule,version);
            boolean ok=parser.expression(0);
            if(parser.pos==rule.length())return ok?"":"版本不符";
        }catch(IllegalArgumentException ignored){ /* Ask for manual review below. */ }
        return "需核对版本";
    }

    static final class Need {
        final String name;
        final List<String> requirements=new ArrayList<>(),sources=new ArrayList<>();
        final ArduinoLibrary installed;
        String header;
        Need(String name,ArduinoLibrary installed){this.name=name;this.installed=installed;}
        String title(){return header==null?name+" · "+issue():header+" → "+name;}
        String issue(){
            if(installed==null)return "工程中未找到";
            if(!installed.enabled)return "已停用";
            if(!installed.supportsEsp())return "未声明支持 ESP32";
            for(String rule:requirements){
                String problem=requirement(rule,installed.version);
                if(!problem.isEmpty())return problem;
            }
            return "";
        }
        boolean accepts(String version){
            for(String rule:requirements)if(!requirement(rule,version).isEmpty())return false;
            return true;
        }
        boolean accepts(ArduinoLibrary candidate){
            return name.equalsIgnoreCase(candidate.name)&&candidate.supportsEsp()&&accepts(candidate.version)
                    &&(header==null||candidate.headers.contains(header));
        }
        String localSummary(Collection<ArduinoLibrary> saved){
            Set<String> versions=new LinkedHashSet<>();
            for(ArduinoLibrary item:saved)if(accepts(item))versions.add(item.version);
            return name+" · "+(versions.isEmpty()?"本机存档中无匹配版本":"本机可安装 "+String.join("、",versions));
        }
        String report(){
            return String.join("\n",sources)+" · "+issue()+(installed==null?"":"（当前 "+installed.version+"）");
        }
    }
    // A header is a hint, not a manifest dependency. Do not infer version compatibility from a filename.
    static void addHeaderHints(List<Need> issues,Collection<ArduinoLibrary> libraries,
                               Collection<ArduinoLibrary> saved,Set<String> headers){
        Set<String> known=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for(Need need:issues)known.add(need.name);
        Map<String,ArduinoLibrary> disabled=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for(ArduinoLibrary lib:libraries){
            if(lib.enabled)known.add(lib.name);
            else disabled.put(lib.name,lib);
        }
        Set<String> pairs=new HashSet<>();
        List<ArduinoLibrary> candidates=new ArrayList<>(disabled.values());
        candidates.addAll(saved);
        for(ArduinoLibrary lib:candidates){
            if(known.contains(lib.name)||!lib.supportsEsp())continue;
            for(String header:lib.headers){
                if(!headers.contains(header)||!pairs.add(header+"\n"+lib.name.toLowerCase(Locale.ROOT)))continue;
                Need need=new Need(lib.name,disabled.get(lib.name));
                need.header=header;
                need.sources.add("引用 "+header+"，候选库 "+lib.name);
                issues.add(need);
                if(pairs.size()>=60)return;
            }
        }
    }
    static List<Need> unresolved(Collection<ArduinoLibrary> libraries){
        return unresolved(libraries,Collections.emptyMap());
    }
    static List<Need> unresolved(Collection<ArduinoLibrary> libraries,Map<ArduinoLibrary,String> implicit){
        Map<String,ArduinoLibrary> installed=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for(ArduinoLibrary lib:libraries)if(lib.enabled||!installed.containsKey(lib.name))installed.put(lib.name,lib);
        Map<String,Need> needs=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for(ArduinoLibrary lib:libraries)if(lib.enabled){
            String rules=lib.depends;
            if(implicit.containsKey(lib))rules+=","+implicit.get(lib);
            if(rules.isEmpty())continue;
            for(String raw:rules.split(",")){
                int pos=raw.indexOf('(');
                String name=(pos<0?raw:raw.substring(0,pos)).trim();
                if(name.isEmpty())continue;
                String rule="";
                if(pos>=0){
                    String clause=raw.substring(pos+1).trim();
                    rule=clause.endsWith(")")?clause.substring(0,clause.length()-1).trim():"?";
                    if(rule.isEmpty())rule="?";
                }
                Need need=needs.computeIfAbsent(name,key->new Need(key,installed.get(key)));
                need.requirements.add(rule);
                need.sources.add(lib.name+" → "+raw.trim());
            }
        }
        List<Need> pending=new ArrayList<>();
        for(Need need:needs.values())if(!need.issue().isEmpty())pending.add(need);
        return pending;
    }

    // Only add absent libraries. Re-evaluate ALL constraints after every choice, including
    // those introduced by a cycle or by a later branch of a diamond dependency.
    static final class Search {
        final List<ArduinoLibrary> available;
        final Map<ArduinoLibrary,String> implicit;
        final List<ArduinoLibrary> additions=new ArrayList<>();
        String problem="";
        int remaining=256;
        Search(List<ArduinoLibrary> available,Map<ArduinoLibrary,String> implicit){
            this.available=available;
            this.implicit=implicit;
        }
        private boolean reject(String reason){
            if(problem.isEmpty())problem=reason;
            return false;
        }
        boolean resolve(List<ArduinoLibrary> installed){
            if(--remaining<0){problem="依赖组合过多，请逐项处理";return false;}
            for(ArduinoLibrary lib:installed)if(lib.enabled&&lib.incomplete)
                return reject(lib.title()+" 的依赖声明过长，请手动检查");
            List<Need> pending=unresolved(installed,implicit);
            if(pending.isEmpty()){problem="";return true;}
            for(Need need:pending)if(need.installed!=null)return reject(need.report());
            if(additions.size()>=32)return reject("一次最多补齐 32 个库，请分步处理");
            Need next=pending.get(0);
            for(ArduinoLibrary candidate:available){
                if(!candidate.enabled||!next.accepts(candidate))continue;
                List<ArduinoLibrary> branch=new ArrayList<>(installed);
                branch.add(candidate);
                additions.add(candidate);
                if(resolve(branch))return true;
                additions.remove(additions.size()-1);
                if(remaining<0)return false;
            }
            return reject(next.report()+"，没有满足条件的离线版本");
        }
    }
}
