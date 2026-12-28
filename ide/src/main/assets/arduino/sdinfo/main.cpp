#include <Arduino.h>
#include <SPI.h>
#include <SD.h>

// Match these pins to an external SPI card reader before sending "info".
constexpr int chipSelect = SS;

void setup() {
    Serial.begin(115200);
    Serial.setTimeout(200);
}

void loop() {
    static uint32_t prompt;
    if (millis() - prompt >= 5000) {
        prompt = millis();
        Serial.printf("SD CS=%d SCK=%d MISO=%d MOSI=%d | send info (LF)\n", chipSelect, SCK, MISO, MOSI);
    }
    if (!Serial.available()) { delay(10); return; }
    String line = Serial.readStringUntil('\n');
    line.trim();
    if (line != "info") return;
    SPI.begin(SCK, MISO, MOSI, chipSelect);
    // The final false disables formatting when a volume cannot be mounted.
    if (SD.begin(chipSelect, SPI, 4000000, "/sd", 5, false)) {
        Serial.printf("Card %llu MiB | volume %llu MiB | used %llu MiB\n",
                      SD.cardSize() >> 20, SD.totalBytes() >> 20, SD.usedBytes() >> 20);
        SD.end();
    } else {
        Serial.println("Mount failed. Check the card and pin mapping.");
    }
    SPI.end();
}
