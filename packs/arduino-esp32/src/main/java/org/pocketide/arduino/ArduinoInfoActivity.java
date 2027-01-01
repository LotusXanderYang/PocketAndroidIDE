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
        text.setText("Arduino ESP32-S3 语言包\n\n.ino 草图与 C++ 多文件工程 · 4 MiB Quad Flash · PSRAM 关闭\n\n请在主 IDE 的“语言包”中验证并启用。选择“文件 → 新建 Arduino 工程”开始编写程序，在“工程设置”中调整编译选项。USB 授权、烧录和串口由主 IDE 管理。");
        content.addView(text);
        Button open=new Button(this);open.setText("打开主 IDE");open.setMinHeight(pad*3);
        open.setOnClickListener(v->{try{startActivity(new Intent().setClassName("com.example.pocketandroidide","com.example.pocketpythonide.IdeActivity"));}
            catch(ActivityNotFoundException missing){Toast.makeText(this,"请先安装 Pocket Android IDE",Toast.LENGTH_LONG).show();}});
        content.addView(open);
        Button clear=new Button(this);clear.setText("清空增量编译缓存");clear.setMinHeight(pad*3);
        clear.setOnClickListener(v->{
            clear.setEnabled(false);
            new Thread(()->{
                boolean ok;
                try{
                    new org.pocketide.esp32.ObjectCache(getCacheDir(),"").clear();
                    ok=true;
                }catch(java.io.IOException error){ok=false;}
                String message=ok?"缓存已清空，工程源码和工具链已保留":"清空失败，请稍后重试";
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    clear.setEnabled(true);
                    Toast.makeText(this,message,Toast.LENGTH_LONG).show();
                });
            },"clear-object-cache").start();
        });
        content.addView(clear);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.addView(content);setContentView(scroll);
    }
}
