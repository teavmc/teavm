#include "memory.h"
#include "heaptrace.h"
#include "definitions.h"
#include <stdlib.h>
#include <string.h>

#if TEAVM_UNIX && !TEAVM_WASI
    #include <unistd.h>
    #include <sys/mman.h>
#endif
#if TEAVM_WASI
    #include <stdio.h>
#endif

#if TEAVM_WINDOWS
    #include <Windows.h>
#endif

#if TEAVM_MEMORY_TRACE
    #include "heaptrace.h"
#endif

#if TEAVM_PSP
int64_t teavm_pageSize();
void* teavm_virtualAlloc(int64_t size);
void teavm_virtualCommit(void* address, int64_t size);
void teavm_virtualUncommit(void* address, int64_t size);
#endif

void* teavm_gc_heapAddress = NULL;
void* teavm_gc_gcStorageAddress = NULL;
int32_t teavm_gc_gcStorageSize = INT32_C(0);
void* teavm_gc_regionsAddress = NULL;
void* teavm_gc_cardTable = NULL;
int32_t teavm_gc_regionMaxCount;
int64_t teavm_gc_availableBytes;
int64_t teavm_gc_minAvailableBytes;
int64_t teavm_gc_maxAvailableBytes;
static int64_t teavm_gc_pageSize;

#if defined(__EMSCRIPTEN__)
    static void* teavm_virtualAlloc(int64_t size) {
        return malloc(size);
    }
    static void teavm_virtualCommit(void* address, int64_t size) {
    }
    static void teavm_virtualUncommit(void* address, int64_t size) {
        mprotect(address, size, PROT_NONE);
    }
    static int64_t teavm_pageSize() {
        return 1 << 16;
    }
#elif TEAVM_WASI
    /* teavmc: Wasm linear memory has no reserve-then-commit; a reserve is a real, zeroed allocation (memory.grow
       underneath), commit does nothing and uncommit keeps the bytes, as mprotect does on Linux. Address 0 is valid
       Wasm memory, so a failed allocation must stop here instead of letting the heap start at NULL. */
    static void* teavm_virtualAlloc(int64_t size) {
        void* result = size > 0 && (uint64_t) size <= SIZE_MAX ? aligned_alloc(1 << 16, (size_t) size) : NULL;
        if (result == NULL) {
            fprintf(stderr, "teavm: cannot allocate %lld bytes of heap in Wasm linear memory\n", (long long) size);
            fflush(stderr);
            abort();
        }
        memset(result, 0, (size_t) size);
        return result;
    }
    static void teavm_virtualCommit(void* address, int64_t size) {
    }
    static void teavm_virtualUncommit(void* address, int64_t size) {
    }
    static int64_t teavm_pageSize() {
        return 1 << 16;
    }
#elif TEAVM_UNIX
    #ifndef MAP_ANONYMOUS
        #define MAP_ANONYMOUS MAP_ANON
    #endif
    static void* teavm_virtualAlloc(int64_t size) {
        return mmap(NULL, size, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS, 0, 0);
    }

    static void teavm_virtualCommit(void* address, int64_t size) {
        mprotect(address, size, PROT_READ | PROT_WRITE);
    }

    static void teavm_virtualUncommit(void* address, int64_t size) {
        mprotect(address, size, PROT_NONE);
    }

    static int64_t teavm_pageSize() {
        return sysconf(_SC_PAGE_SIZE);
    }
#endif

#if TEAVM_WINDOWS
    static void* teavm_virtualAlloc(int64_t size) {
        #if TEAVM_WINDOWS_UWP
            return VirtualAllocFromApp(
                    NULL,
                    size,
                    MEM_RESERVE,
                    PAGE_NOACCESS
            );
        #else
            return VirtualAlloc(
                    NULL,
                    size,
                    MEM_RESERVE,
                    PAGE_NOACCESS
            );
        #endif
    }

    static void teavm_virtualCommit(void* address, int64_t size) {
        #if TEAVM_WINDOWS_UWP
            VirtualAllocFromApp(
                    address,
                    size,
                    MEM_COMMIT,
                    PAGE_READWRITE
            );
        #else
            VirtualAlloc(
                    address,
                    size,
                    MEM_COMMIT,
                    PAGE_READWRITE
            );
        #endif
    }

    static void teavm_virtualUncommit(void* address, int64_t size) {
        VirtualFree(address, size, MEM_DECOMMIT);
    }

    static int64_t teavm_pageSize() {
        SYSTEM_INFO systemInfo;
        GetSystemInfo(&systemInfo);
        return systemInfo.dwPageSize;
    }
