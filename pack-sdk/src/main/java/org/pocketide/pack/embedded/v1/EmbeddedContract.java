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
    public static final String SOURCE_FORMAT = "sourceFormat";
    public static final String PROJECT_FORMAT = "arduino-project-v1";
    public static final String LIBRARY_LAYOUT = "libraryLayout";
    public static final String PROJECT_LIBRARIES = "libraries-src-v1";
    public static final String CACHE_CONTROL = "cacheControl";
    public static final String OBJECTS_V1 = "objects-v1";
    public static final String CACHE_INFO = "embeddedCacheInfo";
    public static final String CACHE_CLEAR = "embeddedCacheClear";
    public static final String SKETCH_FORMAT = "sketchFormat";
    public static final String INO_FORMAT = "arduino-ino-v1";
    public static final String C_FORMAT = "cSourceFormat";
    public static final String GNU_C17 = "arduino-gnu17-v1";
    public static final String BOARD_LIBRARIES = "boardLibraries";
    public static final String ESP32_LIBS_V1 = "arduino-esp32-3.0.7-v1";
    public static final String BUILD_OPTIONS = "buildOptions";
    public static final String PROJECT_OPTIONS = "arduino-options-v1";
    public static final String ERROR_PATH = "errorPath";
    public static final String FIRMWARE_SHA256 = "firmwareSha256";
    public static final int MAX_SOURCE_BYTES = 128 * 1024;
    public static final int FIRMWARE_BYTES = 4 * 1024 * 1024;
}
