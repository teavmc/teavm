#pragma once
#include <stdint.h>
#include "definitions.h"
#include "stack.h"
#include "core.h"

#if TEAVM_THREADS

#define TEAVM_THREAD_RUNNING 0
#define TEAVM_THREAD_NATIVE 1
#define TEAVM_THREAD_STOPPED 2

extern _Thread_local void* teavm_tlabTop;
extern _Thread_local void* teavm_tlabLimit;
extern volatile int32_t teavm_gcRequested;

extern void teavm_threads_init();
extern void teavm_threads_safepoint();
extern void teavm_threads_enterNative();
extern void teavm_threads_leaveNative();

extern void teavm_threads_lockHeap();
extern void teavm_threads_unlockHeap();
extern void teavm_threads_stopTheWorld();
extern void teavm_threads_resumeTheWorld();

extern void* teavm_threads_first();
extern void* teavm_threads_next(void* thread);
extern void* teavm_threads_stackTopOf(void* thread);
extern void* teavm_threads_tlabTopOf(void* thread);
extern void* teavm_threads_tlabLimitOf(void* thread);
extern void teavm_threads_resetTlabOf(void* thread);
extern void* teavm_threads_rootsOf(void* thread);

extern void* teavm_threads_getException();
extern void teavm_threads_setException(void* exception);

extern int64_t teavm_threads_current();
extern void* teavm_threads_currentJavaThread();
extern int64_t teavm_threads_start(void* javaThread, int32_t daemon);
extern void teavm_threads_awaitNonDaemon();
extern void teavm_threads_yield();

extern void teavm_threads_lockRuntime();
extern void teavm_threads_unlockRuntime();

extern void teavm_threads_lockSync();
extern void teavm_threads_unlockSync();
extern int32_t teavm_threads_waitSync(int64_t timeoutMillis);
extern void teavm_threads_signal(int64_t thread);

extern int32_t teavm_threads_nextIdentity();
extern int64_t teavm_threads_nextThreadId();

extern int32_t teavm_threads_classInitBegin(void* cls);
extern void teavm_threads_classInitEnd(void* cls);

static inline void* teavm_threads_tlabTop() {
    return teavm_tlabTop;
}
static inline void* teavm_threads_tlabLimit() {
    return teavm_tlabLimit;
}
static inline void teavm_threads_setTlabTop(void* top) {
    teavm_tlabTop = top;
}
static inline void teavm_threads_setTlab(void* top, void* limit) {
    teavm_tlabTop = top;
    teavm_tlabLimit = limit;
}
static inline int32_t teavm_threads_gcRequested() {
    return teavm_gcRequested;
}
static inline void teavm_threads_poll() {
    if (teavm_gcRequested) {
        teavm_threads_safepoint();
    }
}

static inline int32_t teavm_threads_casByte(void* address, int8_t expected, int8_t value) {
    return __atomic_compare_exchange_n((int8_t*) address, &expected, value, 0,
            __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST);
}
static inline int8_t teavm_threads_loadByte(void* address) {
    return __atomic_load_n((int8_t*) address, __ATOMIC_SEQ_CST);
}
static inline void teavm_threads_storeByte(void* address, int8_t value) {
    __atomic_store_n((int8_t*) address, value, __ATOMIC_SEQ_CST);
}
static inline void teavm_threads_writeBarrier(void* object) {
    teavm_gc_writeBarrier(object);
}
static inline int32_t teavm_threads_casInt(void* address, int32_t expected, int32_t value) {
    return __atomic_compare_exchange_n((int32_t*) address, &expected, value, 0,
            __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST);
}
static inline int32_t teavm_threads_casLong(void* address, int64_t expected, int64_t value) {
    return __atomic_compare_exchange_n((int64_t*) address, &expected, value, 0,
            __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST);
}
static inline int32_t teavm_threads_casPointer(void* address, void* expected, void* value) {
    return __atomic_compare_exchange_n((void**) address, &expected, value, 0,
            __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST);
}
static inline int32_t teavm_threads_loadInt(void* address) {
    return __atomic_load_n((int32_t*) address, __ATOMIC_SEQ_CST);
}
static inline int64_t teavm_threads_loadLong(void* address) {
    return __atomic_load_n((int64_t*) address, __ATOMIC_SEQ_CST);
}
static inline void* teavm_threads_loadPointer(void* address) {
    return __atomic_load_n((void**) address, __ATOMIC_SEQ_CST);
}
static inline void teavm_threads_storeInt(void* address, int32_t value) {
    __atomic_store_n((int32_t*) address, value, __ATOMIC_SEQ_CST);
}
static inline void teavm_threads_storeLong(void* address, int64_t value) {
    __atomic_store_n((int64_t*) address, value, __ATOMIC_SEQ_CST);
}
static inline void teavm_threads_storePointer(void* address, void* value) {
    __atomic_store_n((void**) address, value, __ATOMIC_SEQ_CST);
}
static inline int32_t teavm_threads_getAndAddInt(void* address, int32_t delta) {
    return __atomic_fetch_add((int32_t*) address, delta, __ATOMIC_SEQ_CST);
}
static inline int64_t teavm_threads_getAndAddLong(void* address, int64_t delta) {
    return __atomic_fetch_add((int64_t*) address, delta, __ATOMIC_SEQ_CST);
}

#endif
