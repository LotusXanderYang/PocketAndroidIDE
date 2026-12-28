#include <Arduino.h>
#include <math.h>

// ESP32-S3 · GPIO 48。每行同时输出三路亮度，串口绘图器按名称分色。
constexpr int kLedPin = 48;

void setup() {
    Serial.begin(115200);
}

void loop() {
    static int phase = 0;
    const int red = lroundf(16 + 16 * sinf(phase * (2 * PI / 128)));
    const int green = 32 - abs(phase % 64 - 32);
    const int blue = (phase % 32 < 16) ? 24 : 4;
    rgbLedWrite(kLedPin, red, green, blue);
    Serial.printf("R:%d,G:%d,B:%d\n", red, green, blue);
    phase = (phase + 1) % 128;
    delay(50);
}
