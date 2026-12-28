#include <Arduino.h>
#include <SignalBridge.h>

void setup() {
    Serial.begin(115200);
}

void loop() {
    static uint32_t step;
    const Wave value = signalSample(step++);
    Serial.printf("wave:%u digital:%u\n", value.triangle, value.square);
    delay(50);
}
