// The audio half of av-pipeline/teavmc in plain C, the reference: an audio decode thread into a lock-free ring, and
// miniaudio's callback, which counts the sample frames handed to the device: the clock. Compiled with
// decode-pipeline/c/pipeline_c.c (the video half, with its ring) into one library.
#include "../../decode-pipeline/c/pipeline_c.c"
#include "audio_out.h"

#define SAMPLES 16
#define CHUNK 1024
#define PERIOD 480

typedef struct {
    FFMS_AudioSource* source;
    Ring ring;
    void* device;
    int channels, rate, frameBytes;
    long long total;
    atomic_int stop, done;
    _Alignas(64) atomic_llong played;
    // the callback's own, read after the device is closed
    _Alignas(64) int offset;
    long long callbacks, dropouts, silent, firstNs, worstNs, sumNs;
    uint64_t hash;
    long long waits;
    FFMS_ErrorInfo error;
    char message[1024];
#ifdef _WIN32
    HANDLE thread;
#else
    pthread_t thread;
#endif
} Audio;

static void ring_release(Ring* r) {
    atomic_store_explicit(&r->tail, atomic_load_explicit(&r->tail, memory_order_relaxed) + 1, memory_order_release);
}

static void decode_audio(Audio* a) {
    long long next = 0;
    while (next < a->total && !atomic_load_explicit(&a->stop, memory_order_acquire)) {
        uint8_t* out = ring_claim(&a->ring);
        if (out == NULL) {
            ++a->waits;
            sleep_ms(1);
            continue;
        }
        int count = a->total - next < CHUNK ? (int) (a->total - next) : CHUNK;
        if (FFMS_GetAudio(a->source, out + SAMPLES, next, count, &a->error) != 0) {
            break;
        }
        *(int32_t*) out = count;
        ring_publish(&a->ring);
        next += count;
    }
    atomic_store_explicit(&a->done, 1, memory_order_release);
}

#ifdef _WIN32
static DWORD WINAPI decode_audio_main(LPVOID a) {
    decode_audio(a);
    return 0;
}
#else
static void* decode_audio_main(void* a) {
    decode_audio(a);
    return NULL;
}
#endif

static void fill(void* device, void* output, const void* input, uint32_t frames) {
    int64_t started = aout_now_ns();
    Audio* a = aout_user_data(device);
    uint8_t* out = output;
    int frameBytes = a->frameBytes;
    int offset = a->offset;
    uint64_t hash = a->hash;
    long long played = atomic_load_explicit(&a->played, memory_order_relaxed);
    uint32_t filled = 0;
    while (filled < frames) {
        // done is read before the ring: done and then empty means nothing more will come
        int done = atomic_load_explicit(&a->done, memory_order_acquire);
        const uint8_t* slot = ring_peek(&a->ring);
        if (slot == NULL) {
            uint32_t rest = frames - filled;
            memset(out + (size_t) filled * frameBytes, 0, (size_t) rest * frameBytes);
            if (done) {
                played += rest;
            } else {
                ++a->dropouts;
                a->silent += rest;
            }
            break;
        }
        int count = *(const int32_t*) slot;
        int n = count - offset < (int) (frames - filled) ? count - offset : (int) (frames - filled);
        const uint8_t* from = slot + SAMPLES + (size_t) offset * frameBytes;
        memcpy(out + (size_t) filled * frameBytes, from, (size_t) n * frameBytes);
        // one step per 32 bits, so the sum does not depend on where the periods fall
        for (int i = 0; i < n * frameBytes; i += 4) {
            int32_t word;
            memcpy(&word, from + i, 4);
            hash = (hash ^ (uint64_t) (int64_t) word) * 0x100000001B3ULL;
        }
        filled += n;
        offset += n;
        played += n;
        if (offset == count) {
            offset = 0;
            ring_release(&a->ring);
        }
    }
    a->offset = offset;
    a->hash = hash;
    atomic_store_explicit(&a->played, played, memory_order_release);
    long long took = aout_now_ns() - started;
    if (a->callbacks == 0) {
        a->firstNs = took;
    } else if (took > a->worstNs) {
        a->worstNs = took;
    }
    a->sumNs += took;
    ++a->callbacks;
}

