# Scorecard

Where each capability stands against the alternatives, with the numbers behind it. Updated by every piece of work; the newest entry wins. Verdicts: **winning**, **comparable**, **losing**, **mixed**, **not measured**.

## Direction (2026-12-11)

The collector stays TeaVM's own, hardened: three memory bugs fixed on this branch, one of which (direct buffers) upstream also fixed on 2026-12-04, after the 0.17.1 release this branch is built on. Strict no-GC and epsilon modes work, and threads without a heap run beside a main thread that has one, checked at compile time. The first real kernel, a video player's colour conversion, runs as fast as the same kernel in C and Rust. It beats plain JVM Java, because the C compiler vectorizes a loop that the JVM's compiler does not. The library is 6 to 8 times the size of the C one and smaller than the Rust one.

Next, in order: follow upstream master, which has C-backend fixes made since 0.17.1; make integer arithmetic defined in the generated C without `-fwrapv`; have the JVM call the kernel library through FFM, as a player calls its engine; run teavmc code on the plain JVM for debugging; then a decode thread feeding a ring buffer, with atomics and locks over native memory.

(2026-12-10: threads proven possible; the ownership model decided; nothing yet measured against C, Rust or the JVM on real work.)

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
- Strict size, same program, Windows x64, clang `-O2`, sections collected, stripped: normal 95,232 bytes, epsilon 79,360 (-17%), none 42,496 (-55%); all three print the same result. In none the allocator, collector entry points, exception machinery, fibers and event queue are not linked; an allocation or throw left in linked library code (proved unreachable from main) compiles to an abort. (Re-measured on 2026-12-11 with llvm-mingw clang 23.1.1, every figure is 512 bytes larger, one PE file-alignment step: none 43,008.)
- `System.out` and `System.err` in strict mode (2026-12-11): `print` and `println` of a `String`, `char`, `int`, `long` or `boolean`, and `println()`, compile to direct writes through the same C function normal mode ends in, with no heap and no `malloc`; anything else on the streams (`printf`, `double`, concatenation) is still refused. A test of every case, including surrogates and an emoji across the encoder's 512-character chunk, prints the same bytes in normal and strict mode on Windows and Linux.
- Hello world, unchanged `System.out.println("Hello, world")`, stripped, sections collected: Linux x86_64 gcc 15.2 `-O2`, normal 195,872 bytes, **strict 26,128 (-87%)**, plain C with `puts` 14,456; Windows x64 clang 23.1.1, normal 158,720, epsilon 140,288, strict 43,520 (-73%), plain C 10,752. A program that allocates nothing, Linux gcc: normal 103,472, strict 26,000 (-75%). On GitHub's Linux runner (clang 21.1.8, run 48699035297): hello world normal 195,824, strict 22,032 (-89%); allocates nothing 101,632 to 21,960 (-78%).
- Size, stripped, Linux x86_64, clang `-O2`, normal to epsilon: a program that allocates nothing 101,632 to 85,024 bytes (-16%); hello world 195,824 to 179,184 (-8.5%); an allocation loop 217,696 to 196,960 (-9.5%). The collector is a fixed cost of about 15 KB of code.
- Speed, allocation loop at 20 rounds: 48 ms normal, 28 ms epsilon. Epsilon holds memory until exit: past the maximum heap it stops with a message.
- Not measured: Rust or Zig on the same programs; C only for hello world (above).
- Verdict against TeaVM's normal mode: **mixed** (smaller and faster, only for programs whose allocations fit in memory). Against C on size: **losing but close** for strict mode (hello world 1.8 times plain C's size on Linux, where normal mode is 13.5 times).

### Threads without a heap beside a main thread with one (Level 2, `experiment/no-gc`), 2026-12-11
- Built, first slice: `NoGcThreads.start(Function.get(NoGcThreads.Entry.class, Owner.class, "method"), address)` starts an operating-system thread (`CreateThread`, `pthread_create`) on a static method taking one `Address`; `join` waits for it. No annotation on any method: the compiler finds the threads' methods from these `Function.get` calls and checks everything they reach. The build fails, naming the call chain, on allocation, throw or catch, `synchronized`, any heap reference (including string and class literals, since the collector writes mark bits into a literal's header), a static field written, a static field read unless it is a `final` primitive, and a class with a static initializer other than the entry class. That code is compiled without shadow-stack frames, call-site ids or exception checks, so the main thread's collector never sees it, and the main thread calls the same compiled code. Data crosses through native memory.
- Test: four threads hash 100 passes over slices of a native array while main allocates until all four are done (about 30 to 45 MB, 12 collections in a counted run, about half of them while the threads ran); results must equal main's own computation with the same helper. Windows x64: 30 of 30 runs right, 5 of 5 with the heap verified after every collection. Linux x86_64 (gcc 15.2, glibc 2.43): 30 of 30, 3 of 3 verified. GitHub's Linux runner: 10 of 10. A program breaking each rule once is refused with one message per rule.
- Not built yet: atomics and locks over native memory, strings in thread code, several GC threads (Level 3).
- Verdict against Rust's threads: **not measured**; the guarantee is of the same kind (compile-time, no data race on the GC heap, shared state only through explicitly shared memory), with fewer tools yet.

