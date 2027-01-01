package com.example.pocketpythonide;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputFilter;
import android.widget.*;
import com.example.pocketpythonide.ide.R;
import org.json.*;
import org.pocketide.esp32.SerialMonitor;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;

/** Saved commands fill the editor. Sending remains a separate user action. */
final class SerialCommands {
    private static final int LIMIT=32;
    private final Context context;
    private final SharedPreferences prefs;
    private final List<Item> items=new ArrayList<>();
    private final Consumer<Item> apply;
    private final Item draft;
    static final class Item {
        final String name,text;
        final boolean hex;
        final SerialMonitor.Ending ending;
        Item(String name,String text,boolean hex,SerialMonitor.Ending ending){
            this.name=name;this.text=text;this.hex=hex;this.ending=ending;
        }
        void validate()throws IOException{
            if(name.trim().isEmpty()||name.length()>36)throw new IOException("名称限 1 至 36 个字符");
            if(text.indexOf('\n')>=0||text.indexOf('\r')>=0)throw new IOException("请使用下方选项设置行尾");
            if(text.length()>4096)throw new IOException("命令过长");
            new SerialMonitor.Options(115200,hex,ending,false,false,false).encode(text);
        }
        String mode(){return hex?"HEX":ending==SerialMonitor.Ending.NONE?"文本 · 无行尾":"文本 · "+ending.name();}
    }
    SerialCommands(Context context,String input,SerialMonitor.Options options,Consumer<Item> apply){
        this.context=context;this.apply=apply;
        prefs=context.getSharedPreferences("arduino_commands",Context.MODE_PRIVATE);
        draft=new Item("",input,options.sendHex,options.ending);
    }
    static List<Item> decode(String json)throws IOException,JSONException{
        List<Item> items=new ArrayList<>();
        JSONArray data=new JSONArray(json);
        if(data.length()>LIMIT)throw new IOException("收藏数量超限");
        for(int i=0;i<data.length();i++){
            JSONObject obj=data.getJSONObject(i);
            Item item=new Item(obj.getString("name"),obj.getString("body"),obj.getBoolean("hex"),
                    SerialMonitor.Ending.valueOf(obj.getString("ending")));
            item.validate();items.add(item);
        }
        return items;
    }
    void show(){
        try{
            items.clear();
            items.addAll(decode(prefs.getString("commands","[]")));
        }catch(Exception error){
            Toast.makeText(context,"常用命令读取失败，原记录已保留",Toast.LENGTH_LONG).show();
            return;
        }
        String[] labels=new String[items.size()];
        for(int i=0;i<labels.length;i++)labels[i]=items.get(i).name+" · "+items.get(i).mode();
        AlertDialog.Builder list=new AlertDialog.Builder(context).setTitle("常用命令 · "+items.size()+"/"+LIMIT)
                .setNegativeButton("关闭",null);
        if(items.size()<LIMIT)list.setPositiveButton(draft.text.isEmpty()?"新建命令":"收藏当前输入",(d,w)->edit(-1));
        if(items.isEmpty())list.setMessage("保存常用指令、发送格式和行尾。选择命令后可填入发送框，确认内容后再点发送。");
        else list.setItems(labels,(d,i)->details(i));
        list.show();
    }
    private void persist(){
        JSONArray data=new JSONArray();
        try{
            for(Item item:items)data.put(new JSONObject().put("name",item.name).put("body",item.text)
                    .put("hex",item.hex).put("ending",item.ending.name()));
        }catch(JSONException e){throw new IllegalStateException(e);}
        prefs.edit().putString("commands",data.toString()).apply();
        show();
    }
    private void details(int index){
        Item item=items.get(index);
        String note=draft.text.isEmpty()?"填入后请手动发送。":"填入会替换当前输入，请手动发送。";
        new AlertDialog.Builder(context).setTitle(item.name).setMessage(item.mode()+"\n"+item.text+"\n\n"+note)
                .setPositiveButton("填入发送框",(d,w)->apply.accept(item))
                .setNegativeButton("编辑",(d,w)->edit(index))
                .setNeutralButton("删除",(d,w)->new AlertDialog.Builder(context).setTitle("删除命令？")
                        .setMessage(item.name).setNegativeButton("取消",(a,b)->show())
                        .setPositiveButton("确认删除",(a,b)->{items.remove(index);persist();}).show()).show();
    }
    private void edit(int index){
        Item item=index<0?draft:items.get(index);
        LinearLayout body=new LinearLayout(context);body.setOrientation(LinearLayout.VERTICAL);
        int pad=Math.round(18*context.getResources().getDisplayMetrics().density);
        body.setPadding(pad,pad/2,pad,pad/2);
        EditText name=new EditText(context);name.setHint("命令名称");name.setSingleLine();
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(36)});name.setText(item.name);body.addView(name);
        EditText input=new EditText(context);input.setHint("要发送的内容");input.setSingleLine();input.setText(item.text);body.addView(input);
        CheckBox hex=new CheckBox(context);hex.setText(R.string.serial_command_hex);hex.setChecked(item.hex);body.addView(hex);
        Spinner ending=new Spinner(context,Spinner.MODE_DIALOG);
        ending.setAdapter(ArrayAdapter.createFromResource(context,R.array.serial_endings,android.R.layout.simple_spinner_dropdown_item));
        ending.setContentDescription(context.getString(R.string.serial_ending));
        ending.setSelection(item.ending.ordinal());ending.setEnabled(!item.hex);
        hex.setOnCheckedChangeListener((v,on)->ending.setEnabled(!on));body.addView(ending);
        TextView note=new TextView(context);note.setText(R.string.serial_command_notice);
        body.addView(note);
        ScrollView scroll=new ScrollView(context);scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(context).setTitle(index<0?"新建命令":"编辑命令").setView(scroll)
                .setNegativeButton("取消",null).setPositiveButton("保存命令",null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String title=name.getText().toString().trim();
            if(title.isEmpty()){name.setError("请填写命令名称");return;}
            for(int i=0;i<items.size();i++)if(i!=index&&items.get(i).name.equalsIgnoreCase(title)){
                name.setError("已有同名命令");return;
            }
            Item changed=new Item(title,input.getText().toString(),hex.isChecked(),
                    SerialMonitor.Ending.values()[ending.getSelectedItemPosition()]);
            try{changed.validate();}catch(IOException invalid){input.setError(invalid.getMessage());return;}
            if(index<0)items.add(changed);else items.set(index,changed);
            dialog.dismiss();persist();
        });
    }
}
