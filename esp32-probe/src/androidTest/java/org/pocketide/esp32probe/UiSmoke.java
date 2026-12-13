package org.pocketide.esp32probe;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** No USB actions. Runs against a library-free UI fixture on an x86 emulator. */
public final class UiSmoke extends Instrumentation {
    private int checks;
    private Activity activity;
    private boolean layoutOnly;
    private boolean keyboard;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        layoutOnly = args != null && Boolean.parseBoolean(args.getString("layoutOnly", "false"));
        keyboard = args != null && Boolean.parseBoolean(args.getString("keyboard", "false")); start();
    }
    private void check(boolean condition, String message) {
        checks++; if (!condition) throw new AssertionError(message);
    }
    private View find(View view, String text) {
        if (view instanceof TextView && ((TextView)view).getText().toString().equals(text)) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = find(group.getChildAt(i), text); if (result != null) return result;
            }
        }
        return null;
    }
    private Button findButton(View view, String text) {
        if (view instanceof Button && ((Button)view).getText().toString().equals(text)) return (Button)view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)view;
            for (int i = 0; i < group.getChildCount(); i++) {
                Button result = findButton(group.getChildAt(i), text); if (result != null) return result;
            }
        }
        return null;
    }
    private Button button(String text) { return findButton(activity.getWindow().getDecorView(), text); }
    private EditText editor() { return activity.findViewById(R.id.sketch_editor); }
    private void onUi(Runnable operation) {
        java.util.concurrent.atomic.AtomicReference<Throwable> failed = new java.util.concurrent.atomic.AtomicReference<>();
        super.runOnMainSync(() -> { try { operation.run(); } catch (Throwable error) { failed.set(error); } });
        if (failed.get() != null) throw new AssertionError(failed.get());
    }
    private void settle() {
        java.util.concurrent.CountDownLatch frames = new java.util.concurrent.CountDownLatch(1);
        onUi(() -> activity.getWindow().getDecorView().postOnAnimation(() ->
                activity.getWindow().getDecorView().postOnAnimation(frames::countDown)));
        try { if (!frames.await(3, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("No UI frame"); }
        catch (InterruptedException e) { throw new AssertionError(e); }
        waitForIdleSync();
    }
    private void launch() {
        activity = startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName(getTargetContext(),
                "org.pocketide.esp32probe.ProbeActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        settle();
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            launch();
            if (keyboard && Build.VERSION.SDK_INT >= 30) {
                onUi(() -> {
                    editor().requestFocus();
                    ((android.view.inputmethod.InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE))
                            .showSoftInput(editor(), android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                });
                final boolean[] visible = {false}; long deadline = SystemClock.uptimeMillis() + 5000;
                do {
                    onUi(() -> visible[0] = activity.getWindow().getDecorView().getRootWindowInsets().isVisible(WindowInsets.Type.ime()));
                    if (!visible[0]) SystemClock.sleep(100);
                } while (!visible[0] && SystemClock.uptimeMillis() < deadline);
                check(visible[0], "soft keyboard actually shown");
                settle();
            }
            onUi(() -> {
                check(editor() != null, "editor exists");
                TabWidget tabs = activity.findViewById(android.R.id.tabs);
                check(tabs.getTabCount() == 3, "three workspace panels");
                check(editor().getText().length() > 0, "default or persisted draft loaded");
                float density = activity.getResources().getDisplayMetrics().density;
                for (String label : new String[]{"编译草稿", "烧录固件", "停止任务"}) {
                    Button item = button(label);
                    check(item != null && item.getHeight() >= 48 * density - 1, "48dp action: " + label);
                    int[] at = new int[2]; item.getLocationOnScreen(at);
                    check(at[1] + item.getHeight() <= activity.getWindow().getDecorView().getHeight(), "action visible: " + label);
                }
                View content = activity.findViewById(android.R.id.tabcontent);
                check(content.getHeight() >= 64 * density, "workspace retains usable height");
            });
            if (!layoutOnly) {
                final String marker = "#include <Arduino.h>\n// 中文 UI persistence\nvoid setup() {}\nvoid loop() { delay(1700); }\n";
                onUi(() -> { editor().setText(marker); button("保存草稿").performClick(); });
                try (InputStream in = getTargetContext().openFileInput("sketch.cpp")) {
                    ByteArrayOutputStream data = new ByteArrayOutputStream(); byte[] b = new byte[1024]; int n;
                    while ((n = in.read(b)) != -1) data.write(b, 0, n);
                    check(data.toString("UTF-8").equals(marker), "saved UTF-8 matches editor");
                }
                onUi(() -> activity.finish()); waitForIdleSync(); launch();
                onUi(() -> check(editor().getText().toString().equals(marker), "draft survives activity restart"));
                onUi(() -> { editor().setText(" "); button("编译草稿").performClick(); });
                long deadline = SystemClock.uptimeMillis() + 8000;
                final boolean[] ready = {false};
                do {
                    onUi(() -> ready[0] = button("编译草稿").isEnabled());
                    if (!ready[0]) SystemClock.sleep(100);
                } while (!ready[0] && SystemClock.uptimeMillis() < deadline);
                check(ready[0], "controls recover after rejected empty draft");
                onUi(() -> {
                    check(editor().isEnabled(), "editor enabled after failure");
                    check(editor().getText().toString().equals(" "), "failed compile preserves text");
                    check(find(activity.getWindow().getDecorView(), "编译草稿：失败，详见日志") != null, "failure shown distinctly");
                    editor().setText(marker); button("保存草稿").performClick();
                });
            }
            onUi(() -> ((TabHost)activity.findViewById(android.R.id.tabcontent).getParent().getParent()).setCurrentTab(0));
            waitForIdleSync();
            android.graphics.Bitmap screenshot = getUiAutomation().takeScreenshot();
            check(screenshot != null, "screen capture available");
            try (OutputStream image = new FileOutputStream(new File(getTargetContext().getFilesDir(), "ui-smoke.png"))) {
                screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, image);
            }
            screenshot.recycle();
            result.putString("stream", "UI smoke: " + checks + " checks passed; no native compilation or USB test\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("stream", "UI smoke failed: " + failure + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
