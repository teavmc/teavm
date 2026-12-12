#define MA_NO_DECODING
#define MA_NO_ENCODING
#define MA_NO_GENERATION
#define MA_NO_RESOURCE_MANAGER
#define MA_NO_NODE_GRAPH
#define MA_NO_ENGINE
#define MINIAUDIO_IMPLEMENTATION
#include "miniaudio.h"
#include "audio_out.h"

#include <stdlib.h>
#ifndef _WIN32
    #include <time.h>
#endif

typedef struct {
    ma_context context;
    ma_device device;
    void* user;
} Out;

void* aout_open(int32_t nullBackend, int32_t format, int32_t channels, int32_t rate, int32_t periodFrames,
        float volume, void* callback, void* user) {
    // FFMS_SampleFormat: U8, S16, S32, FLT
    static const ma_format formats[] = { ma_format_u8, ma_format_s16, ma_format_s32, ma_format_f32 };
    if (format < 0 || format > 3) {
        return NULL;
    }
    Out* out = calloc(1, sizeof(Out));
    if (out == NULL) {
        return NULL;
    }
    out->user = user;
    ma_backend none = ma_backend_null;
    if (ma_context_init(nullBackend ? &none : NULL, nullBackend ? 1 : 0, NULL, &out->context) != MA_SUCCESS) {
        free(out);
        return NULL;
    }
    ma_device_config config = ma_device_config_init(ma_device_type_playback);
    config.playback.format = formats[format];
    config.playback.channels = (ma_uint32) channels;
    config.sampleRate = (ma_uint32) rate;
    config.periodSizeInFrames = (ma_uint32) periodFrames;
    config.dataCallback = (ma_device_data_proc) callback;
    config.pUserData = out;
    if (ma_device_init(&out->context, &config, &out->device) != MA_SUCCESS) {
        ma_context_uninit(&out->context);
        free(out);
        return NULL;
    }
    ma_device_set_master_volume(&out->device, volume);
    return out;
}

int32_t aout_start(void* device) {
    return ma_device_start(&((Out*) device)->device) == MA_SUCCESS ? 0 : -1;
}

void aout_close(void* device) {
    Out* out = device;
    ma_device_uninit(&out->device);
    ma_context_uninit(&out->context);
    free(out);
}

int32_t aout_period(void* device) {
    return (int32_t) ((Out*) device)->device.playback.internalPeriodSizeInFrames;
}

int32_t aout_latency(void* device) {
    ma_device* d = &((Out*) device)->device;
    return (int32_t) ((int64_t) d->playback.internalPeriodSizeInFrames * d->playback.internalPeriods * d->sampleRate
            / d->playback.internalSampleRate);
}

const char* aout_backend(void* device) {
    return ma_get_backend_name(((Out*) device)->context.backend);
}

// the callback's first argument is miniaudio's device, not the Out around it
void* aout_user_data(void* device) {
    return ((Out*) ((ma_device*) device)->pUserData)->user;
}

int64_t aout_now_ns(void) {
#ifdef _WIN32
    LARGE_INTEGER count, frequency;
    QueryPerformanceCounter(&count);
    QueryPerformanceFrequency(&frequency);
    return (int64_t) (count.QuadPart / frequency.QuadPart * 1000000000LL
            + count.QuadPart % frequency.QuadPart * 1000000000LL / frequency.QuadPart);
#else
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return now.tv_sec * 1000000000LL + now.tv_nsec;
#endif
}
