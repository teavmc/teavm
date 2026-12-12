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
package org.teavm.junit;

import java.util.BitSet;
import java.util.List;
import java.util.TreeMap;
import java.util.function.Consumer;
import run.endive.runtime.HostFunction;
import run.endive.wasm.WasmModule;
import run.endive.wasm.types.FunctionType;
import run.endive.wasm.types.ValType;

/**
 * teavmc: the host side of the heap guard of the WebAssembly test run (the C runtime built with
 * {@code -DTEAVM_WASM_GUARD=1}). The collector's trace hooks report which heap bytes are free, and
 * {@link GuardedMemory} asks {@link #check} on every load and store. A read of free heap outside a collection is the
 * first use of an object the collector freed or moved (a lost root, a stale pointer), and fails right there. A write
 * to free heap makes those bytes readable again, since the allocator keeps the headers of free chunks there.
 */
final class WasmHeapGuard {
    static final String MODULE = "teavm_guard";
    // the collector writes a free chunk's header (class reference, size) just before it reports the chunk free
    private static final int FREE_CHUNK_HEADER = 8;
    private final BitSet freeWords = new BitSet();
    private final TreeMap<Long, long[]> freedThisCollection = new TreeMap<>();
    private long base;
    private long size;
    private boolean collecting;
    private int collections;

    static boolean isUsedBy(WasmModule module) {
        return module.importSection().stream().anyMatch(i -> MODULE.equals(i.module()));
    }

    List<HostFunction> functions() {
        var i32 = ValType.I32;
        return List.of(
                function("allocate", List.of(i32, i32), a -> setFree(address(a[0]), a[1], false)),
                function("free", List.of(i32, i32), a -> freed(address(a[0]), a[1], FREE_CHUNK_HEADER)),
                function("move", List.of(i32, i32, i32), a -> {
                    freed(address(a[0]), a[2], 0);
                    setFree(address(a[1]), a[2], false);
                }),
                function("gcStarted", List.of(), a -> {
                    collecting = true;
                    collections++;
                    freedThisCollection.clear();
                }),
                function("gcCompleted", List.of(), a -> collecting = false),
                function("heapResized", List.of(i32, i32), a -> resized(address(a[0]), a[1])));
    }

    void check(int address, int length, boolean write) {
        var offset = address(address) - base;
        if (size == 0 || length <= 0 || offset + length <= 0 || offset >= size) {
            return;
        }
        var first = (int) (Math.max(0, offset) >>> 2);
        var last = (int) (Math.min(size - 1, offset + length - 1) >>> 2);
        if (write) {
            freeWords.clear(first, last + 1);
        } else if (!collecting) {
            var hit = freeWords.nextSetBit(first);
            if (hit >= 0 && hit <= last) {
                throw new IllegalStateException(describe(base + hit * 4L, address(address), length));
            }
        }
    }

    private String describe(long word, long address, int length) {
        var text = String.format("heap guard: read of free heap at 0x%x (%d bytes at 0x%x, heap offset %d) after "
                + "collection #%d", word, length, address, word - base, collections);
        var freed = freedThisCollection.floorEntry(word);
        if (freed != null && word < freed.getKey() + freed.getValue()[0]) {
            return text + String.format("; collection #%d freed or moved the %d-byte block at 0x%x that holds it",
                    freed.getValue()[1], freed.getValue()[0], freed.getKey());
        }
        return text + "; it was free before the last collection";
    }

    private void freed(long address, long length, int keepReadable) {
        setFree(address + keepReadable, length - keepReadable, true);
        freedThisCollection.put(address, new long[] { length, collections });
    }

    private void resized(long heap, long newSize) {
        if (size == 0) {
            base = heap;
            setFree(base, newSize, true);
        } else if (newSize > size) {
            setFree(base + size, newSize - size, true);
        } else {
            setFree(base + newSize, size - newSize, true);
        }
        size = newSize;
    }

    private void setFree(long address, long length, boolean value) {
        var offset = address - base;
        if (length > 0 && offset >= 0) {
            freeWords.set((int) (offset >>> 2), (int) ((offset + length + 3) >>> 2), value);
        }
    }

    private static long address(long value) {
        return value & 0xFFFFFFFFL;
    }

    private static HostFunction function(String name, List<ValType> params, Consumer<long[]> body) {
        return new HostFunction(MODULE, name, FunctionType.of(params, List.of()), (instance, args) -> {
            body.accept(args);
            return null;
        });
    }
}
