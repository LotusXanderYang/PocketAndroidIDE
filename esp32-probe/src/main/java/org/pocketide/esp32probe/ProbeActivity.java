package org.pocketide.esp32probe;

import org.pocketide.esp32.*;

import android.app.*;
import android.content.*;
import android.hardware.usb.*;
import android.net.Uri;
import android.os.*;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.util.AtomicFile;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Separate ESP32 laboratory app; shared IDE integration follows the device proof. */
public final class ProbeActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final List<Button> controls = new ArrayList<>();
    private final List<UsbDevice> devices = new ArrayList<>();
    private UsbManager usb;
    private Spinner selector;
    private TextView status, log, draftState, firmwareState, diagnosticText;
    private ProgressBar progress;
    private EditText sendText, editor;
    private Button sendButton, cancelButton, jumpButton;
    private TabHost tabs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable autosave = () -> saveDraft(false);
    private AtomicFile draftFile;
    private String savedSource, pendingExport;
    private SketchSource.Diagnostic diagnostic;
    private final FirmwareSelection selection = new FirmwareSelection();
    private volatile SerialTransport active;
    private volatile String outgoing;
    private volatile boolean monitoring, destroyed;
    private boolean busy;
    private String selectedName;
    private volatile NativeCompiler compiler;
    private volatile String stopReason;
    private final String permissionAction = "org.pocketide.esp32probe.USB_PERMISSION";
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(intent.getAction())) {
                UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (device != null && device.getDeviceName().equals(selectedName)) {
                    stopTask("设备已拔出"); append("设备已拔出。若正在写入，请重新完整烧录。");
                }
                if (!busy) scan();
            } else if (permissionAction.equals(intent.getAction())) {
                UsbDevice selected = currentDevice();
                append(selected != null && usb.hasPermission(selected)
                        ? "USB 已授权，请重新点击所需操作。" : "USB 授权未通过或设备已断开。");
            } else if (!busy) scan();
        }
    };
    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        usb = (UsbManager) getSystemService(USB_SERVICE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12); root.setPadding(pad, pad, pad, pad);
        root.setFitsSystemWindows(true);
        TextView heading = text("ESP32-S3", 18); root.addView(heading);
        status = text("就绪", 16); status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(status);
        firmwareState = text("未选择固件，请编译草稿或导入固件", 14); root.addView(firmwareState);
        LinearLayout actions = row(root);
        button(actions, "编译草稿", this::compileDraft);
        button(actions, "烧录固件", this::confirmFlash);
        cancelButton = new Button(this); cancelButton.setText("停止任务");
        cancelButton.setMinHeight(dp(48)); cancelButton.setEnabled(false);
        cancelButton.setOnClickListener(v -> stopTask("主动停止")); addButton(actions, cancelButton);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); root.addView(progress);

        tabs = new TabHost(this);
        LinearLayout tabLayout = new LinearLayout(this); tabLayout.setOrientation(LinearLayout.VERTICAL);
        TabWidget bar = new TabWidget(this); bar.setId(android.R.id.tabs); tabLayout.addView(bar);
        FrameLayout content = new FrameLayout(this); content.setId(android.R.id.tabcontent);
        tabLayout.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        tabs.addView(tabLayout); tabs.setup(); root.addView(tabs, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout codePanel = panel(content, "code", "草稿");
        LinearLayout devicePanel = panel(content, "device", "设备");
        LinearLayout logPanel = panel(content, "logs", "日志");
        final boolean[] compactMode = {false};
        root.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            // Keyboard/landscape can leave little height. Keep actions and editor usable at large font sizes.
            boolean compact = bottom - top < dp(480);
            if (compactMode[0] == compact) return;
            compactMode[0] = compact;
            // Mutate after this layout traversal, so LinearLayout measures again without stale child heights.
            root.post(() -> {
                if (destroyed) return;
                heading.setVisibility(compact ? View.GONE : View.VISIBLE);
                LinearLayout destination = compact ? devicePanel : root;
                android.view.ViewGroup parent = (android.view.ViewGroup)firmwareState.getParent();
                if (parent != destination) {
                    parent.removeView(firmwareState);
                    destination.addView(firmwareState, compact ? 0 : root.indexOfChild(status) + 1);
                }
            });
        });

        codePanel.addView(text("单文件 Arduino C++ · sketch.cpp", 16));
        codePanel.addView(text("自动保存。自定义函数请先声明再调用；暂不支持额外文件和第三方库。", 14));
        LinearLayout row = row(codePanel);
        button(row, "导入草稿", () -> pickDocument(2));
        button(row, "导出草稿", this::exportDraft);
        row = row(codePanel);
        button(row, "保存草稿", () -> saveDraft(true));
        button(row, "恢复示例", () -> new AlertDialog.Builder(this).setTitle("恢复内置示例？")
                .setMessage("当前草稿会被替换。需要保留时，请先导出草稿。")
                .setNegativeButton("取消", null).setPositiveButton("恢复", (d, w) -> {
                    try { editor.setText(defaultSource()); saveDraft(false); }
                    catch (IOException e) { append("读取示例失败：" + e.getMessage()); }
                }).show());
        draftState = text("", 14); codePanel.addView(draftState);
        editor = new EditText(this); editor.setId(R.id.sketch_editor); editor.setSaveEnabled(false);
        editor.setContentDescription("Arduino C++ 草稿编辑器"); editor.setGravity(android.view.Gravity.TOP);
        editor.setTypeface(Typeface.MONOSPACE); editor.setTextSize(16);
        editor.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setMinLines(12); editor.setMaxLines(20); editor.setHorizontallyScrolling(false);
        editor.setFilters(new InputFilter[]{new InputFilter.LengthFilter(SketchSource.MAX_BYTES)});
        codePanel.addView(editor);
        diagnosticText = text("", 14); diagnosticText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        codePanel.addView(diagnosticText);
        jumpButton = new Button(this); jumpButton.setText("跳到首条错误"); jumpButton.setMinHeight(dp(48));
        jumpButton.setOnClickListener(v -> jumpToError()); jumpButton.setVisibility(View.GONE); codePanel.addView(jumpButton);

        devicePanel.addView(text("固定配置：S3 · 4 MiB Quad Flash · PSRAM 关闭\n运行固件启用 USB-OTG CDC，下载通道以芯片识别结果为准。", 16));
        devicePanel.addView(text("连接开发板 Type-C 口。按住 BOOT，按一下 RESET，再释放 BOOT。", 16));
        selector = new Spinner(this); selector.setContentDescription("USB 设备");
        devicePanel.addView(selector);
        row = row(devicePanel);
        button(row, "刷新设备", this::scan);
        button(row, "识别芯片", () -> task("识别芯片", device -> {
            try (SerialTransport port = open(device)) {
                append(new EspRom(port, cancelled::get).identify());
            }
        }));
        row = row(devicePanel);
        button(row, "导入合并固件", () -> pickDocument(1));
        button(row, "串口监视", this::monitor);
        devicePanel.addView(text("串口发送内容（UTF-8，自动追加 LF）", 14));
        row = row(devicePanel);
        sendText = new EditText(this); sendText.setSingleLine(true);
        sendText.setHint("输入后点击发送"); sendText.setContentDescription("串口发送内容");
        row.addView(sendText, new LinearLayout.LayoutParams(0, -2, 1));
        sendButton = new Button(this); sendButton.setText("发送"); sendButton.setEnabled(false);
        sendButton.setOnClickListener(v -> {
            String value = sendText.getText().toString();
            if (!monitoring || value.getBytes(StandardCharsets.UTF_8).length > 1024 || outgoing != null) {
                append("请在监视状态发送不超过 1024 字节的内容，等待上一条发送完成。"); return;
            }
            outgoing = value + "\n";
        });
        row.addView(sendButton);
        row = row(logPanel);
        button(row, "复制日志", () -> {
            ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("ESP32 日志", log.getText()));
            Toast.makeText(this, "日志已复制", Toast.LENGTH_SHORT).show();
        });
        log = text("", 14); log.setTextIsSelectable(true);
        log.setTypeface(Typeface.MONOSPACE); log.setMinHeight(dp(200)); logPanel.addView(log);
        setContentView(root);
        draftFile = new AtomicFile(new File(getFilesDir(), "sketch.cpp"));
        String initial;
        try {
            if (savedInstanceState != null && savedInstanceState.containsKey("draft")) initial = savedInstanceState.getString("draft");
            else if (draftFile.getBaseFile().exists() || new File(draftFile.getBaseFile() + ".bak").exists()) {
                try (InputStream input = draftFile.openRead()) { initial = SketchSource.read(input); }
            } else initial = defaultSource();
        } catch (IOException e) { initial = ""; append("草稿读取失败，原文件保留：" + e.getMessage()); }
        editor.setText(initial); savedSource = savedInstanceState == null ? initial : null;
        draftState.setText("修改后自动保存到本机；编译前会先保存");
        editor.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                selection.edited(); firmwareState.setText("草稿已修改，请重新编译");
                diagnostic = null; diagnosticText.setText(""); jumpButton.setVisibility(View.GONE);
                draftState.setText("草稿已修改，等待自动保存"); ui.removeCallbacks(autosave); ui.postDelayed(autosave, 500);
            }
            public void afterTextChanged(Editable s) { }
        });
        if (savedInstanceState != null) {
            pendingExport = savedInstanceState.getString("export");
            log.setText(savedInstanceState.getString("logs", ""));
            editor.setSelection(Math.min(initial.length(), Math.max(0, savedInstanceState.getInt("cursor"))));
            tabs.setCurrentTab(Math.max(0, Math.min(2, savedInstanceState.getInt("tab"))));
            append("页面已重建，草稿已恢复；需要重新编译或导入固件。");
        }
        IntentFilter filter = new IntentFilter(permissionAction);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerLegacyReceiver(filter);
        scan();
    }
    private LinearLayout panel(FrameLayout content, String tag, String label) {
        ScrollView scroll = new ScrollView(this); scroll.setId(View.generateViewId()); scroll.setFillViewport(true);
        LinearLayout body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL); body.setPadding(0, dp(8), 0, dp(12));
        scroll.addView(body); content.addView(scroll);
        Button indicator = new Button(this); indicator.setText(label); indicator.setAllCaps(false);
        indicator.setTextSize(16); indicator.setMinHeight(dp(48)); indicator.setTextColor(0xff202124);
        indicator.setBackgroundResource(R.drawable.workspace_tab);
        tabs.addTab(tabs.newTabSpec(tag).setIndicator(indicator).setContent(scroll.getId()));
        return body;
    }
    private String defaultSource() throws IOException {
        try (InputStream in = getAssets().open("EditableSketch.cpp")) { return SketchSource.read(in); }
    }
    private boolean saveDraft(boolean force) {
        ui.removeCallbacks(autosave);
        try {
            String source = SketchSource.normalize(editor.getText().toString());
            if (!force && source.equals(savedSource)) return true;
            FileOutputStream out = null;
            try {
                out = draftFile.startWrite(); out.write(source.getBytes(StandardCharsets.UTF_8)); draftFile.finishWrite(out);
            } catch (IOException e) { if (out != null) draftFile.failWrite(out); throw e; }
            savedSource = source; draftState.setText("草稿已保存到本机"); return true;
        } catch (IOException e) { draftState.setText(getString(R.string.draft_save_failed, e.getMessage())); return false; }
    }
    private void compileDraft() {
        if (busy) return;
        selection.clear(); firmwareState.setText("正在准备草稿，旧固件已取消选择");
        if (!saveDraft(true)) { tabs.setCurrentTabByTag("code"); return; }
        final String snapshot = editor.getText().toString();
        final long revision = selection.revision();
        diagnostic = null; diagnosticText.setText(""); jumpButton.setVisibility(View.GONE);
        begin("编译草稿", () -> {
            NativeCompiler current = new NativeCompiler(this, cancelled::get, this::append); compiler = current;
            try {
                MergedFirmware result = current.compile(snapshot);
                runOnUiThread(() -> {
                    if (!destroyed && !cancelled.get() && selection.selectBuilt(result, revision)) {
                        firmwareState.setText(getString(R.string.draft_firmware_selected, result.sha256.substring(0, 12)));
                        append("已选中刚编译的固件，可以进入下载模式并烧录。");
                    }
                });
            } finally { compiler = null; }
        });
    }
    private void jumpToError() {
        if (diagnostic == null || busy) return;
        tabs.setCurrentTabByTag("code"); editor.requestFocus();
        editor.setSelection(diagnostic.lineOffset(editor.getText().toString()));
    }
    private void pickDocument(int request) {
        if (busy || !saveDraft(false)) return;
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                    .addCategory(Intent.CATEGORY_OPENABLE), request);
        } catch (ActivityNotFoundException e) { append("系统未提供文件选择器"); }
    }
    private void exportDraft() {
        if (busy || !saveDraft(true)) return;
        try {
            pendingExport = SketchSource.normalize(editor.getText().toString());
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/x-c++src")
                    .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "sketch.cpp"), 3);
        } catch (IOException | ActivityNotFoundException e) { pendingExport = null; append("无法导出草稿：" + e.getMessage()); }
    }
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerLegacyReceiver(IntentFilter filter) {
        // API 26-32 has no NOT_EXPORTED flag. A manifest signature permission restricts
        // the custom callback to this signer; system USB broadcasts remain accepted.
        // API 33+ uses RECEIVER_NOT_EXPORTED in onCreate instead.
        registerReceiver(receiver, filter, "org.pocketide.esp32probe.USB_INTERNAL", null);
    }
    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }
    private TextView text(String value, int size) {
        TextView result = new TextView(this); result.setText(value); result.setTextSize(size);
        result.setTextColor(0xff202124); result.setPadding(0, dp(4), 0, dp(4)); return result;
    }
    private LinearLayout row(LinearLayout root) {
        LinearLayout row = new LinearLayout(this); row.setPadding(0, dp(4), 0, dp(4)); root.addView(row); return row;
    }
    private void button(LinearLayout parent, String label, Runnable action) {
        Button button = new Button(this); button.setText(label); button.setMinHeight(dp(48));
        button.setOnClickListener(v -> action.run()); controls.add(button);
        addButton(parent, button);
    }
    private void addButton(LinearLayout parent, Button button) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(dp(4), 0, dp(4), 0); parent.addView(button, params);
    }
    private void append(String message) {
        appendLog(message + "\n");
    }
    private void appendLog(String message) {
        runOnUiThread(() -> {
            if (destroyed) return;
            String value = log.getText() + message;
            log.setText(value.length() > 24000 ? value.substring(value.length() - 24000) : value);
        });
    }
    private void setBusy(boolean value) {
        busy = value; selector.setEnabled(!value);
        for (Button b : controls) b.setEnabled(!value);
        editor.setEnabled(!value); jumpButton.setEnabled(!value);
        cancelButton.setEnabled(value); sendButton.setEnabled(value && monitoring);
        if (!value) { selectedName = null; progress.setIndeterminate(false); }
    }
    private void scan() {
        devices.clear(); devices.addAll(usb.getDeviceList().values());
        devices.sort(Comparator.comparing(UsbDevice::getDeviceName));
        List<String> labels = new ArrayList<>();
        for (UsbDevice device : devices) {
            labels.add(String.format(Locale.ROOT, "%04x:%04x %s · %s", device.getVendorId(),
                    device.getProductId(), device.getDeviceName(),
                    UsbCdcTransport.candidate(device) ? "原生 CDC 候选" : "不支持的接口"));
        }
        if (labels.isEmpty()) labels.add("未发现 USB 设备");
        selector.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
        append("USB 设备数：" + devices.size());
    }
    private UsbDevice currentDevice() {
        int index = selector.getSelectedItemPosition();
        if (index < 0 || index >= devices.size()) return null;
        UsbDevice old = devices.get(index);
        return usb.getDeviceList().get(old.getDeviceName());
    }
    private interface DeviceTask { void run(UsbDevice device) throws Exception; }
    private void task(String title, DeviceTask body) {
        if (busy) return;
        UsbDevice device = currentDevice();
        if (device == null) { append("请连接开发板并刷新设备。"); return; }
        if (!UsbCdcTransport.candidate(device)) { append("当前接口不是 Espressif 原生 CDC，请进入 ROM 下载模式。"); return; }
        if (!usb.hasPermission(device)) {
            Intent callback = new Intent(permissionAction).setPackage(getPackageName());
            usb.requestPermission(device, PendingIntent.getBroadcast(this, 0, callback,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            return;
        }
        selectedName = device.getDeviceName();
        begin(title, () -> body.run(device));
    }
    private interface Job { void run() throws Exception; }
    private void begin(String title, Job job) {
        if (busy || destroyed) return;
        stopReason = null;
        cancelled.set(false); setBusy(true); status.setText(title); progress.setIndeterminate(true);
        tabs.setCurrentTabByTag("logs");
        worker.execute(() -> {
            boolean succeeded = false;
            try { job.run(); succeeded = !cancelled.get(); }
            catch (Exception e) {
                if (!cancelled.get()) {
                    append("任务未完成：" + e.getMessage()
                            + (title.equals("烧录固件") ? "\n若写入已经开始，现有固件可能不完整，请重新完整烧录。" : ""));
                    SketchSource.Diagnostic error = SketchSource.firstError(String.valueOf(e.getMessage()));
                    if (title.equals("编译草稿") && error != null) runOnUiThread(() -> {
                        if (destroyed) return;
                        diagnostic = error;
                        diagnosticText.setText(getString(R.string.draft_diagnostic, error.line, error.column, error.message));
                        jumpButton.setVisibility(View.VISIBLE);
                        append("草稿第 " + error.line + " 行有错误，请切换到草稿并点击“跳到首条错误”。");
                    });
                }
            }
            finally {
                if (cancelled.get()) append((title.startsWith("串口监视") ? "串口监视已停止。" : "任务已停止：" + title)
                        + (stopReason == null ? "" : "（" + stopReason + "）")
                        + (title.equals("烧录固件") ? "\n若写入已经开始，请重新完整烧录。" : ""));
                SerialTransport port = active; active = null;
                if (port != null) try { port.close(); } catch (Exception ignored) { }
                monitoring = false; outgoing = null;
                String finalStatus = cancelled.get() ? "已停止" : succeeded ? "已完成" : "失败，详见日志";
                runOnUiThread(() -> {
                    if (!destroyed) {
                        setBusy(false); status.setText(getString(R.string.task_result, title, finalStatus));
                        if (selection.get() == null && (title.equals("编译草稿") || title.equals("校验导入固件")))
                            firmwareState.setText("未选择固件，请重新编译或导入");
                    }
                });
            }
        });
    }
    private SerialTransport open(UsbDevice device) throws IOException {
        if (cancelled.get()) throw new IOException("已取消");
        SerialTransport port = new UsbCdcTransport(usb, device);
        active = port;
        if (cancelled.get()) { port.close(); throw new IOException("已取消"); }
        return port;
    }
    private void stopTask(String reason) {
        if (!busy) return;
        if (cancelled.compareAndSet(false, true)) stopReason = reason;
        NativeCompiler current = compiler;
        if (current != null) current.cancel();
        SerialTransport port = active;
        if (port != null) try { port.close(); } catch (Exception ignored) { }
    }
    @Override protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        if (result != RESULT_OK || intent == null || busy) { if (request == 3) pendingExport = null; return; }
        Uri uri = intent.getData();
        if (uri == null) return;
        if (request == 2) {
            begin("导入草稿", () -> {
                final String source;
                try (InputStream input = getContentResolver().openInputStream(uri)) {
                    if (input == null) throw new IOException("无法读取草稿");
                    source = SketchSource.read(input);
                }
                runOnUiThread(() -> {
                    if (destroyed || cancelled.get()) return;
                    editor.setText(source); saveDraft(false); tabs.setCurrentTabByTag("code");
                    append("草稿已导入；旧固件已取消选择，请重新编译。");
                });
            });
            return;
        }
        if (request == 3) {
            final String source = pendingExport; pendingExport = null;
            if (source == null) { append("导出内容已失效，请重新导出草稿。"); return; }
            begin("导出草稿", () -> {
                try (OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) throw new IOException("无法写入草稿");
                    output.write(source.getBytes(StandardCharsets.UTF_8));
                }
                append("草稿已导出为 UTF-8 C++ 文件。");
            });
            return;
        }
        if (request != 1) return;
        selection.clear(); firmwareState.setText("正在校验导入固件，旧固件已取消选择");
        begin("校验导入固件", () -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("无法读取固件");
                ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int n;
                while ((n = in.read(buffer)) != -1) {
                    if (cancelled.get()) throw new IOException("导入已取消");
                    if (out.size() + n > 16 * 1024 * 1024) throw new IOException("固件超过 16 MiB");
                    out.write(buffer, 0, n);
                }
                MergedFirmware checked = new MergedFirmware(out.toByteArray());
                if (cancelled.get()) throw new IOException("导入已取消");
                runOnUiThread(() -> {
                    if (destroyed || cancelled.get()) return;
                    selection.selectImported(checked); firmwareState.setText(getString(R.string.imported_firmware_selected, checked.sha256.substring(0, 12)));
                });
                append("固件校验通过：" + checked.length() + " 字节\nSHA-256 " + checked.sha256);
            }
        });
    }
    private void confirmFlash() {
        if (busy) return;
        final MergedFirmware snapshot = selection.get();
        final UsbDevice selected = currentDevice();
        if (snapshot == null) { append("请先编译当前草稿或导入合并固件。"); tabs.setCurrentTabByTag("logs"); return; }
        if (selected == null) { append("请先选择设备。"); return; }
        new AlertDialog.Builder(this).setTitle("烧录到所选 ESP32-S3")
                .setMessage("设备：" + selected.getDeviceName() + "\n覆盖地址 0 至 " + snapshot.length()
                        + "，包括此范围内的现有分区数据。\nSHA-256：" + snapshot.sha256
                        + "\n写入中断后需重新烧录。继续？")
                .setNegativeButton("取消", null).setPositiveButton("烧录", (d, w) -> {
                    if (selection.get() != snapshot) { append("草稿或固件已变化，请重新编译或导入固件。"); return; }
                    UsbDevice now = currentDevice();
                    if (now == null || !now.getDeviceName().equals(selected.getDeviceName())) {
                        append("设备已经变化，请重新选择。"); return;
                    }
                    task("烧录固件", device -> {
                        try (SerialTransport port = open(device)) {
                            new EspRom(port, cancelled::get).flash(snapshot, (stage, done, total) -> {
                                runOnUiThread(() -> {
                                    if (destroyed) return;
                                    status.setText(stage); progress.setIndeterminate(done == 0);
                                    progress.setMax(total); progress.setProgress(done);
                                });
                            });
                            append("烧录并校验通过。请按 RESET，再启动串口监视。");
                        }
                    });
                }).show();
    }
    private void monitor() {
        if (busy) return;
        monitoring = true;
        task("串口监视（原生 USB CDC）", device -> {
            try (SerialTransport port = open(device)) {
                byte[] bytes = new byte[4096];
                // Reader preserves split UTF-8 characters between USB transfers.
                java.nio.charset.CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE);
                java.nio.ByteBuffer pending = java.nio.ByteBuffer.allocate(8192);
                java.nio.CharBuffer chars = java.nio.CharBuffer.allocate(8192);
                StringBuilder display = new StringBuilder();
                long lastDisplay = 0;
                try { while (!cancelled.get()) {
                    String send = outgoing;
                    if (send != null) { port.write(send.getBytes(StandardCharsets.UTF_8), 1000); outgoing = null; }
                    int n = port.read(bytes, 200);
                    if (n > 0) {
                        pending.put(bytes, 0, n).flip(); chars.clear(); decoder.decode(pending, chars, false);
                        pending.compact(); chars.flip(); display.append(chars);
                        if (display.length() > 24000) display.delete(0, display.length() - 24000);
                    }
                    if (display.length() > 0 && System.nanoTime() - lastDisplay > 100_000_000L) {
                        appendLog(display.toString()); display.setLength(0); lastDisplay = System.nanoTime();
                    }
                } } finally { if (display.length() > 0) appendLog(display.toString()); }
            }
        });
        if (!busy) monitoring = false;
    }
    @Override protected void onStop() {
        saveDraft(false); stopTask("应用退到后台"); super.onStop();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("draft", editor.getText().toString()); state.putInt("cursor", editor.getSelectionStart());
        state.putString("export", pendingExport); state.putString("logs", log.getText().toString());
        state.putInt("tab", tabs.getCurrentTab()); super.onSaveInstanceState(state);
    }
    @Override protected void onDestroy() {
        destroyed = true; ui.removeCallbacks(autosave); stopTask("页面已关闭"); worker.shutdownNow(); unregisterReceiver(receiver); super.onDestroy();
    }
}
