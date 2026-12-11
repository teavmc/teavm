// A video player's colour conversion in plain C, the reference for the audit: BT.709 limited-range YUV 4:2:0 to
// BGRA, fixed point, for a crop window of columns over a band of rows. Built as a shared library.
#include <stdint.h>

#ifdef _WIN32
    #define KERNEL_EXPORT __declspec(dllexport)
#else
    #define KERNEL_EXPORT __attribute__((visibility("default")))
#endif

KERNEL_EXPORT void yuv_kernel_c(const uint8_t* y, const uint8_t* u, const uint8_t* v, int32_t yStride,
        int32_t uvStride, int32_t cropX, int32_t cropW, int32_t row0, int32_t row1, uint32_t* out) {
    for (int32_t row = row0; row < row1; ++row) {
        const uint8_t* yRow = y + row * yStride + cropX;
        const uint8_t* uRow = u + (row >> 1) * uvStride + (cropX >> 1);
        const uint8_t* vRow = v + (row >> 1) * uvStride + (cropX >> 1);
        uint32_t* outRow = out + row * cropW;
        for (int32_t x = 0; x < cropW; ++x) {
            int c = (yRow[x] - 16) * 298;
            int d = uRow[x >> 1] - 128;
            int e = vRow[x >> 1] - 128;
            int r = (c + 459 * e + 128) >> 8;
            int g = (c - 55 * d - 136 * e + 128) >> 8;
            int b = (c + 541 * d + 128) >> 8;
            r = r < 0 ? 0 : r > 255 ? 255 : r;
            g = g < 0 ? 0 : g > 255 ? 255 : g;
            b = b < 0 ? 0 : b > 255 ? 255 : b;
            outRow[x] = 0xFF000000u | (uint32_t) r << 16 | (uint32_t) g << 8 | (uint32_t) b;
        }
    }
}

// The same conversion written over pixel pairs (one U and one V sample serve two pixels), so that every index is
// linear in the loop counter: C compilers can then vectorize the loop, which they cannot for the version above.
// cropW must be even.
KERNEL_EXPORT void yuv_kernel_c_pairs(const uint8_t* y, const uint8_t* u, const uint8_t* v, int32_t yStride,
        int32_t uvStride, int32_t cropX, int32_t cropW, int32_t row0, int32_t row1, uint32_t* out) {
    for (int32_t row = row0; row < row1; ++row) {
        const uint8_t* yRow = y + row * yStride + cropX;
        const uint8_t* uRow = u + (row >> 1) * uvStride + (cropX >> 1);
        const uint8_t* vRow = v + (row >> 1) * uvStride + (cropX >> 1);
        uint32_t* outRow = out + row * cropW;
        for (int32_t p = 0; p < cropW / 2; ++p) {
            int d = uRow[p] - 128;
            int e = vRow[p] - 128;
            for (int32_t k = 0; k < 2; ++k) {
                int c = (yRow[2 * p + k] - 16) * 298;
                int r = (c + 459 * e + 128) >> 8;
                int g = (c - 55 * d - 136 * e + 128) >> 8;
                int b = (c + 541 * d + 128) >> 8;
                r = r < 0 ? 0 : r > 255 ? 255 : r;
                g = g < 0 ? 0 : g > 255 ? 255 : g;
                b = b < 0 ? 0 : b > 255 ? 255 : b;
                outRow[2 * p + k] = 0xFF000000u | (uint32_t) r << 16 | (uint32_t) g << 8 | (uint32_t) b;
            }
        }
    }
}

// An empty function, so a caller can measure what one call costs (the JVM through FFM).
KERNEL_EXPORT void yuv_noop(void) {
}
