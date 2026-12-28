#pragma once

// Change 48 to the GPIO wired to the board's addressable LED.
constexpr unsigned kLedPin = 48;
void showColor(unsigned step);