### The first real kernel: a video player's colour conversion (`kernel-yuv/`), 2026-12-11
- What: BT.709 limited-range YUV 4:2:0 to BGRA, fixed point, a 608-column crop of 1920x1080 frames. The same function in C, Rust, teavmc strict no-GC (a library of exported C functions, called from any thread), plain TeaVM (the same Java source with its collector), and on the JVM (scalar, and the incubator Vector API). One C harness loads each library, checks every output byte against its own reference, then times 1 and 8 threads; the JVM prints the same checksum. 228 runs on Windows x64 (clang 23.1.1, Rust 1.100, JDK 25): every one identical.
- Same loop, as first written (one pixel a step), one thread, realistic frames (ffmpeg testsrc2 with noise), frames a second: `-O2` C 123.7, Rust 124.0, teavmc 121.1, JVM 93.3; `-O3 -march=native` C 162.9, Rust 151.3, teavmc 159.4. Before a generator fix the same day (clamps printed as `if` statements, which clang compiled to branches) teavmc was 20 to 27% behind C at `-O3`.
- Over pixel pairs (every index linear in the loop counter), which clang vectorizes: C 1,105.9, Rust 1,112.8, teavmc 1,056.8, plain TeaVM 1,126.5; the JVM's compiler does not vectorize the same Java (109.5), only the Vector API gets there (873.7). At 8 threads every vectorized version stops near 1,500 to 1,670 frames a second (memory bandwidth).
- Size of the library, stripped: C 11,776 bytes, teavmc strict 92,672, plain TeaVM 179,712, Rust 287,232; the JVM needs a JVM. Build: C 0.5 s, Rust 1.3 s, teavmc 5.5 s. Lines (both loop forms): C 50, Rust 51, teavmc 55.
- Verdict: speed against C and Rust **comparable** (within the noise of a busy desktop, both loop forms); against the JVM **winning** for plain Java (the C compiler vectorizes what the JVM's does not), **comparable** with the Vector API; size **losing** to C (8x), **winning** against Rust and the JVM; build time **losing**. Linux (GitHub runner, 4 processors, clang 21.1.8, run 48746025993), one thread, realistic frames, -O3 -march=native: as written C 265.0, Rust 259.6, teavmc 260.1; pairs C 2,168.5, Rust 2,230.1, teavmc 2,175.2; JVM pairs 179.7, Vector API 1,654.2; libraries stripped C 14,192, teavmc strict 87,792, plain TeaVM 212,792, Rust 314,136 bytes; all 76 configurations identical.

### TeaVM's console output: two upstream bugs, fixed on `experiment/no-gc`, 2026-12-11
- `PrintStream` had no `print(boolean)`, `print(float)` or `println(char[])`: a program calling one fails to compile on every backend.
- The UTF-8 encoder lost text around surrogates: a lone low surrogate swallowed the character after it, and a surrogate pair split by the encoder's 512-character chunk became `?` and lost the next character, so long text with emoji could come out corrupted through any `PrintStream` or `Writer`. Four new tests in `UTF8Test` (the JDK passes them; upstream TeaVM fails all four, compiled to C).
- Also seen: the C backend sends `System.err` to standard output.

### TeaVM's collector: three memory bugs in upstream 0.17.1, fixed on `experiment/no-gc`, 2026-12-10 and 11
- **Heap growth after compaction:** `lastChunk` was left below objects that compaction had moved, so the next heap growth placed free space over live objects and `sweep` looped on a zero-sized chunk. Seen as a stall: 100,000 linked nodes built and dropped per round, 200 rounds never finished in 60 s (Linux and Windows, also at `-O0`). Fixed: 200 rounds in about 0.4 to 0.6 s with the correct checksum.
- **Heap shrink:** the shrink removed the last free-list entry even when it was not the chunk at the end of the heap. Found in under a second by a heap verifier that now runs after every collection in debug builds (`-DTEAVM_GC_VERIFY=1`).
- **Direct buffers:** the native memory of a dead `ByteBuffer.allocateDirect` was never freed (a null check written the wrong way round): 2,000 buffers of 1 MiB peaked at 2,006 MB, 70 MB after the fix. Fixing only that check made minor collections free buffers still in use; a stress test and AddressSanitizer caught it, and the second half of the fix closes it.
- Plain upstream 0.17.1, run alongside every time as the control, still shows all three. Upstream master fixed the direct-buffer bug on 2026-12-04 (`6e853f333`, the same two changes), after the 0.17.1 release; the heap-growth and heap-shrink bugs are still in master as of 2026-12-09 (`d65d6714f`). Recorded for upstream, not yet offered.
- Pause by phase, measured with TeaVM's own statistics: compaction is about two thirds of collection time; the longest pause on these tests is 6 to 7 ms.
- Verdict against C and Rust: **losing** for upstream TeaVM (memory corruption in the collector); on this branch **not measured** against them, and the collector has few users, so hardening goes on.

### Defined integer overflow
- TeaVM's C code writes Java `int` arithmetic as signed C arithmetic, which is undefined behaviour; clang `-O2` miscompiled a linear-congruential loop into wrong results (no threads involved). `-fwrapv` fixes it; a generator fix is the proper cure. Offered upstream separately.
- Verdict against C: **losing until fixed** (C programmers know the rule; generated code must not break it).

### Following upstream TeaVM (the health number), 2026-12-11
- `experiment/no-gc` now follows upstream master: merged `d65d6714f` (2026-12-09), 88 commits past the 0.17.1 release it was built on, including the collector fixes made upstream since. Files this fork never changed take master's version, so the 0.17.1 release branch's backports and release-only reverts are not carried.
- This fork's whole difference from upstream master in the compiler, runtime, class library, interop, tools and tests: 28 files, 1,824 lines added and 119 removed. The rest of the difference is this fork's own folders (`kernel-yuv/`, `nogc-*/`, workflows) and documents.
- After the merge, TeaVM's own test suite on the C backend: 17,759 tests, 0 failures (GitHub's Linux runner); every teavmc workflow passed (sizes, collector stall and buffers, the kernel audit, 228 runs identical).
