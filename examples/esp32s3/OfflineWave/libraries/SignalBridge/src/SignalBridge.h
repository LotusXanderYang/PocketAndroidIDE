#pragma once
#include <SD.h>
#include <waves.h>

// Including SD exercises the SD -> SPI + FS dependency chain, without touching any pins.
inline Wave signalSample(uint32_t step) {
    return wave_sample(step);
}
