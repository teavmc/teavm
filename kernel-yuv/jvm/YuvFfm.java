/*
 *  Copyright 2026 teavmc contributors.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

import module java.base;
import static java.lang.foreign.ValueLayout.*;

/**
 * The JVM calls a kernel library (C, Rust, teavmc, plain TeaVM) through FFM, as a player calls its engine.
 * "native": the frames live in native memory, copied there once, as a player keeps them; "heap": the Java arrays
 * themselves are passed, through a critical downcall that may read the Java heap.
 */
final class YuvFfm implements YuvJvm.Kernel {
    static final FunctionDescriptor KERNEL = FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT,
            JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS);
    final MethodHandle handle;
    final MemorySegment[] y = new MemorySegment[YuvJvm.FRAMES];
    final MemorySegment[] u = new MemorySegment[YuvJvm.FRAMES];
    final MemorySegment[] v = new MemorySegment[YuvJvm.FRAMES];
    final MemorySegment[] out = new MemorySegment[YuvJvm.FRAMES];
    final boolean heap;

    YuvFfm(String mode, String library, String symbol, String init) {
        heap = mode.equals("ffm-heap");
        var lookup = open(library, init);
        var options = heap ? new Linker.Option[] { Linker.Option.critical(true) } : new Linker.Option[0];
        handle = Linker.nativeLinker().downcallHandle(lookup.findOrThrow(symbol), KERNEL, options);
        var arena = Arena.ofShared();
        for (var f = 0; f < YuvJvm.FRAMES; ++f) {
            y[f] = heap ? MemorySegment.ofArray(YuvJvm.Y[f]) : copy(arena, YuvJvm.Y[f]);
            u[f] = heap ? MemorySegment.ofArray(YuvJvm.U[f]) : copy(arena, YuvJvm.U[f]);
            v[f] = heap ? MemorySegment.ofArray(YuvJvm.V[f]) : copy(arena, YuvJvm.V[f]);
            out[f] = heap ? MemorySegment.ofArray(YuvJvm.OUT[f]) : arena.allocate(4L * YuvJvm.OUT[f].length, 64);
        }
    }

    static MemorySegment copy(Arena arena, byte[] bytes) {
        var segment = arena.allocate(bytes.length, 64);
        MemorySegment.copy(bytes, 0, segment, JAVA_BYTE, 0, bytes.length);
        return segment;
    }

    // a teavmc or TeaVM library runs its main once before any kernel call (yuvbench does the same)
    static SymbolLookup open(String library, String init) {
        var lookup = SymbolLookup.libraryLookup(Path.of(library), Arena.global());
        if (!init.equals("-")) {
            var main = Linker.nativeLinker().downcallHandle(lookup.findOrThrow(init),
                    FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS));
            var argv = Arena.global().allocate(ADDRESS, 2);
            argv.setAtIndex(ADDRESS, 0, Arena.global().allocateFrom(library));
            try {
                var ignored = (int) main.invokeExact(1, argv);
            } catch (Throwable e) {
                throw new IllegalStateException(init + " failed", e);
            }
        }
        return lookup;
    }

    @Override
    public void convert(int f, int row0, int row1) {
        try {
            handle.invokeExact(y[f], u[f], v[f], YuvJvm.WIDTH, YuvJvm.WIDTH / 2, YuvJvm.CROP_X, YuvJvm.CROP_W,
                    row0, row1, out[f]);
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void collect() {
        if (!heap) {
            for (var f = 0; f < YuvJvm.FRAMES; ++f) {
                MemorySegment.copy(out[f], JAVA_INT, 0, YuvJvm.OUT[f], 0, YuvJvm.OUT[f].length);
            }
        }
    }

    // what one call costs: an empty exported function, called as the kernel is, and as a critical call
    static void callCost(String library, String symbol) {
        var target = open(library, "-").findOrThrow(symbol);
        var linker = Linker.nativeLinker();
        var plain = linker.downcallHandle(target, FunctionDescriptor.ofVoid());
        var critical = linker.downcallHandle(target, FunctionDescriptor.ofVoid(), Linker.Option.critical(false));
        for (var round = 0; round < 2; ++round) {
            report("plain", plain, round == 1);
            report("critical", critical, round == 1);
        }
    }

    static void report(String kind, MethodHandle handle, boolean print) {
        var calls = 20_000_000;
        var start = System.nanoTime();
        try {
            for (var i = 0; i < calls; ++i) {
                handle.invokeExact();
            }
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
        var ns = (double) (System.nanoTime() - start) / calls;
        if (print) {
            System.out.printf("callcost call=%s ns_per_call=%.2f calls=%d%n", kind, ns, calls);
        }
    }
}
