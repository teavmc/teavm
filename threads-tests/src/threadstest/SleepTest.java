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
 * A thread sleeps (blocked in native code) while the others allocate and collect; its objects survive intact.
 * Then a long sleep is cut short by interrupt().
 */
final class SleepTest {
    static volatile boolean interrupted;

    private SleepTest() {
    }

    static String run(int threadCount, int rounds) throws InterruptedException {
        var check = new long[2];
        var sleeper = new Thread(() -> {
            var data = new int[10000];
            long sum = 0;
            for (int i = 0; i < data.length; ++i) {
                data[i] = i * 7;
                sum += data[i];
            }
            var text = "before-sleep-" + sum;
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
            long after = 0;
            for (var value : data) {
                after += value;
            }
            check[0] = sum;
            check[1] = text.equals("before-sleep-" + after) ? after : -1;
        });
        sleeper.start();
        var workers = new Thread[Math.max(1, threadCount - 1)];
        for (int i = 0; i < workers.length; ++i) {
            int index = i;
            workers[i] = new Thread(() -> AllocTest.work(index, rounds * 3));
        }
        ThreadsTest.startAll(workers);
        ThreadsTest.joinAll(workers);
        sleeper.join();
        if (check[0] == 0 || check[0] != check[1]) {
            return "FAIL sleep data changed while asleep: " + check[0] + " vs " + check[1];
        }

        var napper = new Thread(() -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                interrupted = true;
            }
        });
        var start = System.currentTimeMillis();
        napper.start();
        Thread.sleep(100);
        napper.interrupt();
        napper.join();
        var took = System.currentTimeMillis() - start;
        if (!interrupted || took > 5000) {
            return "FAIL sleep interrupt=" + interrupted + " after " + took + "ms";
        }
        return "slept through collections; interrupted after " + took + "ms";
    }
}
