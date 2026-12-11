// The decode pipeline of decode-pipeline/teavmc in plain C, the reference for the audit: FFMS2 decodes on a thread
// of its own into a lock-free ring of BGRA frames, converted by the C kernel of kernel-yuv; the caller takes frames
// through the same exports. Built as a shared library against FFMS2.
#include <ffms.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#ifdef _WIN32
    #include <windows.h>
#else
    #include <pthread.h>
    #include <time.h>
#endif
#include "../../kernel-yuv/c/yuv_c.c"

#define EXPORT KERNEL_EXPORT
#define SLOT_HEADER 64

// one producer, one consumer: head and tail only grow, each written by its own side
typedef struct {
    _Alignas(64) atomic_llong head;
    _Alignas(64) atomic_llong tail;
    int count;
    size_t stride;
    uint8_t* slots;
} Ring;

typedef struct {
    FFMS_VideoSource* source;
    Ring ring;
    int width, height, frames, fpsNum, fpsDen;
    atomic_int stop, done;
    long long waits;
    FFMS_ErrorInfo error;
    char message[1024];
#ifdef _WIN32
    HANDLE thread;
#else
    pthread_t thread;
#endif
} Pipeline;

static uint8_t* ring_claim(Ring* r) {
    long long head = atomic_load_explicit(&r->head, memory_order_relaxed);
    if (head - atomic_load_explicit(&r->tail, memory_order_acquire) >= r->count) {
        return NULL;
    }
    uint8_t* slot = r->slots + (size_t) (head % r->count) * r->stride;
    *(int64_t*) slot = head;
    return slot + SLOT_HEADER;
}

static void ring_publish(Ring* r) {
    atomic_store_explicit(&r->head, atomic_load_explicit(&r->head, memory_order_relaxed) + 1, memory_order_release);
}

static uint8_t* ring_peek(Ring* r) {
    long long tail = atomic_load_explicit(&r->tail, memory_order_relaxed);
    if (atomic_load_explicit(&r->head, memory_order_acquire) == tail) {
        return NULL;
    }
    return r->slots + (size_t) (tail % r->count) * r->stride + SLOT_HEADER;
}

static void sleep_ms(int ms) {
#ifdef _WIN32
    Sleep(ms);
#else
    struct timespec rest = { ms / 1000, (long) (ms % 1000) * 1000000L };
    while (nanosleep(&rest, &rest) != 0) {
    }
#endif
}

static void decode(Pipeline* p) {
    for (int n = 0; n < p->frames && !atomic_load_explicit(&p->stop, memory_order_acquire); ++n) {
        const FFMS_Frame* frame = FFMS_GetFrame(p->source, n, &p->error);
        if (frame == NULL) {
            break;
        }
        uint8_t* out;
        while ((out = ring_claim(&p->ring)) == NULL && !atomic_load_explicit(&p->stop, memory_order_acquire)) {
            ++p->waits;
            sleep_ms(1);
        }
        if (out == NULL) {
            break;
        }
        yuv_kernel_c_pairs(frame->Data[0], frame->Data[1], frame->Data[2], frame->Linesize[0], frame->Linesize[1],
                0, p->width, 0, p->height, (uint32_t*) out);
        ring_publish(&p->ring);
    }
    atomic_store_explicit(&p->done, 1, memory_order_release);
}

#ifdef _WIN32
static DWORD WINAPI decode_main(LPVOID p) {
    decode(p);
    return 0;
}
#else
static void* decode_main(void* p) {
    decode(p);
    return NULL;
}
#endif

static void copy_message(const Pipeline* p, char* message, int size) {
    if (size > 0) {
        strncpy(message, p->message, (size_t) size - 1);
        message[size - 1] = 0;
    }
}

