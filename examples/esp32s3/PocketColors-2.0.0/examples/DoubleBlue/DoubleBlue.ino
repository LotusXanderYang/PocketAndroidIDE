#include <PocketColors.h>

void setup() {
    Serial.begin(115200);
}

void loop() {
    static unsigned step = 0;
    PocketColors::show(48, step++);
    delay(400);
}
