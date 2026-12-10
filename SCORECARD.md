# Scorecard

Where each capability stands against the alternatives, with the numbers behind it. Updated by every piece of work; the newest entry wins. Verdicts: **winning**, **comparable**, **losing**, **mixed**, **not measured**.

## Direction (2026-12-10)

Threads are proven possible on TeaVM's C backend. The ownership model (thread-owned heaps, no-GC threads, compile-time checks) is decided and not yet built. Nothing is measured yet against C, Rust or the JVM on real work; the first verdicts come from a no-GC compute kernel (colour conversion for a video player), measured against the same kernel in C, Rust, JVM Java with the Vector API, and plain TeaVM.

## Baselines known today

- **Executable size.** TeaVM C, hello world: 110 KB with its collector (size-tuned clang flags). A native launcher built with TeaVM: 648 KB. GraalVM native image (Oracle GraalVM 25.4, measured on the same machine): a small CLI 14.73 MiB, a JavaFX app 47.48 MiB.
- **Build time.** TeaVM C: seconds for a small program. GraalVM native image: 2 to 6 minutes, up to 13 GiB reserved by the builder.
- **The C reference for the first kernel.** A C video engine on FFMS2: decode plus YUV to BGRA with crop of a 608x1080 frame at 327 fps on 8 threads.

## Capabilities

### Real OS threads, one shared heap (`experiment/shared-heap-threads`), 2026-12-09
- Built: per-thread allocation buffers, stop-the-world collection over every thread's shadow stack, `Thread` on OS threads, monitors and `wait`/`notify`, atomics, `volatile`, safepoint polls in loops.
- Tests: 14 stress tests (allocation, collection under load, old-generation stores, 1,000-thread lifecycles, monitors, queues, atomics, class initialisation, interning, sleep and interrupt); Windows x64: 2,049 of 2,050 runs passed at 8 and 16 threads (one crash left unexplained); Linux x86_64: all 10 of 10 at 8 threads.
- Cost: +29% on a single-threaded allocation-heavy loop (min of 5 runs); +12 KB of executable; contended monitors slow on Linux (one global lock).
- With the switch off: a real program's executable came out byte-identical to upstream's.
- Verdict: **mixed**. It works, but the ownership model replaces it; kept as a record.

### Defined integer overflow
- TeaVM's C code writes Java `int` arithmetic as signed C arithmetic, which is undefined behaviour; clang `-O2` miscompiled a linear-congruential loop into wrong results (no threads involved). `-fwrapv` fixes it; a generator fix is the proper cure. Offered upstream separately.
- Verdict against C: **losing until fixed** (C programmers know the rule; generated code must not break it).