EXPORT Pipeline* pipeline_open(const char* path, int slots, int decoderThreads, char* message, int messageSize) {
    Pipeline* p = calloc(1, sizeof(Pipeline));
    if (p == NULL) {
        return NULL;
    }
    p->error.BufferSize = sizeof(p->message);
    p->error.Buffer = p->message;
    FFMS_Init(0, 0);
    FFMS_Indexer* indexer = FFMS_CreateIndexer(path, &p->error);
    FFMS_Index* index = indexer != NULL ? FFMS_DoIndexing2(indexer, FFMS_IEH_ABORT, &p->error) : NULL;
    int track = index != NULL ? FFMS_GetFirstTrackOfType(index, FFMS_TYPE_VIDEO, &p->error) : -1;
    if (track >= 0) {
        p->source = FFMS_CreateVideoSource(path, track, index, decoderThreads, FFMS_SEEK_NORMAL, &p->error);
    }
    if (index != NULL) {
        FFMS_DestroyIndex(index);
    }
    const FFMS_Frame* first = p->source != NULL ? FFMS_GetFrame(p->source, 0, &p->error) : NULL;
    int formats[] = { FFMS_GetPixFmt("yuv420p"), -1 };
    if (first == NULL || FFMS_SetOutputFormatV2(p->source, formats, first->EncodedWidth & ~1, first->EncodedHeight,
            FFMS_RESIZER_POINT, &p->error) != 0) {
        copy_message(p, message, messageSize);
        if (p->source != NULL) {
            FFMS_DestroyVideoSource(p->source);
        }
        free(p);
        return NULL;
    }
    const FFMS_VideoProperties* properties = FFMS_GetVideoProperties(p->source);
    p->frames = properties->NumFrames;
    p->fpsNum = properties->FPSNumerator;
    p->fpsDen = properties->FPSDenominator;
    p->width = first->EncodedWidth & ~1;
    p->height = first->EncodedHeight;
    p->ring.count = slots;
    p->ring.stride = ((size_t) SLOT_HEADER + (size_t) p->width * p->height * 4 + 63) & ~(size_t) 63;
    p->ring.slots = malloc(p->ring.stride * (size_t) slots);
#ifdef _WIN32
    p->thread = CreateThread(NULL, 0, decode_main, p, 0, NULL);
#else
    pthread_create(&p->thread, NULL, decode_main, p);
#endif
    return p;
}

EXPORT int pipeline_width(Pipeline* p) { return p->width; }
EXPORT int pipeline_height(Pipeline* p) { return p->height; }
EXPORT int pipeline_frames(Pipeline* p) { return p->frames; }
EXPORT int pipeline_fps_num(Pipeline* p) { return p->fpsNum; }
EXPORT int pipeline_fps_den(Pipeline* p) { return p->fpsDen; }

EXPORT uint8_t* pipeline_take(Pipeline* p) {
    return ring_peek(&p->ring);
}

EXPORT int pipeline_ready(Pipeline* p) {
    return (int) (atomic_load_explicit(&p->ring.head, memory_order_acquire)
            - atomic_load_explicit(&p->ring.tail, memory_order_acquire));
}

EXPORT int64_t pipeline_frame_number(const uint8_t* frame) {
    return *(const int64_t*) (frame - SLOT_HEADER);
}

EXPORT void pipeline_release(Pipeline* p) {
    atomic_store_explicit(&p->ring.tail, atomic_load_explicit(&p->ring.tail, memory_order_relaxed) + 1,
            memory_order_release);
}

EXPORT int pipeline_done(Pipeline* p) {
    return atomic_load_explicit(&p->done, memory_order_acquire);
}

EXPORT long long pipeline_close(Pipeline* p, char* message, int messageSize) {
    atomic_store_explicit(&p->stop, 1, memory_order_release);
#ifdef _WIN32
    WaitForSingleObject(p->thread, INFINITE);
    CloseHandle(p->thread);
#else
    pthread_join(p->thread, NULL);
#endif
    copy_message(p, message, messageSize);
    FFMS_DestroyVideoSource(p->source);
    free(p->ring.slots);
    long long waits = p->waits;
    free(p);
    return waits;
}
