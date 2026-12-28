#pragma once
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    uint16_t triangle;
    uint16_t square;
} Wave;

Wave wave_sample(uint32_t step);

#ifdef __cplusplus
}
#endif
