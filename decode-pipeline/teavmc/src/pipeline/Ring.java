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
package pipeline;

import org.teavm.interop.Address;
import org.teavm.interop.Import;
import org.teavm.interop.c.Atomics;
import org.teavm.interop.c.Include;

/**
 * A ring of fixed-size slots in native memory between one producer thread and one consumer thread, without a lock.
 * The producer fills the slot {@link #claim} names and {@link #publish}es it; the consumer reads the slot
 * {@link #peek} names and {@link #release}s it. Counts only grow: {@code head} is what the producer has published,
 * {@code tail} what the consumer has released, each written by its own thread only (a release store) and read by the
 * other with an acquire load, so a slot's contents are complete before the other side sees it. Each slot starts with
 * its sequence number (a long); its data follows at {@link #DATA}.
 */
public final class Ring {
    private Ring() {
    }

    // head (0) and tail (64) on separate cache lines; slot count (128), slot stride (132); slots from 192
    static final int HEAD = 0;
    static final int TAIL = 64;
    static final int COUNT = 128;
    static final int STRIDE = 132;
    static final int SLOTS = 192;
    static final int DATA = 64;

    @Import(name = "malloc")
    @Include("stdlib.h")
    static native Address malloc(long size);

    @Import(name = "free")
    @Include("stdlib.h")
    static native void free(Address memory);

    /** A ring of {@code count} slots of {@code dataBytes} each, or address 0 when memory runs out. */
    public static Address create(int count, int dataBytes) {
        int stride = (DATA + dataBytes + 63) & ~63;
        Address ring = malloc(SLOTS + (long) count * stride);
        if (ring.toLong() == 0) {
            return ring;
        }
        ring.add(HEAD).putLong(0);
        ring.add(TAIL).putLong(0);
        ring.add(COUNT).putInt(count);
        ring.add(STRIDE).putInt(stride);
        return ring;
    }

    public static void destroy(Address ring) {
        free(ring);
    }

    /** Producer: the data of the next free slot, or address 0 when all slots are full. */
    public static Address claim(Address ring) {
        long head = ring.add(HEAD).getLong();
        if (head - Atomics.getLongAcquire(ring.add(TAIL)) >= ring.add(COUNT).getInt()) {
            return Address.fromLong(0);
        }
        Address slot = slot(ring, head);
        slot.putLong(head);
        return slot.add(DATA);
    }

    /** Producer: makes the claimed slot visible to the consumer. */
    public static void publish(Address ring) {
        Atomics.setLongRelease(ring.add(HEAD), ring.add(HEAD).getLong() + 1);
    }

    /** Consumer: the data of the oldest published slot, or address 0 when none is waiting. */
    public static Address peek(Address ring) {
        long tail = ring.add(TAIL).getLong();
        if (Atomics.getLongAcquire(ring.add(HEAD)) == tail) {
            return Address.fromLong(0);
        }
        return slot(ring, tail).add(DATA);
    }

    /** Consumer: the sequence number of the slot {@link #peek} returned. */
    public static long sequence(Address data) {
        return data.add(-DATA).getLong();
    }

    /** Consumer: gives the oldest slot back to the producer. */
    public static void release(Address ring) {
        Atomics.setLongRelease(ring.add(TAIL), ring.add(TAIL).getLong() + 1);
    }

    /** Either side: how many slots are published and not yet released. */
    public static int filled(Address ring) {
        return (int) (Atomics.getLongAcquire(ring.add(HEAD)) - Atomics.getLongAcquire(ring.add(TAIL)));
    }

    static Address slot(Address ring, long sequence) {
        return ring.add(SLOTS + (sequence % ring.add(COUNT).getInt()) * ring.add(STRIDE).getInt());
    }
}
