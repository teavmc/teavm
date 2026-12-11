// The audit harness for the colour-conversion kernel: loads one variant from a shared library, checks every output
// byte against its own reference, then measures frames per second on N threads (each thread converts a band of rows
// of every frame).
//
// usage: yuvbench <library> <kernel symbol> <init symbol or -> <threads> <seconds> [random | <file.yuv>]
// The input is 1920x1080 YUV 4:2:0 (planar, 8 bit); the crop is the 608 columns from x = 656 over the full height,
// a 9:16 window out of a 16:9 frame. A file supplies up to 16 frames; "random" (the default) makes 16 frames of
// random bytes, which exercises every clamp.
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifdef _WIN32
    #include <windows.h>
#else
    #include <dlfcn.h>
    #include <pthread.h>
    #include <time.h>
    #include <unistd.h>
#endif

#define WIDTH 1920
#define HEIGHT 1080
#define CROP_X 656
#define CROP_W 608
#define FRAMES 16
#define MAX_THREADS 64

typedef void (*Kernel)(const uint8_t*, const uint8_t*, const uint8_t*, int32_t, int32_t, int32_t, int32_t, int32_t,
        int32_t, uint32_t*);
typedef int (*Init)(int, char**);

static uint8_t* planeY[FRAMES];
static uint8_t* planeU[FRAMES];
static uint8_t* planeV[FRAMES];
static uint32_t* reference[FRAMES];
static uint32_t* output[FRAMES];
static Kernel kernel;
static atomic_int stop;
static atomic_int go;

static void referenceKernel(const uint8_t* y, const uint8_t* u, const uint8_t* v, int32_t yStride, int32_t uvStride,
        int32_t cropX, int32_t cropW, int32_t row0, int32_t row1, uint32_t* out) {
    for (int32_t row = row0; row < row1; ++row) {
        for (int32_t x = 0; x < cropW; ++x) {
            int c = (y[row * yStride + cropX + x] - 16) * 298;
            int d = u[(row / 2) * uvStride + (cropX + x) / 2] - 128;
            int e = v[(row / 2) * uvStride + (cropX + x) / 2] - 128;
            int r = (c + 459 * e + 128) >> 8, g = (c - 55 * d - 136 * e + 128) >> 8, b = (c + 541 * d + 128) >> 8;
            if (r < 0) r = 0; if (r > 255) r = 255;
            if (g < 0) g = 0; if (g > 255) g = 255;
            if (b < 0) b = 0; if (b > 255) b = 255;
            out[row * cropW + x] = 0xFF000000u | (uint32_t) r << 16 | (uint32_t) g << 8 | (uint32_t) b;
        }
    }
}

static double now(void) {
#ifdef _WIN32
    LARGE_INTEGER count, frequency;
    QueryPerformanceCounter(&count);
    QueryPerformanceFrequency(&frequency);
    return (double) count.QuadPart / (double) frequency.QuadPart;
#else
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec + ts.tv_nsec / 1e9;
#endif
}

static void* loadLibrary(const char* path) {
#ifdef _WIN32
    return (void*) LoadLibraryA(path);
#else
    return dlopen(path, RTLD_NOW | RTLD_LOCAL);
#endif
}

static void* findSymbol(void* library, const char* name) {
#ifdef _WIN32
    return (void*) GetProcAddress((HMODULE) library, name);
#else
    return dlsym(library, name);
#endif
}

static void convertFrame(Kernel k, int frame, int32_t row0, int32_t row1, uint32_t* out) {
    k(planeY[frame], planeU[frame], planeV[frame], WIDTH, WIDTH / 2, CROP_X, CROP_W, row0, row1, out);
}

