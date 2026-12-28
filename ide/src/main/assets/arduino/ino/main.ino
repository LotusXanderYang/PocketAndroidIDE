// ESP32-S3 · USB-OTG · 板载 RGB 灯
constexpr uint8_t kRgbPin = 48;

void setup() {
    Serial.begin(115200);
}

void loop() {
    static unsigned step = 0;
    showStep(step);
    Serial.printf("M4 INO | %s | step %u\n", POCKET_BUILD_ID, step++);
    delay(800);
}
