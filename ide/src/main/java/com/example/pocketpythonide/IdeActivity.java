package com.example.pocketpythonide;

import android.app.AlertDialog;
import android.view.View;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.List;
import org.pocketide.esp32.SketchProject;

/** Lightweight editor host for explicitly enabled and verified API v1 packs. */
public final class IdeActivity extends WorkbenchActivity {
    private PackRegistry packs;
    private DebugPanel debugPanel;
    private EmbeddedPanel embeddedPanel;
    private final ArduinoProjectActions projectActions = new ArduinoProjectActions(this);
    private final BackupActions backups = new BackupActions(this);
    private final ArduinoEditorIndex arduinoIndex=new ArduinoEditorIndex();
    private Thread packValidationThread;
    private volatile boolean validationStopped;
    PackRegistry.Descriptor embeddedPack() {
        PackRegistry.Descriptor pack=registry().enabled();
        return EmbeddedProfile.declared(pack)&&registry().verified(org.pocketide.pack.embedded.v1.EmbeddedContract.CAPABILITY)?pack:null;
    }
    @Override protected boolean embeddedWorkspace(){return embeddedPack()!=null;}
    boolean supportsIno(){return EmbeddedProfile.ino(embeddedPack());}
    boolean supportsC(){return EmbeddedProfile.cSources(embeddedPack());}
    PackRegistry.Descriptor boardLibraryPack(){
        PackRegistry.Descriptor pack=embeddedPack();
        return EmbeddedProfile.boardLibraries(pack)?pack:null;
    }
    boolean supportsPartition(org.pocketide.esp32.S3Partition layout){return EmbeddedProfile.supports(embeddedPack(),layout);}
    boolean supportsProjectLibraries(){return EmbeddedProfile.libraries(embeddedPack());}
    private String projectPreference(){ return "arduino_project:" + currentWorkspaceKey(); }
    @Override protected boolean projectMode(){
        return EmbeddedProfile.projects(embeddedPack()) && getPreferences(0).getBoolean(projectPreference(),false);
    }
    @Override protected void addSourceActions(android.view.Menu menu,String path){
        WorkspaceFiles tree=currentFolderTree();
        if(tree!=null&&tree.isLocal()&&projectMode()&&ArduinoProjectFiles.editable(path))
            menu.add("移动或重命名").setEnabled(!editorTaskActive()&&(embeddedPanel==null||!embeddedPanel.active()))
                    .setOnMenuItemClickListener(item->{projectActions.moveFile(tree,path);return true;});
    }
    @Override protected void addBuildOptions(android.view.Menu menu){
        if (!EmbeddedProfile.projects(embeddedPack())) return;
        boolean idle=!editorTaskActive() && (embeddedPanel == null || !embeddedPanel.active());
        projectActions.addProjectMenus(menu,idle,EmbeddedProfile.options(embeddedPack()));
        if(SketchProject.accepts(currentFilename()))menu.add("查找符号").setEnabled(idle)
                .setOnMenuItemClickListener(item->{
                    projectActions.lookup(currentFilename(),currentSource(),currentCursor(),projectMode()?currentFolderTree():null);
                    return true;
                });
        menu.add("多文件工程").setCheckable(true).setChecked(projectMode())
            .setEnabled(idle)
            .setOnMenuItemClickListener(item -> {
                if (projectMode()) setProjectMode(false);
                else new AlertDialog.Builder(this).setTitle("启用多文件工程")
                    .setMessage("合并根目录下的 .ino 标签，编译工程中的 .cpp 和 .c 文件，并包含 .h 和 .hpp 头文件。请在 .ino 或 .cpp 中定义唯一的一组 setup() 和 loop()。")
                    .setPositiveButton("启用", (dialog,which)->setProjectMode(true))
                    .setNegativeButton("取消",null).show();
                return true;
            });
        if (currentFolderTree()!=null && !currentFolderTree().isLocal() && projectMode())
            menu.add("保存为 IDE 工程副本").setEnabled(idle && SketchProject.accepts(currentFilename()))
                .setOnMenuItemClickListener(item->{offerCopy(null);return true;});
        if (WorkspaceFiles.copies(this).isDirectory())
            menu.add("打开 IDE 工程副本").setEnabled(idle)
                .setOnMenuItemClickListener(item->{chooseCopy();return true;});
        projectActions.add(menu,idle,EmbeddedProfile.libraries(embeddedPack()));
        menu.add("编译与固件").setEnabled(idle).setOnMenuItemClickListener(item->{
            projectActions.tools(embeddedPack(),embedded());
            return true;
        });
    }
    @Override protected void onActivityResult(int request,int result,android.content.Intent data){
        if(backups.result(request,result,data))return;
        if(embeddedPanel!=null&&embeddedPanel.plotExport.result(request,result,data))return;
        if(!projectActions.result(request,result,data))super.onActivityResult(request,result,data);
    }
    @Override protected void onSaveInstanceState(android.os.Bundle out){
        super.onSaveInstanceState(out);
        projectActions.save(out);
    }
    @Override protected void onCreate(android.os.Bundle state){
        super.onCreate(state);
        projectActions.restore(state);
    }
    void libraryChanged(WorkspaceFiles copy,String entry){
        if(embeddedPanel!=null)embeddedPanel.invalidateBuild();
        openCopy(copy,entry);
    }
    void optionsChanged(){
        if(embeddedPanel!=null)embeddedPanel.invalidateBuild();
        refreshWorkspaceFile(org.pocketide.esp32.ProjectOptions.FILE);
    }
    @Override protected boolean handleSaveFailure(String message){
        if(!projectMode() || currentFolderTree()==null || currentFolderTree().isLocal()
                || !SketchProject.accepts(currentFilename()))return false;
        offerCopy(message);
        return true;
    }
    private void offerCopy(String failure){
        String detail=failure==null?"":failure+"\n\n文件提供者未能保存修改。你可以保留当前编辑并改用本地副本。\n\n";
        new AlertDialog.Builder(this).setTitle(failure==null?"保存为 IDE 工程副本":"工程文件保存失败")
            .setMessage(detail+"将当前编辑及工程中的 .ino、.cpp、.c、.h、.hpp 文件复制到 IDE 内部，保留目录结构。后续修改只保存到副本。卸载应用或清除数据会删除副本。")
            .setNegativeButton("留在原文件",null)
            .setPositiveButton("保存为 IDE 工程副本",(d,w)->copyProject()).show();
    }
    private void copyProject(){
        WorkspaceFiles original=currentFolderTree();
        String path=currentFilename(), source=currentSource();
        AlertDialog wait=new AlertDialog.Builder(this).setMessage("正在复制工程文件……").setCancelable(false).show();
        new Thread(()->{
            try {
                WorkspaceFiles copy=new ArduinoWorkspace(original,null).copy(getApplicationContext(),path,source);
                runOnUiThread(()->{
                    if(isFinishing()||isDestroyed())return;
                    wait.dismiss();
                    if(currentFolderTree()!=original || !path.equals(currentFilename()) || !source.equals(currentSource())){
                        Toast.makeText(this,"工作区已变化，副本可从文件菜单打开",Toast.LENGTH_LONG).show();
                        return;
                    }
                    openCopy(copy,path);
                });
            }catch(Exception error){
                runOnUiThread(()->{
                    if(isFinishing()||isDestroyed())return;
                    wait.dismiss();
                    new AlertDialog.Builder(this).setTitle("创建副本失败")
                        .setMessage("当前编辑已保留。\n"+error.getMessage()).setPositiveButton("确定",null).show();
                });
            }
        },"arduino-project-copy").start();
    }
    void openCopy(WorkspaceFiles copy,String path){
        arduinoIndex.invalidate();
        getPreferences(0).edit().putBoolean("arduino_project:"+copy.treeUri(),true)
                .putLong("arduino_recent:"+copy.name(),System.currentTimeMillis()).apply();
        activateFolder(copy,path);
        refreshCapabilityStatus();
    }
    private void chooseCopy(){
        File[] files=WorkspaceFiles.copies(this).listFiles(f->f.isDirectory()&&!f.getName().startsWith("."));
        if(files==null||files.length==0){Toast.makeText(this,"暂无工程副本",Toast.LENGTH_SHORT).show();return;}
        android.content.SharedPreferences recent=getPreferences(0);
        java.util.Arrays.sort(files,java.util.Comparator.comparingLong((File f)->
                recent.getLong("arduino_recent:"+f.getName(),f.lastModified())).reversed());
        String[] names=new String[files.length];
        for(int k=0;k<files.length;k++)names[k]=files[k].getName();
        new AlertDialog.Builder(this).setTitle("打开 IDE 工程副本").setItems(names,(d,k)->{
            if(!saveBeforeSwitch())return;
            try{
                WorkspaceFiles copy=new WorkspaceFiles(this,files[k]);
                openCopy(copy,ArduinoProjects.entry(copy));
            }catch(java.io.IOException error){Toast.makeText(this,error.getMessage(),Toast.LENGTH_LONG).show();}
        }).setNegativeButton("取消",null).show();
    }
    private void setProjectMode(boolean enabled){
        getPreferences(0).edit().putBoolean(projectPreference(),enabled).apply();
        if(embeddedPanel!=null)embeddedPanel.invalidateBuild();
        refreshCapabilityStatus();
        Toast.makeText(this,enabled?"已启用多文件工程":"已切回单文件草稿",Toast.LENGTH_SHORT).show();
    }
    @Override protected java.util.concurrent.Callable<String> prepareProjectBuild(String name, String source,
            WorkspaceFiles folder, File internal){
        PackRegistry.Descriptor pack=embeddedPack();
        if(pack==null)return null;
        java.util.concurrent.Callable<SketchProject> workspace;
        if(projectMode())workspace=new ArduinoWorkspace(folder,internal);
        else if(supportsIno() && SketchProject.isIno(name)){
            workspace=()->{
                SketchProject.Builder single=new SketchProject.Builder();
                single.add(name,source);
                return single.build();
            };
        }else workspace=null; // A single C++ draft requires no workspace mirror.
        EmbeddedPanel panel=embeddedPanel;
        String key=currentWorkspaceKey()+"/"+name;
        return ()->{
            if(panel==null)throw new IllegalStateException("设备工作区尚未就绪");
            runOnUiThread(this::showCompilerOutput);
            return panel.compile(pack,source,workspace,name,key).toString();
        };
    }
    @Override protected String buildDiagnostic(){
        return embeddedPanel==null ? null : embeddedPanel.diagnosticLabel();
    }
    @Override protected void jumpToBuildDiagnostic(){if(embeddedPanel!=null)embeddedPanel.jumpToError();}
    @Override protected void clearBuildDiagnostic(){if(embeddedPanel!=null)embeddedPanel.clearDiagnostic();}
    private void openBuildError(String path, int line){
        if(!path.isEmpty()&&!path.equals(currentFilename())) navigateDebugSource(path,line);
        if(path.isEmpty()||path.equals(currentFilename())) navigateCurrentLine(line);
    }
    private EmbeddedPanel embedded(){
        if(embeddedPanel==null)embeddedPanel=new EmbeddedPanel(this,workspaceTextColor(),this::appendExternalOutput,
                this::setEmbeddedBusy,this::openBuildError,this::refreshBuildDiagnostic,this::editorTaskActive,
                this::embeddedPack,this::updateDeviceStatus);
        return embeddedPanel;
    }
    @Override protected View createDevicePanel(){
        if(!embeddedWorkspace()&&embeddedPanel==null)return null;
        EmbeddedPanel panel=embedded();panel.configure(embeddedPack());
        panel.document(currentWorkspaceKey()+"/"+currentFilename(),currentSource());return panel.view();
    }
    private void refreshEmbedded(){
        PackRegistry.Descriptor pack=embeddedPack();
        if(embeddedPanel!=null)embeddedPanel.configure(pack);
        if(pack!=null){if(debugPanel!=null)debugPanel.stopForWorkspaceChange();leaveDebugLayout();}
        refreshCapabilityStatus();
        if(embeddedPanel!=null)embeddedPanel.document(currentWorkspaceKey()+"/"+currentFilename(),currentSource());
    }
    @Override protected void onEditorContentChanged(String path,String key,String source){
        if(embeddedPanel!=null)embeddedPanel.document(key+"/"+path,source);
    }
    @Override protected void openFirmwareTools(){if(embeddedWorkspace())projectActions.firmware(embedded());}
    @Override protected void addProjectActions(WorkbenchSheet sheet){
        if(!EmbeddedProfile.projects(embeddedPack()))return;
        boolean idle=!editorTaskActive()&&!embedded().active();
        WorkspaceFiles tree=currentFolderTree();
        if(tree!=null&&tree.isLocal()){
            if(projectMode()&&EmbeddedProfile.options(embeddedPack()))
                sheet.action("工程设置",tree.name(),idle,()->projectActions.openOptions(tree));
            sheet.action("导出工程 ZIP","保存一份可分享的工程",idle,projectActions::exportProject);
        }else if(tree!=null&&projectMode()&&SketchProject.accepts(currentFilename())){
            sheet.action("保存为 IDE 工程副本","在本机编辑独立副本",idle,()->offerCopy(null));
        }
        sheet.section("切换工程");
        sheet.action("打开 IDE 工程副本","最近打开的工程排在前面",idle,this::chooseCopy);
        if(EmbeddedProfile.options(embeddedPack()))
            sheet.action("新建 Arduino 工程","选择示例或空白模板",idle,projectActions::createProject);
        sheet.action("导入工程 ZIP","解压到新的 IDE 副本",idle,projectActions::importProject);
    }
    void reloadRestoredDraft(java.util.Set<String> names){
        if(currentFolderTree()!=null||!names.contains(currentFilename()))return;
        arduinoIndex.invalidate();
        if(embeddedPanel!=null)embeddedPanel.invalidateBuild();
        refreshWorkspaceFile(currentFilename());
    }
    boolean migrationIdle(){
        return !editorTaskActive()&&!debugSessionActive()&&(embeddedPanel==null||!embeddedPanel.active())
                &&(packValidationThread==null||!packValidationThread.isAlive());
    }
    @Override protected void addBackupSettings(WorkbenchSheet sheet){
        boolean idle=migrationIdle();
        sheet.action("备份与迁移",idle?"导出、校验和恢复本机数据":"请先停止编译、调试或串口监视",idle,backups::show);
    }
    @Override protected void addDeviceSettings(WorkbenchSheet sheet){
        EmbeddedPanel panel=embedded();
        boolean idle=!panel.active()&&!editorTaskActive();
        WorkspaceFiles tree=currentFolderTree();
        sheet.section("Arduino ESP32-S3");
        if(tree!=null&&tree.isLocal()&&projectMode()&&EmbeddedProfile.options(embeddedPack()))
            sheet.action("工程设置",tree.name(),idle,()->projectActions.openOptions(tree));
        sheet.action("串口设置",panel.serialSummary(),idle||panel.monitoring(),panel::showSerialSettings);
        sheet.action("编译与固件","增量缓存、固件导入导出与存档",idle,()->projectActions.tools(embeddedPack(),panel));
        sheet.action("设备信息与连接说明",panel.connectionStatus(),true,panel::showInfo);
    }
    @Override protected void uploadFirmware(){
        if(embeddedPanel==null)return;
        if(!embeddedPanel.hasFirmware()&&!embeddedPanel.active()){openFirmwareTools();return;}
        showDevicePanel();embeddedPanel.flash();
    }
    @Override protected void openDeviceTools(View anchor){showDevicePanel();if(embeddedPanel!=null)embeddedPanel.showActions(anchor,this::buildAndUpload);}
    @Override protected void buildAndUpload(){
        EmbeddedPanel panel=embeddedPanel;
        if(panel==null||!embeddedWorkspace())return;
        showDevicePanel();
        panel.prepareUpload(previous->{
            long generation=panel.uploadGeneration();
            buildCurrent(result->{
                if(panel!=embeddedPanel||generation!=panel.uploadGeneration()||!embeddedWorkspace())return;
                showDevicePanel();
                panel.flashBuild(result.optLong("hostBuildRevision",-1),previous);
            });
        });
    }
    @Override protected void clearDeviceOutput(){if(embeddedPanel!=null)embeddedPanel.clearOutput();}
    @Override protected boolean cancelDeviceTasks(){return embeddedPanel!=null&&embeddedPanel.stop();}
    @Override protected String defaultNewFilename(){return embeddedWorkspace()?"sketch.cpp":super.defaultNewFilename();}
    @Override protected String initialFileSource(String name){
        PackRegistry.Descriptor pack=embeddedPack();
        if(pack==null||!pack.accepts(name))return "";
        if(SketchProject.isC(name))return "#include <stdint.h>\n";
        if(SketchProject.isIno(name))return projectMode()?"// Arduino 草图标签\n":"void setup() {}\n\nvoid loop() {}\n";
        if(!SketchProject.isUnit(name))return "#pragma once\n";
        if(projectMode()&&!name.equals("sketch.cpp")&&!name.equals("main.cpp"))return "#include <Arduino.h>\n";
        try(java.io.InputStream input=getAssets().open("EditableSketch.cpp")){return org.pocketide.esp32.SketchSource.read(input);}
        catch(java.io.IOException failure){return "#include <Arduino.h>\nvoid setup() {}\nvoid loop() {}\n";}
    }
    @Override protected byte[] prepareImportedContent(String name,byte[] content)throws java.io.IOException{
        PackRegistry.Descriptor pack=embeddedPack();
        if(pack==null||!pack.accepts(name))return content;
        return org.pocketide.esp32.SketchSource.read(new java.io.ByteArrayInputStream(content)).getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }
    private final DebugLaunchTarget debugLaunchTarget = new DebugLaunchTarget();
    private DebugPanel debugger() {
        if (debugPanel == null) debugPanel = new DebugPanel(this);
        return debugPanel;
    }
    @Override protected View createDebugSidebar() { return debugger().sidebarView(); }
    @Override protected View createDebugControls() { return debugger().controlsView(); }
    @Override protected View createDebugPanel() {
        return debugger().view();
    }
    @Override protected boolean hasBreakpoint(String path, int line, String key) {
        return !embeddedWorkspace() && debugPanel != null && debugPanel.hasBreakpoint(path, line, key);
    }
    @Override protected int debugActiveLine(String path) {
        return embeddedWorkspace() || debugPanel == null ? 0 : debugPanel.activeLine(path);
    }
    @Override protected void toggleBreakpoint(String path, int line, String source, String key) {
        if (!embeddedWorkspace() && debugPanel != null) debugPanel.toggle(path, line, source, key);
    }
    @Override protected boolean debugSessionActive() {
        return debugPanel != null && debugPanel.active();
    }
    @Override protected void clearDebugOutput() {
        if (debugPanel != null) debugPanel.clearOutput();
    }
    @Override protected void onEditorFileChanged(String path, String workspaceKey) {
        if (debugPanel != null) debugPanel.showWorkspaceBreakpoints(workspaceKey);
        debugLaunchTarget.fileShown(path, workspaceKey, isDebugSourceNavigation());
        if(embeddedPanel!=null)embeddedPanel.document(workspaceKey+"/"+path,currentSource());
    }
    @Override protected String debugEntryForCurrent(String path, String workspaceKey) {
        return debugLaunchTarget.entryFor(path, workspaceKey);
    }
    private PackRegistry registry() {
        if (packs == null) packs = new PackRegistry(this);
        return packs;
    }
    private PackRegistry.Descriptor runnable() {
        PackRegistry.Descriptor pack = registry().enabled();
        return pack != null && registry().verified("run") ? pack : null;
    }

