// A player for the decode pipeline without a JVM, so that a sanitizer can watch both sides: it calls the same exports
// as jvm/PipelinePlayer.java, takes every frame as soon as it is ready (no timing), checks the frame numbers and reads
// every pixel into the player's checksum. Linked with either build: plain C (c/pipeline_c.c) or teavmc (the generated
// all.c, built with -e teavm_main, which this driver calls first when built with -DDRIVE_TEAVM).
//
// usage: drive <video> [slots]
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

void* pipeline_open(void* path, int32_t slots, int32_t decoderThreads, void* message, int32_t messageSize);
int32_t pipeline_frames(void* p);
int32_t pipeline_width(void* p);
int32_t pipeline_height(void* p);
void* pipeline_take(void* p);
int64_t pipeline_frame_number(void* frame);
void pipeline_release(void* p);
int32_t pipeline_done(void* p);
int64_t pipeline_close(void* p, void* message, int32_t messageSize);
#ifdef DRIVE_TEAVM
int teavm_main(int argc, char** argv);
#endif

static void pause_briefly(void) {
    struct timespec wait = {0, 200000};
    nanosleep(&wait, NULL);
}

static uint64_t pixels(const uint8_t* frame, size_t bytes) {
    uint64_t h = 0;
    for (size_t offset = 0; offset + 8 <= bytes; offset += 8) {
        uint64_t word;
        memcpy(&word, frame + offset, 8);
        h = (h ^ word) * 0x100000001B3ULL;
    }
    return h;
}

int main(int argc, char** argv) {
    if (argc < 2) {
        fprintf(stderr, "usage: %s <video> [slots]\n", argv[0]);
        return 2;
    }
#ifdef DRIVE_TEAVM
    teavm_main(1, argv);
#endif
    int32_t slots = argc > 2 ? atoi(argv[2]) : 8;
    char message[1024] = {0};
    void* p = pipeline_open(argv[1], slots, 1, message, sizeof message);
    if (p == NULL) {
        printf("open failed: %s\nNOT OK\n", message);
        return 1;
    }
    int32_t frames = pipeline_frames(p);
    size_t bytes = (size_t) pipeline_width(p) * (size_t) pipeline_height(p) * 4;
    uint64_t hash = 0;
    int64_t shown = 0, outOfOrder = 0;
    for (;;) {
        void* frame = pipeline_take(p);
        if (frame == NULL) {
            if (pipeline_done(p) && (frame = pipeline_take(p)) == NULL) {
                break;
            }
            if (frame == NULL) {
                pause_briefly();
                continue;
            }
        }
        if (pipeline_frame_number(frame) != shown) {
            ++outOfOrder;
        }
        hash = hash * 31 + pixels(frame, bytes);
        ++shown;
        pipeline_release(p);
    }
    int64_t waits = pipeline_close(p, message, sizeof message);
    printf("shown=%lld of %d out_of_order=%lld checksum=%016llx decoder_waits=%lld\n", (long long) shown, frames,
            (long long) outOfOrder, (unsigned long long) hash, (long long) waits);
    if (message[0] != 0) {
        printf("decoder: %s\n", message);
    }
    printf(shown == frames && outOfOrder == 0 ? "OK\n" : "NOT OK\n");
    return 0;
}
