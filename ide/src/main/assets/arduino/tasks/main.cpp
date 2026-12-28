#include <Arduino.h>
#include <freertos/FreeRTOS.h>
#include <freertos/queue.h>
#include <freertos/task.h>

struct Sample {
    unsigned triangle;
    unsigned square;
};
QueueHandle_t samples = nullptr;

void generateSamples(void *) {
    TickType_t wake = xTaskGetTickCount();
    for (unsigned step = 0; ; ++step) {
        unsigned phase = step % 64;
        Sample sample{phase <= 32 ? phase : 64 - phase, phase < 32 ? 24u : 8u};
        xQueueOverwrite(samples, &sample);
        vTaskDelayUntil(&wake, pdMS_TO_TICKS(50));
    }
}

void setup() {
    Serial.begin(115200);
    samples = xQueueCreate(1, sizeof(Sample));
    if (samples && xTaskCreate(generateSamples, "wave", 3072, nullptr, 1, nullptr) != pdPASS) {
        vQueueDelete(samples);
        samples = nullptr;
    }
}

void loop() {
    if (!samples) {
        Serial.println("Cannot start sample task");
        delay(1000);
        return;
    }
    Sample value;
    if (xQueueReceive(samples, &value, pdMS_TO_TICKS(500)) == pdTRUE) {
        Serial.printf("Triangle:%u,Square:%u\n", value.triangle, value.square);
    }
}