// counts the 32-bit pixels of output that differ from the reference; prints the first one
static long compareAll(const char* what) {
    long bad = 0;
    for (int f = 0; f < FRAMES; ++f) {
        for (int i = 0; i < CROP_W * HEIGHT; ++i) {
            if (output[f][i] != reference[f][i]) {
                if (bad == 0) {
                    printf("  %s: first difference frame %d row %d column %d: %08x, reference %08x\n", what, f,
                            i / CROP_W, i % CROP_W, output[f][i], reference[f][i]);
                }
                ++bad;
            }
        }
    }
    return bad;
}

typedef struct {
    int32_t row0;
    int32_t row1;
    long rows;
} Band;

#ifdef _WIN32
static DWORD WINAPI worker(LPVOID data) {
#else
static void* worker(void* data) {
#endif
    Band* band = (Band*) data;
    while (!atomic_load(&go)) {
    }
    long rows = 0;
    while (!atomic_load_explicit(&stop, memory_order_relaxed)) {
        for (int f = 0; f < FRAMES; ++f) {
            convertFrame(kernel, f, band->row0, band->row1, output[f]);
            rows += band->row1 - band->row0;
        }
    }
    band->rows = rows;
    return 0;
}

int main(int argc, char** argv) {
    if (argc < 6) {
        fprintf(stderr, "usage: yuvbench <library> <kernel symbol> <init symbol or -> <threads> <seconds> "
                "[random | <file.yuv>]\n");
        return 2;
    }
    int threads = atoi(argv[4]);
    double seconds = atof(argv[5]);
    const char* input = argc > 6 ? argv[6] : "random";
    if (threads < 1 || threads > MAX_THREADS) {
        fprintf(stderr, "threads must be 1 to %d\n", MAX_THREADS);
        return 2;
    }

    void* library = loadLibrary(argv[1]);
    if (library == NULL) {
        fprintf(stderr, "cannot load %s\n", argv[1]);
        return 1;
    }
    kernel = (Kernel) findSymbol(library, argv[2]);
    if (kernel == NULL) {
        fprintf(stderr, "no symbol %s in %s\n", argv[2], argv[1]);
        return 1;
    }
    if (strcmp(argv[3], "-") != 0) {
        Init init = (Init) findSymbol(library, argv[3]);
        if (init == NULL) {
            fprintf(stderr, "no symbol %s in %s\n", argv[3], argv[1]);
            return 1;
        }
        char* initArgs[] = { argv[1], NULL };
        init(1, initArgs);
    }

    FILE* file = strcmp(input, "random") == 0 ? NULL : fopen(input, "rb");
    if (strcmp(input, "random") != 0 && file == NULL) {
        fprintf(stderr, "cannot open %s\n", input);
        return 1;
    }
    uint32_t seed = 12345;
    int framesRead = 0;
    for (int f = 0; f < FRAMES; ++f) {
        planeY[f] = malloc(WIDTH * HEIGHT);
        planeU[f] = malloc(WIDTH * HEIGHT / 4);
        planeV[f] = malloc(WIDTH * HEIGHT / 4);
        reference[f] = malloc(sizeof(uint32_t) * CROP_W * HEIGHT);
        output[f] = malloc(sizeof(uint32_t) * CROP_W * HEIGHT);
        if (file != NULL) {
            if (fread(planeY[f], 1, WIDTH * HEIGHT, file) == WIDTH * HEIGHT
                    && fread(planeU[f], 1, WIDTH * HEIGHT / 4, file) == WIDTH * HEIGHT / 4
                    && fread(planeV[f], 1, WIDTH * HEIGHT / 4, file) == WIDTH * HEIGHT / 4) {
                ++framesRead;
            } else {
                if (framesRead == 0) {
                    fprintf(stderr, "%s holds no whole 1920x1080 frame\n", input);
                    return 1;
                }
                int from = f % framesRead;
                memcpy(planeY[f], planeY[from], WIDTH * HEIGHT);
                memcpy(planeU[f], planeU[from], WIDTH * HEIGHT / 4);
                memcpy(planeV[f], planeV[from], WIDTH * HEIGHT / 4);
            }
        } else {
            for (int i = 0; i < WIDTH * HEIGHT; ++i) {
                seed = seed * 1103515245u + 12345u;
                planeY[f][i] = (uint8_t) (seed >> 24);
            }
            for (int i = 0; i < WIDTH * HEIGHT / 4; ++i) {
                seed = seed * 1103515245u + 12345u;
                planeU[f][i] = (uint8_t) (seed >> 24);
                seed = seed * 1103515245u + 12345u;
                planeV[f][i] = (uint8_t) (seed >> 24);
            }
        }
        referenceKernel(planeY[f], planeU[f], planeV[f], WIDTH, WIDTH / 2, CROP_X, CROP_W, 0, HEIGHT, reference[f]);
    }
    if (file != NULL) {
        fclose(file);
    }

    // correctness: whole frames, then the same frames cut into the bands the threads will use
    for (int f = 0; f < FRAMES; ++f) {
        memset(output[f], 0, sizeof(uint32_t) * CROP_W * HEIGHT);
        convertFrame(kernel, f, 0, HEIGHT, output[f]);
    }
    long badWhole = compareAll("whole frames");
    Band bands[MAX_THREADS];
    for (int t = 0; t < threads; ++t) {
        bands[t].row0 = HEIGHT * t / threads;
        bands[t].row1 = HEIGHT * (t + 1) / threads;
        bands[t].rows = 0;
    }
    for (int f = 0; f < FRAMES; ++f) {
        memset(output[f], 0, sizeof(uint32_t) * CROP_W * HEIGHT);
        for (int t = 0; t < threads; ++t) {
            convertFrame(kernel, f, bands[t].row0, bands[t].row1, output[f]);
        }
    }
    long badBands = compareAll("bands");

    // speed: every thread converts its band of every frame, again and again, until the time is up
    atomic_store(&stop, 0);
    atomic_store(&go, 0);
#ifdef _WIN32
    HANDLE handles[MAX_THREADS];
    for (int t = 0; t < threads; ++t) {
        handles[t] = CreateThread(NULL, 0, worker, &bands[t], 0, NULL);
    }
#else
    pthread_t handles[MAX_THREADS];
    for (int t = 0; t < threads; ++t) {
        pthread_create(&handles[t], NULL, worker, &bands[t]);
    }
#endif
    double start = now();
    atomic_store(&go, 1);
#ifdef _WIN32
    Sleep((DWORD) (seconds * 1000));
#else
    usleep((useconds_t) (seconds * 1e6));
#endif
    atomic_store(&stop, 1);
#ifdef _WIN32
    WaitForMultipleObjects(threads, handles, TRUE, INFINITE);
#else
    for (int t = 0; t < threads; ++t) {
        pthread_join(handles[t], NULL);
    }
#endif
    double elapsed = now() - start;
    long rows = 0;
    for (int t = 0; t < threads; ++t) {
        rows += bands[t].rows;
    }
    double frames = (double) rows / HEIGHT;
    long badTimed = compareAll("after the timed run");
    uint64_t checksum = 14695981039346656037u; // FNV-1a over the reference output, to compare with variants run elsewhere
    for (int f = 0; f < FRAMES; ++f) {
        for (int i = 0; i < CROP_W * HEIGHT; ++i) {
            checksum = (checksum ^ reference[f][i]) * 1099511628211u;
        }
    }

    printf("%s threads=%d fps=%.1f thread_ns_per_pixel=%.3f frames=%.0f seconds=%.2f input=%s checksum=%016llx identical=%s\n", argv[2],
            threads, frames / elapsed, elapsed * 1e9 / (frames * CROP_W * HEIGHT) * threads, frames, elapsed, input, (unsigned long long) checksum,
            badWhole == 0 && badBands == 0 && badTimed == 0 ? "yes" : "NO");
    return badWhole == 0 && badBands == 0 && badTimed == 0 ? 0 : 1;
}
