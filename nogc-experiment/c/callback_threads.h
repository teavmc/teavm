// teavmc test (nogcexp.CallbackThreads): threads that C starts, each calling a function teavmc handed to C
#pragma once
#include <stdint.h>

void* ct_start(void* callback, void* data, int32_t threads, int32_t calls);
void ct_join(void* group);
