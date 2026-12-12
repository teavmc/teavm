// Three kernels shaped on speech-model CPU inner loops, built as plain C (compiler vectorizes or not) and, with
// -DINTRIN, hand-written AVX2. Same data, sizes and checksums as KernelTile.java and KernelTileVec.java.
//   tile:   a 32-wide panel times many scalars: broadcast, multiply-add into accumulators, masked store of the tail
//   upcast: fp16 to fp32 of a buffer
//   q8dot:  int8 weights (blocks of 32, one fp16 scale a block) dot float activations
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#ifdef INTRIN
#include <immintrin.h>
#endif

#define KLEN 256      // panel length
#define COLS 64       // output rows of the tile
#define WIDTH 29      // output columns used (of 32): the masked tail
#define HALVES 16384
#define BLOCKS 256    // q8 blocks of 32
#define QROWS 8
#define REPS 9
#define TROWS 32      // transpose: 32 rows of TCOLS 16-bit values into TCOLS rows of 32
#define TCOLS 512

static double now_ms(void) { struct timespec t; timespec_get(&t, TIME_UTC); return t.tv_sec * 1e3 + t.tv_nsec / 1e6; }

static float h2f(uint16_t h) {
    uint32_t sign = (uint32_t) (h & 0x8000) << 16, rest = (uint32_t) (h & 0x7fff) << 13, out;
    float f, magic = 0x1p112f;
    memcpy(&f, &rest, 4);
    f *= magic;                       // normal and subnormal halves; no infinities in this data
    memcpy(&out, &f, 4);
    out |= sign;
    memcpy(&f, &out, 4);
    return f;
}

#ifndef INTRIN
static void tile(const float* restrict_panel, const float* b, float* c) {
    for (int col = 0; col < COLS; col++) {
        float acc[32] = {0};
        for (int k = 0; k < KLEN; k++) {
            float s = b[col * KLEN + k];
            for (int j = 0; j < 32; j++) acc[j] += restrict_panel[k * 32 + j] * s;
        }
        for (int j = 0; j < WIDTH; j++) c[col * WIDTH + j] = acc[j];
    }
}
static void upcast(const uint16_t* in, float* out) {
    for (int i = 0; i < HALVES; i++) out[i] = h2f(in[i]);
}
static void q8dot(const int8_t* q, const uint16_t* scale, const float* x, float* out) {
    for (int r = 0; r < QROWS; r++) {
        float acc = 0;
        for (int blk = 0; blk < BLOCKS; blk++) {
            float s = 0;
            const int8_t* w = q + (r * BLOCKS + blk) * 32;
            for (int e = 0; e < 32; e++) s += (float) w[e] * x[blk * 32 + e];
            acc += h2f(scale[r * BLOCKS + blk]) * s;
        }
        out[r] = acc;
    }
}
static void q8dot_lanes(const int8_t* q, const uint16_t* scale, const float* x, float* out) {
    for (int r = 0; r < QROWS; r++) {
        float acc = 0;
        for (int blk = 0; blk < BLOCKS; blk++) {
            float s[8] = {0};
            const int8_t* w = q + (r * BLOCKS + blk) * 32;
            for (int e = 0; e < 32; e += 8)
                for (int l = 0; l < 8; l++) s[l] += (float) w[e + l] * x[blk * 32 + e + l];
            acc += h2f(scale[r * BLOCKS + blk]) * (s[0] + s[4] + (s[2] + s[6]) + (s[1] + s[5] + (s[3] + s[7])));
        }
        out[r] = acc;
    }
}
#else
static void tile(const float* panel, const float* b, float* c) {
    const __m256i mask = _mm256_setr_epi32(-1, -1, -1, -1, -1, 0, 0, 0);
    for (int col = 0; col < COLS; col++) {
        __m256 a0 = _mm256_setzero_ps(), a1 = a0, a2 = a0, a3 = a0;
        for (int k = 0; k < KLEN; k++) {
            __m256 s = _mm256_broadcast_ss(b + col * KLEN + k);
            a0 = _mm256_fmadd_ps(_mm256_loadu_ps(panel + k * 32), s, a0);
            a1 = _mm256_fmadd_ps(_mm256_loadu_ps(panel + k * 32 + 8), s, a1);
            a2 = _mm256_fmadd_ps(_mm256_loadu_ps(panel + k * 32 + 16), s, a2);
            a3 = _mm256_fmadd_ps(_mm256_loadu_ps(panel + k * 32 + 24), s, a3);
        }
        float* out = c + col * WIDTH;
        _mm256_storeu_ps(out, a0);
        _mm256_storeu_ps(out + 8, a1);
        _mm256_storeu_ps(out + 16, a2);
        _mm256_maskstore_ps(out + 24, mask, a3);
    }
}
static void upcast(const uint16_t* in, float* out) {
    for (int i = 0; i < HALVES; i += 8) _mm256_storeu_ps(out + i, _mm256_cvtph_ps(_mm_loadu_si128((const __m128i*) (in + i))));
}
static void q8dot(const int8_t* q, const uint16_t* scale, const float* x, float* out) {
    for (int r = 0; r < QROWS; r++) {
        float acc = 0;
        for (int blk = 0; blk < BLOCKS; blk++) {
            const int8_t* w = q + (r * BLOCKS + blk) * 32;
            __m256 s = _mm256_setzero_ps();
            for (int e = 0; e < 32; e += 8) {
                __m256 wf = _mm256_cvtepi32_ps(_mm256_cvtepi8_epi32(_mm_loadl_epi64((const __m128i*) (w + e))));
                s = _mm256_fmadd_ps(wf, _mm256_loadu_ps(x + blk * 32 + e), s);
            }
            __m128 h = _mm_add_ps(_mm256_castps256_ps128(s), _mm256_extractf128_ps(s, 1));
            h = _mm_add_ps(h, _mm_movehl_ps(h, h));
            h = _mm_add_ss(h, _mm_shuffle_ps(h, h, 1));
            acc += h2f(scale[r * BLOCKS + blk]) * _mm_cvtss_f32(h);
        }
        out[r] = acc;
    }
}
#endif

