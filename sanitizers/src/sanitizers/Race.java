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
package sanitizers;

import org.teavm.interop.Address;
import org.teavm.interop.Function;
import org.teavm.interop.Import;
import org.teavm.interop.c.Atomics;
import org.teavm.interop.c.Include;
import org.teavm.interop.c.NoGcThreads;

/**
 * Control for the ThreadSanitizer job: two threads without a heap add to one counter in native memory with plain
 * reads and writes, a data race the sanitizer must report; with the argument {@code atomic} they use get-and-add and
 * the program is clean.
 */
public final class Race {
    private Race() {
    }

    static final int ADDS = 100_000;

    @Import(name = "malloc")
    @Include("stdlib.h")
    static native Address malloc(long size);

    @Import(name = "free")
    @Include("stdlib.h")
    static native void free(Address memory);

    public static void main(String[] args) {
        var atomic = args.length > 0 && args[0].equals("atomic");
        var shared = malloc(8);
        shared.putInt(0);
        shared.add(4).putInt(atomic ? 1 : 0);
        var first = NoGcThreads.start(Function.get(NoGcThreads.Entry.class, Race.class, "add"), shared);
        var second = NoGcThreads.start(Function.get(NoGcThreads.Entry.class, Race.class, "add"), shared);
        NoGcThreads.join(first);
        NoGcThreads.join(second);
        System.out.println((atomic ? "atomic" : "plain") + " total=" + shared.getInt() + " of " + 2 * ADDS);
        free(shared);
    }

    static void add(Address shared) {
        var atomic = shared.add(4).getInt() != 0;
        for (var i = 0; i < ADDS; ++i) {
            if (atomic) {
                Atomics.getAndAddInt(shared, 1);
            } else {
                shared.putInt(shared.getInt() + 1);
            }
        }
    }
}
