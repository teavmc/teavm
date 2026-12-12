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
 * Level 2: the main thread keeps its heap and collector; worker threads without a heap hash slices of a native
 * array, while main allocates until every worker is done, so its collector runs many times with the workers
 * running. The workers' results must equal what main computes with the same compiled helper.
 */
public final class Workers {
    private Workers() {
    }

    static final int WORKERS = 4;
    static final int COUNT = 1_000_000;
    static final int PASSES = 100;
    // one slot per worker, in native memory: data address (0), start (8), end (12), done flag (16), result (24)
    static final int SLOT = 32;

    @Import(name = "malloc")
    @Include("stdlib.h")
    static native Address malloc(long size);

    @Import(name = "free")
    @Include("stdlib.h")
    static native void free(Address memory);

    static final class Node {
        Node next;
        long value;
    }

    public static void main(String[] args) {
        Address data = malloc(COUNT * 4L);
        for (int i = 0; i < COUNT; ++i) {
            data.add(i * 4L).putInt(i % 1000);
        }
        Address slots = malloc(WORKERS * (long) SLOT);
        long[] threads = new long[WORKERS];
        for (int w = 0; w < WORKERS; ++w) {
            Address slot = slots.add(w * (long) SLOT);
            slot.putAddress(data);
            slot.add(8).putInt(COUNT / WORKERS * w);
            slot.add(12).putInt(COUNT / WORKERS * (w + 1));
            slot.add(16).putInt(0);
            threads[w] = NoGcThreads.start(Function.get(NoGcThreads.Entry.class, Workers.class, "work"), slot);
        }

        // main allocates short-lived lists (about 1.6 MB a round) until every worker has said it is done
        long garbage = 0;
        int rounds = 0;
        int busyRounds = -1;
        while (busyRounds < 0 || rounds < busyRounds + 10) {
            Node head = null;
            for (int i = 0; i < 50_000; ++i) {
                Node node = new Node();
                node.value = i;
                node.next = head;
                head = node;
            }
            for (Node n = head; n != null; n = n.next) {
                garbage += n.value;
            }
            ++rounds;
            if (busyRounds < 0 && allDone(slots)) {
                busyRounds = rounds;
            }
        }

        long total = 0;
        for (int w = 0; w < WORKERS; ++w) {
            NoGcThreads.join(threads[w]);
            total += slots.add(w * (long) SLOT).add(24).getLong();
        }
        // the main thread calls the same compiled helper the workers used
        long expected = 0;
        for (int w = 0; w < WORKERS; ++w) {
            expected += hashRange(data, COUNT / WORKERS * w, COUNT / WORKERS * (w + 1));
        }
        System.out.println("main allocated about " + busyRounds * 16 / 10 + " MB while the workers ran ("
                + busyRounds + " rounds); garbage checksum " + garbage);
        System.out.println(total == expected ? "OK" : "MISMATCH " + total + " " + expected);
        free(slots);
        free(data);
    }

    static boolean allDone(Address slots) {
        for (int w = 0; w < WORKERS; ++w) {
            if (Atomics.getIntAcquire(slots.add(w * (long) SLOT).add(16)) == 0) {
                return false;
            }
        }
        return true;
    }

    static void work(Address slot) {
        Address data = slot.getAddress();
        int start = slot.add(8).getInt();
        int end = slot.add(12).getInt();
        slot.add(24).putLong(hashRange(data, start, end));
        Atomics.setIntRelease(slot.add(16), 1);
    }

    // an ordered chain (each step needs the last), so the C compiler cannot shorten the passes
    static long hashRange(Address data, int start, int end) {
        long hash = 0;
        for (int pass = 0; pass < PASSES; ++pass) {
            for (int i = start; i < end; ++i) {
                hash = hash * 31 + (data.add(i * 4L).getInt() ^ pass);
            }
        }
        return hash;
    }
}