// the panel transpose of const-whisper's hybrid decoder, the kernel that dominates it: plain loops, or 8x8 blocks
// with unpack instructions under -DINTRIN
static void transpose(const uint16_t* in, uint16_t* out) {
#ifndef INTRIN
    for (int c = 0; c < TCOLS; c++)
        for (int r = 0; r < TROWS; r++) out[c * TROWS + r] = in[r * TCOLS + c];
#else
    for (int r0 = 0; r0 < TROWS; r0 += 8)
        for (int c0 = 0; c0 < TCOLS; c0 += 8) {
            __m128i v[8], t[8], u[8];
            for (int i = 0; i < 8; i++) v[i] = _mm_loadu_si128((const __m128i*) (in + (r0 + i) * TCOLS + c0));
            for (int i = 0; i < 4; i++) {
                t[2 * i] = _mm_unpacklo_epi16(v[2 * i], v[2 * i + 1]);
                t[2 * i + 1] = _mm_unpackhi_epi16(v[2 * i], v[2 * i + 1]);
            }
            for (int i = 0; i < 2; i++) {
                u[4 * i] = _mm_unpacklo_epi32(t[4 * i], t[4 * i + 2]);
                u[4 * i + 1] = _mm_unpackhi_epi32(t[4 * i], t[4 * i + 2]);
                u[4 * i + 2] = _mm_unpacklo_epi32(t[4 * i + 1], t[4 * i + 3]);
                u[4 * i + 3] = _mm_unpackhi_epi32(t[4 * i + 1], t[4 * i + 3]);
            }
            for (int i = 0; i < 4; i++) {
                _mm_storeu_si128((__m128i*) (out + (c0 + 2 * i) * TROWS + r0), _mm_unpacklo_epi64(u[i], u[i + 4]));
                _mm_storeu_si128((__m128i*) (out + (c0 + 2 * i + 1) * TROWS + r0), _mm_unpackhi_epi64(u[i], u[i + 4]));
            }
        }
#endif
}

