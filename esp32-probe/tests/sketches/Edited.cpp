#include <Arduino.h>
const char* message = "M1 edited sketch - 1700ms";
void setup() { Serial.begin(115200); }
void loop() {
  static unsigned long counter = 0;
  Serial.printf("%s | build %s | count %lu\n", message, POCKET_BUILD_ID, counter++);
  while (Serial.available()) Serial.write(Serial.read());
  delay(1700);
}
