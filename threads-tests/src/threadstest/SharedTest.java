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

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Classes the JDK makes safe to share: ConcurrentHashMap, CopyOnWriteArrayList, StringBuffer, ThreadLocal and
 * System.out. Totals must be exact, each thread must see only its own ThreadLocal value, printing must not crash.
 */
final class SharedTest {
    static final ThreadLocal<String> LOCAL = ThreadLocal.withInitial(() -> "unset");

    private SharedTest() {
    }

    static String run(int threadCount, int rounds) throws InterruptedException {
        var map = new ConcurrentHashMap<String, Integer>();
        var list = new CopyOnWriteArrayList<Integer>();
        var buffer = new StringBuffer();
        var wrongLocal = new int[threadCount];
        var perThread = 2000 * rounds;
        var threads = new Thread[threadCount];
        for (int i = 0; i < threadCount; ++i) {
            int index = i;
            threads[i] = new Thread(() -> {
                LOCAL.set("thread-" + index);
                for (int j = 0; j < perThread; ++j) {
                    map.merge("key-" + (j % 50), 1, Integer::sum);
                    if (j % 20 == 0) {
                        list.add(j);
                        buffer.append('x');
                    }
                    if (j % 500 == 0) {
                        System.out.println("shared: thread " + index + " at " + j);
                        Thread.yield();
                    }
                    if (!LOCAL.get().equals("thread-" + index)) {
                        wrongLocal[index]++;
                    }
                }
            });
        }
        LOCAL.set("main");
        ThreadsTest.startAll(threads);
        ThreadsTest.joinAll(threads);
        int total = 0;
        for (var value : map.values()) {
            total += value;
        }
        var expected = threadCount * perThread;
        var expectedEvery20 = threadCount * ((perThread + 19) / 20);
        for (int i = 0; i < threadCount; ++i) {
            if (wrongLocal[i] != 0) {
                return "FAIL shared thread " + i + " saw another thread's ThreadLocal " + wrongLocal[i] + " times";
            }
        }
        if (total != expected || map.size() != 50 || list.size() != expectedEvery20
                || buffer.length() != expectedEvery20 || !LOCAL.get().equals("main")) {
            return "FAIL shared total " + total + "/" + expected + " keys " + map.size() + " list " + list.size()
                    + " buffer " + buffer.length() + "/" + expectedEvery20 + " main local " + LOCAL.get();
        }
        return threadCount + " threads, " + total + " map updates";
    }
}