#endif

static int64_t teavm_pageCount(int64_t size) {
    return (int64_t) ((size + teavm_gc_pageSize - 1) / teavm_gc_pageSize * teavm_gc_pageSize);
}

static int32_t teavm_gc_calculateWorkSize(int64_t heapSize) {
    return (int32_t) (heapSize / 16);
}

static int32_t teavm_gc_calculateRegionsSize(int64_t heapSize) {
    return (int32_t) (heapSize / teavm_gc_regionSize) + 1;
}

void teavm_gc_resizeHeap(int64_t newSize) {
    if (newSize == teavm_gc_availableBytes) {
        return;
    }

    teavm_gc_heapResized(newSize);

    int32_t workSize = teavm_gc_calculateWorkSize(newSize);
    int32_t regionsSize = teavm_gc_calculateRegionsSize(newSize);

    int64_t newSizeAligned = teavm_pageCount(newSize);
    int64_t oldSizeAligned = teavm_pageCount(teavm_gc_availableBytes);
    int64_t newWorkSizeAligned = teavm_pageCount(workSize);
    int64_t oldWorkSizeAligned = teavm_pageCount(teavm_gc_gcStorageSize);
    int64_t newRegionsSizeAligned = teavm_pageCount(regionsSize * 2);
    int64_t oldRegionsSizeAligned = teavm_pageCount(teavm_gc_regionMaxCount * 2);
    int64_t newCardTableSizeAligned = teavm_pageCount(regionsSize);
    int64_t oldCardTableSizeAligned = teavm_pageCount(teavm_gc_regionMaxCount);

    if (newSize > teavm_gc_availableBytes) {
        if (newSizeAligned > oldSizeAligned) {
            teavm_virtualCommit((char*) teavm_gc_heapAddress + oldSizeAligned, newSizeAligned - oldSizeAligned);
        }
        if (newWorkSizeAligned > oldWorkSizeAligned) {
            teavm_virtualCommit((char*) teavm_gc_gcStorageAddress + oldWorkSizeAligned,
                    newWorkSizeAligned - oldWorkSizeAligned);
        }
        if (newRegionsSizeAligned > oldRegionsSizeAligned) {
            teavm_virtualCommit((char*) teavm_gc_regionsAddress + oldRegionsSizeAligned,
                newRegionsSizeAligned - oldRegionsSizeAligned);
        }
        if (newCardTableSizeAligned > oldCardTableSizeAligned) {
            teavm_virtualCommit((char*) teavm_gc_cardTable + oldCardTableSizeAligned,
                newCardTableSizeAligned - oldCardTableSizeAligned);
        }
    } else {
        if (newSizeAligned < oldSizeAligned) {
            teavm_virtualUncommit((char*) teavm_gc_heapAddress + newSizeAligned, oldSizeAligned - newSizeAligned);
        }
        if (newWorkSizeAligned < oldWorkSizeAligned) {
            teavm_virtualUncommit((char*) teavm_gc_gcStorageAddress + newWorkSizeAligned,
                    oldWorkSizeAligned - newWorkSizeAligned);
        }
        if (newRegionsSizeAligned < oldRegionsSizeAligned) {
            teavm_virtualUncommit((char*) teavm_gc_regionsAddress + newRegionsSizeAligned,
                oldRegionsSizeAligned - newRegionsSizeAligned);
        }
        if (newCardTableSizeAligned < oldCardTableSizeAligned) {
            teavm_virtualUncommit((char*) teavm_gc_cardTable + newCardTableSizeAligned,
                oldCardTableSizeAligned - newCardTableSizeAligned);
        }
    }

    teavm_gc_gcStorageSize = workSize;
    teavm_gc_regionMaxCount = regionsSize;
    teavm_gc_availableBytes = newSize;
}

