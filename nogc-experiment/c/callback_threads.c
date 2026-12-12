// teavmc test (nogcexp.CallbackThreads): starts threads of its own, as an audio library does, and has each call
// the function it was given (teavmc code, a NoGcThreads.Callback) `calls` times with 0, 1, ... calls - 1.
#include "callback_threads.h"
#include <stdlib.h>
#if defined(_WIN32)
    #include <windows.h>
#else
    #include <pthread.h>
#endif

typedef struct {
    void (*callback)(void*, int32_t);
    void* data;
    int32_t calls;
    #if defined(_WIN32)
        HANDLE thread;
    #else
        pthread_t thread;
    #endif
} ct_thread;

typedef struct {
    int32_t count;
    ct_thread threads[];
} ct_group;

#if defined(_WIN32)
static DWORD WINAPI ct_run(LPVOID argument) {
#else
static void* ct_run(void* argument) {
#endif
    ct_thread* thread = argument;
    for (int32_t i = 0; i < thread->calls; ++i) {
        thread->callback(thread->data, i);
    }
    return 0;
}

void* ct_start(void* callback, void* data, int32_t threads, int32_t calls) {
    ct_group* group = malloc(sizeof(ct_group) + (size_t) threads * sizeof(ct_thread));
    if (group == NULL) {
        abort();
    }
    group->count = threads;
    for (int32_t i = 0; i < threads; ++i) {
        ct_thread* thread = &group->threads[i];
        thread->callback = (void (*)(void*, int32_t)) callback;
        thread->data = data;
        thread->calls = calls;
        #if defined(_WIN32)
            thread->thread = CreateThread(NULL, 0, ct_run, thread, 0, NULL);
            if (thread->thread == NULL) {
                abort();
            }
        #else
            if (pthread_create(&thread->thread, NULL, ct_run, thread) != 0) {
                abort();
            }
        #endif
    }
    return group;
}

void ct_join(void* handle) {
    ct_group* group = handle;
    for (int32_t i = 0; i < group->count; ++i) {
        #if defined(_WIN32)
            WaitForSingleObject(group->threads[i].thread, INFINITE);
            CloseHandle(group->threads[i].thread);
        #else
            pthread_join(group->threads[i].thread, NULL);
        #endif
    }
    free(group);
}