static Audio* audio_fail(Audio* a, char* message, int messageSize) {
    if (messageSize > 0) {
        strncpy(message, a->message, (size_t) messageSize - 1);
        message[messageSize - 1] = 0;
    }
    if (a->source != NULL) {
        FFMS_DestroyAudioSource(a->source);
    }
    free(a->ring.slots);
    free(a);
    return NULL;
}

EXPORT Audio* audio_open(const char* path, int slots, int nullBackend, float volume, char* message,
        int messageSize) {
    Audio* a = calloc(1, sizeof(Audio));
    if (a == NULL) {
        return NULL;
    }
    a->error.BufferSize = sizeof(a->message);
    a->error.Buffer = a->message;
    FFMS_Init(0, 0);
    FFMS_Indexer* indexer = FFMS_CreateIndexer(path, &a->error);
    FFMS_Index* index = NULL;
    if (indexer != NULL) {
        FFMS_TrackTypeIndexSettings(indexer, FFMS_TYPE_AUDIO, 1, 0);
        index = FFMS_DoIndexing2(indexer, FFMS_IEH_ABORT, &a->error);
    }
    int track = index != NULL ? FFMS_GetFirstTrackOfType(index, FFMS_TYPE_AUDIO, &a->error) : -1;
    if (track >= 0) {
        a->source = FFMS_CreateAudioSource(path, track, index, FFMS_DELAY_FIRST_VIDEO_TRACK, &a->error);
    }
    if (index != NULL) {
        FFMS_DestroyIndex(index);
    }
    if (a->source == NULL) {
        return audio_fail(a, message, messageSize);
    }
    const FFMS_AudioProperties* properties = FFMS_GetAudioProperties(a->source);
    a->channels = properties->Channels;
    a->rate = properties->SampleRate;
    a->frameBytes = a->channels * (properties->BitsPerSample / 8);
    a->total = properties->NumSamples;
    a->ring.count = slots;
    a->ring.stride = ((size_t) SLOT_HEADER + SAMPLES + (size_t) CHUNK * a->frameBytes + 63) & ~(size_t) 63;
    a->ring.slots = malloc(a->ring.stride * (size_t) slots);
    a->device = aout_open(nullBackend, properties->SampleFormat, a->channels, a->rate, PERIOD, volume, (void*) fill,
            a);
    if (a->device == NULL) {
        return audio_fail(a, message, messageSize);
    }
#ifdef _WIN32
    a->thread = CreateThread(NULL, 0, decode_audio_main, a, 0, NULL);
#else
    pthread_create(&a->thread, NULL, decode_audio_main, a);
#endif
    return a;
}

EXPORT int audio_ready(Audio* a) {
    return atomic_load_explicit(&a->done, memory_order_acquire)
            || atomic_load_explicit(&a->ring.head, memory_order_acquire)
                    - atomic_load_explicit(&a->ring.tail, memory_order_acquire) >= a->ring.count;
}

EXPORT int audio_start(Audio* a) { return aout_start(a->device); }
EXPORT long long audio_played(Audio* a) { return atomic_load_explicit(&a->played, memory_order_acquire); }
EXPORT int audio_rate(Audio* a) { return a->rate; }
EXPORT long long audio_total(Audio* a) { return a->total; }
EXPORT int audio_period(Audio* a) { return aout_period(a->device); }
EXPORT const char* audio_backend(Audio* a) { return aout_backend(a->device); }
EXPORT int audio_latency(Audio* a) { return aout_latency(a->device); }

EXPORT void audio_close(Audio* a, int64_t* stats, char* message, int messageSize) {
    aout_close(a->device);
    atomic_store_explicit(&a->stop, 1, memory_order_release);
#ifdef _WIN32
    WaitForSingleObject(a->thread, INFINITE);
    CloseHandle(a->thread);
#else
    pthread_join(a->thread, NULL);
#endif
    int64_t values[] = { a->callbacks, a->dropouts, a->silent, a->firstNs, a->worstNs, a->sumNs, (int64_t) a->hash,
            a->waits };
    memcpy(stats, values, sizeof(values));
    if (messageSize > 0) {
        strncpy(message, a->message, (size_t) messageSize - 1);
        message[messageSize - 1] = 0;
    }
    FFMS_DestroyAudioSource(a->source);
    free(a->ring.slots);
    free(a);
}
