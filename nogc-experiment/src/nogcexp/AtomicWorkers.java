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
package nogcexp;

import org.teavm.interop.Address;
import org.teavm.interop.Function;
import org.teavm.interop.Import;
import org.teavm.interop.c.Atomics;
import org.teavm.interop.c.Include;
import org.teavm.interop.c.NoGcThreads;

/**
 * Atomics over native memory. First four threads without a heap add to shared counters at the same time (get-and-add,
 * and a compare-and-set loop); a lost update shows as a short total. Then a producer thread hands values to a consumer
 * thread through a one-slot mailbox: the value is a plain write, published by a release store of its sequence number
 * and taken after an acquire load of it; a value read before it was written shows as a mismatch.
 */
public final class AtomicWorkers {
    private AtomicWorkers() {
    }

    static final int THREADS = 4;
    static final int ADDS = 1_000_000;
    static final int HANDOFFS = 200_000;
    // shared block: int counter (0), long sum (8), long compare-and-set counter (16); mailbox: sequence published (64),
    // sequence taken (72), value (80); the consumer's mismatches (88) and total (96)
    static final int SIZE = 128;

    @Import(name = "malloc")
    @Include("stdlib.h")
    static native Address malloc(long size);

    @Import(name = "free")
    @Include("stdlib.h")
    static native void free(Address memory);

    public static void main(String[] args) {
        Address shared = malloc(SIZE);
        for (int i = 0; i < SIZE; i += 8) {
            shared.add(i).putLong(0);
        }
        if (args.length > 0 && args[0].equals("misaligned")) {
            // not aligned to 4: a fault on ARM in C; on the JVM it stops here with a stack trace
            Atomics.getAndAddInt(shared.add(2), 1);
        }
        long[] threads = new long[THREADS];
        for (int t = 0; t < THREADS; ++t) {
            threads[t] = NoGcThreads.start(Function.get(NoGcThreads.Entry.class, AtomicWorkers.class, "count"), shared);
        }
        for (long thread : threads) {
            NoGcThreads.join(thread);
        }
        long producer = NoGcThreads.start(Function.get(NoGcThreads.Entry.class, AtomicWorkers.class, "produce"),
                shared);
        long consumer = NoGcThreads.start(Function.get(NoGcThreads.Entry.class, AtomicWorkers.class, "consume"),
                shared);
        NoGcThreads.join(producer);
        NoGcThreads.join(consumer);

        long expectedTotal = 0;
        for (long seq = 1; seq <= HANDOFFS; ++seq) {
            expectedTotal += value(seq);
        }
        boolean ok = check("get-and-add int", shared.getInt(), (long) THREADS * ADDS)
                & check("get-and-add long", shared.add(8).getLong(), THREADS * ((long) ADDS * (ADDS - 1) / 2))
                & check("compare-and-set long", shared.add(16).getLong(), (long) THREADS * ADDS)
                & check("handoff mismatches", shared.add(88).getLong(), 0)
                & check("handoff total", shared.add(96).getLong(), expectedTotal);
        free(shared);
        System.out.println(ok ? "OK" : "MISMATCH");
    }

    static boolean check(String what, long actual, long expected) {
        System.out.println(what + ": " + actual + (actual == expected ? "" : ", expected " + expected));
        return actual == expected;
    }

    static void count(Address shared) {
        Address sum = shared.add(8);
        Address cas = shared.add(16);
        for (int i = 0; i < ADDS; ++i) {
            Atomics.getAndAddInt(shared, 1);
            Atomics.getAndAddLong(sum, i);
            long seen;
            do {
                seen = Atomics.getLongAcquire(cas);
            } while (!Atomics.compareAndSetLong(cas, seen, seen + 1));
        }
    }

    static void produce(Address shared) {
        for (long seq = 1; seq <= HANDOFFS; ++seq) {
            while (Atomics.getLongAcquire(shared.add(72)) != seq - 1) {
                // the consumer has not taken the previous value yet
            }
            shared.add(80).putLong(value(seq));
            Atomics.setLongRelease(shared.add(64), seq);
        }
    }

    static void consume(Address shared) {
        long bad = 0;
        long total = 0;
        for (long seq = 1; seq <= HANDOFFS; ++seq) {
            while (Atomics.getLongAcquire(shared.add(64)) != seq) {
                // the producer has not published this value yet
            }
            long v = shared.add(80).getLong();
            if (v != value(seq)) {
                ++bad;
            }
            total += v;
            Atomics.setLongRelease(shared.add(72), seq);
        }
        shared.add(88).putLong(bad);
        shared.add(96).putLong(total);
    }

    static long value(long seq) {
        return seq * 0x9E3779B97F4A7C15L ^ (seq >>> 7);
    }
}
