#include <Arduino.h>
#include <esp_partition.h>

#if defined(ARDUINO_PARTITION_huge_app)
constexpr const char *layoutName = "huge_app";
#elif defined(ARDUINO_PARTITION_min_spiffs)
constexpr const char *layoutName = "min_spiffs";
#else
constexpr const char *layoutName = "default";
#endif

void setup() {
    Serial.begin(115200);
}

void loop() {
    const esp_partition_t *app = esp_partition_find_first(
        ESP_PARTITION_TYPE_APP, ESP_PARTITION_SUBTYPE_APP_OTA_0, nullptr);
    const esp_partition_t *fs = esp_partition_find_first(
        ESP_PARTITION_TYPE_DATA, ESP_PARTITION_SUBTYPE_DATA_SPIFFS, nullptr);
    Serial.printf("M10 %s | chip %s | CPU %u MHz | Flash %u KiB | PSRAM %u KiB\n",
                  layoutName, ESP.getChipModel(), ESP.getCpuFreqMHz(),
                  ESP.getFlashChipSize()/1024, ESP.getPsramSize()/1024);
    Serial.printf("app0 %u KiB | spiffs %u KiB | free heap %u bytes\n",
                  app ? app->size/1024 : 0, fs ? fs->size/1024 : 0, ESP.getFreeHeap());
    delay(2000);
}
