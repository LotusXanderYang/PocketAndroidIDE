#include <Arduino.h>
#include <Preferences.h>

// Change this to match the addressable LED on your board.
constexpr uint8_t led = 48;
Preferences settings;
bool ready;
uint32_t color;

void show(uint32_t rgb) {
    color = rgb & 0xffffff;
    const uint8_t r = color >> 16, g = color >> 8, b = color;
    rgbLedWrite(led, r, g, b);
    Serial.printf("red:%u green:%u blue:%u\n", r, g, b);
}

void setup() {
    Serial.begin(115200);
    Serial.setTimeout(200);
    ready = settings.begin("pocket_rgb", false);
    show(ready ? settings.getUInt("color", 0x001000) : 0x001000);
}

void loop() {
    static uint32_t report;
    if (millis() - report >= 3000) {
        report = millis();
        Serial.printf("RGB #%06lX | send #RRGGBB, off or save (LF)\n", (unsigned long)color);
    }
    if (!Serial.available()) return;
    String line = Serial.readStringUntil('\n');
    line.trim();
    if (line == "save") {
        Serial.println(ready && settings.putUInt("color", color) == sizeof(color) ? "saved" : "save failed");
    } else if (line == "off") {
        show(0);
    } else if (line.length() == 7 && line[0] == '#' && strspn(line.c_str() + 1, "0123456789abcdefABCDEF") == 6) {
        show(strtoul(line.c_str() + 1, nullptr, 16));
    } else {
        Serial.println("Try #100000, #001000, #000010, off or save");
    }
    delay(1);
}
