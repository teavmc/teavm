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
package org.teavm.interop.jvm;

import java.lang.foreign.MemorySegment;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;

/**
 * The blocks C handed out (decision D3): every read and write must fall inside one, so an access past the end, before
 * the start or after {@code free} stops the program with a Java stack trace where C would carry on silently.
 * {@code -Dteavmc.jvm.strict=false} lets accesses outside every block through (pointers made by C itself).
 *
 * <p>A Java array ({@code Address.ofData}, D10) gets a made-up address in a range no process can map, its index in the
 * upper half and the offset in the lower; such an array stays reachable for the rest of the run.
 */
final class Memory {
    static final MemorySegment ALL = MemorySegment.NULL.reinterpret(Long.MAX_VALUE);
    static final ConcurrentSkipListMap<Long, Long> BLOCKS = new ConcurrentSkipListMap<>();
    static final boolean STRICT = !"false".equals(System.getProperty("teavmc.jvm.strict"));
    private static final long HEAP = 1L << 62;
    private static final Map<Long, MemorySegment> ARRAYS = new ConcurrentHashMap<>();
    private static final Map<Object, Long> ADDRESSES = new WeakHashMap<>();

    private Memory() {
    }

    static boolean isHeap(long address) {
        return address >= HEAP;
    }

    static synchronized long ofArray(Object array) {
        return ADDRESSES.computeIfAbsent(array, a -> {
            var base = HEAP + ((long) ARRAYS.size() << 32);
            ARRAYS.put(base, heapSegment(a));
            return base;
        });
    }

    static MemorySegment heapSegment(Object array) {
        return switch (array) {
            case byte[] a -> MemorySegment.ofArray(a);
            case char[] a -> MemorySegment.ofArray(a);
            case short[] a -> MemorySegment.ofArray(a);
            case int[] a -> MemorySegment.ofArray(a);
            case long[] a -> MemorySegment.ofArray(a);
            case float[] a -> MemorySegment.ofArray(a);
            case double[] a -> MemorySegment.ofArray(a);
            default -> throw new IllegalArgumentException("teavmc-jvm: no native view of " + array.getClass());
        };
    }

    /** The segment an address is in; {@link #offset} is where in it. */
    static MemorySegment segment(long address) {
        return isHeap(address) ? ARRAYS.get(address & -(1L << 32)) : ALL;
    }

    static long offset(long address) {
        return isHeap(address) ? address & 0xffffffffL : address;
    }

    static void register(long base, long size) {
        if (base != 0) {
            BLOCKS.put(base, Math.max(size, 0));
        }
    }

    static void unregister(long base) {
        if (base != 0 && BLOCKS.remove(base) == null && STRICT) {
            throw new IllegalStateException(String.format("free of 0x%x, which is not a live block", base));
        }
    }

    /** Checks an access and returns its offset in {@link #segment}. */
    static long check(long address, long width, String what) {
        if (isHeap(address)) {
            var offset = offset(address);
            var size = segment(address).byteSize();
            if (offset + width > size) {
                throw new IndexOutOfBoundsException(String.format("%s of %d bytes at offset %d of a Java array of "
                        + "%d bytes, so %d past its end", what, width, offset, size, offset + width - size));
            }
            return offset;
        }
        var block = BLOCKS.floorEntry(address);
        if (block != null && address - block.getKey() + width <= block.getValue()) {
            return address;
        }
        if (!STRICT) {
            return address;
        }
        if (block == null) {
            throw new IndexOutOfBoundsException(String.format("%s of %d bytes at 0x%x: no block starts at or below it",
                    what, width, address));
        }
        throw new IndexOutOfBoundsException(String.format("%s of %d bytes at 0x%x: %d bytes into the block at 0x%x of "
                + "%d bytes, so %d past its end", what, width, address, address - block.getKey(), block.getKey(),
                block.getValue(), address - block.getKey() + width - block.getValue()));
    }
}
