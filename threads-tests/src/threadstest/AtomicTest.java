/*
 *  Copyright 2026 jarrunner contributors.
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
package threadstest;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Atomic counters, compare-and-set loops and a lock-free stack reach exact totals. */
final class AtomicTest {
    private AtomicTest() {
    }

    static final class Cell {
        final int value;
        final Cell next;

        Cell(int value, Cell next) {
            this.value = value;
            this.next = next;
        }
    }

    static String run(int threadCount, int rounds) throws InterruptedException {
        var ints = new AtomicInteger();
        var longs = new AtomicLong();
        var maximum = new AtomicInteger(Integer.MIN_VALUE);
        var stack = new AtomicReference<Cell>();
        var flag = new AtomicBoolean();
        var winners = new AtomicInteger();
        var perThread = 20000 * rounds;
        var threads = new Thread[threadCount];
        for (int i = 0; i < threadCount; ++i) {
            int index = i;
            threads[i] = new Thread(() -> {
                if (flag.compareAndSet(false, true)) {
                    winners.incrementAndGet();
                }
                for (int j = 0; j < perThread; ++j) {
                    ints.incrementAndGet();
                    longs.addAndGet(3);
                    int candidate = index * perThread + j;
                    maximum.accumulateAndGet(candidate, Math::max);
                    if ((j & 15) == 0) {
                        Cell top;
                        do {
                            top = stack.get();
                        } while (!stack.compareAndSet(top, new Cell(candidate, top)));
                    }
                }
            });
        }
        ThreadsTest.startAll(threads);
        ThreadsTest.joinAll(threads);
        long expected = (long) threadCount * perThread;
        int cells = 0;
        for (var cell = stack.get(); cell != null; cell = cell.next) {
            cells++;
        }
        int expectedCells = threadCount * ((perThread + 15) / 16);
        if (ints.get() != expected || longs.get() != 3 * expected || cells != expectedCells
                || maximum.get() != threadCount * perThread - 1 || winners.get() != 1) {
            return "FAIL atomic ints " + ints.get() + " longs " + longs.get() + " cells " + cells + "/"
                    + expectedCells + " max " + maximum.get() + " winners " + winners.get();
        }
        return threadCount + " threads x " + perThread + " updates";
    }
}
