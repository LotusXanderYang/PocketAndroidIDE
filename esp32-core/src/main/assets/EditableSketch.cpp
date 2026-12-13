#include <Arduino.h>

// Edit this message, then compile and flash again.
const char* message = "Hello from my ESP32-S3";

void setup() {
  Serial.begin(115200);
}

void loop() {
  static unsigned long counter = 0;
  Serial.printf("%s | build %s | count %lu\n", message, POCKET_BUILD_ID, counter++);
  while (Serial.available()) {
    Serial.write(Serial.read());
  }
  delay(1000);
}
