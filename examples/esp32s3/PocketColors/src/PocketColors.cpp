#include <Arduino.h>
#include "PocketColors.h"

void PocketColors::show(unsigned pin, unsigned step) {
    constexpr uint8_t colors[][3] = {
        {32, 0, 0}, {32, 12, 0}, {32, 32, 0}, {0, 32, 0},
        {0, 24, 32}, {0, 0, 32}, {24, 0, 32}, {0, 0, 0}
    };
    const auto &rgb = colors[step % 8];
    rgbLedWrite(pin, rgb[0], rgb[1], rgb[2]);
}
