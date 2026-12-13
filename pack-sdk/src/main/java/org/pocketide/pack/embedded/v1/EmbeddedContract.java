package org.pocketide.pack.embedded.v1;

/** Optional, independently versioned extension. ILanguagePack v1 stays unchanged. */
public final class EmbeddedContract {
    private EmbeddedContract() { }
    public static final int PROTOCOL_VERSION = 1;
    public static final String ACTION = "org.pocketide.pack.embedded.v1.BUILD";
    public static final String CAPABILITY = "embeddedBuild";
    public static final String PROFILE = "esp32s3-arduino-3.0.7-usbotg-4m";
    public static final String FORMAT = "esp32s3-merged-v1";
    public static final String PROFILE_ID = "profileId";
    public static final String FORMAT_ID = "firmwareFormat";
    public static final String SOURCE_SHA256 = "sourceSha256";
    public static final String FIRMWARE_SHA256 = "firmwareSha256";
    public static final int MAX_SOURCE_BYTES = 128 * 1024;
    public static final int FIRMWARE_BYTES = 4 * 1024 * 1024;
}
