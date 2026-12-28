#include <Arduino.h>
#include <PocketSignal.h>

void setup() {
    Serial.begin(115200);
}

void loop() {
    static unsigned step = 0;
    showSignal(step);
    Serial.printf("M15 PocketSignal | step %u\n", step++);
    delay(180);
}
