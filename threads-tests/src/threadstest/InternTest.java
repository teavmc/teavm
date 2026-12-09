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

/** Threads intern equal strings built separately; every thread must get the very same instance. */
final class InternTest {
    private InternTest() {
    }

    static String run(int threadCount, int rounds) throws InterruptedException {
        var count = 2000;
        var interned = new String[threadCount][];
        var threads = new Thread[threadCount];
        for (int i = 0; i < threadCount; ++i) {
            int index = i;
            threads[i] = new Thread(() -> {
                var mine = new String[count];
                for (int r = 0; r < rounds; ++r) {
                    for (int k = 0; k < count; ++k) {
                        var key = (k + index * 7) % count;
                        mine[key] = new StringBuilder("key-").append(key).toString().intern();
                    }
                }
                interned[index] = mine;
            });
        }
        ThreadsTest.startAll(threads);
        ThreadsTest.joinAll(threads);
        for (int k = 0; k < count; ++k) {
            var first = interned[0][k];
            for (int t = 1; t < threadCount; ++t) {
                if (interned[t][k] != first) {
                    return "FAIL intern key " + k + " differs between thread 0 and thread " + t;
                }
            }
            if (first != ("key-" + k).intern()) {
                return "FAIL intern key " + k + " differs from main";
            }
        }
        return threadCount + " threads x " + count + " strings";
    }
}
