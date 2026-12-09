# Real OS threads: stress tests

One Java program (`src/threadstest`), one test per argument, built with TeaVM's C target and `--threads`:

```
./fixjar.sh <teavm repo> <teavm repo>/tools/cli/build/libs/cli-*-all.jar /tmp/cli.jar   # repairs the plugin list of the CLI jar
./build.sh /tmp/cli.jar /tmp/t --threads                                                # -> /tmp/t/threadstest.exe
./run.sh /tmp/t/threadstest.exe <times> <timeout s> <threads> <rounds> alloc gc oldgen ...
```

Tests: `alloc` (strings, lists, maps at once), `gc` (checksummed long-lived lists while another thread calls System.gc), `oldgen` (young objects stored into old ones), `lifecycle` (many short threads), `uncaught`, `sync`, `queue` (wait/notifyAll), `atomic`, `clinit` (one static initializer for all), `intern`, `sleep` (asleep through collections, then interrupted), `spin` (a loop without calls lets a collection through), `shared` (ConcurrentHashMap, CopyOnWriteArrayList, StringBuffer, ThreadLocal, System.out), `single` (one thread, for timing). `MainOnly` builds without threads too, to compare the two runtimes on the same code.

`build.sh` compiles with `-fwrapv`: without it clang miscompiles Java's wrapping int arithmetic, with or without threads.
