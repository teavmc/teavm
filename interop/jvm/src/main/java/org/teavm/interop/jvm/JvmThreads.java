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

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.teavm.interop.Address;
import org.teavm.interop.c.NoGcThreads;

/**
 * {@code NoGcThreads} on the JVM (decision D6): a platform thread a call. The no-GC rules are TeaVM's build-time
 * check; on the JVM the thread simply runs.
 */
public final class JvmThreads {
    static final Map<Long, Thread> THREADS = new ConcurrentHashMap<>();
    static final AtomicLong NEXT = new AtomicLong();

    private JvmThreads() {
    }

    public static long start(NoGcThreads.Entry entry, Address argument) {
        var handle = NEXT.incrementAndGet();
        THREADS.put(handle, Thread.ofPlatform().name("teavmc-" + handle).start(() -> entry.run(argument)));
        return handle;
    }

    public static void join(long handle) {
        var thread = THREADS.remove(handle);
        if (thread == null) {
            throw new IllegalStateException("join of " + handle + ", which is not a running thread");
        }
        try {
            thread.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void sleep(int millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
