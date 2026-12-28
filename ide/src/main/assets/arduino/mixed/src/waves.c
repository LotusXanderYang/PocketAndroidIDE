#include "waves.h"

#if defined(__cplusplus) || !defined(__STDC_VERSION__) || __STDC_VERSION__ < 201710L
#error Compile this module as C17
#endif

Wave wave_sample(uint32_t step) {
    const uint32_t phase = step % 100;
    return (Wave) {
        .triangle = (uint16_t)(phase < 50 ? phase * 2 : (100 - phase) * 2),
        .square = (uint16_t)(phase < 50 ? 75 : 25)
    };
}
