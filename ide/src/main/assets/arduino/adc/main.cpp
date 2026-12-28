#include <Arduino.h>

constexpr unsigned inputPin = 1;

void setup() {
    Serial.begin(115200);
    analogReadResolution(12);
}

void loop() {
    static int average = -1;
    int raw = analogRead(inputPin);
    average = average < 0 ? raw : (7 * average + raw + 4) / 8;
    Serial.printf("Raw:%d,Filtered:%d\n", raw, average);
    delay(50);
}
