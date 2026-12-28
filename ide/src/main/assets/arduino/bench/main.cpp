#include <Arduino.h>
#include <Ticker.h>
#include <atomic>
#include "waves.h"

// No external peripherals. Change this pin before using "rgb" on other boards.
constexpr uint8_t ledPin = 48;
Ticker timer;
std::atomic<uint32_t> ticks{0};
bool plot = false;
bool lights = false;
uint32_t previous, lastReport, startTime;

void onTick() {
    ticks.fetch_add(1, std::memory_order_relaxed);
}

void report() {
    const Wave a = wave_sample(0), b = wave_sample(50), c = wave_sample(99);
    const bool valid = a.triangle == 0 && a.square == 75 && b.triangle == 100 &&
                       b.square == 25 && c.triangle == 2 && c.square == 25;
    const uint32_t now = millis(), count = ticks.load();
    const uint32_t elapsed = now - startTime;
    const char *status = elapsed < 1000 ? "WAIT" : (count > 0 && timer.active() ? "OK" : "FAIL");
    Serial.printf("S3Bench id=%s C17=%s timer=%s ticks=%lu heap=%lu\n", POCKET_BUILD_ID,
                  valid ? "OK" : "FAIL", status, (unsigned long)count, (unsigned long)ESP.getFreeHeap());
    Serial.println("Commands (LF): ping | check | plot | rgb | stop");
    lastReport = now;
}

void setup() {
    Serial.begin(115200);
    Serial.setTimeout(150);
    startTime = millis();
    timer.attach_ms(40, onTick);
    report();
}

void loop() {
    if (Serial.available()) {
        String line = Serial.readStringUntil('\n');
        line.trim();
        if (line == "ping") Serial.println("pong");
        else if (line == "check") report();
        else if (line == "plot") plot = true;
        else if (line == "rgb") lights = true;
        else if (line == "stop") {
            if (lights) rgbLedWrite(ledPin, 0, 0, 0);
            plot = lights = false;
            report();
        } else Serial.println("Unknown command. Send check for help.");
    }
    const uint32_t current = ticks.load();
    if (current != previous) {
        previous = current;
        const Wave a = wave_sample(current), b = wave_sample(current + 33), c = wave_sample(current + 66);
        if (plot) Serial.printf("red:%u green:%u blue:%u\n", a.triangle, b.triangle, c.triangle);
        if (lights) rgbLedWrite(ledPin, a.triangle / 5, b.triangle / 5, c.triangle / 5);
    }
    if (!plot && millis() - lastReport >= 3000) report();
    delay(2);
}
