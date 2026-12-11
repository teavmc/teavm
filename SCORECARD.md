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

### Without the collector: `--gc epsilon` and `--gc none` (`experiment/no-gc`), 2026-12-10 and 11
- Built: `--gc epsilon` allocates and never collects. `--gc none` is strict no-GC: the build fails, naming the call chain, when code reachable from `main` allocates, throws, catches or synchronizes; at run time there is no heap, no shadow-stack frames, no fibers, and a failed null, bounds, division or cast check stops the program with `fatal: <kind>` after flushing its output (Rust's `panic = abort`).
- Strict size, same program, Windows x64, clang 20 `-O2`, sections collected, stripped: normal 95,232 bytes, epsilon 79,360 (-17%), none 42,496 (-55%); all three print the same result. In none the allocator, collector entry points, exception machinery, fibers and event queue are not linked; an allocation or throw left in linked library code (proved unreachable from main) compiles to an abort. Linux not yet re-measured.
- Size, stripped, Linux x86_64, clang `-O2`, normal to epsilon: a program that allocates nothing 101,632 to 85,024 bytes (-16%); hello world 195,824 to 179,184 (-8.5%); an allocation loop 217,696 to 196,960 (-9.5%). The collector is a fixed cost of about 15 KB of code.
- Speed, allocation loop at 20 rounds: 48 ms normal, 28 ms epsilon. Epsilon holds memory until exit: past the maximum heap it stops with a message.
- Not measured: C, Rust or Zig on the same programs.
- Verdict against TeaVM's normal mode: **mixed** (smaller and faster, only for programs whose allocations fit in memory).

### TeaVM's collector: three memory bugs in upstream 0.17.1, fixed on `experiment/no-gc`, 2026-12-10 and 11
- **Heap growth after compaction:** `lastChunk` was left below objects that compaction had moved, so the next heap growth placed free space over live objects and `sweep` looped on a zero-sized chunk. Seen as a stall: 100,000 linked nodes built and dropped per round, 200 rounds never finished in 60 s (Linux and Windows, also at `-O0`). Fixed: 200 rounds in about 0.4 to 0.6 s with the correct checksum.
- **Heap shrink:** the shrink removed the last free-list entry even when it was not the chunk at the end of the heap. Found in under a second by a heap verifier that now runs after every collection in debug builds (`-DTEAVM_GC_VERIFY=1`).
- **Direct buffers:** the native memory of a dead `ByteBuffer.allocateDirect` was never freed (a null check written the wrong way round): 2,000 buffers of 1 MiB peaked at 2,006 MB, 70 MB after the fix. Fixing only that check made minor collections free buffers still in use; a stress test and AddressSanitizer caught it, and the second half of the fix closes it.
- Plain upstream 0.17.1, run alongside every time as the control, still shows all three. Recorded for upstream, not yet offered.
- Pause by phase, measured with TeaVM's own statistics: compaction is about two thirds of collection time; the longest pause on these tests is 6 to 7 ms.
- Verdict against C and Rust: **losing** for upstream TeaVM (memory corruption in the collector); on this branch **not measured** against them, and the collector has few users, so hardening goes on.

### Defined integer overflow
- TeaVM's C code writes Java `int` arithmetic as signed C arithmetic, which is undefined behaviour; clang `-O2` miscompiled a linear-congruential loop into wrong results (no threads involved). `-fwrapv` fixes it; a generator fix is the proper cure. Offered upstream separately.
- Verdict against C: **losing until fixed** (C programmers know the rule; generated code must not break it).
