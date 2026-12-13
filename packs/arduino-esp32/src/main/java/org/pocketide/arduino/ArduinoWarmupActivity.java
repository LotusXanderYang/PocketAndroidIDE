package org.pocketide.arduino;
import android.app.Activity;
import android.os.Bundle;
/** Same cold-bind fallback as other packs; no code execution or device action. */
public final class ArduinoWarmupActivity extends Activity {
    @Override public void onCreate(Bundle state){super.onCreate(state);finish();}
}
