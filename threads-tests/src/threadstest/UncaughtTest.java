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

/** One thread dies of an uncaught exception; its handler sees it, and the other threads finish their work. */
final class UncaughtTest {
    static volatile Throwable seen;
    static volatile String seenBy;

    private UncaughtTest() {
    }

    static String run(int threadCount, int rounds) throws InterruptedException {
        var done = new boolean[threadCount];
        var threads = new Thread[threadCount];
        for (int i = 0; i < threadCount; ++i) {
            int index = i;
            threads[i] = new Thread(() -> {
                if (index == 0) {
                    throw new IllegalStateException("boom from thread 0");
                }
                done[index] = AllocTest.work(index, rounds) != 0;
            }, "worker-" + i);
            threads[i].setUncaughtExceptionHandler((thread, e) -> {
                seenBy = thread.getName();
                seen = e;
            });
        }
        ThreadsTest.startAll(threads);
        ThreadsTest.joinAll(threads);
        if (!(seen instanceof IllegalStateException) || !"worker-0".equals(seenBy)) {
            return "FAIL uncaught handler saw " + seen + " from " + seenBy;
        }
        for (int i = 1; i < threadCount; ++i) {
            if (!done[i]) {
                return "FAIL uncaught thread " + i + " did not finish";
            }
        }
        var lonely = new Thread(() -> {
            throw new RuntimeException("printed by the default handler (expected)");
        });
        lonely.start();
        lonely.join();
        return "handler saw " + seen.getMessage();
    }
}
