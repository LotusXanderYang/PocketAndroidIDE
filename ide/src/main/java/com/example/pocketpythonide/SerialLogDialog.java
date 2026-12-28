package com.example.pocketpythonide;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.InputFilter;
import android.widget.*;
import com.example.pocketpythonide.ide.R;
import org.pocketide.esp32.SerialLog;
import java.nio.charset.StandardCharsets;

/** Always export the previewed snapshot, even while the USB worker continues receiving. */
final class SerialLogDialog {
    private final Context context;
    private final SerialLog log;
    private final PlotExport writer;
    private SerialLog.Snapshot capture;
    private byte[] filtered;
    private TextView info,preview;
    private EditText filter;
    private Button text,raw;
    SerialLogDialog(Context context,SerialLog log,PlotExport writer){
        this.context=context;this.log=log;this.writer=writer;
    }
    private int dp(int n){return Math.round(n*context.getResources().getDisplayMetrics().density);}
    void show(){
        LinearLayout body=new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18),dp(8),dp(18),dp(4));
        info=new TextView(context);info.setTextSize(14);body.addView(info);
        LinearLayout row=new LinearLayout(context);
        filter=new EditText(context);filter.setSingleLine();filter.setTextSize(14);filter.setHint("按行查找，区分大小写");
        filter.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)});
        row.addView(filter,new LinearLayout.LayoutParams(0,-2,1));
        Button find=new Button(context);find.setText("筛选");row.addView(find);
        body.addView(row);
        preview=new TextView(context);preview.setTextSize(13);preview.setTypeface(Typeface.MONOSPACE);
        preview.setTextIsSelectable(true);preview.setPadding(0,dp(8),0,dp(8));body.addView(preview);
        text=new Button(context);body.addView(text);
        raw=new Button(context);raw.setText(R.string.serial_export_raw);body.addView(raw);
        TextView note=new TextView(context);note.setTextSize(13);
        note.setText(R.string.serial_export_note);
        body.addView(note);
        ScrollView scroll=new ScrollView(context);scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(context).setTitle("串口日志").setView(scroll)
                .setNeutralButton("刷新快照",null).setNegativeButton("关闭",null).create();
        find.setOnClickListener(v->render());
        filter.setOnEditorActionListener((v,a,event)->{render();return true;});
        text.setOnClickListener(v->{
            render();
            byte[] snapshot=filtered;
            if(snapshot.length>0)writer.saveLog(false,()->snapshot);
        });
        raw.setOnClickListener(v->writer.saveLog(true,capture::raw));
        filter.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(android.text.Editable e){
                text.setEnabled(false);text.setText("请先点击筛选");
            }
        });
        refresh();dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->refresh());
    }
    private void refresh(){capture=log.snapshot();render();}
    private void render(){
        String keyword=filter.getText().toString();
        filtered=capture.matchingLines(keyword);
        String visible=new String(filtered,StandardCharsets.UTF_8);
        int start=Math.max(0,visible.length()-800);
        if(start>0&&Character.isLowSurrogate(visible.charAt(start)))start++;
        info.setText(context.getString(R.string.serial_export_counts,capture.received,capture.bytes(),
                capture.clippedText?"文本已截取末尾 · ":"",filtered.length));
        preview.setText(capture.received==0?"暂无串口数据，启动监视后再刷新。":
                visible.isEmpty()?"没有匹配的文本":visible.substring(start));
        text.setText(keyword.isEmpty()?"导出显示文本 TXT":"导出筛选结果 TXT");
        text.setEnabled(filtered.length>0);raw.setEnabled(capture.bytes()>0);
    }
}
