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

/**
 * Old objects (a shared array made old by full collections) get references to young objects written from several
 * threads at once, while the threads churn garbage so young collections run. The card table must catch every store.
 */
final class OldGenTest {
    private OldGenTest() {
    }

    static String run(int threadCount, int rounds) throws InterruptedException {
        var slotsPerThread = 500;
        var slots = new int[threadCount * slotsPerThread][];
        var holders = new Object[threadCount * slotsPerThread];
        for (int i = 0; i < holders.length; ++i) {
            holders[i] = new Object[1];
        }
        for (int i = 0; i < 3; ++i) {
            System.gc();
        }
        var errors = new int[threadCount];
        var threads = new Thread[threadCount];
        for (int t = 0; t < threadCount; ++t) {
            int index = t;
            threads[t] = new Thread(() -> {
                for (int iteration = 0; iteration < rounds * 20; ++iteration) {
                    for (int s = 0; s < slotsPerThread; ++s) {
                        int slot = index * slotsPerThread + s;
                        slots[slot] = new int[] { index, iteration, slot, index ^ iteration ^ slot };
                        ((Object[]) holders[slot])[0] = new int[] { slot, iteration };
                    }
                    for (int g = 0; g < 400; ++g) {
                        var garbage = new long[16 + (g & 31)];
                        garbage[0] = g;
                    }
                    for (int s = 0; s < slotsPerThread; ++s) {
                        int slot = index * slotsPerThread + s;
                        var value = slots[slot];
                        var held = (int[]) ((Object[]) holders[slot])[0];
                        if (value[0] != index || value[1] != iteration || value[2] != slot
                                || value[3] != (index ^ iteration ^ slot) || held[0] != slot
                                || held[1] != iteration) {
                            errors[index]++;
                        }
                    }
                }
            });
        }
        ThreadsTest.startAll(threads);
        ThreadsTest.joinAll(threads);
        for (int t = 0; t < threadCount; ++t) {
            if (errors[t] != 0) {
                return "FAIL oldgen thread " + t + " saw " + errors[t] + " wrong slots";
            }
        }
        return threadCount + " threads x " + rounds + " rounds";
    }
}
