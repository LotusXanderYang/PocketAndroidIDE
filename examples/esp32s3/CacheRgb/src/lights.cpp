#include "effects.h"
#include "lights.h"
#include <PocketColors.h>

void drawColor(unsigned step) {
    PocketColors::show(kLedPin, step + kOffset);
}
