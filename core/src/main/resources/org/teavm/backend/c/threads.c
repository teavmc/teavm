#include "threads.h"
#include "core.h"
#include <stdlib.h>
#include <string.h>

#if TEAVM_THREADS

#if TEAVM_WINDOWS
    #include <Windows.h>
    typedef SRWLOCK teavm_mutex;
    typedef CONDITION_VARIABLE teavm_cond;
    #define TEAVM_MUTEX_INIT SRWLOCK_INIT
    #define TEAVM_COND_INIT CONDITION_VARIABLE_INIT
    #define teavm_mutexLock(m) AcquireSRWLockExclusive(m)
    #define teavm_mutexTryLock(m) TryAcquireSRWLockExclusive(m)
    #define teavm_mutexUnlock(m) ReleaseSRWLockExclusive(m)
    #define teavm_condInit(c) InitializeConditionVariable(c)
    #define teavm_condDestroy(c)
    #define teavm_condWait(c, m) SleepConditionVariableSRW(c, m, INFINITE, 0)
    #define teavm_condSignal(c) WakeConditionVariable(c)
    #define teavm_condBroadcast(c) WakeAllConditionVariable(c)
    #define teavm_yieldCpu() SwitchToThread()

    static void teavm_condTimedWait(teavm_cond* cond, teavm_mutex* mutex, int64_t millis) {
        SleepConditionVariableSRW(cond, mutex, millis >= INFINITE ? INFINITE - 1 : (DWORD) millis, 0);
    }
#else
    #include <pthread.h>
    #include <sched.h>
    #include <time.h>
    #include <sys/time.h>
    typedef pthread_mutex_t teavm_mutex;
    typedef pthread_cond_t teavm_cond;
    #define TEAVM_MUTEX_INIT PTHREAD_MUTEX_INITIALIZER
    #define TEAVM_COND_INIT PTHREAD_COND_INITIALIZER
    #define teavm_mutexLock(m) pthread_mutex_lock(m)
    #define teavm_mutexTryLock(m) (pthread_mutex_trylock(m) == 0)
    #define teavm_mutexUnlock(m) pthread_mutex_unlock(m)
    #define teavm_condInit(c) pthread_cond_init(c, NULL)
    #define teavm_condDestroy(c) pthread_cond_destroy(c)
    #define teavm_condWait(c, m) pthread_cond_wait(c, m)
    #define teavm_condSignal(c) pthread_cond_signal(c)
    #define teavm_condBroadcast(c) pthread_cond_broadcast(c)
    #define teavm_yieldCpu() sched_yield()

    static void teavm_condTimedWait(teavm_cond* cond, teavm_mutex* mutex, int64_t millis) {
        struct timeval now;
        gettimeofday(&now, NULL);
        int64_t nanos = (int64_t) now.tv_usec * 1000 + (millis % 1000) * 1000000;
        struct timespec deadline;
        deadline.tv_sec = now.tv_sec + (time_t) (millis / 1000) + (time_t) (nanos / 1000000000);
        deadline.tv_nsec = (long) (nanos % 1000000000);
        pthread_cond_timedwait(cond, mutex, &deadline);
    }
#endif

#define TEAVM_THREAD_ROOT_EXCEPTION 0
#define TEAVM_THREAD_ROOT_JAVA_THREAD 1

typedef struct TeaVM_Thread {
    TeaVM_StackFrame** stackTop;
    void** tlabTop;
    void** tlabLimit;
    void* roots[2];
    int32_t state;
    int32_t daemon;
    int32_t signaled;
    struct TeaVM_Thread* next;
    struct TeaVM_Thread* prev;
    teavm_cond cond;
} TeaVM_Thread;

typedef struct TeaVM_ClassInit {
    void* cls;
    TeaVM_Thread* thread;
} TeaVM_ClassInit;

_Thread_local void* teavm_tlabTop = NULL;
_Thread_local void* teavm_tlabLimit = NULL;
static _Thread_local TeaVM_Thread* teavm_currentThread = NULL;
volatile int32_t teavm_gcRequested = 0;

