package com.example.pocketpythonide;

import org.json.JSONObject;
import org.pocketide.esp32.S3Partition;
import org.pocketide.pack.embedded.v1.EmbeddedContract;

/** The pack selects a supported host layout/profile; it never supplies executable UI. */
final class EmbeddedProfile {
    private EmbeddedProfile() { }
    static boolean valid(JSONObject manifest, String service) {
        JSONObject profile = manifest.optJSONObject("embeddedWorkspace");
        return profile != null && profile.optInt("protocolVersion") == EmbeddedContract.PROTOCOL_VERSION
                && EmbeddedContract.PROFILE.equals(profile.optString(EmbeddedContract.PROFILE_ID))
                && EmbeddedContract.FORMAT.equals(profile.optString(EmbeddedContract.FORMAT_ID))
                && service.equals(profile.optString("service"));
    }
    static boolean declared(PackRegistry.Descriptor pack) {
        return pack != null && pack.supports(EmbeddedContract.CAPABILITY) && valid(pack.manifest, pack.component.getClassName());
    }
    static boolean libraries(PackRegistry.Descriptor pack) {
        return projects(pack) && EmbeddedContract.PROJECT_LIBRARIES.equals(
                pack.manifest.optJSONObject("embeddedWorkspace").optString(EmbeddedContract.LIBRARY_LAYOUT));
    }
    static boolean ino(PackRegistry.Descriptor pack) {
        return projects(pack) && pack.accepts("sketch.ino") && EmbeddedContract.INO_FORMAT.equals(
                pack.manifest.optJSONObject("embeddedWorkspace").optString(EmbeddedContract.SKETCH_FORMAT));
    }
    static boolean cSources(PackRegistry.Descriptor pack) {
        return projects(pack) && pack.accepts("source.c") && EmbeddedContract.GNU_C17.equals(
                pack.manifest.optJSONObject("embeddedWorkspace").optString(EmbeddedContract.C_FORMAT));
    }
    static boolean boardLibraries(PackRegistry.Descriptor pack) {
        return libraries(pack)&&cSources(pack)&&EmbeddedContract.ESP32_LIBS_V1.equals(
                pack.manifest.optJSONObject("embeddedWorkspace").optString(EmbeddedContract.BOARD_LIBRARIES));
    }
    static boolean options(PackRegistry.Descriptor pack) {
        return projects(pack) && EmbeddedContract.PROJECT_OPTIONS.equals(
                pack.manifest.optJSONObject("embeddedWorkspace").optString(EmbeddedContract.BUILD_OPTIONS));
    }
    static boolean projects(PackRegistry.Descriptor pack) {
        return declared(pack) && EmbeddedContract.PROJECT_FORMAT.equals(
                pack.manifest.optJSONObject("embeddedWorkspace").optString(EmbeddedContract.SOURCE_FORMAT));
    }
    static boolean supports(PackRegistry.Descriptor pack,S3Partition scheme){
        if(!projects(pack))return false;
        if(scheme==S3Partition.DEFAULT)return true;
        org.json.JSONArray items=pack.manifest.optJSONObject("embeddedWorkspace").optJSONArray("partitionSchemes");
        if(items!=null)for(int i=0;i<items.length();i++)if(scheme.key.equals(items.optString(i)))return true;
        return false;
    }
}
