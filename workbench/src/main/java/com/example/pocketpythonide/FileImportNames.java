package com.example.pocketpythonide;

/** Preserve an accepted language extension when importing a same-named file. */
final class FileImportNames {
    private FileImportNames() { }
    static String alternative(String name, int index) {
        int dot=name.lastIndexOf('.');
        if(dot<1||dot==name.length()-1||index<1)throw new IllegalArgumentException("Invalid import name");
        return name.substring(0,dot)+"_imported_"+index+name.substring(dot);
    }
}
