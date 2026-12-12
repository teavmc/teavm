// The audio device of av-pipeline: miniaudio behind plain arguments (its setup structures are passed by value and
// laid out by its header). Both builds, teavmc and C, link this same glue.
#pragma once
#include <stdint.h>

// opens a playback device, stopped (nullBackend: no sound card, the callback at the real rate); callback is a
// ma_device_data_proc: (void* device, void* output, const void* input, uint32_t frames). format is FFMS2's sample
// format. Returns the device, or NULL.
void* aout_open(int32_t nullBackend, int32_t format, int32_t channels, int32_t rate, int32_t periodFrames,
        float volume, void* callback, void* user);
int32_t aout_start(void* device);
// stops the device, joins its thread and frees it
void aout_close(void* device);
int32_t aout_period(void* device);
// sample frames handed over that are still in the device's buffer, not yet heard: the whole buffer
int32_t aout_latency(void* device);
const char* aout_backend(void* device);
// in the callback: the user pointer given to aout_open. Never blocks.
void* aout_user_data(void* device);
// a monotonic clock in nanoseconds. Never blocks.
int64_t aout_now_ns(void);
