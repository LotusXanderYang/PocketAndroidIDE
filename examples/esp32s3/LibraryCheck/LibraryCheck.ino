#include <Arduino.h>
#include <ArduinoJson.h>
#include <AceButton.h>
#include <Bounce2.h>
#include <SimpleTimer.h>
#include <PocketColors.h>

void setup() {
    Serial.begin(115200);
}

void loop() {
    static unsigned step = 0;
    JsonDocument data;
    data["test"] = "LibraryCheck";
    data["step"] = step;
    data["heap"] = ESP.getFreeHeap();
    serializeJson(data, Serial);
    Serial.println();
    PocketColors::show(48, step++);
    delay(400);
}
