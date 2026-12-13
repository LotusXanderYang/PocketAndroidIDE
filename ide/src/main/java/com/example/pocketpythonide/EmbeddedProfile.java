package com.example.pocketpythonide;

import org.json.JSONObject;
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
}