static teavm_mutex teavm_heapLock = TEAVM_MUTEX_INIT;
static teavm_mutex teavm_syncLock = TEAVM_MUTEX_INIT;
static teavm_mutex teavm_stwLock = TEAVM_MUTEX_INIT;
static teavm_mutex teavm_runtimeLock = TEAVM_MUTEX_INIT;
static teavm_cond teavm_resumeCond = TEAVM_COND_INIT;
static teavm_cond teavm_exitCond = TEAVM_COND_INIT;
static teavm_cond teavm_classInitCond = TEAVM_COND_INIT;
static TeaVM_Thread* teavm_firstThread = NULL;
static int32_t teavm_nonDaemonCount = 0;
static TeaVM_ClassInit* teavm_classInits = NULL;
static int32_t teavm_classInitCount = 0;
static int32_t teavm_classInitCapacity = 0;

extern void teavm_threadEntry(void* javaThread);

static void teavm_threads_link(TeaVM_Thread* thread) {
    thread->prev = NULL;
    thread->next = teavm_firstThread;
    if (teavm_firstThread != NULL) {
        teavm_firstThread->prev = thread;
    }
    teavm_firstThread = thread;
}

static void teavm_threads_unlink(TeaVM_Thread* thread) {
    if (thread->prev != NULL) {
        thread->prev->next = thread->next;
    } else {
        teavm_firstThread = thread->next;
    }
    if (thread->next != NULL) {
        thread->next->prev = thread->prev;
    }
}

static void teavm_threads_attach(TeaVM_Thread* thread) {
    teavm_currentThread = thread;
    teavm_stackTop = NULL;
    teavm_tlabTop = NULL;
    teavm_tlabLimit = NULL;
    __atomic_store_n(&thread->tlabTop, &teavm_tlabTop, __ATOMIC_SEQ_CST);
    __atomic_store_n(&thread->tlabLimit, &teavm_tlabLimit, __ATOMIC_SEQ_CST);
    __atomic_store_n(&thread->stackTop, &teavm_stackTop, __ATOMIC_SEQ_CST);
}

#if TEAVM_WINDOWS && defined(TEAVM_THREADS_DEBUG)
    #include <stdio.h>
    // Diagnostics for crashes found by the stress tests: prints the faulting address and the stack as offsets from
    // the image base, for llvm-symbolizer. Compiled in only with -DTEAVM_THREADS_DEBUG.
    static LONG WINAPI teavm_threads_crashReport(EXCEPTION_POINTERS* info) {
        if (info->ExceptionRecord->ExceptionCode != EXCEPTION_ACCESS_VIOLATION) {
            return EXCEPTION_CONTINUE_SEARCH;
        }
        char* base = (char*) GetModuleHandleA(NULL);
        fprintf(stderr, "crash at +%llx reading %llx, thread record %p, gc requested %d\n",
                (unsigned long long) ((char*) info->ExceptionRecord->ExceptionAddress - base),
                (unsigned long long) info->ExceptionRecord->ExceptionInformation[1],
                (void*) teavm_currentThread, (int) teavm_gcRequested);
        void* frames[48];
        USHORT count = CaptureStackBackTrace(0, 48, frames, NULL);
        for (USHORT i = 0; i < count; ++i) {
            fprintf(stderr, "  +%llx\n", (unsigned long long) ((char*) frames[i] - base));
        }
        fflush(stderr);
        return EXCEPTION_CONTINUE_SEARCH;
    }
#endif

void teavm_threads_init() {
    #if TEAVM_WINDOWS && defined(TEAVM_THREADS_DEBUG)
        AddVectoredExceptionHandler(1, teavm_threads_crashReport);
    #endif
    TeaVM_Thread* thread = calloc(1, sizeof(TeaVM_Thread));
    teavm_condInit(&thread->cond);
    thread->state = TEAVM_THREAD_RUNNING;
    teavm_threads_attach(thread);
    teavm_threads_link(thread);
}

static void teavm_threads_block(TeaVM_Thread* thread) {
    teavm_mutexLock(&teavm_stwLock);
    while (__atomic_load_n(&teavm_gcRequested, __ATOMIC_SEQ_CST)) {
        __atomic_store_n(&thread->state, TEAVM_THREAD_STOPPED, __ATOMIC_SEQ_CST);
        teavm_condWait(&teavm_resumeCond, &teavm_stwLock);
    }
    __atomic_store_n(&thread->state, TEAVM_THREAD_RUNNING, __ATOMIC_SEQ_CST);
    teavm_mutexUnlock(&teavm_stwLock);
}

