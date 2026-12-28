#include <Arduino.h>
#include <Wire.h>
#include <SPI.h>
#include <Preferences.h>
#include <Ticker.h>
#include <EEPROM.h>
#include <SD.h>
#include <SPIFFS.h>
#include <LittleFS.h>
#include <WiFi.h>
#include <NetworkClientSecure.h>
#include <HTTPClient.h>
#include <WebServer.h>

// Check that the board libraries link without enabling the radio or mounting a filesystem.
void setup() {
    Serial.begin(115200);
}

void loop() {
    Serial.printf("M18 | WiFi mode=%d | I2C buffer=%u | heap=%lu\n",
                  (int)WiFi.getMode(), (unsigned)I2C_BUFFER_LENGTH, (unsigned long)ESP.getFreeHeap());
    delay(2000);
}
