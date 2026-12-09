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

/** synchronized blocks and methods guard plain counters; the totals must be exact. */
final class SyncTest {
    private SyncTest() {
    }

    static final class Counter {
        long value;
        long other;

        synchronized void add(long delta) {
            value += delta;
        }
    }

    static String run(int threadCount, int rounds) throws InterruptedException {
        var counter = new Counter();
        var lock = new Object();
        var threads = new Thread[threadCount];
        var perThread = 20000 * rounds;
        for (int i = 0; i < threadCount; ++i) {
            threads[i] = new Thread(() -> {
                for (int j = 0; j < perThread; ++j) {
                    counter.add(1);
                    synchronized (lock) {
                        synchronized (lock) {
                            counter.other += 2;
                        }
                    }
                }
            });
        }
        ThreadsTest.startAll(threads);
        ThreadsTest.joinAll(threads);
        long expected = (long) threadCount * perThread;
        if (counter.value != expected || counter.other != 2 * expected) {
            return "FAIL sync value " + counter.value + " other " + counter.other + " expected " + expected;
        }
        if (Thread.holdsLock(lock)) {
            return "FAIL sync main holds a lock it never took";
        }
        synchronized (lock) {
            if (!Thread.holdsLock(lock)) {
                return "FAIL sync holdsLock is false inside synchronized";
            }
        }
        return threadCount + " threads x " + perThread + " increments";
    }
}
