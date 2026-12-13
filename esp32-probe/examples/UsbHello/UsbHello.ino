#include <Arduino.h>

// Reference profile: ESP32-S3, USB-OTG (TinyUSB), USB CDC On Boot enabled.
// No LED pin assumption: every board can be verified through the native USB console.
void setup() {
  Serial.begin(115200);
}

void loop() {
  static unsigned long counter = 0;
  Serial.printf("Pocket ESP32-S3 USB M0 %lu\n", counter++);
  while (Serial.available()) {
    Serial.write(Serial.read());
  }
  delay(1000);
}
