#pragma once
#include <stdint.h>

// teavmc: operating-system threads that never touch the garbage-collected heap (org.teavm.interop.c.NoGcThreads)
extern int64_t teavm_noGcThreadStart(void* entry, void* argument);
extern void teavm_noGcThreadJoin(int64_t handle);
