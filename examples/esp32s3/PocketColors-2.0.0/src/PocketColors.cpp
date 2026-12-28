#include <Arduino.h>
#include "PocketColors.h"

void PocketColors::show(unsigned pin, unsigned step) {
    const unsigned phase = step % 6;
    rgbLedWrite(pin, 0, 0, (phase == 0 || phase == 2) ? 32 : 0);
    if (phase == 0) Serial.println("M9 PocketColors 2.0.0");
}
