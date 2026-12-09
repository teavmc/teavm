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

import java.util.ArrayList;
import java.util.HashMap;

/** Threads allocate short-lived strings, lists and maps at once; each result is checked against a run on main. */
final class AllocTest {
    private AllocTest() {
    }

    static String run(int threadCount, int rounds) throws InterruptedException {
        var results = new long[threadCount];
        var threads = new Thread[threadCount];
        for (int i = 0; i < threadCount; ++i) {
            int index = i;
            threads[i] = new Thread(() -> results[index] = work(index, rounds));
        }
        ThreadsTest.startAll(threads);
        ThreadsTest.joinAll(threads);
        for (int i = 0; i < threadCount; ++i) {
            var expected = work(i, rounds);
            if (results[i] != expected) {
                return "FAIL alloc thread " + i + " got " + results[i] + " expected " + expected;
            }
        }
        return threadCount + " threads x " + rounds + " rounds";
    }

    static long work(int seed, int rounds) {
        long sum = 0;
        for (int r = 0; r < rounds; ++r) {
            var list = new ArrayList<String>();
            var map = new HashMap<Integer, String>();
            for (int i = 0; i < 2000; ++i) {
                var s = "t" + seed + "-" + r + "-" + i;
                list.add(s);
                map.put(i, s + "/" + (i * 31 + seed));
            }
            var sb = new StringBuilder();
            for (int i = 0; i < list.size(); i += 7) {
                sb.append(list.get(i)).append(map.get(i));
            }
            sum = sum * 31 + sb.toString().hashCode() + map.size() + list.size();
        }
        return sum;
    }
}
