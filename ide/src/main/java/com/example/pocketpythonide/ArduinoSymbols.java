package com.example.pocketpythonide;

import java.util.*;
import java.util.regex.*;
import com.example.pocketpythonide.PythonCompletions.Item;
import com.example.pocketpythonide.PythonCompletions.Result;

/** A small lexical index. No compiler, network or language-pack process is started by typing. */
final class ArduinoSymbols {
    private static final String ID="[A-Za-z_][A-Za-z_0-9]*";
    private static final Pattern WORD=Pattern.compile(ID);
    private static final Pattern INCLUDE=Pattern.compile("^[ \\t]*#[ \\t]*include[ \\t]*([<\"])([^>\"\\r\\n]*)$");
    private static final Pattern MEMBER=Pattern.compile("("+ID+")\\s*(\\.|::|->)\\s*$");
    private static final Pattern SCOPE=Pattern.compile("\\b(class|struct)\\s+("+ID+")\\s*(?:final\\s*)?(?::([^;{}]{1,500}))?\\{"
            +"|\\b(public|private|protected)\\s*:(?!:)|[{}]");
    private static final Pattern BASE=Pattern.compile("(?:(public|private|protected)\\s+)?(?:virtual\\s+)?(?:"+ID+"::)*("+ID+")");
    private static final Pattern DECL=Pattern.compile(
            "(?m)(?:^|[;{}])[ \\t]*(?:public:|private:|protected:)?[ \\t]*"+
            "(?:((?:#\\s*define|class|struct|enum|namespace))\\s+("+ID+")|"+
            "(?:(?:inline|static|extern|virtual|constexpr|const|volatile|unsigned|signed|long|short)\\s+){0,6}"+
            "((?!(?:if|else|return|for|while|switch|case|break|continue|delete|new|throw|using|goto|do|sizeof)\\b)"+
            ID+"(?:::"+ID+")*(?:<[^;{}()\\n]{1,100}>)?)(?:[ \\t]+|[ \\t]*[*&]+[ \\t]*)"+
            "(?:"+ID+"::)*("+ID+")[ \\t]*(?:\\(([^;{}()]{0,360})\\)\\s*(?:(?:const|override|final|noexcept)\\s*){0,4}(?=[;{])|(?=[;=,\\[])))");
    private static final Map<String,Item> CORE=new LinkedHashMap<>(),SERIAL=new LinkedHashMap<>(),ESP=new LinkedHashMap<>();
    static {
        for(String s:("Serial Serial0 Serial1 Serial2 ESP HIGH LOW OUTPUT INPUT INPUT_PULLUP INPUT_PULLDOWN "+
                "LED_BUILTIN RGB_BUILTIN CHANGE RISING FALLING MSBFIRST LSBFIRST PI HEX DEC BIN OCT "+
                "uint8_t uint16_t uint32_t int8_t int16_t int32_t String HardwareSerial POCKET_BUILD_ID").split(" "))
            CORE.put(s,new Item(s,"Arduino",false));
        add(CORE,"setup() loop() pinMode(pin,mode) digitalRead(pin) digitalWrite(pin,value) analogRead(pin) "+
                "analogReadMilliVolts(pin) analogReadResolution(bits) analogWrite(pin,value) "+
                "analogWriteResolution(pin,bits) analogWriteFrequency(pin,freq) rgbLedWrite(pin,r,g,b) "+
                "delay(ms) delayMicroseconds(us) millis() micros() yield() map(x,a,b,c,d) constrain(x,a,b) "+
                "random(max) randomSeed(seed) attachInterrupt(pin,isr,mode) detachInterrupt(pin) interrupts() "+
                "noInterrupts() pulseIn(pin,state) ledcAttach(pin,freq,bits) ledcWrite(pin,duty) "+
                "ledcWriteTone(pin,freq) ledcDetach(pin) tone(pin,freq) noTone(pin) esp_restart() "+
                "xTaskCreate(task,name,stack,arg,priority,handle) vTaskDelay(ticks) pdMS_TO_TICKS(ms)");
        add(SERIAL,"begin(baud) end() available() availableForWrite() read() readBytes(buf,len) readString() "+
                "readStringUntil(end) peek() print(value) println(value) printf(format,...) write(data) "+
                "flush() setTimeout(ms) parseInt() parseFloat()");
        add(ESP,"restart() getChipModel() getChipRevision() getChipCores() getCpuFreqMHz() getHeapSize() "+
                "getFreeHeap() getMinFreeHeap() getFlashChipSize() getFlashChipSpeed() getPsramSize() "+
                "getFreePsram() getSketchSize() getFreeSketchSpace() getEfuseMac() getSdkVersion()");
    }
    private static void add(Map<String,Item> map,String definitions){
        for(String s:definitions.split(" ")){
            String name=s.substring(0,s.indexOf('('));
            map.put(name,new Item(name,s.substring(name.length()).replace(",",", "),true));
        }
    }
    static final class Hit {
        final String word,path,detail;
        final int line;
        final boolean definition,function;
        Hit(String word,String path,int line,String detail,boolean definition,boolean function){
            this.word=word;this.path=path;this.line=line;this.detail=detail;
            this.definition=definition;this.function=function;
        }
        @Override public String toString(){return path+" · "+line+" 行\n"+detail;}
    }
    private static final class Type {
        final List<String> bases=new ArrayList<>();
        final List<Hit> members=new ArrayList<>();
        final int depth;
        boolean visible;
        Type(Matcher token,int depth){
            this.depth=depth;
            visible="struct".equals(token.group(1));
            if(token.group(3)==null)return;
            for(String text:token.group(3).split(",")){
                Matcher base=BASE.matcher(text.trim());
                if(base.matches()&&("public".equals(base.group(1))||visible&&base.group(1)==null))bases.add(base.group(2));
            }
        }
    }
    private static final class FileIndex {
        final String code;
        final List<Hit> symbols=new ArrayList<>();
        final Map<String,Type> types=new LinkedHashMap<>();
        final Map<String,String> objects=new LinkedHashMap<>();
        FileIndex(String path,String source){
            code=mask(source);
            Matcher declarations=DECL.matcher(code);
            Matcher token=SCOPE.matcher(code);
            boolean more=token.find();
            int depth=0;
            Deque<Type> stack=new ArrayDeque<>();
            int pos=0,line=1;
            while(declarations.find()&&symbols.size()<1200&&!Thread.currentThread().isInterrupted()){
                boolean special=declarations.group(2)!=null;
                int index=special?2:4;
                String name=declarations.group(index);
                while(pos<declarations.start(index))if(code.charAt(pos++)=='\n')line++;
                int end=declarations.end();
                boolean method=declarations.group(5)!=null;
                String detail=special?declarations.group(1):method?"("+declarations.group(5).trim().replaceAll("\\s+"," ")+")":declarations.group(3);
                Hit hit=new Hit(name,path,line,detail,!method||end<code.length()&&code.charAt(end)=='{',method);
                symbols.add(hit);
                while(more&&token.start()<declarations.start(index)){
                    if(token.group(1)!=null){
                        Type type=new Type(token,++depth);
                        types.put(token.group(2),type);
                        stack.push(type);
                    }else if(token.group(4)!=null){
                        if(!stack.isEmpty()&&stack.peek().depth==depth)stack.peek().visible="public".equals(token.group(4));
                    }else if(token.group().equals("{"))depth++;
                    else{
                        if(!stack.isEmpty()&&stack.peek().depth==depth)stack.pop();
                        depth=Math.max(0,depth-1);
                    }
                    more=token.find();
                }
                if(special)continue;
                if(!stack.isEmpty()&&stack.peek().depth==depth){
                    if(stack.peek().visible)stack.peek().members.add(hit);
                }else if(!method)objects.put(name,detail.substring(detail.lastIndexOf(':')+1));
            }
            // Also index classes with no direct members that only inherit an API.
            while(more){
                if(token.group(1)!=null)types.put(token.group(2),new Type(token,0));
                more=token.find();
            }
        }
    }
    private final Map<String,FileIndex> files=new LinkedHashMap<>();
    private final SortedSet<String> headers=new TreeSet<>(Arrays.asList("Arduino.h","HardwareSerial.h","Esp.h",
            "esp_system.h","esp_partition.h","esp_timer.h","esp_sleep.h","freertos/FreeRTOS.h","freertos/task.h",
            "driver/gpio.h","stdint.h","stdio.h","stdlib.h","string.h","math.h","vector","array","algorithm","map","string"));
    void put(String path,String source){
        if(path.startsWith(".")||path.contains("/."))return;
        if(path.matches("(?i).*\\.h(pp)?")){
            String h=path.replaceFirst("^(?:libraries/[^/]+/src/|include/|src/)","");
            if(!h.contains("\"")&&!h.contains(">"))headers.add(h);
        }
        files.put(path,new FileIndex(path,source));
    }
    static String identifier(String source,int cursor){
        if(cursor<0||cursor>source.length())return "";
        int a=cursor,b=cursor;
        while(a>0&&part(source.charAt(a-1)))a--;
        while(b<source.length()&&part(source.charAt(b)))b++;
        String word=source.substring(a,b);
        return WORD.matcher(word).matches()?word:"";
    }
    private static boolean part(char c){
        return c=='_'||(c>='A'&&c<='Z')||(c>='a'&&c<='z')||(c>='0'&&c<='9');
    }
    static String mask(String source){
        char[] out=source.toCharArray();
        char mode=0;
        for(int i=0;i<out.length;i++){
            char c=out[i],next=i+1<out.length?out[i+1]:0;
            if(c=='\n'){if(mode!='*')mode=0;continue;}
            if(mode==0){
                if(c=='/'&&(next=='/'||next=='*')){mode=next;out[i]=' ';out[++i]=' ';}
                else if(c=='"'||c=='\''){mode=c;out[i]=' ';}
            }else{
                out[i]=' ';
                if(mode=='*'&&c=='*'&&next=='/'){out[++i]=' ';mode=0;}
                else if(mode=='"'||mode=='\''){
                    if(c=='\\'&&next!=0&&next!='\n')out[++i]=' ';
                    else if(c==mode)mode=0;
                }
            }
        }
        return new String(out);
    }