void teavm_threads_safepoint() {
    if (__atomic_load_n(&teavm_gcRequested, __ATOMIC_SEQ_CST)) {
        teavm_threads_block(teavm_currentThread);
    }
}

void teavm_threads_enterNative() {
    __atomic_store_n(&teavm_currentThread->state, TEAVM_THREAD_NATIVE, __ATOMIC_SEQ_CST);
}

void teavm_threads_leaveNative() {
    TeaVM_Thread* thread = teavm_currentThread;
    __atomic_store_n(&thread->state, TEAVM_THREAD_RUNNING, __ATOMIC_SEQ_CST);
    if (__atomic_load_n(&teavm_gcRequested, __ATOMIC_SEQ_CST)) {
        teavm_threads_block(thread);
    }
}

void teavm_threads_lockHeap() {
    if (teavm_mutexTryLock(&teavm_heapLock)) {
        return;
    }
    teavm_threads_enterNative();
    teavm_mutexLock(&teavm_heapLock);
    teavm_threads_leaveNative();
}

void teavm_threads_unlockHeap() {
    teavm_mutexUnlock(&teavm_heapLock);
}

void teavm_threads_stopTheWorld() {
    TeaVM_Thread* self = teavm_currentThread;
    teavm_mutexLock(&teavm_stwLock);
    __atomic_store_n(&teavm_gcRequested, 1, __ATOMIC_SEQ_CST);
    teavm_mutexUnlock(&teavm_stwLock);
    for (TeaVM_Thread* thread = teavm_firstThread; thread != NULL; thread = thread->next) {
        if (thread == self) {
            continue;
        }
        while (__atomic_load_n(&thread->state, __ATOMIC_SEQ_CST) == TEAVM_THREAD_RUNNING) {
            teavm_yieldCpu();
        }
    }
}

void teavm_threads_resumeTheWorld() {
    teavm_mutexLock(&teavm_stwLock);
    __atomic_store_n(&teavm_gcRequested, 0, __ATOMIC_SEQ_CST);
    teavm_condBroadcast(&teavm_resumeCond);
    teavm_mutexUnlock(&teavm_stwLock);
}

void* teavm_threads_first() {
    return teavm_firstThread;
}

void* teavm_threads_next(void* thread) {
    return ((TeaVM_Thread*) thread)->next;
}

void* teavm_threads_stackTopOf(void* thread) {
    TeaVM_StackFrame** stackTop = __atomic_load_n(&((TeaVM_Thread*) thread)->stackTop, __ATOMIC_SEQ_CST);
    return stackTop != NULL ? *stackTop : NULL;
}

void* teavm_threads_tlabTopOf(void* thread) {
    void** top = __atomic_load_n(&((TeaVM_Thread*) thread)->tlabTop, __ATOMIC_SEQ_CST);
    void** limit = __atomic_load_n(&((TeaVM_Thread*) thread)->tlabLimit, __ATOMIC_SEQ_CST);
    return top != NULL && limit != NULL ? *top : NULL;
}

void* teavm_threads_tlabLimitOf(void* thread) {
    void** top = __atomic_load_n(&((TeaVM_Thread*) thread)->tlabTop, __ATOMIC_SEQ_CST);
    void** limit = __atomic_load_n(&((TeaVM_Thread*) thread)->tlabLimit, __ATOMIC_SEQ_CST);
    return top != NULL && limit != NULL ? *limit : NULL;
}

// A thread that is attaching publishes its TLS pointers one by one while a collection may already be looking at
// its record, so each pointer is checked on its own.
void teavm_threads_resetTlabOf(void* thread) {
    TeaVM_Thread* t = (TeaVM_Thread*) thread;
    void** top = __atomic_load_n(&t->tlabTop, __ATOMIC_SEQ_CST);
    void** limit = __atomic_load_n(&t->tlabLimit, __ATOMIC_SEQ_CST);
    if (top != NULL) {
        *top = NULL;
    }
    if (limit != NULL) {
        *limit = NULL;
    }
}

void* teavm_threads_rootsOf(void* thread) {
    return ((TeaVM_Thread*) thread)->roots;
}

