#include <Arduino.h>
#include "waves.h"

void setup() {
    Serial.begin(115200);
}

void loop() {
    static uint32_t step = 0;
    const Wave sample = wave_sample(step++);
    Serial.printf("triangle:%u square:%u\n", (unsigned)sample.triangle, (unsigned)sample.square);
    delay(40);
}