void teavm_initHeap(int64_t minHeap, int64_t maxHeap) {
    teavm_gc_pageSize = teavm_pageSize();
    int32_t workSize = teavm_gc_calculateWorkSize(maxHeap);
    int32_t regionsSize = teavm_gc_calculateRegionsSize(maxHeap);

    teavm_gc_heapAddress = teavm_virtualAlloc(teavm_pageCount(maxHeap));
    teavm_gc_gcStorageAddress = teavm_virtualAlloc(teavm_pageCount(workSize));
    teavm_gc_regionsAddress = teavm_virtualAlloc(teavm_pageCount(regionsSize * 2));
    teavm_gc_cardTable = teavm_virtualAlloc(teavm_pageCount(regionsSize));

    #if TEAVM_MEMORY_TRACE
        int64_t heapMapSize = maxHeap / sizeof(void*);
        teavm_gc_heapMap = teavm_virtualAlloc(teavm_pageCount(heapMapSize));
        teavm_virtualCommit(teavm_gc_heapMap, teavm_pageCount(heapMapSize));
        memset(teavm_gc_heapMap, 0, heapMapSize);
        teavm_gc_markMap = teavm_virtualAlloc(teavm_pageCount(heapMapSize));
        teavm_virtualCommit(teavm_gc_markMap, teavm_pageCount(heapMapSize));
    #endif

    teavm_gc_minAvailableBytes = minHeap;
    teavm_gc_maxAvailableBytes = maxHeap;
    teavm_gc_gcStorageSize = 0;
    teavm_gc_regionMaxCount = 0;
    teavm_gc_availableBytes = 0;
    teavm_gc_resizeHeap(minHeap);
}

typedef struct TeaVM_StaticGcRootDescriptor {
    void*** roots;
    int count;
} TeaVM_StaticGcRootDescriptor;

typedef struct TeaVM_StaticGcRootDescriptorTable {
    struct TeaVM_StaticGcRootDescriptorTable* next;
    int size;
    TeaVM_StaticGcRootDescriptor data[256];
} TeaVM_StaticGcRootDescriptorTable;

static TeaVM_StaticGcRootDescriptorTable *teavm_staticGcRootsBuilder = NULL;
static int teavm_staticGcRootDataSize = 0;
void*** teavm_gc_staticRoots;


void teavm_registerStaticGcRoots(void*** roots, int count) {
    if (count == 0) {
        return;
    }

    TeaVM_StaticGcRootDescriptorTable* builder = teavm_staticGcRootsBuilder;
    if (builder == NULL || builder->size == 256) {
        builder = malloc(sizeof(TeaVM_StaticGcRootDescriptorTable));
        builder->size = 0;
        builder->next = teavm_staticGcRootsBuilder;
        teavm_staticGcRootsBuilder = builder;
    }

    int i = builder->size++;
    builder->data[i].roots = roots;
    builder->data[i].count = count;
    teavm_staticGcRootDataSize += count;
}

void teavm_initStaticGcRoots() {
    teavm_gc_staticRoots = malloc(sizeof(void**) * (teavm_staticGcRootDataSize + 1));

    void*** target = teavm_gc_staticRoots;
    *target++ = (void**) (intptr_t) teavm_staticGcRootDataSize;
    TeaVM_StaticGcRootDescriptorTable* builder = teavm_staticGcRootsBuilder;

    while (builder != NULL) {
        for (int j = 0; j < builder->size; ++j) {
            int count = builder->data[j].count;
            memcpy(target, builder->data[j].roots, count * sizeof(void**));
            target += count;
        }
        TeaVM_StaticGcRootDescriptorTable* next = builder->next;
        free(builder);
        builder = next;
    }
}

#if TEAVM_PSP

int64_t teavm_pageSize() {
    return 4096LL;
}

void* teavm_virtualAlloc(int64_t size) {
    return malloc(size);
}

void teavm_virtualCommit(void* addr, int64_t size) {
    // No-op for PSP
}

void teavm_virtualUncommit(void* addr, int64_t size) {
    // No-op for PSP
}
#endif

