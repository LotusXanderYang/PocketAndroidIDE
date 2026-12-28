#include <Arduino.h>
#include <nvs.h>

// Change "A" to "B", compile again and choose the application-only update.
constexpr const char *version = "A";
uint32_t boots = 0;
esp_err_t status;

void setup() {
    Serial.begin(115200);
    nvs_handle_t store;
    status = nvs_open("pocket_demo", NVS_READWRITE, &store);
    if (status != ESP_OK) return;
    status = nvs_get_u32(store, "boots", &boots);
    if (status == ESP_OK || status == ESP_ERR_NVS_NOT_FOUND) {
        // One write per boot. Never erase other keys or partitions.
        ++boots;
        status = nvs_set_u32(store, "boots", boots);
        if (status == ESP_OK) status = nvs_commit(store);
    }
    nvs_close(store);
}

void loop() {
    if (status == ESP_OK)
        Serial.printf("Pocket NVS %s | boots=%lu\n", version, (unsigned long)boots);
    else
        Serial.printf("Pocket NVS error=0x%x\n", (unsigned)status);
    delay(1500);
}
