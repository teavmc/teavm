#pragma once

#if TEAVM_PSP || defined(__APPLE__)

#include <wchar.h>
#include <stdint.h>
#include <string.h>

typedef uint16_t char16_t;
typedef int char32_t;

/*
 * A character outside the BMP is a surrogate pair in UTF-16. The half still to be delivered (the low surrogate
 * after mbrtoc16 returned the high one, or the high surrogate c16rtomb holds until the low one arrives) is kept in
 * the first 4 bytes of the mbstate_t; 0 means nothing is pending, so a zeroed state is the initial state.
 */
_Static_assert(sizeof(mbstate_t) >= sizeof(uint32_t), "mbstate_t holds the pending surrogate");

static inline uint32_t teavm_uchar_pending(mbstate_t * ps) {
    uint32_t v;
    memcpy(&v, ps, sizeof(v));
    return v;
}

static inline void teavm_uchar_setPending(mbstate_t * ps, uint32_t v) {
    memcpy(ps, &v, sizeof(v));
}

/* UTF-8 of a code point up to U+FFFF that is not a surrogate; returns the number of bytes written. */
static inline size_t teavm_uchar_putBmp(char * s, uint32_t cp) {
    if (cp < 0x80) {
        s[0] = (char)cp;
        return 1;
    } else if (cp < 0x800) {
        s[0] = (char)(0xC0 | (cp >> 6));
        s[1] = (char)(0x80 | (cp & 0x3F));
        return 2;
    } else {
        s[0] = (char)(0xE0 | (cp >> 12));
        s[1] = (char)(0x80 | ((cp >> 6) & 0x3F));
        s[2] = (char)(0x80 | (cp & 0x3F));
        return 3;
    }
}

/*
 * Encode one UTF-16 code unit to UTF-8. A high surrogate is held in the state and writes nothing (returns 0); the
 * low surrogate that follows writes the whole character as 4 bytes. An unpaired surrogate becomes U+FFFD.
 */
static inline size_t c16rtomb(char * s, char16_t c16, mbstate_t * ps) {
    static mbstate_t internal;
    char buf[8];
    if (!ps) ps = &internal;
    if (!s) {
        s = buf;
        c16 = 0;
    }
    uint32_t cp = (uint32_t)(uint16_t)c16;
    uint32_t high = teavm_uchar_pending(ps);
    size_t n = 0;
    if (high != 0) {
        teavm_uchar_setPending(ps, 0);
        if (cp >= 0xDC00 && cp <= 0xDFFF) {
            cp = 0x10000 + ((high - 0xD800) << 10) + (cp - 0xDC00);
            s[0] = (char)(0xF0 | (cp >> 18));
            s[1] = (char)(0x80 | ((cp >> 12) & 0x3F));
            s[2] = (char)(0x80 | ((cp >> 6) & 0x3F));
            s[3] = (char)(0x80 | (cp & 0x3F));
            return 4;
        }
        n = teavm_uchar_putBmp(s, 0xFFFD);
        s += n;
    }
    if (cp >= 0xD800 && cp <= 0xDBFF) {
        teavm_uchar_setPending(ps, cp);
        return n;
    }
    if (cp >= 0xDC00 && cp <= 0xDFFF) {
        cp = 0xFFFD;
    }
    return n + teavm_uchar_putBmp(s, cp);
}

/*
 * Decode one UTF-8 sequence into a UTF-16 code unit.
 * Returns the number of input bytes consumed, (size_t)-2 if more bytes are needed, or (size_t)-1 on a decoding
 * error. A code point outside the BMP gives its high surrogate first; the next call gives the low surrogate and
 * returns (size_t)-3, consuming no input.
 */
static inline size_t mbrtoc16(char16_t * pc16, const char * s, size_t n, mbstate_t * ps) {
    static mbstate_t internal;
    if (!ps) ps = &internal;
    uint32_t low = teavm_uchar_pending(ps);
    if (low != 0) {
        teavm_uchar_setPending(ps, 0);
        if (pc16) *pc16 = (char16_t)low;
        return (size_t)-3;
    }
    if (!s || n == 0) return (size_t)-2;
    unsigned char c0 = (unsigned char)s[0];
    uint32_t cp;
    size_t len;
    if (c0 < 0x80) {
        cp = c0; len = 1;
    } else if ((c0 & 0xE0) == 0xC0) {
        if (n < 2) return (size_t)-2;
        cp = ((c0 & 0x1F) << 6) | ((unsigned char)s[1] & 0x3F);
        len = 2;
    } else if ((c0 & 0xF0) == 0xE0) {
        if (n < 3) return (size_t)-2;
        cp = ((c0 & 0x0F) << 12)
           | (((unsigned char)s[1] & 0x3F) << 6)
           | ((unsigned char)s[2] & 0x3F);
        len = 3;
    } else if ((c0 & 0xF8) == 0xF0) {
        if (n < 4) return (size_t)-2;
        cp = ((c0 & 0x07) << 18)
           | (((unsigned char)s[1] & 0x3F) << 12)
           | (((unsigned char)s[2] & 0x3F) << 6)
           | ((unsigned char)s[3] & 0x3F);
        len = 4;
    } else {
        return (size_t)-1;
    }
    if (cp > 0x10FFFF) {
        cp = 0xFFFD;
    }
    if (cp > 0xFFFF) {
        cp -= 0x10000;
        if (pc16) *pc16 = (char16_t)(0xD800 + (cp >> 10));
        teavm_uchar_setPending(ps, 0xDC00 + (cp & 0x3FF));
        return len;
    }
    if (pc16) *pc16 = (char16_t)cp;
    return len;
}

#else

#include <uchar.h>

#endif
