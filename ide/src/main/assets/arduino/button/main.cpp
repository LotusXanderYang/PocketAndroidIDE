#include <Arduino.h>

// GPIO 0 is the BOOT button on many ESP32-S3 boards. Press only after startup.
constexpr unsigned button = 0;
constexpr unsigned rgbPin = 48;

void setup() {
    Serial.begin(115200);
    pinMode(button, INPUT_PULLUP);
}

void loop() {
    static int previous = -1;
    int pressed = digitalRead(button) == LOW;
    if (pressed != previous) {
        delay(20);
        if (pressed == (digitalRead(button) == LOW)) {
            previous = pressed;
            rgbLedWrite(rgbPin, 0, pressed ? 24 : 0, 0);
            Serial.printf("Button:%d\n", pressed);
        }
    }
    delay(5);
}