void* teavm_threads_getException() {
    return teavm_currentThread->roots[TEAVM_THREAD_ROOT_EXCEPTION];
}

void teavm_threads_setException(void* exception) {
    teavm_currentThread->roots[TEAVM_THREAD_ROOT_EXCEPTION] = exception;
}

int64_t teavm_threads_current() {
    return (int64_t) (intptr_t) teavm_currentThread;
}

void* teavm_threads_currentJavaThread() {
    return teavm_currentThread->roots[TEAVM_THREAD_ROOT_JAVA_THREAD];
}

static void teavm_threads_retireOwnTlab() {
    char* top = teavm_tlabTop;
    char* limit = teavm_tlabLimit;
    if (top != NULL && top < limit) {
        ((int32_t*) top)[0] = 0;
        ((int32_t*) top)[1] = (int32_t) (limit - top);
    }
    teavm_tlabTop = NULL;
    teavm_tlabLimit = NULL;
}

static void teavm_threads_finish(TeaVM_Thread* thread) {
    teavm_threads_enterNative();
    teavm_mutexLock(&teavm_heapLock);
    teavm_threads_retireOwnTlab();
    teavm_threads_unlink(thread);
    if (!thread->daemon) {
        teavm_nonDaemonCount--;
        teavm_condBroadcast(&teavm_exitCond);
    }
    teavm_mutexUnlock(&teavm_heapLock);
    teavm_condDestroy(&thread->cond);
    free(thread);
}

static void teavm_threads_run(TeaVM_Thread* thread) {
    teavm_threads_attach(thread);
    teavm_threads_leaveNative();
    teavm_threadEntry(thread->roots[TEAVM_THREAD_ROOT_JAVA_THREAD]);
    teavm_threads_finish(thread);
}

#if TEAVM_WINDOWS
    static DWORD WINAPI teavm_threads_osEntry(LPVOID arg) {
        teavm_threads_run((TeaVM_Thread*) arg);
        return 0;
    }

    static int32_t teavm_threads_osStart(TeaVM_Thread* thread) {
        HANDLE handle = CreateThread(NULL, 0, teavm_threads_osEntry, thread, 0, NULL);
        if (handle == NULL) {
            return 0;
        }
        CloseHandle(handle);
        return 1;
    }
#else
    static void* teavm_threads_osEntry(void* arg) {
        teavm_threads_run((TeaVM_Thread*) arg);
        return NULL;
    }

    static int32_t teavm_threads_osStart(TeaVM_Thread* thread) {
        pthread_t handle;
        pthread_attr_t attr;
        pthread_attr_init(&attr);
        pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
        pthread_attr_setstacksize(&attr, 8 * 1024 * 1024);
        int result = pthread_create(&handle, &attr, teavm_threads_osEntry, thread);
        pthread_attr_destroy(&attr);
        return result == 0;
    }
#endif

int64_t teavm_threads_start(void* javaThread, int32_t daemon) {
    TeaVM_Thread* thread = calloc(1, sizeof(TeaVM_Thread));
    teavm_condInit(&thread->cond);
    thread->roots[TEAVM_THREAD_ROOT_JAVA_THREAD] = javaThread;
    thread->daemon = daemon;
    thread->state = TEAVM_THREAD_NATIVE;

    teavm_threads_lockHeap();
    teavm_threads_link(thread);
    if (!daemon) {
        teavm_nonDaemonCount++;
    }
    teavm_threads_unlockHeap();

    if (!teavm_threads_osStart(thread)) {
        teavm_threads_lockHeap();
        teavm_threads_unlink(thread);
        if (!daemon) {
            teavm_nonDaemonCount--;
        }
        teavm_threads_unlockHeap();
        teavm_condDestroy(&thread->cond);
        free(thread);
        return 0;
    }
    return (int64_t) (intptr_t) thread;
}

void teavm_threads_awaitNonDaemon() {
    teavm_threads_enterNative();
    teavm_mutexLock(&teavm_heapLock);
    while (teavm_nonDaemonCount > 0) {
        teavm_condWait(&teavm_exitCond, &teavm_heapLock);
    }
    teavm_mutexUnlock(&teavm_heapLock);
    teavm_threads_leaveNative();
}

void teavm_threads_yield() {
    teavm_threads_enterNative();
    teavm_yieldCpu();
    teavm_threads_leaveNative();
}

