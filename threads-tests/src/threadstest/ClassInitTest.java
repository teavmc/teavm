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

/** Threads touch a class with a slow static initializer at the same moment; it runs once and all see its result. */
final class ClassInitTest {
    private ClassInitTest() {
    }

    static final class Slow {
        static int initCount;
        static final long VALUE;

        static {
            initCount++;
            long value = 0;
            for (int i = 0; i < 2_000_000; ++i) {
                value = value * 31 + i;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
            VALUE = value == 0 ? 1 : value;
        }

        static long value() {
            return VALUE;
        }
    }

    static String run(int threadCount, int rounds) throws InterruptedException {
        var seen = new long[threadCount];
        var threads = new Thread[threadCount];
        for (int i = 0; i < threadCount; ++i) {
            int index = i;
            threads[i] = new Thread(() -> seen[index] = Slow.value());
        }
        ThreadsTest.startAll(threads);
        ThreadsTest.joinAll(threads);
        for (int i = 0; i < threadCount; ++i) {
            if (seen[i] != Slow.VALUE || seen[i] == 0) {
                return "FAIL clinit thread " + i + " saw " + seen[i] + " not " + Slow.VALUE;
            }
        }
        if (Slow.initCount != 1) {
            return "FAIL clinit ran " + Slow.initCount + " times";
        }
        return "initializer ran once for " + threadCount + " threads";
    }
}
