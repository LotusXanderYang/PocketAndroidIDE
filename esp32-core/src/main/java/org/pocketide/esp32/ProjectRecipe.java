package org.pocketide.esp32;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/** Expand only the source and object slots of the trusted, fixed Arduino recipe. */
public final class ProjectRecipe {
    private final SketchProject project;
    private final String id;

    public ProjectRecipe(SketchProject project, String id) {
        if (!id.matches("[0-9]{1,20}")) throw new IllegalArgumentException("编译 ID 无效");
        this.project = project;
        this.id = id;
    }

    public void writeSources(File task) throws IOException {
        File root = new File(task, "project");
        if (!root.mkdir()) throw new IOException("无法创建独立工程目录");
        for (Map.Entry<String,String> entry : project.files.entrySet()) {
            File file = new File(root, entry.getKey());
            Files.createDirectories(file.getParentFile().toPath());
            Files.write(file.toPath(), entry.getValue().getBytes(StandardCharsets.UTF_8),
                    java.nio.file.StandardOpenOption.CREATE_NEW);
        }
        if (!project.inoTabs.isEmpty())
            Files.write(new File(task, InoSketch.FILE).toPath(),
                    InoSketch.generate(project).getBytes(StandardCharsets.UTF_8),
                    java.nio.file.StandardOpenOption.CREATE_NEW);
    }

    public String object(int index) { return "unit-" + index + ".o"; }
    public boolean isC(int index) { return SketchProject.isC(project.units.get(index)); }

    private static void selectC(List<String> args) throws IOException {
        int flags=args.indexOf("@${PROFILE}/sdk/flags/cpp_flags");
        if(flags<0)throw new IOException("当前语言包缺少切换 C 编译参数的入口");
        args.set(flags,"@${PROFILE}/sdk/flags/c_flags");
        // The C++ wrapper headers shadow standard C headers, e.g. stdlib.h.
        for(int i=args.size()-2;i>=0;i--){
            if(args.get(i).equals("-isystem")&&args.get(i+1).startsWith("${PROFILE}/target/include/c++/")){
                args.remove(i+1);args.remove(i);
            }
        }
    }

    public List<String> compile(List<String> recipe, int index) throws IOException {
        List<String> args = new ArrayList<>(recipe);
        if(isC(index))selectC(args);
        if (project.files.containsKey(ProjectOptions.FILE)) project.options.apply(args);
        int input = args.indexOf("${TASK}/sketch.cpp"), output = args.indexOf("${TASK}/sketch.o");
        int includes = args.indexOf("-I${TASK}");
        if (input < 0 || output < 0 || includes < 0) throw new IOException("编译参数缺少工程占位符");
        String unit = project.units.get(index);
        args.set(input, SketchProject.isIno(unit) ? InoSketch.FILE : "project/" + unit);
        args.set(output, object(index));
        args.remove(includes);
        args.addAll(includes, Arrays.asList("-Iproject", "-Iproject/include", "-Iproject/src",
                "-DPOCKET_BUILD_ID=\"" + id + "\""));
        if(!isC(index))args.addAll(includes+3,Arrays.asList("-include","${PROFILE}/core/Arduino.h"));
        int position = includes + 3;
        for (String root : project.libraryRoots) args.add(position++, "-Iproject/" + root);
        return args;
    }

    public String expanded(int index) { return "unit-" + index + (isC(index)?".i":".ii"); }

    // Always resolve macros and headers with GCC, including __has_include and
    // POCKET_BUILD_ID. The exact resulting translation unit is the cache input.
    public List<String> preprocess(List<String> recipe, int index) throws IOException {
        List<String> args = compile(recipe, index);
        if (!args.remove("-c")) throw new IOException("工程编译参数缺少 -c");
        args.remove("-MMD");
        args.add(0, "-E");
        // With debug info GCC emits a second line marker containing the random
        // task directory. Omit only that marker, preserving source lines and macros.
        args.add("-fno-working-directory");
        args.set(args.indexOf(object(index)), expanded(index));
        return args;
    }

    public List<String> compileExpanded(List<String> recipe, int index) throws IOException {
        List<String> args = compile(recipe, index);
        args.remove("-MMD");
        args.remove("-DPOCKET_BUILD_ID=\"" + id + "\"");
        if(!isC(index)){
            int include = args.indexOf("-include");
            args.remove(include);
            args.remove(include);
        }
        String unit = project.units.get(index);
        args.set(args.indexOf(SketchProject.isIno(unit) ? InoSketch.FILE : "project/" + unit), expanded(index));
        return args;
    }

    public List<String> link(List<String> recipe) throws IOException {
        List<String> args = new ArrayList<>(recipe);
        int at = args.indexOf("${TASK}/sketch.o");
        if (at < 0) throw new IOException("链接参数缺少工程占位符");
        args.remove(at);
        for (int i = 0; i < project.units.size(); i++) args.add(at + i, object(i));
        return args;
    }
}
