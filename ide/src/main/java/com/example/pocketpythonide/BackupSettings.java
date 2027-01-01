package com.example.pocketpythonide;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.util.*;
import org.json.*;
import org.pocketide.esp32.SerialMonitor;

/** The archive can never select a preference file, URI, workspace or pack. */
final class BackupSettings {
    private final Map<String,SharedPreferences> allowed=new LinkedHashMap<>();
    private static final List<String> EDITOR=Arrays.asList("ide_theme","ide_accent","editor_font_size_sp",
            "editor_font_preset","ide_sidebar_dp","ide_console_dp","ide_console_open",
            "ide_wallpaper_blur","ide_wallpaper_fog","ide_wallpaper_opacity","ide_wallpaper_desaturate",
            "ide_wallpaper_low_power",SyntaxPalette.PREF_LIGHT,SyntaxPalette.PREF_DARK);
    private static final List<String> SERIAL=Arrays.asList("baud","ending","sendHex","receiveHex","timestamp","follow");

    BackupSettings(Context context,SharedPreferences editor){
        for(String key:EDITOR)allowed.put(key,editor);
        for(String key:SERIAL)allowed.put(key,context.getSharedPreferences("arduino_serial",0));
        allowed.put("commands",context.getSharedPreferences("arduino_commands",0));
    }

    JSONObject snapshot() throws JSONException {
        JSONObject out=new JSONObject();
        for(Map.Entry<String,SharedPreferences> item:allowed.entrySet()){
            String key=item.getKey();
            Object value=item.getValue().getAll().get(key);
            if(value!=null)out.put(key,value);
        }
        return out;
    }

    JSONObject export()throws JSONException{
        JSONObject data=snapshot();
        if("imported".equals(data.optString("editor_font_preset")))data.remove("editor_font_preset");
        return data;
    }
    void validate(JSONObject settings)throws Exception{
        for(Iterator<String> keys=settings.keys();keys.hasNext();){
            String key=keys.next();
            Object value=settings.get(key);
            boolean ok=allowed.containsKey(key);
            if(ok)switch(key){
                case "ide_theme": ok=Arrays.asList("dark","light").contains(value);break;
                case "ide_accent": ok=Arrays.asList("forest","clay","indigo").contains(value);break;
                case "editor_font_preset": ok=Arrays.asList("default","light","medium","condensed").contains(value);break;
                case "editor_font_size_sp": ok=range(value,10,32);break;
                case "ide_sidebar_dp": ok=range(value,170,4096);break;
                case "ide_console_dp": ok=range(value,110,420);break;
                case "ide_wallpaper_blur": case "ide_wallpaper_fog": case "ide_wallpaper_opacity":
                case "ide_wallpaper_desaturate": ok=range(value,0,100);break;
                case SyntaxPalette.PREF_LIGHT: case SyntaxPalette.PREF_DARK:
                    JSONObject palette=new JSONObject((String)value);
                    for(String color:SyntaxPalette.KEYS)SyntaxPalette.parse(palette.getString(color));
                    break;
                case "baud": ok=SerialMonitor.BAUDS.contains(value);break;
                case "ending": SerialMonitor.Ending.valueOf((String)value);break;
                case "commands": SerialCommands.decode((String)value);break;
                default: ok=value instanceof Boolean;
            }
            if(!ok)throw new IOException("备份中的设置无效或不受支持");
        }
    }
    private static boolean range(Object v,int min,int max){
        return v instanceof Integer&&(int)v>=min&&(int)v<=max;
    }

    // Only change keys present in the incoming snapshot. Undo also handles absent keys.
    void write(JSONObject selection,JSONObject values)throws Exception{
        Map<SharedPreferences,SharedPreferences.Editor> edits=new LinkedHashMap<>();
        for(Iterator<String> keys=selection.keys();keys.hasNext();){
            String key=keys.next();
            SharedPreferences.Editor edit=edits.computeIfAbsent(allowed.get(key),SharedPreferences::edit);
            Object v=values.opt(key);
            if(v==null)edit.remove(key);
            else if(v instanceof Integer)edit.putInt(key,(int)v);
            else if(v instanceof Boolean)edit.putBoolean(key,(boolean)v);
            else edit.putString(key,(String)v);
        }
        for(SharedPreferences.Editor edit:edits.values())
            if(!edit.commit())throw new IOException("写入设置失败");
    }
}
