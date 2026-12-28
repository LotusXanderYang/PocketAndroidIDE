// ESP32-S3 · USB-OTG · GPIO 48
void setup() {
    Serial.begin(115200);
}

void loop() {
    static unsigned step = 0;
    showStep(step);
    Serial.printf("M5 RGB | build %s | step %u\n", POCKET_BUILD_ID, step++);
    delay(600);
}
