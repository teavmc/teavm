# teavmc: an unofficial, experimental fork of TeaVM

This is not TeaVM and not affiliated with it. [TeaVM](https://github.com/konsoletyper/teavm) is Alexey Andreev's ahead-of-time compiler for Java bytecode; all credit for it is his and its contributors'. This fork is licensed like TeaVM (Apache-2.0) and follows its releases.

## What this fork tries

To find out how far Java can go in the C world without changing the language: Java compiled by TeaVM's C backend, with the powers people usually leave Java for, C or Rust, to get:

- real OS threads, where each thread owns its memory: a Java object never leaves the thread that made it; only primitives and native memory pass between threads, under ownership rules checked at compile time (the Dart isolate model, with Rust's idea of what may be sent);
- threads with a garbage collector and threads with none: code that runs on a no-GC thread may not allocate, which the compiler checks over the whole program; a program that allocates nowhere links no collector at all;
- Rust-style compile-time rules for native memory (scopes, moves, lock guards) and C-level control where it matters (structs, SIMD, bounds checks dropped where they are provably unneeded).

None of this is a promise. Each piece is built for a real program, measured, and kept only if it holds up (see [SCORECARD.md](SCORECARD.md)).

## Rules of the fork

- **Audit everything.** Every feature is compared, with numbers, against doing the same thing in C, in Rust, on the JVM (FFM, Vector API) and with GraalVM native image, and against plain TeaVM. If an alternative wins and the gap cannot close, the feature is dropped.
- **Stay mergeable.** Changes are additive (new files, build switches, new methods) so that each upstream release can be followed cheaply. With every switch off, the generated code is the same as upstream's.
- **Give back what belongs upstream.** Fixes that any TeaVM user needs are offered to TeaVM separately and slowly; experiments are not.

## Branches

- `master`: upstream TeaVM, untouched.
- `0.17.1-teavmc`: TeaVM 0.17.1 plus the C-backend fixes this fork depends on (each one an upstream candidate): building with mingw compilers, `Address.add()` typed as `void *`, UTF-16 counting of C strings, surrogate pairs in the `uchar.h` fallback, and a configurable Maven groupId for publishing.
- `experiment/shared-heap-threads`: the first experiment, real threads on one shared heap with a stop-the-world collector over every thread's shadow stack. It works (stress tests in `threads-tests/`) but contradicts the ownership model above, so it is kept as a record and a source of parts, not developed further.
