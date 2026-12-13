#include <Arduino.h>

// Set this to the actual GPIO wired to your board's WS2812 RGB LED.
constexpr uint8_t RGB_PIN = 48;
constexpr uint32_t STEP_MS = 400;

// Low brightness: red, yellow, green, cyan, blue, purple, off.
const uint8_t COLORS[][3] = {
    {32, 0, 0}, {32, 32, 0}, {0, 32, 0},
    {0, 32, 32}, {0, 0, 32}, {32, 0, 32}, {0, 0, 0}
};
uint8_t colorIndex = 0;
uint32_t lastStep = 0;

void setup() {
    rgbLedWrite(RGB_PIN, 0, 0, 0);
}

void loop() {
    const uint32_t now = millis();
    if (uint32_t(now - lastStep) < STEP_MS) return;
    lastStep = now;

    rgbLedWrite(RGB_PIN, COLORS[colorIndex][0],
                COLORS[colorIndex][1], COLORS[colorIndex][2]);
    colorIndex = (colorIndex + 1) % (sizeof(COLORS) / sizeof(COLORS[0]));
}
