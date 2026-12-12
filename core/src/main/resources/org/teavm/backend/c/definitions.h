#pragma once
#include "config.h"

#define TEAVM_WINDOWS 0
#define TEAVM_WINDOWS_UWP 0
#define TEAVM_UNIX 0
#define TEAVM_APPLE 0

/* clang and gcc for mingw define __GNUC__ too, so the target, not the compiler family, decides Windows. */
#if defined(_MSC_VER) || defined(__MINGW32__)
    #define alignas(n) __declspec(align(n))
    #define restrict __restrict
    #pragma comment (lib,"uuid.lib")
    #pragma warning(disable:4116)
    #pragma warning(disable:4102)

    #ifdef WINAPI_FAMILY
        #if WINAPI_FAMILY == WINAPI_FAMILY_APP || WINAPI_FAMILY == 2 || WINAPI_FAMILY == 3 || WINAPI_FAMILY == 5
            #undef TEAVM_WINDOWS_UWP
            #define TEAVM_WINDOWS_UWP 1
        #endif
    #endif

    #undef TEAVM_WINDOWS
    #define TEAVM_WINDOWS 1

    #if defined(__MINGW32__) && !defined(_MSC_VER)
        /* mingw has no MSVC __assume intrinsic; map it onto the compiler's own */
        #ifdef __clang__
            #define __assume(x) __builtin_assume(x)
        #else
            #define __assume(x) do { if (!(x)) __builtin_unreachable(); } while (0)
        #endif
    #endif
#elif defined(__GNUC__) || defined(__APPLE__)
    #undef TEAVM_UNIX
    #define TEAVM_UNIX 1
    #include <stdalign.h>
#endif

#ifdef __APPLE__
    #undef TEAVM_APPLE
    #define TEAVM_APPLE 1
#endif

/* teavmc: WebAssembly with WASI preview 1 (clang or zig cc, target wasm32-wasip1 / wasm32-wasi). It stays a
   TEAVM_UNIX platform, as Emscripten does; TEAVM_WASI marks where wasi-libc lacks a POSIX call (signals, timers,
   mmap, users). */
#define TEAVM_WASI 0
#ifdef __wasi__
    #undef TEAVM_WASI
    #define TEAVM_WASI 1
#endif

/* teavmc: marks @Export functions and a library's entry function; build a library with -fvisibility=hidden (not
   needed on Windows) and the linker keeps only these and what they reach. */
#if TEAVM_WINDOWS
    #define TEAVM_EXPORT __declspec(dllexport)
#elif defined(__GNUC__)
    #define TEAVM_EXPORT __attribute__((visibility("default")))
#else
    #define TEAVM_EXPORT
#endif

#ifdef __PSP__
    #undef TEAVM_UNIX
    #define TEAVM_UNIX 0
    #undef TEAVM_PSP
    #define TEAVM_PSP 1
#endif

#ifndef TEAVM_USE_SETJMP
    #define TEAVM_USE_SETJMP 1
#endif

#ifndef TEAVM_MEMORY_TRACE
    #define TEAVM_MEMORY_TRACE 0
#endif

#if TEAVM_MEMORY_TRACE
    #ifndef TEAVM_HEAP_DUMP
        #define TEAVM_HEAP_DUMP 1
    #endif
#endif

#ifndef TEAVM_HEAP_DUMP
    #define TEAVM_HEAP_DUMP 0
#endif

#ifndef TEAVM_INCREMENTAL
    #define TEAVM_INCREMENTAL 0
#endif

#ifndef TEAVM_WINDOWS_LOG
    #define TEAVM_WINDOWS_LOG 0
#endif

#ifndef TEAVM_CUSTOM_LOG
    #define TEAVM_CUSTOM_LOG 0
#endif

#ifndef TEAVM_GC_LOG
    #define TEAVM_GC_LOG 0
#endif

#ifndef TEAVM_GC_STATS
    #define TEAVM_GC_STATS 0
#endif

// teavmc: strict no-GC mode (--gc none), set in config.h by the compiler
#ifndef TEAVM_GC_NONE
    #define TEAVM_GC_NONE 0
#endif

#ifndef TEAVM_OBFUSCATED
    #define TEAVM_OBFUSCATED 0
#endif