static void report(const char* name, double best, const float* v, int n) {
    double sum = 0;
    for (int i = 0; i < n; i++) sum += v[i];
    printf("%s us %d sum %.6g\n", name, (int) (best * 1000), sum);
}

int main(void) {
    float* panel = malloc(KLEN * 32 * 4);
    float* b = malloc(COLS * KLEN * 4);
    float* c = malloc(COLS * WIDTH * 4);
    uint16_t* halves = malloc(HALVES * 2);
    float* up = malloc(HALVES * 4);
    int8_t* q = malloc(QROWS * BLOCKS * 32);
    uint16_t* scale = malloc(QROWS * BLOCKS * 2);
    float* x = malloc(BLOCKS * 32 * 4);
    float out[QROWS];
    for (int i = 0; i < KLEN * 32; i++) panel[i] = (i % 7) * 0.25f;
    for (int i = 0; i < COLS * KLEN; i++) b[i] = (i % 5) * 0.5f;
    for (int i = 0; i < HALVES; i++) halves[i] = (uint16_t) (0x3000 + i % 4096);
    for (int i = 0; i < QROWS * BLOCKS * 32; i++) q[i] = (int8_t) (i % 251 - 125);
    for (int i = 0; i < QROWS * BLOCKS; i++) scale[i] = (uint16_t) (0x2000 + i % 512);
    for (int i = 0; i < BLOCKS * 32; i++) x[i] = (i % 11) * 0.125f - 0.5f;
    double bt = 1e18, bu = 1e18, bq = 1e18;
    for (int rep = 0; rep < REPS; rep++) {
        double t0 = now_ms();
        for (int n = 0; n < 50; n++) tile(panel, b, c);
        double t1 = now_ms();
        for (int n = 0; n < 1000; n++) upcast(halves, up);
        double t2 = now_ms();
        for (int n = 0; n < 50; n++) q8dot(q, scale, x, out);
        double t3 = now_ms();
        if (t1 - t0 < bt) bt = t1 - t0;
        if (t2 - t1 < bu) bu = t2 - t1;
        if (t3 - t2 < bq) bq = t3 - t2;
    }
    uint16_t* tin = malloc(TROWS * TCOLS * 2);
    uint16_t* tout = malloc(TROWS * TCOLS * 2);
    for (int i = 0; i < TROWS * TCOLS; i++) tin[i] = (uint16_t) (i * 7);
    double bp = 1e18;
    for (int rep = 0; rep < REPS; rep++) {
        double t0 = now_ms();
        for (int n = 0; n < 1000; n++) {
            transpose(tin, tout);
            tin[n] = (uint16_t) (tin[n] + (tout[n] & 1));
        }
        double t = now_ms() - t0;
        if (t < bp) bp = t;
    }
    long long check = 0;
    for (int i = 0; i < TROWS * TCOLS; i++) check += (long long) tout[i] * (i % 13);
    printf("transpose us %d check %lld\n", (int) bp, check);
    free(tin);
    free(tout);
    report("tile", bt / 50, c, COLS * WIDTH);
    report("upcast", bu / 1000, up, HALVES);
    report("q8dot", bq / 50, out, QROWS);
#ifndef INTRIN
    double bl = 1e18;
    for (int rep = 0; rep < REPS; rep++) {
        double t0 = now_ms();
        for (int n = 0; n < 50; n++) q8dot_lanes(q, scale, x, out);
        double t = now_ms() - t0;
        if (t < bl) bl = t;
    }
    report("q8dot-lanes", bl / 50, out, QROWS);
#endif
    free(panel); free(b); free(c); free(halves); free(up); free(q); free(scale); free(x);
    return 0;
}
