#include <Arduino.h>
#include <Wire.h>

// Check the pin mapping before sending "scan" with LF.
constexpr int dataPin = SDA;
constexpr int clockPin = SCL;

void setup() {
    Serial.begin(115200);
    Serial.setTimeout(200);
}

void loop() {
    static uint32_t prompt;
    if (millis() - prompt >= 5000) {
        prompt = millis();
        Serial.printf("I2C SDA=%d SCL=%d | send scan (LF)\n", dataPin, clockPin);
    }
    if (!Serial.available()) { delay(10); return; }
    String line = Serial.readStringUntil('\n');
    line.trim();
    if (line != "scan") return;
    if (!Wire.begin(dataPin, clockPin, 100000)) {
        Serial.println("I2C init failed");
        return;
    }
    unsigned found = 0;
    for (uint8_t address = 8; address <= 0x77; ++address) {
        Wire.beginTransmission(address);
        uint8_t status = Wire.endTransmission();
        if (status == 0) {
            Serial.printf("ACK 0x%02X\n", address);
            ++found;
        } else if (status != 2) {
            Serial.printf("I2C error %u at 0x%02X\n", status, address);
            break;
        }
    }
    Wire.end();
    Serial.printf("Detected %u address(es)\n", found);
}
