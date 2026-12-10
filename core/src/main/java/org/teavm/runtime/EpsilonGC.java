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
package org.teavm.runtime;

import org.teavm.interop.Address;
import org.teavm.interop.Import;
import org.teavm.interop.Structure;
import org.teavm.interop.Unmanaged;

/**
 * teavmc's Epsilon mode (C backend, {@code --gc epsilon}): allocate, never collect. {@link GC#alloc} is already a
 * bump pointer inside its current chunk; only running past the chunk's limit led to a collection. In this mode
 * {@code EpsilonGCTransformer} makes {@code GC.getNextChunk} call {@link #getNextChunk} instead, which grows the
 * heap up to the maximum heap size and otherwise stops the program, and turns the collection entry points into
 * no-ops, so the collector's code is never reached and is not linked.
 */
@Unmanaged
public final class EpsilonGC {
    private EpsilonGC() {
    }

    static void getNextChunk(int size) {
        long heapStart = GC.heapAddress().toLong();
        long needed = GC.currentChunk.toAddress().toLong() - heapStart + size + Structure.sizeOf(FreeChunk.class);
        long available = GC.availableBytes();
        if (needed > available) {
            long max = GC.maxAvailableBytes();
            if (needed > max) {
                outOfMemory();
            }
            long target = available * 2;
            if (target < needed) {
                target = needed;
            }
            if (target > max) {
                target = max;
            }
            GC.resizeHeap(target);
        }
        GC.currentChunkLimit = Address.fromLong(heapStart + GC.availableBytes());
    }

    @Import(name = "teavm_epsilonOutOfMemory")
    private static native void outOfMemory();
}
