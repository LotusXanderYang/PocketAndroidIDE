#include <Arduino.h>
#include "lights.h"

void setup() {
    Serial.begin(115200);
}

void loop() {
    static unsigned step = 0;
    showColor(step);
    Serial.printf("M3 RGB | build %s | step %u\n", POCKET_BUILD_ID, step++);
    delay(400);
}