// teavmc Epsilon mode (--gc epsilon): the heap is full and nothing is ever collected.
#include <stdio.h>
void teavm_epsilonOutOfMemory() {
    fputs("out of memory: garbage collection is disabled (epsilon mode); raise the maximum heap size\n", stderr);
    fflush(stderr);
    abort();
}

#if TEAVM_GC_NONE
// teavmc strict no-GC mode (--gc none): a failed check cannot create an exception, so it stops the program.
void teavm_noGcAbort(int32_t kind) {
    static const char* names[] = {
        "ClassCastException", "NullPointerException", "ArrayIndexOutOfBoundsException", "ArithmeticException",
        "class object requested (getClass or reflection)", "allocation", "throw"
    };
    fflush(NULL); // abort() does not flush: keep what the program already printed
    fputs("fatal: ", stderr);
    fputs(kind >= 0 && kind < 7 ? names[kind] : "failed check", stderr);
    fputs(" (no-GC mode stops the program on a failed check)\n", stderr);
    fflush(stderr);
    abort();
}

// teavmc strict no-GC: an allocation site in linked library code that the build check proved main never reaches.
void* teavm_noGcAllocation() {
    teavm_noGcAbort(5);
    return NULL;
}

// teavmc strict no-GC: System.out and System.err print calls (NoGC.print*). They write the code points that
// PrintStream's UTF-8 encoder and teavm_logchar would write, through the same teavm_logCodePoint, from the string's
// own characters: nothing is allocated, not even with malloc.
#include "core.h"
#include "log.h"
static void teavm_noGcWriteUnits(char16_t* chars, int32_t count) {
    for (int32_t i = 0; i < count; ++i) {
        int32_t c = chars[i];
        if ((c & 0xF800) == 0xD800) {
            if ((c & 0xFC00) == 0xD800 && i + 1 < count && (chars[i + 1] & 0xFC00) == 0xDC00) {
                c = (((c & 0x3FF) << 10) | (chars[++i] & 0x3FF)) + 0x10000;
            } else {
                c = '?'; // PrintStream's encoder replaces a lone surrogate
            }
        }
        teavm_logCodePoint(c);
    }
}

void teavm_noGcWriteString(void* string, int32_t newline) {
    if (string == NULL) {
        char16_t text[4] = { 'n', 'u', 'l', 'l' };
        teavm_noGcWriteUnits(text, 4);
    } else {
        TeaVM_Array* chars = ((TeaVM_String*) string)->characters;
        teavm_noGcWriteUnits(TEAVM_ARRAY_DATA(chars, char16_t), chars->size);
    }
    if (newline) {
        teavm_logCodePoint('\n');
    }
}

void teavm_noGcWriteChar(int32_t c, int32_t newline) {
    char16_t unit = (char16_t) c;
    teavm_noGcWriteUnits(&unit, 1);
    if (newline) {
        teavm_logCodePoint('\n');
    }
}

void teavm_noGcWriteLong(int64_t value, int32_t newline) {
    // digits by hand: mingw's snprintf stays linked even when nothing calls this function
    char digits[20];
    int n = 0;
    uint64_t rest = value < 0 ? (uint64_t) 0 - (uint64_t) value : (uint64_t) value;
    do {
        digits[n++] = (char) ('0' + rest % 10);
        rest /= 10;
    } while (rest != 0);
    if (value < 0) {
        teavm_logCodePoint('-');
    }
    while (n > 0) {
        teavm_logCodePoint(digits[--n]);
    }
    if (newline) {
        teavm_logCodePoint('\n');
    }
}
#endif

// teavmc: heap verification after every collection, compiled in with -DTEAVM_GC_VERIFY=1.
#ifndef TEAVM_GC_VERIFY
    #define TEAVM_GC_VERIFY 0
#endif
#include <inttypes.h>
int32_t teavm_gcVerifyEnabled() {
    return TEAVM_GC_VERIFY;
}
void teavm_gcVerifyFailed(int32_t check, int64_t offset, int64_t heapSize) {
    fprintf(stderr, "heap verification failed: check %" PRId32 " at offset %" PRId64 " of %" PRId64 "\n",
            check, offset, heapSize);
    fflush(stderr);
    abort();
}