    @Override protected boolean hasRuntime() { return runnable() != null; }
    @Override protected boolean modernUi() { return true; }
    @Override protected boolean packWorkspace() { return true; }
    @Override protected boolean packWorkspaceWriteback() {
        PackRegistry.Descriptor pack = registry().enabled();
        return pack != null && "com.example.pocketpythonstd".equals(pack.packId())
                && "changes-v1".equals(pack.manifest.optString("workspaceOutput"))
                && registry().verified("run");
    }
    @Override protected String capabilitySummary() {
        PackRegistry.Descriptor pack = registry().enabled();
        if (pack == null || !pack.accepts(currentFilename())) return "仅编辑";
        if(embeddedWorkspace())return projectMode()?(currentFolderTree()!=null&&currentFolderTree().isLocal()
                ?"IDE 副本 · 多文件工程":"多文件工程"):SketchProject.isSketch(currentFilename())?"可编译·可烧录":"请启用多文件工程";
        if (registry().verified("run") && registry().verified("debug"))
            return "可运行·可调试";
        if (registry().verified("run")) return "可运行";
        if (registry().verified("analyze")) return "可检查";
        return "仅编辑";
    }
    @Override protected boolean canBuildFile(String name) {
        PackRegistry.Descriptor pack = registry().enabled();
        return pack != null && pack.accepts(name) && (embeddedWorkspace()
                ? (SketchProject.isSketch(name) || projectMode()) : registry().verified("build"));
    }
    @Override protected boolean canAnalyzeFile(String name) {
        PackRegistry.Descriptor pack = registry().enabled();
        return pack != null && pack.accepts(name) && registry().verified("analyze");
    }
    @Override protected boolean canCompleteFile(String name) {
        if(embeddedWorkspace())return SketchProject.accepts(name);
        PackRegistry.Descriptor pack = registry().enabled();
        return pack != null && pack.accepts(name) && registry().verified("complete");
    }
    @Override protected java.util.concurrent.Callable<PythonCompletions.Result> localSuggestions(String name,String source,int cursor){
        if(!embeddedWorkspace()||!SketchProject.accepts(name))return null;
        WorkspaceFiles folder=projectMode()?currentFolderTree():null;
        return ()->arduinoIndex.suggest(folder,name,source,cursor);
    }
    @Override protected boolean canDebugFile(String name) {
        if (embeddedWorkspace()) return false;
        PackRegistry.Descriptor pack = registry().enabled();
        return pack != null && pack.accepts(name) && registry().verified("debug")
                && "dap-1".equals(pack.manifest.optJSONObject("debugAdapter") == null
                        ? "" : pack.manifest.optJSONObject("debugAdapter")
                                .optString("protocol"));
    }
    @Override protected void launchDebugger(File root, String entry, String workspaceKey,
            boolean temporaryMirror) {
        if (!canDebugFile(entry)) {
            Toast.makeText(this, "此语言包不支持调试", Toast.LENGTH_LONG).show();
            if (temporaryMirror) try { WorkspaceFiles.removeMirror(root); }
                catch (Exception ignored) { }
            return;
        }
        debugLaunchTarget.launched(entry, workspaceKey);
        debugPanel.start(root, entry, workspaceKey, temporaryMirror);
    }
    @Override protected void onDestroy() {
        backups.close();
        if(embeddedPanel!=null)embeddedPanel.close();
        if(packValidationThread!=null)packValidationThread.interrupt();
        if (debugPanel != null) debugPanel.close();
        super.onDestroy();
    }
    @Override protected void onResume(){
        super.onResume();refreshEmbedded();
        if(embeddedPanel!=null)embeddedPanel.foreground(true);
    }
    @Override protected void onPause(){
        if(embeddedPanel!=null)embeddedPanel.foreground(false);
        super.onPause();
    }
    @Override protected void onStop(){
        if(embeddedPanel!=null)embeddedPanel.stop();
        if(packValidationThread!=null&&packValidationThread.isAlive()){validationStopped=true;packValidationThread.interrupt();}
        super.onStop();
    }
    @Override protected String completeBackend(String filename, String workdir, int cursor)
            throws Exception {
        PackRegistry.Descriptor pack = registry().enabled();
        if (pack == null || !registry().verified("complete") || !pack.accepts(filename))
            throw new IllegalStateException("当前文件没有通过验证的补全语言包");
        return PackClient.complete(this, pack, new File(workdir),
                new File(filename), cursor).toString();
    }
    @Override protected String analyzeBackend(String filename, String workdir)
            throws Exception {
        PackRegistry.Descriptor pack = registry().enabled();
        if (pack == null || !registry().verified("analyze") || !pack.accepts(filename))
            throw new IllegalStateException("当前文件没有通过验证的检查语言包");
        return PackClient.invoke(this, pack, "analyze", new File(workdir),
                new File(filename), 30).toString();
    }
    @Override protected String buildBackend(String source, String filename, String workdir)
            throws Exception {
        PackRegistry.Descriptor pack = registry().enabled();
        if(embeddedWorkspace())throw new IllegalStateException("语言包已切换，请重新编译");
        if (pack == null || !registry().verified("build") || !pack.accepts(filename))
            throw new IllegalStateException("当前文件没有通过验证的构建语言包");
        return PackClient.invoke(this, pack, "build", new File(workdir),
                new File(filename), 60).toString();
    }
    @Override protected boolean canRunFile(String name) {
        PackRegistry.Descriptor pack = runnable();
        return pack != null && pack.accepts(name);
    }
    @Override protected boolean localFile(String name) {
        return name.endsWith(".py") || registry().knownExtension(name);
    }
    @Override protected boolean extraEditableFile(String name) {
        return registry().knownExtension(name);
    }
    @Override protected String starterScript() { return "print('Hello from Pocket Android IDE')\n"; }
    @Override protected String environmentSummary() {
        PackRegistry.Descriptor pack = registry().enabled();
        long page = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE);
        long space = PrivateFile.usable(getFilesDir());
        android.app.ActivityManager am = (android.app.ActivityManager)getSystemService(ACTIVITY_SERVICE);
        String abi = android.os.Build.SUPPORTED_ABIS.length==0 ? "未知" : android.os.Build.SUPPORTED_ABIS[0];
        return "API " + android.os.Build.VERSION.SDK_INT + " · " + abi
                + "\n内存页 " + (page>0 ? (page/1024)+" KiB" : "未知")
                + (am==null ? "" : " · 应用堆上限 " + am.getMemoryClass() + " MiB")
                + "\n内部存储可用 " + (space>0 ? (space/1048576)+" MiB" : "未知")
                + "\nUSB Host " + (getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_USB_HOST)
                    ? "系统已声明" : "系统未声明")
                + "\n\n" + (pack == null ? "仅编辑模式。请在设置 → 语言包管理中验证并启用语言包。"
                : "已启用 " + (EmbeddedProfile.declared(pack) ? "Arduino ESP32-S3" : pack.displayName()) + " " + pack.version()
                    + "\n仅通过验证的能力可使用。");
    }
    @Override protected String librariesSummary() {
        PackRegistry.Descriptor pack = registry().enabled();
        return pack == null ? "尚未启用语言包" : pack.displayName() + " " + pack.version();
    }
    @Override protected String statusSummary() { return capabilitySummary(); }
    @Override protected CompletionCatalog completionCatalog() { return CompletionCatalog.EMPTY; }
    @Override protected String probeProgressText() { return "正在连接已启用语言包…"; }
    @Override protected String formatProbe(JSONObject result) {
        PackRegistry.Descriptor pack = registry().enabled();
        String id = result.optString("packId");
        String name = pack != null && id.equals(pack.packId()) ? pack.displayName() : id;
        return name + "：" + result.optString("error", "初始化完成");
    }
    @Override protected String probeBackend() throws Exception {
        PackRegistry.Descriptor pack = runnable();
        if (pack == null) throw new IllegalStateException("没有通过运行验证的语言包");
        return PackClient.invoke(this, pack, "initialize", null, null, 15).toString();
    }
    @Override protected String runBackend(String source, String filename, String workdir)
            throws Exception {
        PackRegistry.Descriptor pack = runnable();
        if (pack == null || !pack.accepts(filename))
            throw new IllegalStateException("当前文件没有通过验证的语言包");
        return PackClient.invoke(this, pack, "run", new File(workdir),
                new File(filename), 60).toString();
    }

    @Override protected void showLanguagePacks() {
        List<PackRegistry.Descriptor> found = registry().discover();
        PackRegistry.Descriptor active = registry().enabled();
        String[] names = new String[found.size() + 1];
        names[0] = active == null ? "当前：未启用"
                : "当前：" + active.displayName() + "（点击禁用）";
        for (int i = 0; i < found.size(); i++)
            names[i + 1] = found.get(i).displayName() + "  " + found.get(i).version();
        new AlertDialog.Builder(this).setTitle("语言包")
                .setNeutralButton("Python 库扩展", (d, w) -> {
                    try { startActivity(new android.content.Intent().setClassName(
                        "com.example.pocketpythonstd", "org.pocketide.python.PythonInfoActivity")); }
                    catch (Exception e) { new AlertDialog.Builder(this).setMessage(
                        "请先安装支持库扩展的 Python 语言包").setPositiveButton("关闭", null).show(); }
                })
                .setItems(names, (dialog, which) -> {
                    if (which == 0) {
                        if (active != null) new AlertDialog.Builder(this).setTitle("禁用语言包")
                                .setMessage(active.displayName()
                                        + " 将不再接收任务；已保存的文件保留。")
                                .setNegativeButton("取消", null)
                                .setPositiveButton("禁用", (d, w) -> {
                                    registry().disable();
                                    refreshEmbedded();
                                    Toast.makeText(this, "语言包已禁用", Toast.LENGTH_SHORT).show();
                                }).show();
                        return;
                    }
                    inspect(found.get(which - 1));
                })
                .setNegativeButton("关闭", null).show();
    }

    private void inspect(PackRegistry.Descriptor pack) {
        JSONArray claimed = pack.manifest.optJSONArray("capabilities");
        String blocked = PackRegistry.signatureBlock(this, pack);
        String detail = "语言：" + pack.displayName()
                + "\n包标识：" + pack.packId()
                + "\n来源：" + pack.manifest.optString("source")
                + "\n版本：" + pack.version()
                + "\n许可证：" + pack.manifest.optString("license")
                + "\n证书 SHA-256：" + pack.certificate
                + "\n已安装 APK SHA-256：" + pack.apkSha256
                + "\nAndroid 权限：" + pack.permissions
                + "\n声明能力：" + claimed
                + "\n\n该 APK 在独立进程运行代码，并拥有自身 Android 权限。启用前将逐项执行包内自测；未通过的能力不会开放。";
        if (blocked != null) {
            new AlertDialog.Builder(this).setTitle(pack.displayName()+" · 签名不兼容")
                    .setMessage(blocked+"\n\n"+pack.packId()+"\n证书 SHA-256\n"+pack.certificate)
                    .setPositiveButton("关闭",null).show();
            return;
        }
        if (pack.supports("debug") && !PackRegistry.sameSigner(this, pack))
            detail = "此语言包与 IDE 签名不同，调试不可用。其他能力仍可单独验证。\n\n"+detail;
        new AlertDialog.Builder(this).setTitle(pack.displayName()).setMessage(detail)
                .setNegativeButton("取消", null)
                .setPositiveButton("验证并启用", (dialog, which) -> {
                    if(!registry().stillInstalled(pack)){
                        Toast.makeText(this,"语言包已变化，请重新打开语言包管理",Toast.LENGTH_LONG).show();
                        return;
                    }
                    if(editorTaskActive()||debugSessionActive()||embeddedPanel!=null&&embeddedPanel.active()){Toast.makeText(this,"请先停止当前任务再验证语言包",Toast.LENGTH_SHORT).show();return;}
                    if(packValidationThread!=null&&packValidationThread.isAlive()){Toast.makeText(this,"已有验证任务，请稍候",Toast.LENGTH_SHORT).show();return;}
                    Toast.makeText(this, "语言包验证中…", Toast.LENGTH_SHORT).show();
                    android.app.ProgressDialog progress=new android.app.ProgressDialog(this);
                    progress.setMessage("正在验证语言包；首次准备编译组件可能需要较长时间，请保持前台。");
                    validationStopped=false;
                    progress.setCancelable(true);progress.setOnCancelListener(d->{validationStopped=true;if(packValidationThread!=null)packValidationThread.interrupt();});progress.show();
                    packValidationThread=new Thread(() -> {
                        Thread validationOwner=Thread.currentThread();
                        PackValidator.Report report = PackValidator.validate(this, pack);
                        runOnUiThread(() -> {
                            progress.dismiss();if(packValidationThread!=validationOwner||validationStopped||isFinishing()||isDestroyed())return;
                            new AlertDialog.Builder(this)
                                .setTitle(report.initialized ? "验证完成" : "无法启用")
                                .setMessage(report.text)
                                .setPositiveButton(report.initialized ? "启用通过的能力" : "关闭",
                                        (d, w) -> {
                                            if (report.initialized && !registry().enable(pack, report.capabilities))
                                                Toast.makeText(this,"语言包已变化，请重新验证",Toast.LENGTH_LONG).show();
                                            refreshEmbedded();
                                        }).show();
                        });
                    }, "pack-validation");packValidationThread.start();
                }).show();
    }
}