// For short runtime sections in C (the string intern table) that never allocate, block or poll: a thread that
// waits here stays RUNNING, which is safe because the holder always leaves without waiting for anything.
void teavm_threads_lockRuntime() {
    teavm_mutexLock(&teavm_runtimeLock);
}

void teavm_threads_unlockRuntime() {
    teavm_mutexUnlock(&teavm_runtimeLock);
}

void teavm_threads_lockSync() {
    if (teavm_mutexTryLock(&teavm_syncLock)) {
        return;
    }
    teavm_threads_enterNative();
    teavm_mutexLock(&teavm_syncLock);
    teavm_threads_leaveNative();
}

void teavm_threads_unlockSync() {
    teavm_mutexUnlock(&teavm_syncLock);
}

int32_t teavm_threads_waitSync(int64_t timeoutMillis) {
    TeaVM_Thread* thread = teavm_currentThread;
    teavm_threads_enterNative();
    if (!thread->signaled) {
        if (timeoutMillis <= 0) {
            teavm_condWait(&thread->cond, &teavm_syncLock);
        } else {
            teavm_condTimedWait(&thread->cond, &teavm_syncLock, timeoutMillis);
        }
    }
    int32_t signaled = thread->signaled;
    thread->signaled = 0;
    teavm_threads_leaveNative();
    return signaled;
}

void teavm_threads_signal(int64_t threadId) {
    TeaVM_Thread* thread = (TeaVM_Thread*) (intptr_t) threadId;
    thread->signaled = 1;
    teavm_condSignal(&thread->cond);
}

static int32_t teavm_identityCounter = 0;
static int64_t teavm_threadIdCounter = 1;

int32_t teavm_threads_nextIdentity() {
    int32_t result;
    do {
        result = __atomic_add_fetch(&teavm_identityCounter, 1, __ATOMIC_SEQ_CST) & 0x7FFFFFFF;
    } while (result == 0);
    return result;
}

int64_t teavm_threads_nextThreadId() {
    return __atomic_fetch_add(&teavm_threadIdCounter, 1, __ATOMIC_SEQ_CST);
}

static int32_t teavm_threads_findClassInit(void* cls) {
    for (int32_t i = 0; i < teavm_classInitCount; ++i) {
        if (teavm_classInits[i].cls == cls) {
            return i;
        }
    }
    return -1;
}

int32_t teavm_threads_classInitBegin(void* cls) {
    TeaVM_Class* type = (TeaVM_Class*) cls;
    TeaVM_Thread* self = teavm_currentThread;
    teavm_threads_lockSync();
    while (1) {
        if (__atomic_load_n(&type->flags, __ATOMIC_ACQUIRE) & 1) {
            teavm_threads_unlockSync();
            return 0;
        }
        int32_t index = teavm_threads_findClassInit(cls);
        if (index < 0) {
            break;
        }
        if (teavm_classInits[index].thread == self) {
            teavm_threads_unlockSync();
            return 0;
        }
        teavm_threads_enterNative();
        teavm_condWait(&teavm_classInitCond, &teavm_syncLock);
        teavm_threads_leaveNative();
    }
    if (teavm_classInitCount == teavm_classInitCapacity) {
        teavm_classInitCapacity = teavm_classInitCapacity == 0 ? 16 : teavm_classInitCapacity * 2;
        teavm_classInits = realloc(teavm_classInits, teavm_classInitCapacity * sizeof(TeaVM_ClassInit));
    }
    teavm_classInits[teavm_classInitCount].cls = cls;
    teavm_classInits[teavm_classInitCount].thread = self;
    teavm_classInitCount++;
    teavm_threads_unlockSync();
    return 1;
}

void teavm_threads_classInitEnd(void* cls) {
    TeaVM_Class* type = (TeaVM_Class*) cls;
    teavm_threads_lockSync();
    int32_t index = teavm_threads_findClassInit(cls);
    if (index >= 0) {
        teavm_classInits[index] = teavm_classInits[--teavm_classInitCount];
    }
    __atomic_fetch_or(&type->flags, 1, __ATOMIC_RELEASE);
    teavm_condBroadcast(&teavm_classInitCond);
    teavm_threads_unlockSync();
}

#endif
