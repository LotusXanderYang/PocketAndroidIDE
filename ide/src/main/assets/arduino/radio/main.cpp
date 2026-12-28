#include <Arduino.h>
#include <WiFi.h>

// Passive radio check. No credentials, SSIDs or access point identifiers are printed.
void setup() {
    Serial.begin(115200);
    Serial.setTimeout(200);
    WiFi.persistent(false);
    WiFi.setAutoReconnect(false);
}

void loop() {
    static uint32_t prompt;
    if (millis() - prompt >= 5000) {
        prompt = millis();
        Serial.println("Send signal (LF) to measure the strongest visible WiFi signal");
    }
    if (!Serial.available()) { delay(10); return; }
    String line = Serial.readStringUntil('\n');
    line.trim();
    if (line != "signal") return;
    if (!WiFi.mode(WIFI_STA)) {
        Serial.println("Radio init failed");
        return;
    }
    Serial.println("Measuring...");
    const int count = WiFi.scanNetworks(false, false, true);
    if (count > 0) {
        int strongest = -128;
        for (int i = 0; i < count && i < 255; ++i) {
            const int strength = WiFi.RSSI(i);
            if (strength > strongest) strongest = strength;
        }
        Serial.printf("strongest_dBm:%d\n", strongest);
    } else {
        Serial.println(count == 0 ? "No signal" : "Measurement failed");
    }
    WiFi.scanDelete();
    WiFi.mode(WIFI_OFF);
}
