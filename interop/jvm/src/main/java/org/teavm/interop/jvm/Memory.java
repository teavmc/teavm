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
import java.util.concurrent.ConcurrentSkipListMap;

/**
 * The blocks C handed out (decision D3): every read and write must fall inside one, so an access past the end, before
 * the start or after {@code free} stops the program with a Java stack trace where C would carry on silently.
 * {@code -Dteavmc.jvm.strict=false} lets accesses outside every block through (pointers made by C itself).
 */
final class Memory {
    static final MemorySegment ALL = MemorySegment.NULL.reinterpret(Long.MAX_VALUE);
    static final ConcurrentSkipListMap<Long, Long> BLOCKS = new ConcurrentSkipListMap<>();
    static final boolean STRICT = !"false".equals(System.getProperty("teavmc.jvm.strict"));

    private Memory() {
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

    static long check(long address, long width, String what) {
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
