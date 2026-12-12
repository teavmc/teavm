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
import org.teavm.interop.c.NonBlocking;

/**
 * Threads that C starts (c/callback_threads.c), each calling a teavmc function it was handed as a pointer, a
 * million times, while main allocates and the collector runs: the shape of an audio device's callback. The counts
 * must come out exact.
 */
public final class CallbackThreads {
    private CallbackThreads() {
    }

    static final int THREADS = 4;
    static final int CALLS = 1_000_000;

    abstract static class Counter extends NoGcThreads.Callback {
        @NonBlocking
        abstract void call(Address data, int i);
    }

    @Import(name = "ct_start")
    @Include(value = "callback_threads.h", isSystem = false)
    static native Address start(Counter callback, Address data, int threads, int calls);

    @Import(name = "ct_join")
    @Include(value = "callback_threads.h", isSystem = false)
    static native void join(Address group);

    @Import(name = "malloc")
    @Include("stdlib.h")
    static native Address malloc(long size);

    @Import(name = "free")
    @Include("stdlib.h")
    static native void free(Address memory);

    public static void main(String[] args) {
        var data = malloc(16);
        data.putLong(0);
        data.add(8).putLong(0);
        var group = start(Function.get(Counter.class, CallbackThreads.class, "count"), data, THREADS, CALLS);
        // main makes garbage meanwhile, so the collector runs while C's threads are inside teavmc code
        long kept = 0;
        for (var i = 0; i < 300_000; ++i) {
            var garbage = new int[64];
            garbage[i % 64] = i;
            kept += garbage[i % 64];
        }
        join(group);
        var sum = data.getLong();
        var count = data.add(8).getLong();
        free(data);
        var expected = (long) THREADS * ((long) CALLS * (CALLS - 1) / 2);
        System.out.println("calls " + count + " of " + (long) THREADS * CALLS + ", sum " + sum + " of " + expected
                + ", main's garbage " + kept);
        System.out.println(count == (long) THREADS * CALLS && sum == expected ? "OK" : "MISMATCH");
    }

    static void count(Address data, int i) {
        Atomics.getAndAddLong(data, i);
        Atomics.getAndAddLong(data.add(8), 1);
    }
}