    List<Hit> find(String word,boolean references){
        List<Hit> result=new ArrayList<>();
        if(!WORD.matcher(word).matches())return result;
        Pattern use=Pattern.compile("\\b"+word+"\\b");
        for(Map.Entry<String,FileIndex> entry:files.entrySet()){
            FileIndex file=entry.getValue();
            if(!references){
                for(Hit hit:file.symbols)if(hit.word.equals(word))result.add(hit);
            }else{
                int line=1;
                for(String s:file.code.split("\n")){
                    if(use.matcher(s).find()){
                        String text=s.trim();
                        result.add(new Hit(word,entry.getKey(),line,text.substring(0,Math.min(88,text.length())),false,false));
                        if(result.size()==200)return result;
                    }
                    line++;
                }
            }
        }
        result.sort(Comparator.comparing(h->!h.definition));
        return result;
    }
    private boolean members(String name,String op,FileIndex local,Map<String,Item> out){
        String type=name;
        if(!op.equals("::")){
            type=local==null?null:local.objects.get(name);
            if(type==null)for(FileIndex file:files.values()){
                type=file.objects.get(name);
                if(type!=null)break;
            }
            if(type==null)return false;
        }
        Set<String> seen=new HashSet<>();
        Deque<String> queue=new ArrayDeque<>();
        queue.add(type);
        boolean found=false;
        while(!queue.isEmpty()&&seen.size()<32){
            String key=queue.remove();
            if(!seen.add(key))continue;
            for(FileIndex file:files.values()){
                Type record=file.types.get(key);
                if(record==null)continue;
                found=true;
                for(Hit hit:record.members)out.putIfAbsent(hit.word,new Item(hit.word,hit.detail,hit.function));
                queue.addAll(record.bases);
            }
        }
        return found;
    }
    Result suggest(String source,String current,int cursor){
        Result none=new Result(cursor,cursor,Collections.emptyList());
        if(cursor<0||cursor>source.length())return none;
        int line=source.lastIndexOf('\n',cursor-1)+1;
        String before=source.substring(line,cursor);
        Matcher include=INCLUDE.matcher(before);
        FileIndex local=files.get(current);
        String code=local==null?mask(source):local.code;
        if(include.matches()&&code.charAt(line+before.indexOf('#'))=='#'){
            String prefix=include.group(2);
            char end=include.group(1).equals("<")?'>':'"';
            if(cursor<source.length()&&source.charAt(cursor)!=end&&source.charAt(cursor)!='\n'&&source.charAt(cursor)!='\r')return none;
            boolean closed=cursor<source.length()&&source.charAt(cursor)==end;
            List<Item> items=new ArrayList<>();
            for(String header:headers)if(header.regionMatches(true,0,prefix,0,prefix.length())&&items.size()<8)
                items.add(new Item(header,"头文件",closed?header:header+end,0));
            return new Result(cursor-prefix.length(),cursor,items);
        }
        if(cursor==0||cursor<source.length()&&part(source.charAt(cursor)))return none;
        int start=cursor;
        while(start>line&&part(source.charAt(start-1)))start--;
        String prefix=source.substring(start,cursor);
        if(!code.regionMatches(start,prefix,0,prefix.length()))return none;
        Matcher owner=MEMBER.matcher(code.substring(Math.max(line,start-100),start));
        boolean member=owner.find();
        if(prefix.isEmpty()&&!member||!prefix.isEmpty()&&!WORD.matcher(prefix).matches())return none;
        Map<String,Item> choices=new LinkedHashMap<>();
        if(member&&owner.group(1).matches("Serial[012]?"))choices.putAll(SERIAL);
        else if(member&&owner.group(1).equals("ESP"))choices.putAll(ESP);
        else if(!member||!members(owner.group(1),owner.group(2),local,choices)){
            if(!member)choices.putAll(CORE);
            for(FileIndex f:files.values()){
                for(Hit hit:f.symbols){
                    if(choices.size()>256||!hit.word.startsWith(prefix))continue;
                    String detail=hit.function?hit.detail:hit.path.equals(current)?"当前文件":"工程";
                    choices.putIfAbsent(hit.word,new Item(hit.word,detail,hit.function));
                }
            }
            if(!member)for(Item item:CppCompletions.suggest(source,cursor,true).items)choices.putIfAbsent(item.label,item);
        }
        List<Item> matches=new ArrayList<>();
        for(Item item:choices.values()){
            if(!item.label.startsWith(prefix)||item.label.equals(prefix)&&!item.insert.endsWith("()"))continue;
            matches.add(item);
        }
        matches.sort(Comparator.comparingInt((Item i)->i.label.length()).thenComparing(i->i.label));
        return new Result(start,cursor,matches.subList(0,Math.min(8,matches.size())));
    }
}
