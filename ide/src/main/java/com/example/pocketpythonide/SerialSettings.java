package com.example.pocketpythonide;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.ViewGroup;
import android.widget.*;
import com.example.pocketpythonide.ide.R;
import java.util.function.Consumer;
import org.pocketide.esp32.SerialMonitor;
import org.pocketide.esp32.SerialMonitor.Ending;
import org.pocketide.esp32.SerialMonitor.Options;

/** Local monitor preferences. Never stored in the sketch or passed to a compiler pack. */
final class SerialSettings {
    private final Context context;
    private final SharedPreferences prefs;

    SerialSettings(Context context) {
        this.context=context;
        prefs=context.getSharedPreferences("arduino_serial",Context.MODE_PRIVATE);
    }

    Options selectCommand(SerialCommands.Item item){
        SharedPreferences.Editor next=prefs.edit().putBoolean("sendHex",item.hex);
        if(!item.hex)next.putString("ending",item.ending.name());
        next.apply();
        return read();
    }

    Options read(){
        Ending ending;
        try { ending=Ending.valueOf(prefs.getString("ending","LF")); }
        catch(IllegalArgumentException invalid){ ending=Ending.LF; }
        return new Options(prefs.getInt("baud",SerialMonitor.DEFAULT_BAUD),prefs.getBoolean("sendHex",false),
                ending,prefs.getBoolean("receiveHex",false),prefs.getBoolean("timestamp",false),prefs.getBoolean("follow",true));
    }

    private int dp(int value){return Math.round(value*context.getResources().getDisplayMetrics().density);}
    private Spinner choice(LinearLayout body,int title,Object[] values,int selected){
        LinearLayout row=new LinearLayout(context);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView label=new TextView(context);label.setText(title);label.setTextSize(15);
        row.addView(label,new LinearLayout.LayoutParams(dp(84),ViewGroup.LayoutParams.WRAP_CONTENT));
        Spinner picker=new Spinner(context,Spinner.MODE_DIALOG);
        picker.setPrompt(context.getString(title));picker.setContentDescription(context.getString(title));
        ArrayAdapter<Object> adapter=new ArrayAdapter<>(context,android.R.layout.simple_spinner_item,values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        picker.setAdapter(adapter);picker.setSelection(selected);picker.setMinimumHeight(dp(48));
        row.addView(picker,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        body.addView(row);
        return picker;
    }

    private CheckBox toggle(LinearLayout body,int title,boolean selected){
        CheckBox box=new CheckBox(context);
        box.setText(title);box.setChecked(selected);box.setMinHeight(dp(48));body.addView(box);
        return box;
    }

    void show(Options current,Consumer<Options> apply){
        LinearLayout body=new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(20),dp(6),dp(16),dp(8));
        Spinner baud=choice(body,R.string.serial_baud,SerialMonitor.BAUDS.toArray(),SerialMonitor.BAUDS.indexOf(current.baud));
        String[] formats=context.getResources().getStringArray(R.array.serial_formats);
        Spinner receive=choice(body,R.string.serial_receive,formats,current.receiveHex?1:0);
        Spinner send=choice(body,R.string.serial_send,formats,current.sendHex?1:0);
        Spinner ending=choice(body,R.string.serial_ending,
                context.getResources().getStringArray(R.array.serial_endings),current.ending.ordinal());
        TextView note=new TextView(context);note.setTextSize(13);
        Runnable refresh=()->{
            boolean hex=send.getSelectedItemPosition()==1;
            ending.setEnabled(!hex);
            note.setText(hex?R.string.serial_hex_help:R.string.serial_text_help);
        };
        send.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            @Override public void onItemSelected(AdapterView<?> parent,android.view.View view,int index,long id){refresh.run();}
            @Override public void onNothingSelected(AdapterView<?> parent){}
        });
        refresh.run();
        body.addView(note);
        CheckBox stamp=toggle(body,R.string.serial_timestamp,current.timestamp);
        CheckBox follow=toggle(body,R.string.serial_follow,current.follow);
        TextView help=new TextView(context);help.setText(R.string.serial_baud_help);help.setTextSize(13);body.addView(help);
        ScrollView scroll=new ScrollView(context);scroll.addView(body);
        new AlertDialog.Builder(context).setTitle(R.string.serial_settings).setView(scroll)
                .setNegativeButton(android.R.string.cancel,null)
                .setNeutralButton(R.string.serial_defaults,(d,w)->{
                    prefs.edit().clear().apply();apply.accept(read());
                })
                .setPositiveButton(R.string.serial_apply,(d,w)->{
                    prefs.edit().putInt("baud",(Integer)baud.getSelectedItem())
                            .putBoolean("receiveHex",receive.getSelectedItemPosition()==1)
                            .putBoolean("sendHex",send.getSelectedItemPosition()==1)
                            .putString("ending",Ending.values()[ending.getSelectedItemPosition()].name())
                            .putBoolean("timestamp",stamp.isChecked()).putBoolean("follow",follow.isChecked())
                            .remove("reconnect").apply();
                    apply.accept(read());
                }).show();
    }
}
