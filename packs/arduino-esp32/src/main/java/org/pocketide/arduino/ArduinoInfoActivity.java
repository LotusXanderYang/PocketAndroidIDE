package org.pocketide.arduino;

import android.app.Activity;
import android.content.*;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.*;

public final class ArduinoInfoActivity extends Activity {
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        LinearLayout content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*getResources().getDisplayMetrics().density+.5f);content.setPadding(pad,pad,pad,pad);content.setGravity(Gravity.CENTER_VERTICAL);
        TextView text=new TextView(this);text.setTextSize(18);
        text.setText("Arduino ESP32-S3 语言包\n\n单文件 C++ · 4 MiB Quad Flash · PSRAM 关闭\n\n请在主 IDE 的“语言包”中验证并启用。编译在本语言包中完成，USB 授权、烧录和串口由主 IDE 管理。");
        content.addView(text);
        Button open=new Button(this);open.setText("打开主 IDE");open.setMinHeight(pad*3);
        open.setOnClickListener(v->{try{startActivity(new Intent().setClassName("com.example.pocketandroidide","com.example.pocketpythonide.IdeActivity"));}
            catch(ActivityNotFoundException missing){Toast.makeText(this,"请先安装主 IDE 测试版",Toast.LENGTH_LONG).show();}});
        content.addView(open);ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.addView(content);setContentView(scroll);
    }
}
