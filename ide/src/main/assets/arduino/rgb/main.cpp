#include <Arduino.h>
#include "lights.h"

void setup() {
    Serial.begin(115200);
}

void loop() {
    static unsigned step = 0;
    showColor(step);
    Serial.printf("M4 RGB | build %s | log %d | step %u\n",
                  POCKET_BUILD_ID, CORE_DEBUG_LEVEL, step++);
    delay(400);
}
