#include <Arduino.h>
#include <PocketColors.h>

constexpr unsigned ledPin = 48;

void setup() {
    Serial.begin(115200);
}

void loop() {
    static unsigned step = 0;
    PocketColors::show(ledPin, step);
    Serial.printf("M3 LIB | build %s | step %u\n", POCKET_BUILD_ID, step++);
    delay(400);
}
