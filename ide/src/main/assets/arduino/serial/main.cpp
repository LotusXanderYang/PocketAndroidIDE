#include <Arduino.h>

void setup() {
    Serial.begin(115200);
}

void loop() {
    static unsigned count = 0;
    Serial.printf("M4 Serial | build %s | log %d | count %u\n",
                  POCKET_BUILD_ID, CORE_DEBUG_LEVEL, count++);
    delay(1000);
}
