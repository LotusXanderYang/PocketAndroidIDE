package com.example.pocketpythonide;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Menu;
import android.view.View;
import android.widget.Toast;
import android.widget.LinearLayout;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.ArrayAdapter;
import com.example.pocketpythonide.ide.R;
import org.pocketide.esp32.MergedFirmware;
import org.pocketide.pack.embedded.v1.EmbeddedContract;
import org.pocketide.esp32.ProjectOptions;
import org.pocketide.esp32.S3Partition;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import org.pocketide.esp32.SketchProject;

/** System pickers and project-local library operations for the Arduino workspace. */
final class ArduinoProjectActions {
    static final int IMPORT=641, EXPORT=642, LIBRARY=643, FIRMWARE=644, IMPORT_BIN=645, EXAMPLES=647;
    private EmbeddedPanel pendingPanel;
    private java.util.concurrent.Callable<MergedFirmware> pendingImage;
    private final IdeActivity host;
    private String pendingWorkspace;
    private String updateFolder;
    private int pendingRequest;

    private final LibraryShelf shelf;
    ArduinoProjectActions(IdeActivity host){this.host=host;shelf=new LibraryShelf(host);}
    void save(Bundle state){
        state.putString("arduinoPicker.workspace",pendingWorkspace);
        state.putString("arduinoPicker.update",updateFolder);
        state.putInt("arduinoPicker.operation",pendingRequest);
    }
    void restore(Bundle state){
        if(state==null)return;
        pendingWorkspace=state.getString("arduinoPicker.workspace");
        updateFolder=state.getString("arduinoPicker.update");
        pendingRequest=state.getInt("arduinoPicker.operation");
    }
    void addProjectMenus(Menu menu,boolean idle,boolean supported){
        menu.add("新建 Arduino 工程").setEnabled(idle).setOnMenuItemClickListener(item->{
            if(!supported)error("请更新并重新验证 Arduino 语言包后创建工程");
            else createProject();
            return true;
        });
        WorkspaceFiles tree=host.currentFolderTree();
        if(tree==null||!tree.isLocal()||!host.projectMode())return;
        menu.add("管理工程").setEnabled(idle).setOnMenuItemClickListener(item->{
            String path=host.currentFilename();
            boolean canMove=ArduinoProjectFiles.editable(path);
            String[] labels=canMove?new String[]{"工程另存为","移动或重命名"}:new String[]{"工程另存为"};
            new AlertDialog.Builder(host).setTitle(tree.name()).setItems(labels,(d,i)->{
                if(i==0)saveAs(tree,path);else moveFile(tree,path);
            }).setNegativeButton("关闭",null).show();
            return true;
        });
        menu.add("工程设置").setEnabled(idle).setOnMenuItemClickListener(item->{
            if(!supported)error("请更新并重新验证 Arduino 语言包后使用工程设置");
            else openOptions(tree);
            return true;
        });
    }
    void openOptions(WorkspaceFiles tree){
        if(tree!=host.currentFolderTree()||!host.projectMode()||!host.saveBeforeSwitch())return;
        try{
            byte[] data=ArduinoProjects.readOptions(tree);
            settings(tree,data,ArduinoProjects.options(data));
        }catch(IOException e){error(e.getMessage());}
    }
    private void saveAs(WorkspaceFiles tree,String current){
        LinearLayout body=form();
        label(body,"创建独立工程，包含源码、设置、已启用和已停用的库。主 .ino 标签将与新工程同名。");
        EditText name=new EditText(host);name.setSingleLine();name.setTag("project.saveAs");
        String base=tree.name().replaceAll("[^\\p{L}\\p{N}_-]","_");
        String suggestion=base.substring(0,Math.min(base.length(),35))+"_副本";
        name.setText(suggestion);name.selectAll();body.addView(name);
        new AlertDialog.Builder(host).setTitle("工程另存为").setView(scroll(body))
                .setNegativeButton("取消",null).setPositiveButton("保存副本",(d,w)->{
                    if(!current(tree)||!host.saveBeforeSwitch())return;
                    String target=name.getText().toString().trim();
                    run("正在复制并校验工程",()->{
                        ArduinoProjectFiles.Copy copy=ArduinoProjectFiles.duplicate(host,tree,target,current);
                        return ()->{host.libraryChanged(copy.tree,copy.entry);message("已打开副本 "+copy.tree.name());};
                    });
                }).show();
    }
    void moveFile(WorkspaceFiles tree,String path){
        LinearLayout body=form();
        label(body,"填写相对工程根目录的新路径，缺少的目录会自动创建。请保留扩展名。操作后需手动更新相关 #include。");
        EditText entry=new EditText(host);entry.setSingleLine();entry.setTag("project.move");
        entry.setText(path);entry.setSelection(path.lastIndexOf('/')+1,path.lastIndexOf('.'));body.addView(entry);
        new AlertDialog.Builder(host).setTitle("移动或重命名").setView(scroll(body))
                .setNegativeButton("取消",null).setPositiveButton("确认移动",(d,w)->{
                    if(!current(tree)||!host.saveBeforeSwitch())return;
                    String target=entry.getText().toString().trim();
                    run("正在移动文件",()->{
                        ArduinoProjectFiles.move(tree,path,target);
                        return ()->{host.libraryChanged(tree,target);message("已移动到 "+target+"，请检查引用并重新编译");};
                    });
                }).show();
    }
    private int dp(int value){return Math.round(value*host.getResources().getDisplayMetrics().density);}
    void lookup(String path,String source,int cursor,WorkspaceFiles tree){
        LinearLayout body=form();
        EditText query=new EditText(host);query.setSingleLine();query.setHint(R.string.symbol_hint);
        query.setText(ArduinoSymbols.identifier(source,cursor));query.selectAll();body.addView(query);
        label(body,"按完整名称查找。定义包括声明，引用包括定义所在行。忽略注释和字符串。");
        new AlertDialog.Builder(host).setTitle("查找符号").setView(scroll(body))
                .setNegativeButton("取消",null)
                .setNeutralButton("查找引用",(d,w)->lookupResults(tree,path,source,query.getText().toString().trim(),true))
                .setPositiveButton("跳到定义",(d,w)->lookupResults(tree,path,source,query.getText().toString().trim(),false)).show();
    }
    private void lookupResults(WorkspaceFiles tree,String path,String source,String word,boolean refs){
        if(!word.matches("[A-Za-z_][A-Za-z_0-9]*")){error("请输入有效的 C++ 标识符");return;}
        run("正在查找 "+word,()->{
            ArduinoSymbols index=ArduinoEditorIndex.load(tree,path);
            index.put(path,source);
            List<ArduinoSymbols.Hit> hits=index.find(word,refs);
            return ()->{
                if(hits.isEmpty()){message("未找到 "+word);return;}
                String[] names=new String[hits.size()];
                for(int i=0;i<names.length;i++)names[i]=hits.get(i).toString();
                new AlertDialog.Builder(host).setTitle(word+" · "+hits.size()+(refs&&hits.size()==200?" 条（已截断）":" 条"))
                        .setItems(names,(dialog,i)->{
                            if(tree!=null&&tree!=host.currentFolderTree()||!path.equals(host.currentFilename())){
                                error("当前工作区已变化，请重新查找");return;
                            }
                            ArduinoSymbols.Hit hit=hits.get(i);
                            host.navigateDebugSource(hit.path,hit.line);
                            if(host.currentFilename().equals(hit.path))host.navigateCurrentLine(hit.line);
                        }).setNegativeButton("关闭",null).show();
            };
        });
    }
    private LinearLayout form(){
        LinearLayout body=new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22),dp(8),dp(22),dp(8));
        return body;
    }
    private View scroll(LinearLayout body){
        ScrollView view=new ScrollView(host);
        view.addView(body);return view;
    }
    private void label(LinearLayout body,String text){
        TextView label=new TextView(host);label.setText(text);label.setTextSize(14);
        label.setPadding(0,dp(10),0,dp(2));body.addView(label);
    }
    private Spinner choice(LinearLayout body,String title,Object[] items,int selected){
        label(body,title);
        Spinner spinner=new Spinner(host,Spinner.MODE_DIALOG);
        spinner.setPrompt(title);spinner.setContentDescription(title);
        ArrayAdapter<Object> adapter=new ArrayAdapter<>(host,android.R.layout.simple_spinner_item,items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);spinner.setSelection(selected);spinner.setMinimumHeight(dp(48));
        body.addView(spinner);return spinner;
    }
    void createProject(){
        LinearLayout body=form();
        label(body,"工程名称");
        EditText name=new EditText(host);name.setSingleLine(true);
        File home=WorkspaceFiles.copies(host);
        String suggestion="MySketch";
        for(int n=2;new File(home,suggestion).exists();n++)suggestion="MySketch"+n;
        name.setText(suggestion);name.setSelectAllOnFocus(true);body.addView(name);
        List<ArduinoProjects.Template> templates=new ArrayList<>(java.util.Arrays.asList(ArduinoProjects.Template.values()));
        if(!host.supportsIno())templates.remove(ArduinoProjects.Template.INO);
        if(!host.supportsC())templates.remove(ArduinoProjects.Template.MIXED);
        PackRegistry.Descriptor pack=host.boardLibraryPack();
        if(pack==null)templates.removeIf(item->item.boardLibrary()!=null);
        Spinner template=choice(body,"起始模板",templates.toArray(),1);
        if(pack!=null)label(body,"硬件模板会将所需的内置库一并复制到新工程。");
        label(body,"ESP32-S3 · Arduino C++\n工程保存在 IDE 内部，可通过“导出工程 ZIP”备份。");
        AlertDialog dialog=new AlertDialog.Builder(host).setTitle("新建 Arduino 工程")
                .setView(scroll(body)).setPositiveButton("创建",null).setNegativeButton("取消",null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String title=name.getText().toString().trim();
            if(!ArduinoProjects.validName(title)){name.setError("输入 1 至 40 个汉字、字母、数字、下划线或短横线");return;}
            if(new File(home,title).exists()){name.setError("已有同名工程，请换一个名称");return;}
            ArduinoProjects.Template which=(ArduinoProjects.Template)template.getSelectedItem();
            dialog.dismiss();
            if(!host.saveBeforeSwitch())return;
            run("正在创建工程",()->{
                WorkspaceFiles project=ArduinoProjects.create(host,title,which,pack);
                String entry=ArduinoProjects.entry(project);
                return ()->host.openCopy(project,entry);
            });
        });
    }
    private void settings(WorkspaceFiles tree,byte[] data,ProjectOptions current){
        LinearLayout body=form();
        label(body,tree.name()+"\nESP32-S3 · Arduino 3.0.7 · USB-OTG CDC\n240 MHz · 4 MiB Quad Flash · PSRAM 关闭");
        Spinner layout=choice(body,"4 MiB 分区方案",S3Partition.values(),current.partition.ordinal());
        TextView sizes=new TextView(host);sizes.setText(current.partition.details());body.addView(sizes);
        layout.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> parent,View view,int i,long id){
                S3Partition p=S3Partition.values()[i];
                String detail=p.details()+(host.supportsPartition(p)?"":"\n需要新版 Arduino 语言包");
                sizes.setText(detail);
            }
            public void onNothingSelected(android.widget.AdapterView<?> parent){}
        });
        Spinner opt=choice(body,"优化方式",new String[]{"体积优先 (-Os)","速度优先 (-O2)","便于调试 (-Og)"},current.optimization);
        Spinner warn=choice(body,"编译警告",new String[]{"关闭 (-w)","常用 (-Wall)","扩展 (-Wall -Wextra)"},current.warnings);
        Spinner level=choice(body,"Arduino 日志级别",new String[]{"0 · 关闭","1 · 错误","2 · 警告","3 · 信息","4 · 调试","5 · 详细"},current.logLevel);
        label(body,"设置应用于工程及启用的库。保存不会写入设备。完整烧录会覆盖原有分区和数据，请提前备份。");
        AlertDialog dialog=new AlertDialog.Builder(host).setTitle("工程设置").setView(scroll(body))
                .setNegativeButton("取消",null).setNeutralButton("恢复默认",null)
                .setPositiveButton("保存",(d,w)->{
                    S3Partition p=(S3Partition)layout.getSelectedItem();
                    if(!host.supportsPartition(p)){error("当前语言包不支持此分区，请更新至 0.7.0-m10 或更新版并重新验证");return;}
                    ProjectOptions next=new ProjectOptions(opt.getSelectedItemPosition(),warn.getSelectedItemPosition(),level.getSelectedItemPosition(),p);
                    if(current.encode().equals(next.encode()))return;
                    if(host.currentFolderTree()!=tree){error("当前工程已切换，请重试");return;}
                    run("正在保存工程设置",()->{
                        ArduinoProjects.saveOptions(tree,data,next);
                        return ()->{host.optionsChanged();message("工程设置已保存，请重新编译");};
                    });
                }).show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
            opt.setSelection(0);warn.setSelection(0);level.setSelection(0);layout.setSelection(0);
        });
    }
    void add(Menu menu,boolean idle,boolean libraries){
        WorkspaceFiles tree=host.currentFolderTree();
        boolean local=tree!=null&&tree.isLocal();
        if(local && host.projectMode()){
            menu.add("工程库").setEnabled(idle).setOnMenuItemClickListener(item->{
                if(libraries){if(host.saveBeforeSwitch())manage(tree);}
                else error("请更新并重新验证 Arduino 语言包后使用工程库");
                return true;
            });
        }
        if(local)menu.add("导出工程 ZIP").setEnabled(idle).setOnMenuItemClickListener(item->{
            exportProject();
            return true;
        });
        menu.add("导入工程 ZIP").setEnabled(idle).setOnMenuItemClickListener(item->{importProject();return true;});
        if(libraries&&host.supportsIno())menu.add("从库 ZIP 打开示例").setEnabled(idle)
                .setOnMenuItemClickListener(item->{pick(EXAMPLES);return true;});
    }
    void importProject(){pick(IMPORT);}
    void exportProject(){
        new AlertDialog.Builder(host).setTitle("导出工程 ZIP")
            .setMessage("导出当前工程的 .ino 标签、C/C++ 源码、头文件、工程设置、已启用的库及相关许可声明。停用的库和其他文件不会导出。请在系统窗口选择新文件。")
            .setPositiveButton("选择保存位置",(d,w)->pick(EXPORT)).setNegativeButton("取消",null).show();
    }
    private void manage(WorkspaceFiles tree){
        run("正在读取工程库",()->{
            List<ArduinoLibrary> all=LibraryShelf.installed(tree);
            String[] labels=new String[all.size()+7];
            labels[0]="从 ZIP 导入 C/C++ 库";labels[1]="本机库";labels[2]="检查工程依赖";
            labels[3]="Arduino 在线库";
            labels[4]="开发板内置库";
            labels[5]="离线补齐依赖";
            labels[6]="插入头文件";
            for(int i=0;i<all.size();i++){
                ArduinoLibrary lib=all.get(i);
                labels[i+7]=(lib.enabled?"已启用 · ":"已停用 · ")+lib.title();
            }
            return ()->new AlertDialog.Builder(host).setTitle("工程库 · "+tree.name()).setItems(labels,(d,index)->{
                if(index==0){updateFolder=null;pick(LIBRARY);}
                else if(index==1)browseShelf(tree);
                else if(index==2)checkDependencies(tree);
                else if(index==3)catalog(tree,new ArduinoCatalog(host),"");
                else if(index==4)boardLibraries(tree);
                else if(index==5)offlineLibraries(tree);
                else if(index==6)insertInclude(tree);
                else libraryDetails(tree,all.get(index-7));
            }).setNegativeButton("关闭",null).show();
        });
    }
    private void insertInclude(WorkspaceFiles tree){
        String path=host.currentFilename(),source=host.currentSource();
        if(!ArduinoProjectFiles.editable(path)||!SketchProject.isUnit(path)){
            message("请先打开工程里的 .ino、.cpp 或 .c 文件");return;
        }
        run("正在查找可用头文件",()->{
            ArduinoIncludes options=new ArduinoIncludes(source,ArduinoProjects.archive(tree).files.keySet());
            return ()->{
                if(options.choices.isEmpty()){message("没有可直接插入的公开头文件。请先安装或启用所需的库。");return;}
                LinearLayout body=form();
                EditText query=new EditText(host);query.setSingleLine(true);query.setHint(R.string.include_filter);
                body.addView(query);
                android.widget.ListView list=new android.widget.ListView(host);
                body.addView(list,new LinearLayout.LayoutParams(-1,dp(320)));
                ArrayAdapter<String> rows=new ArrayAdapter<>(host,android.R.layout.simple_list_item_1);
                List<String> names=new ArrayList<>();
                list.setAdapter(rows);
                Runnable filter=()->{
                    String search=query.getText().toString().trim().toLowerCase(Locale.ROOT);
                    names.clear();rows.clear();
                    for(Map.Entry<String,String> entry:options.choices.entrySet()){
                        String text=entry.getKey()+" · "+entry.getValue();
                        if(text.toLowerCase(Locale.ROOT).contains(search)){names.add(entry.getKey());rows.add(text);}
                    }
                };
                query.addTextChangedListener(new android.text.TextWatcher(){
                    public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                    public void onTextChanged(CharSequence s,int start,int before,int count){}
                    public void afterTextChanged(android.text.Editable s){filter.run();}
                });
                filter.run();
                AlertDialog dialog=new AlertDialog.Builder(host).setTitle("插入 #include 到 "+path)
                        .setView(body).setNegativeButton("取消",null).show();
                list.setOnItemClickListener((parent,view,index,id)->{
                    dialog.dismiss();
                    if(!current(tree)||!path.equals(host.currentFilename())||!host.insertSourceText(source,options.offset,options.directive(names.get(index))))
                        error("编辑内容已变化，未插入头文件");
                });
            };
        });
    }
    private void offlineLibraries(WorkspaceFiles tree){
        if(!current(tree)||!host.saveBeforeSwitch())return;
        PackRegistry.Descriptor pack=host.boardLibraryPack();
        run("正在核对离线依赖",()->{
            BoardLibraries board=pack==null?null:new BoardLibraries(host,pack);
            OfflineLibraries plan=new OfflineLibraries(tree,shelf,board);
            return ()->{
                if(plan.additions.isEmpty()){
                    message("没有待补齐的声明依赖。若缺少头文件，请使用“检查工程依赖”。");
                    return;
                }
                new AlertDialog.Builder(host).setTitle("补齐 "+plan.additions.size()+" 个依赖？")
                        .setMessage(plan.description()).setNegativeButton("取消",null)
                        .setPositiveButton("确认补齐",(d,w)->{
                            if(!current(tree))return;
                            PackRegistry.Descriptor active=host.boardLibraryPack();
                            if(!Objects.equals(pack==null?null:pack.apkSha256,active==null?null:active.apkSha256)){
                                error("语言包已变化，请重新检查");return;
                            }
                            run("正在补齐工程依赖",()->{
                                plan.install(tree,shelf,board);
                                return changed(tree,"已补齐 "+plan.additions.size()+" 个离线依赖。");
                            });
                        }).show();
            };
        });
    }
    private void boardLibraries(WorkspaceFiles tree){
        PackRegistry.Descriptor pack=host.boardLibraryPack();
        if(pack==null){error("请安装并验证带内置库的 Arduino 语言包（0.9.0-m18 或更新版）");return;}
        if(!current(tree)||!host.saveBeforeSwitch())return;
        run("正在读取开发板内置库",()->{
            BoardLibraries libraries=new BoardLibraries(host,pack);
            boolean[] checked=libraries.suggestions(tree);
            return ()->{
                String[] names=BoardLibraries.NAMES.toArray(new String[0]);
                AlertDialog dialog=new AlertDialog.Builder(host).setTitle("内置库 · 已按头文件预选")
                        .setMultiChoiceItems(names,checked,(d,i,on)->checked[i]=on)
                        .setNegativeButton("取消",null).setPositiveButton("核对安装",null).show();
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                    Set<String> selected=new LinkedHashSet<>();
                    for(int i=0;i<checked.length;i++)if(checked[i])selected.add(names[i]);
                    if(selected.isEmpty()){message("请先选择需要安装的库");return;}
                    dialog.dismiss();
                    run("正在检查库依赖和头文件",()->{
                        BoardLibraries.Plan plan=libraries.plan(tree,selected);
                        return ()->{
                            if(plan.additions.isEmpty()){message("工程已包含所选库及其依赖");return;}
                            new AlertDialog.Builder(host).setTitle("安装到 "+tree.name()+"？")
                                    .setMessage("Arduino-ESP32 3.0.7\n"+plan.description())
                                    .setNegativeButton("取消",null).setPositiveButton("确认安装",(a,w)->{
                                        if(!current(tree))return;
                                        PackRegistry.Descriptor current=host.boardLibraryPack();
                                        if(current==null||!pack.apkSha256.equals(current.apkSha256)){
                                            error("语言包已变化，请重新打开内置库");return;
                                        }
                                        run("正在安装标准库",()->{
                                            libraries.install(tree,plan);
                                            return changed(tree,"已安装 "+plan.additions.size()+" 个内置库。");
                                        });
                                    }).show();
                        };
                    });
                });
            };
        });
    }
    private void checkDependencies(WorkspaceFiles tree){
        run("正在检查依赖",()->{
            List<ArduinoLibrary> all=LibraryShelf.installed(tree);
            Set<String> headers=new LinkedHashSet<>();
            String result=ArduinoLibrary.report(all,ArduinoProjects.archive(tree).files,headers);
            List<ArduinoDependencies.Need> needs=ArduinoDependencies.unresolved(all);
            if(all.stream().anyMatch(lib->lib.enabled&&lib.incomplete)){
                needs.clear();
                result+="\n有未解析的依赖声明，本次不推荐版本。";
            }else if(!needs.isEmpty()||!headers.isEmpty()){
                List<ArduinoLibrary> saved=new ArrayList<>();
                boolean readable=true;
                try{for(LibraryShelf.Saved item:shelf.list())saved.add(item.info);}
                catch(IOException error){readable=false;result+="\n读取本机库失败，已跳过存档匹配。";}
                ArduinoDependencies.addHeaderHints(needs,all,saved,headers);
                if(readable&&!needs.isEmpty()){
                    Set<String> matches=new LinkedHashSet<>();
                    for(ArduinoDependencies.Need need:needs){
                        if(need.installed!=null&&!need.installed.enabled&&need.accepts(need.installed))
                            matches.add(need.installed.title()+" · 可在工程中重新启用");
                        matches.add(need.localSummary(saved));
                    }
                    result="可通过“处理依赖”查看\n"+String.join("\n",matches)+"\n\n当前工程\n"+result;
                }
            }
            String report=result;
            return ()->{
                AlertDialog.Builder prompt=new AlertDialog.Builder(host).setTitle("工程依赖").setMessage(report)
                        .setNegativeButton("关闭",null);
                if(!headers.isEmpty()&&host.boardLibraryPack()!=null)
                    prompt.setPositiveButton("内置库",(a,w)->boardLibraries(tree));
                else prompt.setPositiveButton("返回工程库",(a,w)->manage(tree));
                if(!needs.isEmpty())prompt.setNeutralButton("处理依赖",(a,w)->{
                    String[] names=new String[needs.size()];
                    for(int i=0;i<names.length;i++)names[i]=needs.get(i).title();
                    new AlertDialog.Builder(host).setTitle("选择要处理的依赖").setItems(names,(d,i)->
                            dependencySources(tree,needs.get(i))).setNegativeButton("返回",(d,v)->checkDependencies(tree)).show();
                });
                prompt.show();
            };
        });
    }
    private void dependencySources(WorkspaceFiles tree,ArduinoDependencies.Need need){
        if(!current(tree))return;
        run("正在匹配本机库",()->{
            List<LibraryShelf.Saved> saved=shelf.list();
            saved.removeIf(item->!need.accepts(item.info));
            return ()->{
                LinearLayout body=form();
                label(body,need.report());
                label(body,need.header==null?"仅列出架构匹配或未指定架构，且满足全部已知版本条件的库。安装后请再次检查依赖。":
                        "仅按公开头文件名匹配，本机可能有多个同名头文件。请核对库的作者、功能和版本后再安装。");
                List<Runnable> actions=new ArrayList<>();
                List<String> labels=new ArrayList<>();
                if(need.installed!=null&&!need.installed.enabled&&need.accepts(need.installed)){
                    labels.add("查看已停用的库");
                    actions.add(()->libraryDetails(tree,need.installed));
                }
                for(LibraryShelf.Saved item:saved){
                    labels.add("本机 · "+item.title());
                    actions.add(()->run("正在核对本机库",()->{
                        ArduinoZip zip=shelf.load(item);
                        if(!need.accepts(new ArduinoLibrary(zip)))throw new IOException("本机库已变化，请重新检查");
                        return ()->offerLibrary(tree,zip);
                    }));
                }
                if(need.header==null){
                    labels.add("匹配 Arduino 在线库");
                    actions.add(()->matchIndex(tree,need));
                }
                AlertDialog dialog=new AlertDialog.Builder(host).setTitle(need.name).setView(scroll(body))
                        .setNegativeButton("返回",(d,w)->checkDependencies(tree)).create();
                for(int i=0;i<labels.size();i++){
                    android.widget.Button button=new android.widget.Button(host);
                    button.setText(labels.get(i));button.setAllCaps(false);body.addView(button);
                    Runnable action=actions.get(i);
                    button.setOnClickListener(v->{dialog.dismiss();if(current(tree))action.run();});
                }
                dialog.show();
            };
        });
    }
    private void matchIndex(WorkspaceFiles tree,ArduinoDependencies.Need need){
        ArduinoCatalog index=new ArduinoCatalog(host);
        if(index.updated()>0){versions(tree,index,need.name,need);return;}
        new AlertDialog.Builder(host).setTitle("首次使用在线库")
                .setMessage("将从 downloads.arduino.cc 下载库索引，再在本机查找符合要求的版本。下载库文件前会再次确认。")
                .setNegativeButton("取消",null).setPositiveButton("刷新索引",(d,w)->network("正在刷新索引",()->{
                    index.refresh();
                    return ()->versions(tree,index,need.name,need);
                })).show();
    }
    private void catalog(WorkspaceFiles tree,ArduinoCatalog index,String keyword){
        LinearLayout body=form();
        long last=index.updated();
        label(body,last==0?"首次使用请刷新索引。":"本地索引  "+java.text.DateFormat.getDateTimeInstance().format(new Date(last)));
        label(body,"刷新和下载仅访问 downloads.arduino.cc。按名称在本地搜索，列出声明支持 ESP32 或全部架构的库。库仍需符合 C++ 工程限制。");
        EditText input=new EditText(host);input.setSingleLine();input.setHint(R.string.library_search_hint);
        input.setText(keyword);body.addView(input);
        AlertDialog dialog=new AlertDialog.Builder(host).setTitle("Arduino 在线库").setView(scroll(body))
                .setNegativeButton("关闭",null).setNeutralButton("刷新索引",(d,w)->network("正在下载并整理索引",()->{
                    int count=index.refresh();
                    return ()->{message("已收录 "+count+" 个库版本");catalog(tree,index,input.getText().toString());};
                })).setPositiveButton("搜索",(d,w)->{
                    String query=input.getText().toString().trim();
                    run("正在搜索本地索引",()->{
                        List<String> names=index.search(query);
                        return ()->{
                            AlertDialog.Builder results=new AlertDialog.Builder(host).setTitle("搜索结果 · 最多 80 项");
                            if(names.isEmpty())results.setMessage("没有匹配的库，请尝试其他名称。");
                            else results.setItems(names.toArray(new String[0]),(a,i)->versions(tree,index,names.get(i),null));
                            results.setNegativeButton("重新搜索",(a,i)->catalog(tree,index,query)).show();
                        };
                    });
                }).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(last>0);
    }
    private void versions(WorkspaceFiles tree,ArduinoCatalog index,String name,ArduinoDependencies.Need need){
        run("正在读取版本",()->{
            List<ArduinoCatalog.Release> releases=need==null?index.versions(name):index.compatible(need);
            if(need!=null&&releases.isEmpty())return ()->new AlertDialog.Builder(host).setTitle("在线索引中没有匹配的版本")
                    .setMessage(need.report()+"\n\n请核对库名、版本范围和索引日期。可手动搜索全部版本，但仍需自行确认兼容性。")
                    .setPositiveButton("手动搜索",(d,w)->catalog(tree,index,name)).setNegativeButton("关闭",null).show();
            if(releases.isEmpty())throw new IOException("库索引已变化，请重新搜索");
            String[] labels=new String[releases.size()];
            for(int i=0;i<labels.length;i++){
                ArduinoCatalog.Release r=releases.get(i);
                labels[i]=r.version+" · "+android.text.format.Formatter.formatFileSize(host,r.size);
            }
            return ()->{
                LinearLayout body=form();
                Spinner version=choice(body,"选择版本",labels,0);
                if(need!=null)label(body,need.report()+"\n仅列出满足以上要求的版本。");
                TextView details=new TextView(host);details.setText(releases.get(0).summary);body.addView(details);
                version.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
                    public void onItemSelected(android.widget.AdapterView<?> parent,View view,int i,long id){details.setText(releases.get(i).summary);}
                    public void onNothingSelected(android.widget.AdapterView<?> parent){}
                });
                label(body,"下载前请确认来源。下载后校验长度与 SHA-256，检查源码后再选择是否安装。");
                new AlertDialog.Builder(host).setTitle(name).setView(scroll(body))
                        .setNegativeButton("返回",(d,w)->catalog(tree,index,name))
                        .setNeutralButton("查看示例",(d,w)->{
                            ArduinoCatalog.Release release=releases.get(version.getSelectedItemPosition());
                            network("正在下载示例",()->examples(index.download(release)));
                        })
                        .setPositiveButton("下载",(d,w)->{
                            ArduinoCatalog.Release release=releases.get(version.getSelectedItemPosition());
                            network("正在下载并校验 "+name,()->{
                                ArduinoZip archive=onlineArchive(host.getCacheDir(),release,index.download(release));
                                if(need!=null&&!need.accepts(new ArduinoLibrary(archive)))
                                    throw new IOException("库的实际声明与工程依赖不匹配，未安装");
                                return ()->offerLibrary(tree,archive);
                            });
                        }).show();
            };
        });
    }
    static ArduinoZip onlineArchive(File cache,ArduinoCatalog.Release release,byte[] data)throws IOException{
        release.verify(data);
        File file=File.createTempFile("library-",".zip",cache);
        try{
            Files.write(file.toPath(),data);
            ArduinoZip lib=ArduinoZip.read(file,true);
            ArduinoLibrary meta=new ArduinoLibrary(lib);
            if(!meta.name.equalsIgnoreCase(release.name)||!ArduinoDependencies.sameVersion(release.version,meta.version))
                throw new IOException("库名称或版本与索引不符，请检查来源");
            return lib;
        }finally{Files.deleteIfExists(file.toPath());}
    }
    private void network(String title,java.util.concurrent.Callable<Runnable> job){
        AlertDialog progress=new AlertDialog.Builder(host).setMessage(title+"……").setCancelable(false)
                .setNegativeButton("取消",null).show();
        Thread task=new Thread(()->{
            Runnable result;
            try{result=job.call();}
            catch(Exception failure){result=()->error(title+"失败\n"+failure.getMessage()+"\n可继续使用已有的本地索引或从 ZIP 导入。");}
            Runnable finish=result;
            host.runOnUiThread(()->{
                if(!progress.isShowing()||host.isFinishing()||host.isDestroyed())return;
                progress.dismiss();finish.run();
            });
        },"arduino-catalog");
        progress.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v->{progress.dismiss();task.interrupt();});
        task.start();
    }
    private boolean current(WorkspaceFiles tree){
        if(tree==host.currentFolderTree()&&host.projectMode()&&host.supportsProjectLibraries())return true;
        error("工作区或语言包已变化，请重新打开工程库");return false;
    }
    private void libraryDetails(WorkspaceFiles tree,ArduinoLibrary lib){
        String verb=lib.enabled?"停用":"启用";
        LinearLayout body=form();
        label(body,lib.details());
        label(body,lib.enabled?"停用后保留库文件，编译和导出时跳过该库。":"启用后该库将参与工程编译。");
        android.widget.Button save=new android.widget.Button(host);save.setText(R.string.library_save_local);body.addView(save);
        android.widget.Button update=new android.widget.Button(host);update.setText(R.string.library_update_zip);body.addView(update);
        AlertDialog dialog=new AlertDialog.Builder(host).setTitle(lib.title()).setView(scroll(body))
                .setNegativeButton("关闭",null).setPositiveButton(verb,(d,w)->{
                    if(current(tree))run("正在"+verb+"库",()->{
                        ArduinoProjects.toggle(tree,lib.folder,!lib.enabled);
                        return changed(tree,verb+"了 "+lib.name);
                    });
                }).setNeutralButton("卸载",(d,w)->{
                    if(current(tree))run("正在检查库文件",()->{
                        ArduinoZip before=LibraryShelf.snapshot(tree,lib);
                        return ()->confirmChange(tree,lib,before,null);
                    });
                }).show();
        save.setOnClickListener(v->{
            dialog.dismiss();
            if(current(tree))run("正在保存本机库",()->{
                LibraryShelf.SaveResult saved=shelf.save(tree,lib);
                if(saved==LibraryShelf.SaveResult.IDENTICAL)return ()->message("本机库已保存相同内容，未重复保存 "+lib.title());
                if(saved==LibraryShelf.SaveResult.VARIANT)return ()->message("同名同版本的内容有差异，已另存一份 "+lib.title());
                return ()->message("已保存 "+lib.title()+"，其他工程可从本机库安装");
            });
        });
        update.setOnClickListener(v->{
            dialog.dismiss();
            if(current(tree)){updateFolder=lib.folder;pick(LIBRARY);}
        });
    }
    private void confirmChange(WorkspaceFiles tree,ArduinoLibrary lib,ArduinoZip before,ArduinoZip next){
        boolean remove=next==null;
        String verb=remove?"卸载":"替换";
        String detail="工程  "+tree.name()+"\n当前  "+lib.title();
        if(!remove){
            ArduinoLibrary incoming=new ArduinoLibrary(next);
            detail+="\n导入  "+incoming.title()+"\n\n"+incoming.details()
                    +"\n\n保留原目录与启停状态。请核对版本，确认后将替换整个库。";
        }
        new AlertDialog.Builder(host).setTitle(verb+" "+lib.name+"？")
                .setMessage(detail+"\n\n原版本及本地修改将保存在“本机库”，可重新安装。其他工程不受影响。")
                .setNegativeButton("取消",null).setPositiveButton("确认"+verb,(d,w)->{
                    if(current(tree))run("正在"+verb+"库",()->{
                        shelf.change(tree,lib,before,next);
                        return changed(tree,"已"+verb+" "+lib.title()+"，原版本已保存到本机库。");
                    });
                }).show();
    }
    private void browseShelf(WorkspaceFiles tree){
        run("正在读取本机库",()->{
            List<LibraryShelf.Saved> entries=shelf.list();
            String[] labels=new String[entries.size()];
            for(int i=0;i<entries.size();i++)labels[i]=entries.get(i).title();
            return ()->{
                AlertDialog.Builder list=new AlertDialog.Builder(host).setTitle("本机库 · "+entries.size()+" 份存档");
                if(entries.isEmpty())list.setMessage("在工程库中点击已安装的库，选择“保存到本机库”。更新和卸载时也会自动保留原版本。");
                else list.setItems(labels,(d,i)->{
                    LibraryShelf.Saved item=entries.get(i);
                    new AlertDialog.Builder(host).setTitle(item.title()).setMessage(item.info.details()
                            +"\n\n安装独立副本到 "+tree.name()+"，后续编辑互不影响。")
                            .setPositiveButton("安装到工程",(a,w)->{
                                if(current(tree))run("正在安装本机库",()->install(tree,shelf.load(item)));
                            }).setNegativeButton("返回",(a,w)->browseShelf(tree))
                            .setNeutralButton("删除记录",(a,w)->new AlertDialog.Builder(host).setTitle("永久删除此版本？")
                                    .setMessage(item.title()+"\n只删除本机库中的这一份文件，已安装的工程副本保留。")
                                    .setNegativeButton("取消",null).setPositiveButton("永久删除",(b,k)->run("正在删除本机库版本",()->{
                                        shelf.delete(item);return ()->browseShelf(tree);
                                    })).show()).show();
                });
                list.setNegativeButton("返回工程库",(d,w)->manage(tree)).show();
            };
        });
    }
    void firmware(EmbeddedPanel panel){
        if(panel.monitoring()){
            WorkbenchSheet sheet=host.sheet("ESP32-S3 固件");
            sheet.section("串口监视中");
            sheet.note(panel.firmwareSummary());
            sheet.action("停止串口监视","停止后可重新选择固件",true,panel::stop);
            sheet.show();
            return;
        }
        if(panel.active()||host.editorTaskActive()){
            message("请先停止当前任务，再选择固件");
            return;
        }
        WorkbenchSheet sheet=host.sheet("ESP32-S3 固件");
        java.util.concurrent.Callable<MergedFirmware> selected=panel.exportImage();
        sheet.section(panel.connectionStatus());
        if(selected!=null){
            sheet.primary("核对设备并烧录",host::uploadFirmware);
            sheet.note(panel.firmwareSummary());
            sheet.action("查看固件详情","分区、容量和完整 SHA-256",true,()->details(panel));
        }else{
            sheet.primary("导入固件 BIN",()->importBin(panel));
            sheet.note("支持本 IDE 导出的 4 MiB 合并镜像。导入后先校验，再由你确认烧录。");
        }
        if(selected!=null)sheet.action("导入固件 BIN","改选其他镜像",true,()->importBin(panel));
        sheet.action("本机固件存档","选择以前保存的固件",true,()->
                openArchive(panel,new FirmwareArchive(host.getNoBackupFilesDir())));
        sheet.action("选择 USB 设备","连接开发板的原生 USB 接口",true,()->{
            host.showDevicePanel();
            panel.chooseDevice();
        });
        sheet.action("编译与固件","导出 BIN、管理缓存和取消选择",true,()->tools(host.embeddedPack(),panel));
        sheet.show();
    }
    private void importBin(EmbeddedPanel panel){
        pendingPanel=panel;
        pick(IMPORT_BIN);
    }
    private void details(EmbeddedPanel panel){
        java.util.concurrent.Callable<MergedFirmware> selected=panel.exportImage();
        if(selected==null){error("当前没有可用固件，请编译或导入 BIN");return;}
        String origin=panel.firmwareOrigin();
        run("正在核对固件",()->{
            MergedFirmware image=selected.call();
            String table=partitionRows(image);
            return ()->showFirmwareInfo(image,origin,table);
        });
    }
    void tools(PackRegistry.Descriptor pack,EmbeddedPanel panel){
        if(pack==null)return;
        boolean supported=EmbeddedContract.OBJECTS_V1.equals(
                pack.manifest.optJSONObject("embeddedWorkspace").optString(EmbeddedContract.CACHE_CONTROL));
        if(!supported){showTools(pack,panel,-1);return;}
        run("正在读取编译缓存",()->{
            try{
                long bytes=EmbeddedPackClient.cache(host,pack,false);
                return ()->showTools(pack,panel,bytes);
            }catch(Exception unavailable){
                // Local firmware operations do not require the compiler service.
                return ()->showTools(pack,panel,-2);
            }
        });
    }
    private void showTools(PackRegistry.Descriptor pack,EmbeddedPanel panel,long bytes){
        String size=bytes==-2?"暂时无法读取缓存，请稍后重试":bytes<0?"请更新 Arduino 语言包以管理缓存":bytes==0?"缓存为空":
                "增量编译缓存占用 "+android.text.format.Formatter.formatFileSize(host,bytes);
        LinearLayout body=form();
        android.widget.Button load=new android.widget.Button(host);
        load.setText(R.string.firmware_import);
        body.addView(load);
        android.widget.Button save=new android.widget.Button(host);
        save.setText(R.string.firmware_export);
        save.setEnabled(panel.exportImage()!=null);
        body.addView(save);
        android.widget.Button snapshots=new android.widget.Button(host);
        snapshots.setText(R.string.firmware_archive);body.addView(snapshots);
        label(body,save.isEnabled()?panel.firmwareOrigin()+"\n完整镜像可能包含私密配置，请妥善保管。":
                "支持本 IDE 导出的 ESP32-S3 4 MiB 完整固件。");
        android.widget.Button unset=new android.widget.Button(host);
        unset.setText(R.string.firmware_deselect);
        if(panel.imported())body.addView(unset);
        label(body,size);
        android.widget.Button clear=new android.widget.Button(host);
        clear.setText(R.string.firmware_clear_cache);clear.setEnabled(bytes>=0);
        body.addView(clear);
        label(body,"清空后所有工程首次编译都需要重建。工程、库、工具链和当前固件会保留。");
        AlertDialog dialog=new AlertDialog.Builder(host).setTitle("编译与固件").setView(scroll(body))
                .setNeutralButton("固件详情",(d,w)->details(panel)).setNegativeButton("关闭",null).show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(save.isEnabled());
        snapshots.setOnClickListener(v->{
            dialog.dismiss();
            openArchive(panel,new FirmwareArchive(host.getNoBackupFilesDir()));
        });
        load.setOnClickListener(v->{
            dialog.dismiss();
            importBin(panel);
        });
        unset.setOnClickListener(v->{
            dialog.dismiss();
            panel.dismissImport();
            message("已取消选择，原 BIN 文件保留");
        });
        clear.setOnClickListener(v->{
            dialog.dismiss();
            run("正在清空增量编译缓存",()->{
                long remaining=EmbeddedPackClient.cache(host,pack,true);
                if(remaining!=0)throw new IOException("缓存仍在使用，请稍后重试");
                return ()->{message("增量编译缓存已清空");showTools(pack,panel,remaining);};
            });
        });
        save.setOnClickListener(v->{
            dialog.dismiss();
            pendingImage=panel.exportImage();
            if(pendingImage==null){error("请重新编译后导出");return;}
            pick(FIRMWARE);
        });
    }

    private void openArchive(EmbeddedPanel panel,FirmwareArchive archive){
        run("正在读取固件存档",()->{
            List<FirmwareArchive.Entry> entries=archive.entries();
            return ()->{
                LinearLayout body=form();
                java.util.concurrent.Callable<MergedFirmware> selected=panel.exportImage();
                android.widget.Button save=new android.widget.Button(host);
                save.setText(R.string.firmware_snapshot);
                save.setEnabled(selected!=null&&entries.size()<FirmwareArchive.LIMIT);
                body.addView(save);
                String hint=entries.size()>=FirmwareArchive.LIMIT?"已满，请先导出并删除不需要的存档。":
                        selected==null?"请先编译或导入固件。":"每份占用 4 MiB。";
                label(body,hint+"存档仅在本机保存，卸载应用会删除。");
                AlertDialog list=new AlertDialog.Builder(host).setTitle("本机固件存档 · "+entries.size()+"/"+FirmwareArchive.LIMIT)
                        .setView(scroll(body)).setNegativeButton("关闭",null).create();
                save.setOnClickListener(v->{list.dismiss();nameSnapshot(panel,archive,null,selected);});
                for(FirmwareArchive.Entry entry:entries){
                    android.widget.Button item=new android.widget.Button(host);
                    item.setText(entry.name);item.setAllCaps(false);body.addView(item);
                    label(body,android.text.format.DateFormat.format("yyyy-MM-dd HH:mm",entry.saved)+" · "+entry.id());
                    item.setOnClickListener(v->{list.dismiss();snapshotActions(panel,archive,entry);});
                }
                list.show();
            };
        });
    }
    private void nameSnapshot(EmbeddedPanel panel,FirmwareArchive archive,FirmwareArchive.Entry entry,
                              java.util.concurrent.Callable<MergedFirmware> selected){
        LinearLayout body=form();
        label(body,"名称限 40 个字。固件可能包含密码等私密配置，请妥善保管。");
        EditText name=new EditText(host);name.setSingleLine();
        name.setText(entry==null?"固件-"+System.currentTimeMillis():entry.name);
        name.selectAll();body.addView(name);
        AlertDialog prompt=new AlertDialog.Builder(host).setTitle(entry==null?"保存固件存档":"重命名存档")
                .setView(scroll(body)).setNegativeButton("取消",null).setPositiveButton("保存",null).show();
        prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String title=name.getText().toString();
            run("正在校验并保存",()->{
                FirmwareArchive.Entry snapshot=entry==null?archive.save(title,selected.call()):archive.rename(entry,title);
                return ()->{prompt.dismiss();message("已保存 "+snapshot.name);openArchive(panel,archive);};
            });
        });
    }
    private void snapshotActions(EmbeddedPanel panel,FirmwareArchive archive,FirmwareArchive.Entry entry){
        String[] actions={"查看并选择固件","与当前固件比对","重命名存档","删除存档"};
        new AlertDialog.Builder(host).setTitle(entry.name).setItems(actions,(d,which)->{
            if(which==0){
                run("正在校验存档",()->{
                    MergedFirmware image=archive.load(entry);
                    return ()->previewArchive(panel,entry,image);
                });
            }else if(which==1){
                java.util.concurrent.Callable<MergedFirmware> selected=panel.exportImage();
                if(selected==null){error("请先编译或选择要比对的固件");return;}
                run("正在比对固件",()->{
                    MergedFirmware saved=archive.load(entry),current=selected.call();
                    String report=FirmwareArchive.difference(saved,current)+"\n\n存档 · "+entry.name+"\n"+saved.usage()+
                            "\n"+saved.sha256+"\n\n当前固件\n"+current.usage()+"\n"+current.sha256;
                    return ()->new AlertDialog.Builder(host).setTitle("本机固件比对").setMessage(report)
                            .setPositiveButton("关闭",null).show();
                });
            }else if(which==2)nameSnapshot(panel,archive,entry,null);
            else new AlertDialog.Builder(host).setTitle("删除这份存档？")
                    .setMessage(entry.name+"\nSHA-256 "+entry.sha+"\n仅删除这份本机存档。已选固件和导出的 BIN 文件会保留。")
                    .setNegativeButton("取消",null).setPositiveButton("确认删除",(confirm,w)->run("正在删除存档",()->{
                        archive.remove(entry);
                        return ()->openArchive(panel,archive);
                    })).show();
        }).setNegativeButton("返回",(d,w)->openArchive(panel,archive)).show();
    }
    private void previewArchive(EmbeddedPanel panel,FirmwareArchive.Entry entry,MergedFirmware image){
        String workspace=host.currentWorkspaceKey();
        LinearLayout body=form();
        label(body,entry.name+"\n"+image.usage()+"\n"+image.partition.details()+"\nSHA-256\n"+image.sha256);
        label(body,"选择后会替换当前固件，源码保持不变。请核对版本，烧录需要另行确认。");
        new AlertDialog.Builder(host).setTitle("存档校验通过").setView(scroll(body))
                .setNegativeButton("取消",null).setPositiveButton(R.string.firmware_select,(d,w)->{
                    if(!workspace.equals(host.currentWorkspaceKey())){error("工作区已变化，请重新选择");return;}
                    long token=panel.beginImport();
                    if(token<0||!panel.selectImport(token,"存档 · "+entry.name,image)){error("请结束当前任务后重新选择");return;}
                    host.showDevicePanel();
                }).show();
    }
    static String partitionRows(MergedFirmware image)throws IOException{
        if(image.partition==null)throw new IOException("固件分区方案未知");
        byte[] bytes=image.copyBytes();
        StringBuilder rows=new StringBuilder();
        for(int p=0x8000;p<0x8c00&&MergedFirmware.u16(bytes,p)==0x50aa;p+=32){
            int length=0;
            while(length<16&&bytes[p+12+length]!=0)length++;
            String name=new String(bytes,p+12,length,java.nio.charset.StandardCharsets.US_ASCII);
            if(rows.length()>0)rows.append('\n');
            rows.append(String.format(Locale.ROOT,"%-8s 0x%06X  %4d KiB",name,
                    MergedFirmware.u32(bytes,p+4),MergedFirmware.u32(bytes,p+8)/1024));
        }
        return rows.toString();
    }
    private void showFirmwareInfo(MergedFirmware image,String origin,String table){
        LinearLayout body=form();
        label(body,origin+"\nESP32-S3 · 4 MiB · "+image.partition.key+"\n"+image.usage());
        android.widget.ProgressBar usage=new android.widget.ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal);
        usage.setMax(image.partition.appSize);usage.setProgress(image.appBytes());
        body.addView(usage,new LinearLayout.LayoutParams(-1,dp(20)));
        label(body,String.format(Locale.ROOT,"应用分区剩余 %,d 字节",image.partition.appSize-image.appBytes()));
        label(body,"分区、起始地址与容量");
        TextView rows=new TextView(host);rows.setTypeface(android.graphics.Typeface.MONOSPACE);
        rows.setTextSize(13);rows.setText(table);rows.setTextIsSelectable(true);
        android.widget.HorizontalScrollView horizontal=new android.widget.HorizontalScrollView(host);
        horizontal.addView(rows);body.addView(horizontal);
        label(body,"完整镜像 SHA-256");
        TextView digest=new TextView(host);digest.setTypeface(android.graphics.Typeface.MONOSPACE);
        digest.setText(image.sha256);digest.setTextIsSelectable(true);body.addView(digest);
        label(body,"完整烧录会覆盖前 4 MiB。确认时可选“仅更新应用”，通过板上布局检查后只写 app0，保留配置和文件。");
        new AlertDialog.Builder(host).setTitle("固件详情").setView(scroll(body))
                .setPositiveButton("关闭",null).show();
    }

    private void pick(int request){
        if(request!=FIRMWARE&&request!=IMPORT_BIN&&!host.saveBeforeSwitch())return;
        Intent intent=new Intent(request==EXPORT||request==FIRMWARE?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        if(request==FIRMWARE){
            intent.setType("application/octet-stream");
            intent.putExtra(Intent.EXTRA_TITLE,"ESP32-S3-"+System.currentTimeMillis()+".merged.bin");
        }else if(request==EXPORT){
            intent.setType("application/zip");
            intent.putExtra(Intent.EXTRA_TITLE,"Arduino-"+System.currentTimeMillis()+".zip");
        }else intent.setType("*/*");
        pendingRequest=request;
        pendingWorkspace=host.currentWorkspaceKey();
        try{host.startActivityForResult(intent,request);}
        catch(ActivityNotFoundException unavailable){pendingPanel=null;pendingImage=null;pendingWorkspace=null;pendingRequest=0;error("系统文件选择器不可用");}
    }
    boolean result(int request,int result,Intent data){
        if(request!=IMPORT&&request!=EXPORT&&request!=LIBRARY&&request!=FIRMWARE&&request!=IMPORT_BIN&&request!=EXAMPLES)return false;
        EmbeddedPanel panel=pendingPanel;
        pendingPanel=null;
        java.util.concurrent.Callable<MergedFirmware> firmware=pendingImage;
        pendingImage=null;
        boolean valid=request==pendingRequest&&host.currentWorkspaceKey().equals(pendingWorkspace);
        String target=request==LIBRARY?updateFolder:null;
        updateFolder=null;
        pendingWorkspace=null;pendingRequest=0;
        if(result!=Activity.RESULT_OK||data==null||data.getData()==null)return true;
        if(!valid){error("工作区已变化，请重新选择文件");return true;}
        Uri uri=data.getData();
        if(request==IMPORT_BIN){
            if(panel==null){error("会话已结束，请重新选择固件");return true;}
            long token=panel.beginImport();
            if(token<0){error("请结束当前任务并确认 Arduino 语言包已启用");return true;}
            if(!"content".equals(uri.getScheme())){error("请从系统文件选择器打开固件");return true;}
            run("正在校验 ESP32-S3 固件",()->{
                ContentResolver resolver=host.getContentResolver();
                String name=firmwareName(resolver,uri);
                MergedFirmware image;
                try(InputStream in=resolver.openInputStream(uri)){image=MergedFirmware.readPocketS3(in);}
                return ()->previewFirmware(panel,token,name,image);
            });
            return true;
        }
        if(!"content".equals(uri.getScheme())){error("请选择系统文件提供者中的文件");return true;}
        WorkspaceFiles tree=host.currentFolderTree();
        if(request==EXAMPLES){
            run("正在读取库示例",()->{
                byte[] dataBytes;
                try(InputStream in=host.getContentResolver().openInputStream(uri)){
                    dataBytes=ArduinoZip.bytes(in,ArduinoZip.MAX_ZIP);
                }
                return examples(dataBytes);
            });
            return true;
        }
        if(request==FIRMWARE){
            if(firmware==null){error("编译会话已结束，请重新编译");return true;}
            run("正在导出并校验固件",()->{
                MergedFirmware image=firmware.call();
                writeVerified(host.getContentResolver(),uri,image.copyBytes());
                return ()->new AlertDialog.Builder(host).setTitle("固件导出成功")
                        .setMessage("已读回校验 · ESP32-S3 · 0x0\nSHA-256\n"+image.sha256)
                        .setPositiveButton("确定",null).show();
            });
            return true;
        }
        if(request!=IMPORT && (tree==null||!tree.isLocal())){error("请先打开 IDE 工程副本");return true;}
        if(request==EXPORT){
            run("正在导出并校验工程",()->{
                export(host.getContentResolver(),uri,ArduinoProjects.archive(tree));
                return ()->message("工程 ZIP 已保存并通过校验");
            });
        }else run("正在读取并检查 ZIP",()->{
            ArduinoZip archive=read(host.getContentResolver(),uri,host.getCacheDir(),request==LIBRARY);
            if(archive.library){
                if(request==IMPORT)return ()->offerLibrary(tree,archive);
                if(target!=null){
                    ArduinoLibrary match=LibraryShelf.match(LibraryShelf.installed(tree),new ArduinoLibrary(archive));
                    if(match==null||!target.equals(match.folder))throw new IOException("所选 ZIP 与要更新的库不一致，原库已保留");
                }
                return install(tree,archive);
            }
            SketchProject project=archive.project();
            if(!project.inoTabs.isEmpty()&&!host.supportsIno())throw new IOException("请更新并重新验证 Arduino 语言包以打开 .ino 工程");
            WorkspaceFiles copy=ArduinoProjects.restore(host,archive);
            String entry=!project.inoTabs.isEmpty()?project.inoTabs.get(0):project.files.containsKey("main.cpp")?"main.cpp":project.files.containsKey("src/main.cpp")?
                    "src/main.cpp":project.units.stream().filter(path->!path.startsWith("libraries/")).findFirst()
                    .orElse(project.units.get(0));
            return ()->host.openCopy(copy,entry);
        });
        return true;
    }
    private Runnable examples(byte[] data)throws IOException{
        File temp=File.createTempFile("examples-",".zip",host.getCacheDir());
        ArduinoZip lib;
        try{
            Files.write(temp.toPath(),data);
            lib=ArduinoZip.read(temp,true);
        }finally{Files.deleteIfExists(temp.toPath());}
        if(lib.exampleRoots.isEmpty())throw new IOException("此库没有可打开的 examples/子目录/*.ino 示例");
        String[] folders=lib.exampleRoots.keySet().toArray(new String[0]);
        return ()->new AlertDialog.Builder(host).setTitle(new ArduinoLibrary(lib).title()+" · 新建示例副本")
                .setItems(folders,(d,index)->{
                    if(!host.supportsIno()||!host.supportsProjectLibraries()){error("请重新启用 Arduino 语言包");return;}
                    run("正在创建示例工程",()->{
                        File file=File.createTempFile("example-",".zip",host.getCacheDir());
                        try{
                            Files.write(file.toPath(),data);
                            ArduinoZip project=lib.example(file,folders[index]);
                            String entry=project.project().inoTabs.get(0);
                            WorkspaceFiles copy=ArduinoProjects.restore(host,project);
                            return ()->host.openCopy(copy,entry);
                        }finally{Files.deleteIfExists(file.toPath());}
                    });
                }).setNegativeButton("取消",null).show();
    }
    private void offerLibrary(WorkspaceFiles tree,ArduinoZip library){
        if(tree==null||tree!=host.currentFolderTree()||!tree.isLocal()||!host.projectMode()){
            error(library.name+" 是 Arduino 库。请先打开含 setup() 和 loop() 的 IDE 工程副本，再用“文件 → 工程库”导入。");
            return;
        }
        if(!host.supportsProjectLibraries()){error("请更新并重新验证 Arduino 语言包后使用工程库");return;}
        new AlertDialog.Builder(host).setTitle("检测到 Arduino 库")
            .setMessage("将 "+new ArduinoLibrary(library).title()+" 安装到当前工程 "+tree.name()+"？\n\n"
                    +new ArduinoLibrary(library).details()+"\n\n将保留当前主程序。")
            .setNegativeButton("取消",null)
            .setPositiveButton("安装到当前工程",(d,w)->{
                if(host.currentFolderTree()!=tree||!host.projectMode()){error("工作区已变化，请重新选择文件");return;}
                run("正在安装工程库",()->install(tree,library));
            }).show();
    }
    private static String firmwareName(ContentResolver resolver,Uri uri){
        try(Cursor cursor=resolver.query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(cursor!=null&&cursor.moveToFirst()&&!cursor.isNull(0)){
                String name=cursor.getString(0).replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]","").trim();
                if(!name.isEmpty())return name.length()>80?name.substring(0,60)+"…"+name.substring(name.length()-16):name;
            }
        }catch(RuntimeException ignored){ /* Display names are optional. */ }
        return "ESP32-S3.bin";
    }
    private void previewFirmware(EmbeddedPanel panel,long token,String name,MergedFirmware image){
        LinearLayout body=form();
        label(body,name);
        label(body,"ESP32-S3 · 4 MiB · 起始地址 0x0\n启动程序、分区和应用镜像校验通过。\n"+image.usage()+"\n"+image.partition.details());
        label(body,"SHA-256");
        TextView hash=new TextView(host);
        hash.setText(image.sha256);hash.setTextIsSelectable(true);
        hash.setTypeface(android.graphics.Typeface.MONOSPACE);body.addView(hash);
        label(body,"请核对摘要并确认来源可信。此固件独立于当前源码，选择后仍需点击“烧录”并确认。");
        new AlertDialog.Builder(host).setTitle(R.string.firmware_confirm).setView(scroll(body))
                .setNegativeButton("取消",null).setPositiveButton(R.string.firmware_select,(d,w)->{
                    if(!panel.selectImport(token,name,image)){error("工作区或任务已变化，请重新导入");return;}
                    host.showDevicePanel();
                }).show();
    }
    private Runnable install(WorkspaceFiles tree,ArduinoZip archive)throws IOException{
        ArduinoLibrary incoming=new ArduinoLibrary(archive);
        ArduinoLibrary current=LibraryShelf.match(LibraryShelf.installed(tree),incoming);
        if(current!=null){
            ArduinoZip old=LibraryShelf.snapshot(tree,current);
            if(LibraryShelf.same(old,archive))return ()->message("工程中已安装相同内容 · "+current.title());
            return ()->confirmChange(tree,current,old,archive);
        }
        ArduinoProjects.install(tree,archive);
        String header="";
        for(String path:archive.files.keySet())if(path.matches("(?i)src/[^/]+\\.h(pp)?")){
            header=path.substring(4);break;
        }
        return changed(tree,"已安装到 "+tree.name()+"\nlibraries/"+archive.name+"/src/\n可在源码中引用\n#include <"+header+">");
    }
    static ArduinoZip read(ContentResolver resolver,Uri uri,File cache,boolean library)throws IOException{
        File temp=File.createTempFile("arduino-",".zip",cache);
        try{
            try(InputStream in=resolver.openInputStream(uri)){Files.write(temp.toPath(),ArduinoZip.bytes(in,ArduinoZip.MAX_ZIP));}
            return ArduinoZip.read(temp,library);
        }finally{Files.deleteIfExists(temp.toPath());}
    }
    static void export(ContentResolver resolver,Uri uri,ArduinoZip archive)throws IOException{
        writeVerified(resolver,uri,archive.encode());
    }
    static void writeVerified(ContentResolver resolver,Uri uri,byte[] data)throws IOException{
        try(InputStream existing=resolver.openInputStream(uri)){
            if(existing==null||existing.read()!=-1)throw new IOException("请选择新的空文件，已有内容不会被替换");
        }
        try(OutputStream out=resolver.openOutputStream(uri,"wt")){
            if(out==null)throw new IOException("无法写入，请选择其他目录");
            out.write(data);
        }
        try(InputStream verify=resolver.openInputStream(uri)){
            if(!Arrays.equals(data,ArduinoZip.bytes(verify,data.length)))
                throw new IOException("导出文件校验失败，请换一个位置重试");
        }
    }
    private Runnable changed(WorkspaceFiles tree,String detail)throws IOException{
        String entry=ArduinoProjects.entry(tree);
        return ()->{
            host.libraryChanged(tree,entry);
            new AlertDialog.Builder(host).setTitle("工程库已更新").setMessage(detail+"\n请重新编译工程。")
                .setNeutralButton("检查依赖",(d,w)->{if(current(tree))checkDependencies(tree);})
                .setPositiveButton("确定",null).show();
        };
    }
    private void run(String title,java.util.concurrent.Callable<Runnable> task){
        AlertDialog wait=new AlertDialog.Builder(host).setMessage(title+"……").setCancelable(false).show();
        new Thread(()->{
            Runnable done;
            try{done=task.call();}
            catch(Exception failure){
                Exception reason=failure instanceof IOException?PrivateFile.explain((IOException)failure):failure;
                done=()->error(reason.getMessage()==null?reason.toString():reason.getMessage());
            }
            Runnable finish=done;
            host.runOnUiThread(()->{
                if(host.isFinishing()||host.isDestroyed())return;
                wait.dismiss();
                finish.run();
            });
        },"arduino-archives").start();
    }
    private void error(String detail){
        new AlertDialog.Builder(host).setTitle("工程操作未完成").setMessage(detail).setPositiveButton("确定",null).show();
    }
    private void message(String text){Toast.makeText(host,text,Toast.LENGTH_LONG).show();}
}
