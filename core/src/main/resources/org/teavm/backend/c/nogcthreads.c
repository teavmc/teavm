#include "nogcthreads.h"
#include "definitions.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

// teavmc: operating-system threads that never touch the garbage-collected heap (org.teavm.interop.c.NoGcThreads).
// The compiler has proved that the code such a thread runs allocates nothing, throws nothing and uses no shadow
// stack, so starting one needs no runtime state: only the C function and its argument.

#if TEAVM_WINDOWS
    #include <windows.h>
#else
    #include <pthread.h>
    #include <time.h>
#endif

typedef struct {
    void (*entry)(void*);
    void* argument;
} TeaVM_NoGcThreadStart;

static void teavm_noGcThreadFail(const char* what) {
    fflush(NULL);
    fputs("fatal: cannot ", stderr);
    fputs(what, stderr);
    fputs(" a no-GC thread\n", stderr);
    fflush(stderr);
    abort();
}

#if TEAVM_WINDOWS
static DWORD WINAPI teavm_noGcThreadMain(LPVOID data) {
#else
static void* teavm_noGcThreadMain(void* data) {
#endif
    TeaVM_NoGcThreadStart start = *(TeaVM_NoGcThreadStart*) data;
    free(data);
    start.entry(start.argument);
    return 0;
}

int64_t teavm_noGcThreadStart(void* entry, void* argument) {
    TeaVM_NoGcThreadStart* start = malloc(sizeof(TeaVM_NoGcThreadStart));
    if (start == NULL) {
        teavm_noGcThreadFail("allocate the start of");
    }
    start->entry = (void (*)(void*)) entry;
    start->argument = argument;
    #if TEAVM_WINDOWS
        HANDLE handle = CreateThread(NULL, 0, teavm_noGcThreadMain, start, 0, NULL);
        if (handle == NULL) {
            teavm_noGcThreadFail("start");
        }
        return (int64_t) (intptr_t) handle;
    #else
        pthread_t thread;
        if (pthread_create(&thread, NULL, teavm_noGcThreadMain, start) != 0) {
            teavm_noGcThreadFail("start");
        }
        // pthread_t is an integer on Linux and a pointer on macOS; both fit in 64 bits
        int64_t handle = 0;
        memcpy(&handle, &thread, sizeof(thread) < sizeof(handle) ? sizeof(thread) : sizeof(handle));
        return handle;
    #endif
}

void teavm_noGcThreadJoin(int64_t handle) {
    #if TEAVM_WINDOWS
        HANDLE thread = (HANDLE) (intptr_t) handle;
        if (WaitForSingleObject(thread, INFINITE) != WAIT_OBJECT_0) {
            teavm_noGcThreadFail("join");
        }
        CloseHandle(thread);
    #else
        pthread_t thread;
        memset(&thread, 0, sizeof(thread));
        memcpy(&thread, &handle, sizeof(thread) < sizeof(handle) ? sizeof(thread) : sizeof(handle));
        if (pthread_join(thread, NULL) != 0) {
            teavm_noGcThreadFail("join");
        }
    #endif
}

void teavm_noGcThreadSleep(int32_t millis) {
    #if TEAVM_WINDOWS
        Sleep((DWORD) millis);
    #else
        struct timespec rest = { millis / 1000, (long) (millis % 1000) * 1000000L };
        while (nanosleep(&rest, &rest) != 0) {
            // interrupted by a signal: sleep the rest
        }
    #endif
}
