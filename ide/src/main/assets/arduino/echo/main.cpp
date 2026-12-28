#include <Arduino.h>

// 原样回传 USB CDC 收到的每个字节，包括 00、CR 和 LF。
void setup() {
    Serial.begin(115200);
}

void loop() {
    uint8_t data[64];
    size_t used = 0;
    while (used < sizeof(data) && Serial.available()) {
        int value = Serial.read();
        if (value < 0) break;
        data[used++] = static_cast<uint8_t>(value);
    }
    if (used) {
        Serial.write(data, used);
    } else {
        delay(1);
    }
}
