#pragma once
#include <stdint.h>

// teavmc: operating-system threads that never touch the garbage-collected heap (org.teavm.interop.c.NoGcThreads)
extern int64_t teavm_noGcThreadStart(void* entry, void* argument);
extern void teavm_noGcThreadJoin(int64_t handle);
extern void teavm_noGcThreadSleep(int32_t millis);

// teavmc: atomic access to native memory shared between threads (org.teavm.interop.c.Atomics). gcc and clang get
// the orders as named; MSVC's interlocked intrinsics are full barriers, stronger than acquire or release.
#if defined(_MSC_VER) && !defined(__clang__)
    #include <intrin.h>
    static inline int32_t teavm_atomic_getIntAcquire(void* address) {
        return _InterlockedOr((volatile long*) address, 0);
    }
    static inline void teavm_atomic_setIntRelease(void* address, int32_t value) {
        _InterlockedExchange((volatile long*) address, value);
    }
    static inline int32_t teavm_atomic_compareAndSetInt(void* address, int32_t expected, int32_t value) {
        return _InterlockedCompareExchange((volatile long*) address, value, expected) == expected;
    }
    static inline int32_t teavm_atomic_getAndAddInt(void* address, int32_t delta) {
        return _InterlockedExchangeAdd((volatile long*) address, delta);
    }
    static inline int64_t teavm_atomic_getLongAcquire(void* address) {
        return _InterlockedOr64((volatile long long*) address, 0);
    }
    static inline void teavm_atomic_setLongRelease(void* address, int64_t value) {
        _InterlockedExchange64((volatile long long*) address, value);
    }
    static inline int32_t teavm_atomic_compareAndSetLong(void* address, int64_t expected, int64_t value) {
        return _InterlockedCompareExchange64((volatile long long*) address, value, expected) == expected;
    }
    static inline int64_t teavm_atomic_getAndAddLong(void* address, int64_t delta) {
        return _InterlockedExchangeAdd64((volatile long long*) address, delta);
    }
#else
    static inline int32_t teavm_atomic_getIntAcquire(void* address) {
        return __atomic_load_n((int32_t*) address, __ATOMIC_ACQUIRE);
    }
    static inline void teavm_atomic_setIntRelease(void* address, int32_t value) {
        __atomic_store_n((int32_t*) address, value, __ATOMIC_RELEASE);
    }
    static inline int32_t teavm_atomic_compareAndSetInt(void* address, int32_t expected, int32_t value) {
        return __atomic_compare_exchange_n((int32_t*) address, &expected, value, 0, __ATOMIC_SEQ_CST,
                __ATOMIC_SEQ_CST);
    }
    static inline int32_t teavm_atomic_getAndAddInt(void* address, int32_t delta) {
        return __atomic_fetch_add((int32_t*) address, delta, __ATOMIC_SEQ_CST);
    }
    static inline int64_t teavm_atomic_getLongAcquire(void* address) {
        return __atomic_load_n((int64_t*) address, __ATOMIC_ACQUIRE);
    }
    static inline void teavm_atomic_setLongRelease(void* address, int64_t value) {
        __atomic_store_n((int64_t*) address, value, __ATOMIC_RELEASE);
    }
    static inline int32_t teavm_atomic_compareAndSetLong(void* address, int64_t expected, int64_t value) {
        return __atomic_compare_exchange_n((int64_t*) address, &expected, value, 0, __ATOMIC_SEQ_CST,
                __ATOMIC_SEQ_CST);
    }
    static inline int64_t teavm_atomic_getAndAddLong(void* address, int64_t delta) {
        return __atomic_fetch_add((int64_t*) address, delta, __ATOMIC_SEQ_CST);
    }
#endif
