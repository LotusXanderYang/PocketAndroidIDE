#include <Arduino.h>
#include "lights.h"

void showColor(unsigned step) {
    constexpr uint8_t colors[][3] = {
        {32, 0, 0}, {32, 18, 0}, {0, 32, 0}, {0, 24, 32},
        {0, 0, 32}, {24, 0, 32}, {0, 0, 0}
    };
    const auto &rgb = colors[step % 7];
    rgbLedWrite(kLedPin, rgb[0], rgb[1], rgb[2]);
}
